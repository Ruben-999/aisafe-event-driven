package pt.isep.sidis.aisafe.maintenance.application;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplate;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplateRepository;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Aplicação de estados vindos dos pares (last-writer-wins), como no Auth e nos modelos do Aircraft. */
@SpringBootTest
class TemplateReplicationTest {

    @Autowired
    private TemplateReplicationService replication;

    @Autowired
    private MaintenanceTemplateRepository repository;

    private static TemplateState state(String name, int days, Instant at, String origin) {
        return new TemplateState(MaintenanceTemplate.idFor(name), name, "INSPECTION", null, days,
                List.of("Check"), List.of("A320"), at, origin);
    }

    @Test
    void newerStateWinsAndOlderIsIgnored() {
        Instant t = Instant.parse("2026-10-14T10:00:00Z");
        String id = MaintenanceTemplate.idFor("B-Check");

        assertThat(replication.apply(state("B-Check", 90, t, "maintenance-r1"))).isEqualTo(TemplateReplicationService.ApplyResult.CREATED);
        assertThat(replication.apply(state("B-Check", 60, t.plusSeconds(5), "maintenance-r2"))).isEqualTo(TemplateReplicationService.ApplyResult.UPDATED);
        assertThat(replication.apply(state("B-Check", 30, t.plusSeconds(1), "maintenance-r9"))).isEqualTo(TemplateReplicationService.ApplyResult.IGNORED);
        assertThat(replication.apply(state("B-Check", 60, t.plusSeconds(5), "maintenance-r2"))).isEqualTo(TemplateReplicationService.ApplyResult.IGNORED);

        assertThat(repository.findById(id).orElseThrow().getInterval().calendarDays()).isEqualTo(60);
    }

    @Test
    void bootstrapTemplatesLoseToAnyRealChange() {
        String id = MaintenanceTemplate.idFor("A-Check");
        assertThat(repository.findById(id).orElseThrow().getUpdatedAt()).isEqualTo(Instant.EPOCH);

        assertThat(replication.apply(state("A-Check", 45, Instant.parse("2026-01-01T00:00:00Z"), "maintenance-r2")))
                .isEqualTo(TemplateReplicationService.ApplyResult.UPDATED);
        assertThat(replication.snapshot()).extracting(TemplateState::name).contains("A-Check", "C-Check", "Engine Overhaul");
    }
}
