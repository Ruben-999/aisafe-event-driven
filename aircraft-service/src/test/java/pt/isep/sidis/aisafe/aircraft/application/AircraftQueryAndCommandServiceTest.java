package pt.isep.sidis.aisafe.aircraft.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import pt.isep.sidis.aisafe.aircraft.domain.Aircraft;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftAlreadyExistsException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftStatus;
import pt.isep.sidis.aisafe.aircraft.domain.Manufacturer;
import pt.isep.sidis.aisafe.aircraft.domain.ManufacturingDate;
import pt.isep.sidis.aisafe.aircraft.domain.ModelSpecifications;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;
import pt.isep.sidis.aisafe.aircraft.domain.SeatingCapacity;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Lógica distribuída das consultas e escritas, com os pares simulados (PeerClient falso) e o fan-out real:
 * reencaminhamento, agregação, respostas parciais, unicidade entre shards e escrita reencaminhada ao dono.
 */
class AircraftQueryAndCommandServiceTest {

    private static final String PEER_A = "http://peer-a";
    private static final String PEER_B = "http://peer-b";
    private static final Instant NOW = Instant.parse("2026-10-07T12:00:00Z");

    private final AircraftRepository repository = mock(AircraftRepository.class);
    private final PeerClient peers = mock(PeerClient.class);
    private final AircraftModelService models = mock(AircraftModelService.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ReplicaProperties replica = new ReplicaProperties("aircraft-r1", List.of(PEER_A, PEER_B), "key",
            Duration.ofMillis(200), Duration.ofMillis(300), Duration.ofHours(1), 3, Duration.ofSeconds(10));
    private PeerFanOut fanOut;
    private AircraftQueryService queries;
    private AircraftCommandService commands;

    private static final AircraftModel A320 = AircraftModel.register("A320", Manufacturer.AIRBUS,
            new ModelSpecifications(150, 24000.0, 6100.0, 840.0), null, NOW, "bootstrap");

    private static AircraftView view(String reg, String home, Instant createdAt) {
        return new AircraftView(reg, "A320", "Airbus", LocalDate.of(2020, 1, 1), 150, "AVAILABLE", 0L, 6100.0,
                home, createdAt);
    }

    @BeforeEach
    void setUp() {
        fanOut = new PeerFanOut(replica, clock);
        queries = new AircraftQueryService(repository, peers, fanOut, replica);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        commands = new AircraftCommandService(repository, models, peers, fanOut, clock, replica, tx);
        when(repository.findById(any())).thenReturn(Optional.empty());
        when(repository.search(any())).thenReturn(List.of());
        when(peers.findAircraft(anyString(), anyString())).thenReturn(Optional.empty());
        when(peers.searchAircraft(anyString(), any())).thenReturn(List.of());
    }

    // --- GET com reencaminhamento ---

    @Test
    void localAircraftIsServedWithoutAskingPeers() {
        Aircraft local = Aircraft.register(new RegistrationNumber("CS-TVA"), A320, new ManufacturingDate(LocalDate.of(2020, 1, 1)),
                new SeatingCapacity(150), AircraftStatus.AVAILABLE, NOW, "aircraft-r1");
        when(repository.findById(new RegistrationNumber("CS-TVA"))).thenReturn(Optional.of(local));

        Aggregated<AircraftView> result = queries.find("CS-TVA");

        assertThat(result.servedBy()).isEqualTo("aircraft-r1");
        verifyNoInteractions(peers);
    }

    @Test
    void missingAircraftIsFetchedFromThePeerThatHasIt() {
        when(peers.findAircraft(PEER_B, "CS-TOA")).thenReturn(Optional.of(view("CS-TOA", "aircraft-r2", NOW)));

        Aggregated<AircraftView> result = queries.find("cs-toa");

        assertThat(result.value().registrationNumber()).isEqualTo("CS-TOA");
        assertThat(result.servedBy()).isEqualTo("aircraft-r2");
        assertThat(result.partial()).isFalse();
    }

    @Test
    void notFoundAnywhereIs404AndMentionsUnavailablePeers() {
        when(peers.findAircraft(eq(PEER_A), anyString())).thenThrow(new RuntimeException("connection refused"));

        assertThatThrownBy(() -> queries.find("CS-XXX"))
                .isInstanceOf(AircraftNotFoundException.class)
                .satisfies(e -> assertThat(((AircraftNotFoundException) e).unavailableReplicas()).containsExactly(PEER_A));
    }

    @Test
    void duplicatedRegistrationInTwoShardsResolvesToTheOldest() {
        when(peers.findAircraft(PEER_A, "CS-DUP")).thenReturn(Optional.of(view("CS-DUP", "aircraft-r2", NOW)));
        when(peers.findAircraft(PEER_B, "CS-DUP")).thenReturn(Optional.of(view("CS-DUP", "aircraft-r3", NOW.minusSeconds(60))));

        assertThat(queries.find("CS-DUP").servedBy()).isEqualTo("aircraft-r3");
    }

    // --- Pesquisa agregada ---

    @Test
    void searchMergesAllShardsSortedAndFlagsPartialResults() {
        when(peers.searchAircraft(eq(PEER_A), any())).thenReturn(List.of(view("CS-TOA", "aircraft-r2", NOW),
                view("CS-AAA", "aircraft-r2", NOW)));
        when(peers.searchAircraft(eq(PEER_B), any())).thenThrow(new RuntimeException("timeout"));

        Aggregated<List<AircraftView>> result = queries.search(AircraftSearchCriteria.all());

        assertThat(result.value()).extracting(AircraftView::registrationNumber).containsExactly("CS-AAA", "CS-TOA");
        assertThat(result.partial()).isTrue();
        assertThat(result.unavailableReplicas()).containsExactly(PEER_B);
    }

    @Test
    void aPeerWithOpenCircuitIsSkippedWithoutWaiting() {
        when(peers.searchAircraft(eq(PEER_B), any())).thenThrow(new RuntimeException("down"));
        for (int i = 0; i < 3; i++) queries.search(AircraftSearchCriteria.all()); // 3 falhas → circuito aberto
        clearInvocations(peers);

        Aggregated<List<AircraftView>> result = queries.search(AircraftSearchCriteria.all());

        verify(peers, never()).searchAircraft(eq(PEER_B), any());
        assertThat(result.unavailableReplicas()).containsExactly(PEER_B);
    }

    // --- Registo com verificação de unicidade nos pares ---

    @Test
    void registrationIsRejectedIfAnotherShardAlreadyHasIt() {
        when(models.requireModel("A320")).thenReturn(A320);
        when(peers.findAircraft(PEER_A, "CS-TOA")).thenReturn(Optional.of(view("CS-TOA", "aircraft-r2", NOW)));

        assertThatThrownBy(() -> commands.register(new AircraftCommandService.RegisterAircraft("CS-TOA", "A320",
                LocalDate.of(2020, 1, 1), 150, "AVAILABLE")))
                .isInstanceOf(AircraftAlreadyExistsException.class)
                .hasMessageContaining("aircraft-r2");
        verify(repository, never()).save(any());
    }

    @Test
    void registrationGoesAheadWhenAPeerIsDownButIsFlaggedPartial() {
        when(models.requireModel("A320")).thenReturn(A320);
        when(peers.findAircraft(eq(PEER_B), anyString())).thenThrow(new RuntimeException("down"));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Aggregated<AircraftView> result = commands.register(new AircraftCommandService.RegisterAircraft("CS-NEW",
                "A320", LocalDate.of(2020, 1, 1), 150, null));

        assertThat(result.value().homeReplica()).isEqualTo("aircraft-r1");
        assertThat(result.value().status()).isEqualTo("AVAILABLE");
        assertThat(result.unavailableReplicas()).containsExactly(PEER_B);
    }

    @Test
    void invalidInputFailsBeforeAnyNetworkCall() {
        assertThatThrownBy(() -> commands.register(new AircraftCommandService.RegisterAircraft("BAD", "A320",
                LocalDate.of(2020, 1, 1), 150, null))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(peers);
    }

    // --- Alteração de estado reencaminhada para o dono ---

    @Test
    void statusChangeIsForwardedToTheOwnerReplica() {
        AircraftView updated = new AircraftView("CS-TOA", "A330-900", "Airbus", LocalDate.of(2019, 9, 1), 298,
                "UNDER_MAINTENANCE", 1L, 13334.0, "aircraft-r2", NOW);
        when(peers.changeStatus(anyString(), anyString(), anyString(), any())).thenReturn(Optional.empty());
        when(peers.changeStatus(PEER_A, "CS-TOA", "UNDER_MAINTENANCE", 0L)).thenReturn(Optional.of(updated));

        Aggregated<AircraftView> result = commands.changeStatus("CS-TOA", "under_maintenance", 0L);

        assertThat(result.servedBy()).isEqualTo("aircraft-r2");
        assertThat(result.value().status()).isEqualTo("UNDER_MAINTENANCE");
    }

    @Test
    void ownerRejectionIsRelayedToTheClient() {
        when(peers.changeStatus(anyString(), anyString(), anyString(), any())).thenReturn(Optional.empty());
        when(peers.changeStatus(PEER_A, "CS-TOA", "INACTIVE", 5L))
                .thenThrow(new RemoteRejectionException(409, "stale version"));

        assertThatThrownBy(() -> commands.changeStatus("CS-TOA", "INACTIVE", 5L))
                .isInstanceOf(RemoteRejectionException.class)
                .satisfies(e -> assertThat(((RemoteRejectionException) e).status()).isEqualTo(409));
    }
}
