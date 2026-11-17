package pt.isep.sidis.aisafe.maintenance.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MaintenanceDomainTest {

    private static final Instant T0 = Instant.parse("2026-10-14T10:00:00Z");

    private static MaintenanceTemplate aCheck() {
        return MaintenanceTemplate.create("A-Check", TemplateType.INSPECTION, new MaintenanceInterval(500, 30),
                List.of("Inspect landing gear"), List.of("A320", "737-800"), T0, "maintenance-r1");
    }

    private static MaintenanceRecord record() {
        return MaintenanceRecord.open("cs-tna", "A320", aCheck(),
                new RecordDetails("A-Check", LocalDate.of(2026, 10, 14), 480), ComponentCategory.AIRFRAME, T0, "maintenance-r1");
    }

    private static CompletionNotes notes() {
        return new CompletionNotes(LocalDate.of(2026, 10, 15), "Done", 1500.0, 500, null);
    }

    @Test
    void templateIdentityIsDerivedFromTheNameSoReplicasAgree() {
        assertThat(aCheck().getId()).isEqualTo(MaintenanceTemplate.idFor("a-check ")).isEqualTo(MaintenanceTemplate.idFor("A-CHECK"));
        assertThat(aCheck().appliesTo("a320")).isTrue();
        assertThat(aCheck().appliesTo("A330-900")).isFalse();
    }

    @Test
    void templateValidation() {
        assertThatThrownBy(() -> new MaintenanceInterval(null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MaintenanceInterval(-1, 30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MaintenanceTemplate.create("X", TemplateType.INSPECTION, new MaintenanceInterval(1, null),
                List.of(), List.of("A320"), T0, "r1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MaintenanceTemplate.create("X", TemplateType.INSPECTION, new MaintenanceInterval(1, null),
                List.of("a"), List.of(), T0, "r1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TemplateType.parse("REPAIR")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void templateLastWriterWins() {
        MaintenanceTemplate local = aCheck();
        assertThat(local.isOlderThan(T0.plusSeconds(1), "maintenance-r1")).isTrue();
        assertThat(local.isOlderThan(T0, "maintenance-r2")).isTrue();   // empate → maior réplica ganha
        assertThat(local.isOlderThan(T0, "maintenance-r1")).isFalse();  // mesmo estado
        assertThat(local.isOlderThan(T0.minusSeconds(1), "maintenance-r9")).isFalse();
    }

    @Test
    void recordOpensOngoingOnlyForApplicableModels() {
        MaintenanceRecord r = record();
        assertThat(r.getStatus()).isEqualTo(RecordStatus.ONGOING);
        assertThat(r.getAircraftRegistration()).isEqualTo("CS-TNA");
        assertThat(r.getModelName()).isEqualTo("A320");

        assertThatThrownBy(() -> MaintenanceRecord.open("CS-TOA", "A330-900", aCheck(),
                new RecordDetails("x", LocalDate.now(), 10), ComponentCategory.ENGINE, T0, "r1"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("does not apply");
        assertThatThrownBy(() -> new RecordDetails(" ", LocalDate.now(), 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ComponentCategory.parse("WINGS")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void completeAndCategorizeFollowTheMonolithRules() {
        MaintenanceRecord r = record();
        r.categorize(ComponentCategory.ENGINE);
        r.complete(notes());

        assertThat(r.getStatus()).isEqualTo(RecordStatus.COMPLETED);
        assertThat(r.getCompletion().cost()).isEqualTo(1500.0);
        assertThatThrownBy(() -> r.complete(notes())).isInstanceOf(RecordStateException.class);
        assertThatThrownBy(() -> r.categorize(ComponentCategory.AVIONICS)).isInstanceOf(RecordStateException.class);
        assertThatThrownBy(() -> new CompletionNotes(LocalDate.now(), "x", -1.0, 10, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void compensationsOfTheSagas() {
        MaintenanceRecord opened = record();
        opened.cancel("aircraft could not be set UNDER_MAINTENANCE");
        assertThat(opened.getStatus()).isEqualTo(RecordStatus.CANCELLED);
        assertThat(opened.getCancellationReason()).contains("UNDER_MAINTENANCE");
        assertThatThrownBy(() -> opened.complete(notes())).isInstanceOf(RecordStateException.class);

        MaintenanceRecord completed = record();
        completed.complete(notes());
        completed.reopen();
        assertThat(completed.getStatus()).isEqualTo(RecordStatus.ONGOING);
        assertThat(completed.getCompletion()).isNull();
        assertThatThrownBy(completed::reopen).isInstanceOf(RecordStateException.class);
    }

    @Test
    void versionIsCheckedForOptimisticLocking() {
        MaintenanceRecord r = record(); // versão null antes de persistir
        assertThatThrownBy(() -> r.requireVersion(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> r.requireVersion(3L)).isInstanceOf(RecordStateException.class);
    }
}
