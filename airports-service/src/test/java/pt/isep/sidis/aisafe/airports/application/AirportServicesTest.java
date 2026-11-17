package pt.isep.sidis.aisafe.airports.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import pt.isep.sidis.aisafe.airports.domain.AirportAlreadyExistsException;
import pt.isep.sidis.aisafe.airports.domain.AirportNotFoundException;
import pt.isep.sidis.aisafe.airports.domain.AirportRepository;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.airports.domain.Runway;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.airports.infrastructure.remote.OtherComponentsClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Lógica distribuída do Airports com pares simulados: reencaminhamento, agregação, comandos na dona, relatórios. */
class AirportServicesTest {

    private static final String PEER_A = "http://peer-a";
    private static final String PEER_B = "http://peer-b";
    private static final Instant NOW = Instant.parse("2026-10-07T12:00:00Z");

    private final AirportRepository repository = mock(AirportRepository.class);
    private final PeerClient peers = mock(PeerClient.class);
    private final OtherComponentsClient others = mock(OtherComponentsClient.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ReplicaProperties replica = new ReplicaProperties("airports-r1", List.of(PEER_A, PEER_B), "key",
            Duration.ofMillis(200), Duration.ofMillis(300), Duration.ofHours(1), 3, Duration.ofSeconds(10));
    private AirportQueryService queries;
    private AirportCommandService commands;
    private AirportStatsService stats;

    private static AirportView view(String iata, String country, String region, String home) {
        return new AirportView(iata, iata + " Airport", "City", country, region, "UTC", 0.0, 0.0, "OPERATIONAL",
                List.of(), List.of(), List.of(), List.of(), null, List.of(), 0L, home, NOW);
    }

    @BeforeEach
    void setUp() {
        PeerFanOut fanOut = new PeerFanOut(replica, clock);
        queries = new AirportQueryService(repository, peers, fanOut, replica);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        commands = new AirportCommandService(repository, peers, fanOut, others, clock, replica, tx);
        stats = new AirportStatsService(queries, others);
        when(repository.findById(any())).thenReturn(Optional.empty());
        when(repository.search(any())).thenReturn(List.of());
        when(peers.findAirport(anyString(), anyString())).thenReturn(Optional.empty());
        when(peers.searchAirports(anyString(), any())).thenReturn(List.of());
        when(peers.execute(anyString(), anyString(), any())).thenReturn(Optional.empty());
    }

    @Test
    void getIsForwardedToTheOwner() {
        when(peers.findAirport(PEER_B, "MAD")).thenReturn(Optional.of(view("MAD", "Spain", "Europe", "airports-r2")));

        Aggregated<AirportView> result = queries.find("mad");

        assertThat(result.servedBy()).isEqualTo("airports-r2");
    }

    @Test
    void notFoundWithAPeerDownIsAPartial404() {
        when(peers.findAirport(eq(PEER_A), anyString())).thenThrow(new RuntimeException("down"));

        assertThatThrownBy(() -> queries.find("XYZ")).isInstanceOf(AirportNotFoundException.class)
                .hasMessageContaining(PEER_A);
    }

    @Test
    void registrationIsRejectedWhenAnotherShardHasTheCode() {
        when(peers.findAirport(PEER_A, "MAD")).thenReturn(Optional.of(view("MAD", "Spain", "Europe", "airports-r2")));

        assertThatThrownBy(() -> commands.register(new AirportCommandService.RegisterAirport("MAD", "Madrid", "Madrid",
                "Spain", null, "Europe/Madrid", 40.0, -3.0, List.of(new Runway("14R/32L", 4100.0, "14R")), null, null)))
                .isInstanceOf(AirportAlreadyExistsException.class).hasMessageContaining("airports-r2");
        verify(repository, never()).save(any());
    }

    @Test
    void commandsAreForwardedToTheOwnerAndRejectionsRelayed() {
        AirportView updated = view("MAD", "Spain", "Europe", "airports-r2");
        when(peers.execute(eq(PEER_B), eq("MAD"), any())).thenReturn(Optional.of(updated));

        assertThat(commands.execute("MAD", AirportCommand.changeStatus("CLOSED")).servedBy()).isEqualTo("airports-r2");

        when(peers.execute(eq(PEER_B), eq("MAD"), any())).thenThrow(new RemoteRejectionException(409, "duplicate facility"));
        assertThatThrownBy(() -> commands.execute("MAD", AirportCommand.addFacility("GATE", "A1", null)))
                .isInstanceOf(RemoteRejectionException.class);
    }

    @Test
    void invalidCommandsFailBeforeAnyNetworkCall() {
        assertThatThrownBy(() -> commands.execute("MAD", AirportCommand.changeStatus("OPEN")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(peers);
    }

    @Test
    void certificationRequiresTheModelToExistInAircraft() {
        when(others.findAircraftModel("A380")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> commands.execute("OPO", AirportCommand.certify("Airbus", "A380")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("does not exist");

        when(others.findAircraftModel("A320")).thenReturn(Optional.of(new AircraftModelInfo("A320", "Airbus")));
        assertThatThrownBy(() -> commands.execute("OPO", AirportCommand.certify("Boeing", "A320")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("made by Airbus");
    }

    @Test
    void busiestCombinesAllShardsWithRouteCountsFromRoutes() {
        when(repository.search(any())).thenReturn(List.of());
        when(peers.searchAirports(eq(PEER_A), any())).thenReturn(List.of(view("OPO", "Portugal", "Europe", "r1"),
                view("LIS", "Portugal", "Europe", "r1")));
        when(peers.searchAirports(eq(PEER_B), any())).thenReturn(List.of(view("JFK", "United States", null, "r2")));
        when(others.routeCountsByAirport()).thenReturn(List.of(new RouteCount("LIS", 7), new RouteCount("opo", 3)));

        var result = stats.busiest(2).value();

        assertThat(result).extracting(AirportStatsService.BusyAirport::iataCode).containsExactly("LIS", "OPO");
        assertThatThrownBy(() -> stats.busiest(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void groupedByCountryAndRegion() {
        when(peers.searchAirports(eq(PEER_A), any())).thenReturn(List.of(view("OPO", "Portugal", "Europe", "r1"),
                view("MAD", "Spain", "Europe", "r2"), view("JFK", "United States", null, "r2")));

        assertThat(stats.grouped("country").value()).extracting(AirportStatsService.AirportGroup::groupKey)
                .containsExactly("Portugal", "Spain", "United States");
        assertThat(stats.grouped("REGION").value()).extracting(AirportStatsService.AirportGroup::groupKey)
                .containsExactly("Europe", "Unspecified");
        assertThatThrownBy(() -> stats.grouped("city")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void searchIsPartialWhenAPeerFails() {
        when(peers.searchAirports(eq(PEER_B), any())).thenThrow(new RuntimeException("timeout"));
        assertThat(queries.search(AirportSearchCriteria.all()).unavailableReplicas()).containsExactly(PEER_B);
    }
}
