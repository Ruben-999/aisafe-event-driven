package pt.isep.sidis.aisafe.routes.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pt.isep.sidis.aisafe.routes.domain.*;
import pt.isep.sidis.aisafe.routes.infrastructure.InstanceProperties;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Criação e alteração de rotas com o diretório de aeroportos simulado. */
class RouteCommandServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");

    private final FlightRouteRepository repository = mock(FlightRouteRepository.class);
    private final AirportDirectory others = mock(AirportDirectory.class);
    private RouteCommandService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        InstanceProperties props = new InstanceProperties("routes-r1");
        service = new RouteCommandService(repository, others, clock, props);
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByOriginIataAndDestinationIata(any(), any())).thenReturn(Optional.empty());
        when(others.findAirport("OPO")).thenReturn(Optional.of(new AirportInfo("OPO", 41.2481, -8.6814, "OPERATIONAL")));
        when(others.findAirport("MAD")).thenReturn(Optional.of(new AirportInfo("MAD", 40.4936, -3.5668, "OPERATIONAL")));
    }

    private static RouteCommandService.CreateRoute opoMad() {
        return new RouteCommandService.CreateRoute("opo", "MAD", 75, 1000.0, 120);
    }

    @Test
    void createsRouteWithDistanceFromAirportCoordinates() {
        Aggregated<RouteView> result = service.create(opoMad());

        assertThat(result.value().originIata()).isEqualTo("OPO");
        assertThat(result.value().distanceKm()).isEqualTo(438.1);
        assertThat(result.value().homeReplica()).isEqualTo("routes-r1");
        assertThat(result.partial()).isFalse();
    }

    @Test
    void unknownOrNonOperationalAirportIsABusinessRuleViolation() {
        when(others.findAirport("MAD")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(opoMad())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not exist");

        when(others.findAirport("MAD")).thenReturn(Optional.of(new AirportInfo("MAD", 40.4, -3.5, "CLOSED")));
        assertThatThrownBy(() -> service.create(opoMad())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not operational");
        verify(repository, never()).save(any());
    }

    @Test
    void airportsUnavailableMeansTheRouteCannotBeCreated() {
        when(others.findAirport("OPO")).thenThrow(new DependencyUnavailableException("Airports", "all replicas down"));
        assertThatThrownBy(() -> service.create(opoMad())).isInstanceOf(DependencyUnavailableException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void updateOfUnknownRouteIsNotFound() {
        String id = "6f2c8a3e-0000-0000-0000-000000000004";
        when(repository.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(id, new RouteUpdate(900.0, null, null, null)))
                .isInstanceOf(RouteNotFoundException.class);
    }

    @Test
    void emptyOrInvalidUpdatesAreRejected() {
        String id = "6f2c8a3e-0000-0000-0000-000000000005";
        assertThatThrownBy(() -> service.update(id, new RouteUpdate(null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update(id, new RouteUpdate(null, null, null, "CLOSED")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
