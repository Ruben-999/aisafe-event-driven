package pt.isep.sidis.aisafe.routes.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import pt.isep.sidis.aisafe.routes.domain.*;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.routes.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.routes.infrastructure.remote.OtherComponentsClient;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Criação e alteração de rotas com o Airports e o par simulados (o PeerFanOut é o verdadeiro, com 1 par). */
class RouteCommandServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");
    private static final String PEER = "http://peer";

    private final FlightRouteRepository repository = mock(FlightRouteRepository.class);
    private final PeerClient peerClient = mock(PeerClient.class);
    private final OtherComponentsClient others = mock(OtherComponentsClient.class);
    private RouteCommandService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        ReplicaProperties props = new ReplicaProperties("routes-r1", List.of(PEER), "k", null, null, null, null, null);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        service = new RouteCommandService(repository, peerClient, new PeerFanOut(props, clock), others, clock, props, tx);
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByOriginIataAndDestinationIata(any(), any())).thenReturn(Optional.empty());
        when(peerClient.search(eq(PEER), any())).thenReturn(List.of());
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
    void duplicatePairOnAPeerIsRejectedBeforeCallingAirports() {
        RouteView existing = new RouteView("6f2c8a3e-0000-0000-0000-000000000001", "OPO", "MAD", 438.1, 75, 1000.0, 120,
                "ACTIVE", 0L, "routes-r2", NOW);
        when(peerClient.search(eq(PEER), any())).thenReturn(List.of(existing));

        assertThatThrownBy(() -> service.create(opoMad())).isInstanceOf(RouteAlreadyExistsException.class)
                .hasMessageContaining("routes-r2");
        verifyNoInteractions(others);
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
    void peerDownDuringUniquenessCheckStillCreatesButReportsPartial() {
        when(peerClient.search(eq(PEER), any())).thenThrow(new RuntimeException("connection refused"));

        Aggregated<RouteView> result = service.create(opoMad());

        assertThat(result.partial()).isTrue();
        assertThat(result.unavailableReplicas()).containsExactly(PEER);
    }

    @Test
    void updateOfRouteStoredOnPeerIsForwardedToTheOwner() {
        String id = "6f2c8a3e-0000-0000-0000-000000000002";
        when(repository.findById(id)).thenReturn(Optional.empty());
        RouteView updated = new RouteView(id, "MAD", "LHR", 1243.7, 140, 2000.0, 150, "INACTIVE", 1L, "routes-r2", NOW);
        when(peerClient.update(eq(PEER), eq(id), any())).thenReturn(Optional.of(updated));

        Aggregated<RouteView> result = service.update(id, new RouteUpdate(null, null, null, "INACTIVE"));

        assertThat(result.servedBy()).isEqualTo("routes-r2");
        assertThat(result.value().status()).isEqualTo("INACTIVE");
    }

    @Test
    void rejectionByTheOwnerReachesTheClient() {
        String id = "6f2c8a3e-0000-0000-0000-000000000003";
        when(repository.findById(id)).thenReturn(Optional.empty());
        when(peerClient.update(eq(PEER), eq(id), any())).thenThrow(new RemoteRejectionException(409, "Route is already INACTIVE."));

        assertThatThrownBy(() -> service.update(id, new RouteUpdate(null, null, null, "INACTIVE")))
                .isInstanceOf(RemoteRejectionException.class).hasMessageContaining("already INACTIVE");
    }

    @Test
    void updateOfUnknownRouteIsNotFound() {
        String id = "6f2c8a3e-0000-0000-0000-000000000004";
        when(repository.findById(id)).thenReturn(Optional.empty());
        when(peerClient.update(eq(PEER), eq(id), any())).thenReturn(Optional.empty());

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
