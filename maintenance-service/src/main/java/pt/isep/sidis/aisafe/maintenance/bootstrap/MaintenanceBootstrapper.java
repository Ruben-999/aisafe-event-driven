package pt.isep.sidis.aisafe.maintenance.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService;
import pt.isep.sidis.aisafe.maintenance.application.TemplateState;
import pt.isep.sidis.aisafe.maintenance.command.MaintenanceEvents;
import pt.isep.sidis.aisafe.maintenance.command.eventstore.EventStore;
import pt.isep.sidis.aisafe.maintenance.domain.*;
import pt.isep.sidis.aisafe.maintenance.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Dados iniciais, no lado de escrita:
 * <ul>
 *   <li><b>Templates</b> — gravados em todas as instâncias de escrita (todas precisam deles); só a dona de cada um
 *       publica {@code maintenance.template.created}, para chegar às projeções.</li>
 *   <li><b>Registos históricos</b> — semeados só pela dona da matrícula, como eventos (pedido → início → conclusão)
 *       no event store, publicados normalmente. Não passam pela Saga: são histórico.</li>
 * </ul>
 */
@Component
@ConditionalOnCommandSide
public class MaintenanceBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceBootstrapper.class);
    private static final String ORIGIN = "bootstrap";
    private static final String A_CHECK = "A-Check";
    private static final String C_CHECK = "C-Check";

    private record RecordSeed(String key, String registration, String model, String template, String description,
                              int daysAgo, int expectedMinutes, ComponentCategory component, Double cost, Integer actualMinutes) {}

    private static final List<RecordSeed> RECORDS = List.of(
            new RecordSeed("r1-tva-a", "CS-TVA", "737-800", A_CHECK, "A-Check 2026 #1", 45, 480, ComponentCategory.AIRFRAME, 3200.0, 510),
            new RecordSeed("r1-tvb-a", "CS-TVB", "737-800", A_CHECK, "A-Check 2026 #1", 10, 480, ComponentCategory.AVIONICS, 2800.0, 450),
            new RecordSeed("r1-tna-c", "CS-TNA", "A320", C_CHECK, "C-Check (heavy maintenance)", 3, 14400, ComponentCategory.ENGINE, null, null),
            new RecordSeed("r2-toa-c", "CS-TOA", "A330-900", C_CHECK, "C-Check 2024", 800, 14400, ComponentCategory.ENGINE, 185000.0, 15600),
            new RecordSeed("r2-tnb-a", "CS-TNB", "A320", A_CHECK, "A-Check 2026 #2", 20, 420, ComponentCategory.INTERIOR, 2500.0, 400));

    private final MaintenanceTemplateRepository templates;
    private final EventStore store;
    private final RecordCommandService records;
    private final EventPublisher events;
    private final Partitioner partitioner;
    private final int myIndex;
    private final String instanceId;

    public MaintenanceBootstrapper(MaintenanceTemplateRepository templates, EventStore store,
                                   RecordCommandService records, EventPublisher events, Partitioner partitioner,
                                   MessagingProperties messaging, InstanceProperties instance) {
        this.templates = templates;
        this.store = store;
        this.records = records;
        this.events = events;
        this.partitioner = partitioner;
        this.myIndex = messaging.instanceIndex();
        this.instanceId = instance.id();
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
        for (RecordSeed s : RECORDS) {
            if (partitioner.ownerOf(s.registration()) != myIndex) continue;
            String id = UUID.nameUUIDFromBytes(("seed:" + s.key()).getBytes(StandardCharsets.UTF_8)).toString();
            if (store.exists(id)) continue;
            LocalDate start = today.minusDays(s.daysAgo());
            MaintenanceTemplate template = templates.findById(MaintenanceTemplate.idFor(s.template())).orElseThrow();
            MaintenanceRecord record = MaintenanceRecord.request(id, s.registration(), s.model(), template,
                    new RecordDetails(s.description(), start, s.expectedMinutes()), s.component(), Instant.EPOCH, instanceId);
            record.start(Instant.EPOCH);
            if (s.cost() != null) {
                record.complete(new CompletionNotes(start.plusDays(1), "Completed without findings.", s.cost(),
                        s.actualMinutes(), null), Instant.EPOCH);
            }
            records.save(record);
            log.info("Bootstrap maintenance record {} ({}) stored on its owner {}", s.registration(), record.getStatus(), instanceId);
        }
    }

    private void seedTemplate(String name, TemplateType type, Integer hours, Integer days, List<String> checklist,
                              List<String> models) {
        if (templates.existsById(MaintenanceTemplate.idFor(name))) return;
        MaintenanceTemplate t = templates.save(MaintenanceTemplate.fromReplica(name, type,
                new MaintenanceInterval(hours, days), checklist, models, Instant.EPOCH, ORIGIN));
        if (partitioner.ownerOf(name.trim()) == myIndex) {
            TemplateState state = TemplateState.of(t);
            events.publish(MaintenanceEvents.TEMPLATE_CREATED, state.id(), 0, state);
        }
        log.info("Bootstrap maintenance template '{}' stored", name);
    }
}
