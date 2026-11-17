package pt.isep.sidis.aisafe.maintenance.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.domain.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Dados iniciais, coerentes com o bootstrap do Aircraft (modelos 737-800, A320, A330-900, E195-E2; r1: CS-TVA,
 * CS-TVB, CS-TNA (em manutenção); r2: CS-TOA, CS-TNB, PR-AXA):
 * <ul>
 *   <li><b>Templates</b> — iguais em todas as réplicas (replicados), com {@code updatedAt = EPOCH} e origem
 *       "bootstrap": qualquer alteração real ganha-lhes na regra last-writer-wins.</li>
 *   <li><b>Registos</b> — diferentes por réplica ({@code aisafe.bootstrap.seed-set}), para se ver o sharding.
 *       A réplica 1 tem a manutenção em curso da CS-TNA, que o Aircraft arranca UNDER_MAINTENANCE.</li>
 * </ul>
 * Ids determinísticos: arrancar outra vez não duplica nada.
 */
@Component
public class MaintenanceBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceBootstrapper.class);
    private static final String ORIGIN = "bootstrap";
    private static final String A_CHECK = "A-Check";
    private static final String C_CHECK = "C-Check";

    private record RecordSeed(String key, String registration, String model, String template, String description,
                              int daysAgo, int expectedMinutes, ComponentCategory component, Double cost, Integer actualMinutes) {}

    private static final Map<String, List<RecordSeed>> RECORDS = Map.of(
            "1", List.of(
                    new RecordSeed("r1-tva-a", "CS-TVA", "737-800", A_CHECK, "A-Check 2026 #1", 45, 480, ComponentCategory.AIRFRAME, 3200.0, 510),
                    new RecordSeed("r1-tvb-a", "CS-TVB", "737-800", A_CHECK, "A-Check 2026 #1", 10, 480, ComponentCategory.AVIONICS, 2800.0, 450),
                    new RecordSeed("r1-tna-c", "CS-TNA", "A320", C_CHECK, "C-Check (heavy maintenance)", 3, 14400, ComponentCategory.ENGINE, null, null)),
            "2", List.of(
                    new RecordSeed("r2-toa-c", "CS-TOA", "A330-900", C_CHECK, "C-Check 2024", 800, 14400, ComponentCategory.ENGINE, 185000.0, 15600),
                    new RecordSeed("r2-tnb-a", "CS-TNB", "A320", A_CHECK, "A-Check 2026 #2", 20, 420, ComponentCategory.INTERIOR, 2500.0, 400)));

    private final MaintenanceTemplateRepository templates;
    private final MaintenanceRecordRepository records;
    private final String seedSet;
    private final String replicaId;

    public MaintenanceBootstrapper(MaintenanceTemplateRepository templates, MaintenanceRecordRepository records,
                                   @Value("${aisafe.bootstrap.seed-set:}") String seedSet,
                                   @Value("${aisafe.instance.id}") String replicaId) {
        this.templates = templates;
        this.records = records;
        this.seedSet = seedSet == null ? "" : seedSet.trim();
        this.replicaId = replicaId;
    }

    @Override
    @Transactional
    public void run(String... args) {
        seedTemplate(A_CHECK, TemplateType.INSPECTION, 500, 30,
                List.of("Inspect landing gear", "Check engine oil", "Inspect cabin emergency equipment"),
                List.of("737-800", "A320", "A330-900", "E195-E2"));
        seedTemplate(C_CHECK, TemplateType.SCHEDULED_MAINTENANCE, 6000, 730,
                List.of("Structural inspection", "Systems overhaul", "Corrosion check"),
                List.of("737-800", "A320", "A330-900"));
        seedTemplate("Engine Overhaul", TemplateType.OVERHAUL, 20000, null,
                List.of("Remove engine", "Disassemble and inspect", "Replace life-limited parts", "Test run"),
                List.of("A330-900"));

        LocalDate today = LocalDate.now();
        for (RecordSeed s : RECORDS.getOrDefault(seedSet, List.of())) {
            String id = UUID.nameUUIDFromBytes(("seed:" + s.key()).getBytes(StandardCharsets.UTF_8)).toString();
            if (records.existsById(id)) continue;
            LocalDate start = today.minusDays(s.daysAgo());
            MaintenanceRecord record = MaintenanceRecord.seed(id, s.registration(), s.model(),
                    MaintenanceTemplate.idFor(s.template()), new RecordDetails(s.description(), start, s.expectedMinutes()),
                    s.component(), Instant.EPOCH, replicaId);
            if (s.cost() != null) {
                record.complete(new CompletionNotes(start.plusDays(1), "Completed without findings.", s.cost(), s.actualMinutes(), null));
            }
            records.save(record);
            log.info("Bootstrap maintenance record {} ({}) stored on {}", s.registration(), record.getStatus(), replicaId);
        }
    }

    private void seedTemplate(String name, TemplateType type, Integer hours, Integer days, List<String> checklist,
                              List<String> models) {
        if (templates.existsById(MaintenanceTemplate.idFor(name))) return;
        templates.save(MaintenanceTemplate.fromReplica(name, type, new MaintenanceInterval(hours, days), checklist,
                models, Instant.EPOCH, ORIGIN));
        log.info("Bootstrap maintenance template '{}' created", name);
    }
}
