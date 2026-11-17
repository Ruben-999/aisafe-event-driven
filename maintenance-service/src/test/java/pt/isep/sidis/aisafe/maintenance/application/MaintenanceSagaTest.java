package pt.isep.sidis.aisafe.maintenance.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.domain.*;
import pt.isep.sidis.aisafe.maintenance.infrastructure.remote.OtherComponentsClient;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * As duas Sagas com a BD real (H2) e o Aircraft simulado: caminho feliz, falha antes de qualquer escrita (nada a
 * compensar), falha no passo remoto (compensação) e a regra de só libertar a aeronave sem outras manutenções em curso.
 */
@SpringBootTest(properties = "aisafe.bootstrap.seed-set=")
class MaintenanceSagaTest {

    private static final String A_CHECK = MaintenanceTemplate.idFor("A-Check");

    @Autowired
    private RecordCommandService commands;

    @Autowired
    private MaintenanceRecordRepository records;

    @MockitoBean
    private OtherComponentsClient others;

    @BeforeEach
    void clean() {
        records.deleteAll();
        when(others.flightStatsByAircraft()).thenThrow(new DependencyUnavailableException("Flight Operations", "down"));
    }

    private static RecordCommandService.OpenRecord open(String reg) {
        return new RecordCommandService.OpenRecord(reg, A_CHECK, "A-Check", LocalDate.of(2026, 10, 14), 480, "AIRFRAME");
    }

    private void aircraft(String reg, String status, long version) {
        when(others.findAircraft(reg)).thenReturn(Optional.of(new AircraftInfo(reg, "A320", status, version)));
    }

    @Test
    void openSetsTheAircraftUnderMaintenance() {
        aircraft("CS-AAA", "AVAILABLE", 4);

        CommandResult result = commands.open(open("cs-aaa"));

        assertThat(result.aircraftStatusAction()).isEqualTo("SET_UNDER_MAINTENANCE");
        assertThat(result.record().status()).isEqualTo("ONGOING");
        verify(others).changeAircraftStatus("CS-AAA", "UNDER_MAINTENANCE", 4L);
    }

    @Test
    void aircraftAlreadyUnderMaintenanceNeedsNoRemoteStep() {
        aircraft("CS-AAB", "UNDER_MAINTENANCE", 1);

        assertThat(commands.open(open("CS-AAB")).aircraftStatusAction()).isEqualTo("KEPT_UNDER_MAINTENANCE");
        verify(others, never()).changeAircraftStatus(any(), any(), any());
    }

    @Test
    void validationFailuresHappenBeforeAnyWrite() {
        when(others.findAircraft("CS-NOP")).thenReturn(Optional.empty());
        aircraft("CS-FLY", "IN_FLIGHT", 0);
        when(others.findAircraft("CS-DWN")).thenThrow(new DependencyUnavailableException("Aircraft", "down"));

        assertThatThrownBy(() -> commands.open(open("CS-NOP"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> commands.open(open("CS-FLY"))).isInstanceOf(RecordStateException.class);
        assertThatThrownBy(() -> commands.open(open("CS-DWN"))).isInstanceOf(DependencyUnavailableException.class);
        assertThat(records.count()).isZero(); // nada gravado → nada a compensar
    }

    @Test
    void remoteStepFailureCancelsTheRecord() {
        aircraft("CS-AAC", "AVAILABLE", 2);
        when(others.changeAircraftStatus(eq("CS-AAC"), any(), anyLong()))
                .thenThrow(new DependencyUnavailableException("Aircraft", "all 2 replicas failed"));

        assertThatThrownBy(() -> commands.open(open("CS-AAC")))
                .isInstanceOfSatisfying(SagaCompensatedException.class, e -> {
                    assertThat(e.status()).isEqualTo(503);
                    assertThat(e.compensation()).isEqualTo("record CANCELLED");
                });
        MaintenanceRecord compensated = records.findAll().get(0);
        assertThat(compensated.getStatus()).isEqualTo(RecordStatus.CANCELLED);
        assertThat(compensated.getCancellationReason()).contains("Saga compensated");
    }

    @Test
    void staleAircraftVersionIsRetriedOnce() {
        when(others.findAircraft("CS-AAD")).thenReturn(Optional.of(new AircraftInfo("CS-AAD", "A320", "AVAILABLE", 1L)),
                Optional.of(new AircraftInfo("CS-AAD", "A320", "AVAILABLE", 2L)));
        when(others.changeAircraftStatus("CS-AAD", "UNDER_MAINTENANCE", 1L)).thenThrow(new RemoteRejectionException(409, "stale"));

        assertThat(commands.open(open("CS-AAD")).aircraftStatusAction()).isEqualTo("SET_UNDER_MAINTENANCE");
        verify(others).changeAircraftStatus("CS-AAD", "UNDER_MAINTENANCE", 2L);
    }

    @Test
    void completeReleasesTheAircraftOnlyWhenNothingElseIsOngoing() {
        aircraft("CS-AAE", "AVAILABLE", 0);
        CommandResult first = commands.open(open("CS-AAE"));
        aircraft("CS-AAE", "UNDER_MAINTENANCE", 1);
        CommandResult second = commands.open(open("CS-AAE"));

        var done1 = commands.execute(first.record().id(), RecordCommand.complete("ok", 100.0, null, first.record().version()));
        assertThat(done1.value().aircraftStatusAction()).isEqualTo("KEPT_UNDER_MAINTENANCE"); // a 2.ª continua em curso
        assertThat(done1.value().record().actualDurationMinutes()).isEqualTo(480); // por omissão = prevista

        var done2 = commands.execute(second.record().id(), RecordCommand.complete("ok", null, 300, second.record().version()));
        assertThat(done2.value().aircraftStatusAction()).isEqualTo("SET_AVAILABLE");
        verify(others).changeAircraftStatus("CS-AAE", "AVAILABLE", 1L);
    }

    @Test
    void completeRemoteStepFailureReopensTheRecord() {
        aircraft("CS-AAF", "AVAILABLE", 0);
        CommandResult opened = commands.open(open("CS-AAF"));
        aircraft("CS-AAF", "UNDER_MAINTENANCE", 1);
        when(others.changeAircraftStatus("CS-AAF", "AVAILABLE", 1L)).thenThrow(new DependencyUnavailableException("Aircraft", "down"));

        assertThatThrownBy(() -> commands.execute(opened.record().id(),
                RecordCommand.complete("ok", 10.0, 60, opened.record().version())))
                .isInstanceOfSatisfying(SagaCompensatedException.class, e -> assertThat(e.compensation()).isEqualTo("record reopened"));
        assertThat(records.findById(opened.record().id()).orElseThrow().getStatus()).isEqualTo(RecordStatus.ONGOING);
    }

    @Test
    void completeWithStaleVersionIsAConflict() {
        aircraft("CS-AAG", "AVAILABLE", 0);
        CommandResult opened = commands.open(open("CS-AAG"));

        assertThatThrownBy(() -> commands.execute(opened.record().id(), RecordCommand.complete("ok", 1.0, 1, 99L)))
                .isInstanceOf(RecordStateException.class);
        assertThat(commands.execute(opened.record().id(), RecordCommand.categorize("ENGINE", null)).value().record().component())
                .isEqualTo("ENGINE");
        assertThat(records.findAll()).extracting(MaintenanceRecord::getStatus).containsOnly(RecordStatus.ONGOING);
    }

    @Test
    void unknownRecordIsNotFound() {
        assertThatThrownBy(() -> commands.execute("6f2c8a3e-0000-0000-0000-000000000001",
                RecordCommand.categorize("ENGINE", null))).isInstanceOf(NotFoundException.class);
    }
}
