package pt.isep.sidis.aisafe.routes.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;
import pt.isep.sidis.aisafe.routes.command.RouteEvents;
import pt.isep.sidis.aisafe.routes.domain.FlightRouteRepository;
import pt.isep.sidis.aisafe.routes.domain.IataCode;
import pt.isep.sidis.aisafe.routes.domain.RouteAlreadyExistsException;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import pt.isep.sidis.aisafe.routes.domain.RouteNotFoundException;
import pt.isep.sidis.aisafe.routes.infrastructure.InstanceProperties;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Lado de escrita das rotas (corre na dona), com a cópia local dos aeroportos e a outbox simuladas. */
class RouteCommandServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");

    private final FlightRouteRepository repository = mock(FlightRouteRepository.class);
    private final AirportDirectory airports = mock(AirportDirectory.class);
    private final EventPublisher events = mock(EventPublisher.class);
    private RouteCommandService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        service = new RouteCommandService(repository, airports, events, clock, new InstanceProperties("routes-r1"));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByOriginIataAndDestinationIata(any(), any())).thenReturn(Optional.empty());
        when(airports.findAirport("OPO")).thenReturn(Optional.of(new AirportInfo("OPO", 41.2481, -8.6814, "OPERATIONAL")));
        when(airports.findAirport("MAD")).thenReturn(Optional.of(new AirportInfo("MAD", 40.4936, -3.5668, "OPERATIONAL")));
    }

    private static RouteCommandService.CreateRoute opoMad() {
        return new RouteCommandService.CreateRoute("opo", "MAD", 75, 1000.0, 120);
    }

    @Test
    void createsRouteWithDeterministicIdAndDistanceAndPublishesTheEvent() {
        RouteView view = service.create(opoMad());

        assertThat(view.id()).isEqualTo(RouteId.forPair(new IataCode("OPO"), new IataCode("MAD")).value());
        assertThat(view.originIata()).isEqualTo("OPO");
        assertThat(view.distanceKm()).isEqualTo(438.1);
        assertThat(view.homeReplica()).isEqualTo("routes-r1");
        verify(events).publish(eq(RouteEvents.ROUTE_CREATED), eq(view.id()), anyLong(), any(RouteEventPayload.class));
    }

    @Test
    void theSamePairAlwaysGetsTheSameIdSoTheOwnerDetectsDuplicates() {
        String id = opoMad().validate().value();
        assertThat(new RouteCommandService.CreateRoute("OPO", "mad", 80, 500.0, 100).validate().value()).isEqualTo(id);
        assertThat(new RouteCommandService.CreateRoute("MAD", "OPO", 80, 500.0, 100).validate().value()).isNotEqualTo(id);
        when(repository.existsById(id)).thenReturn(true);
        assertThatThrownBy(() -> service.create(opoMad())).isInstanceOf(RouteAlreadyExistsException.class);
        verify(events, never()).publish(any(), any(), anyLong(), any());
    }

    @Test
    void unknownOrNonOperationalAirportIsABusinessRuleViolation() {
        when(airports.findAirport("MAD")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(opoMad())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not exist");

        when(airports.findAirport("MAD")).thenReturn(Optional.of(new AirportInfo("MAD", 40.4, -3.5, "CLOSED")));
        assertThatThrownBy(() -> service.create(opoMad())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not operational");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void invalidCommandsAreRejectedBeforeTheBroker() {
        assertThatThrownBy(() -> new RouteCommandService.CreateRoute("LIS", "lis", 50, 500.0, 100).validate())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RouteCommandService.CreateRoute("LIS", "OPO", 0, 500.0, 100).validate())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void updateOfUnknownRouteIsNotFound() {
        String id = "6f2c8a3e-0000-0000-0000-000000000004";
        when(repository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(new RouteCommandService.UpdateRoute(id, new RouteUpdate(900.0, null, null, null))))
                .isInstanceOf(RouteNotFoundException.class);
    }

    @Test
    void emptyOrInvalidUpdatesAreRejected() {
        String id = "6f2c8a3e-0000-0000-0000-000000000005";
        assertThatThrownBy(() -> service.update(new RouteCommandService.UpdateRoute(id, new RouteUpdate(null, null, null, null))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(new RouteCommandService.UpdateRoute(id, new RouteUpdate(null, null, null, "CLOSED"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
