package pt.isep.sidis.aisafe.maintenance.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.command.MaintenanceEvents;
import pt.isep.sidis.aisafe.maintenance.command.eventstore.EventStore;
import pt.isep.sidis.aisafe.maintenance.domain.*;
import pt.isep.sidis.aisafe.maintenance.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Lado de escrita dos registos de manutenção, sobre o <b>event store</b> (Desenho §6.5) e na instância dona da
 * matrícula. Cada operação: carrega o agregado (repetindo os seus eventos), aplica a regra, grava os eventos novos e
 * publica-os como {@code maintenance.record.<tipo>} pela outbox — tudo numa transação.
 *
 * <p>A <b>Saga</b> com o Aircraft é por coreografia (Desenho §6.6): {@link #open} deixa o registo REQUESTED e publica
 * {@code maintenance.record.requested}; a resposta do Aircraft chega por evento e chama {@link #start} ou
 * {@link #cancel}; se não chegar a tempo, o {@code RequestTimeoutJob} cancela (compensação).</p>
 */
@Service
@ConditionalOnCommandSide
public class RecordCommandService {

    private static final Logger log = LoggerFactory.getLogger(RecordCommandService.class);

    private final EventStore store;
    private final MaintenanceTemplateRepository templates;
    private final AircraftGateway aircraft;
    private final EventPublisher events;
    private final Clock clock;
    private final String instanceId;

    public RecordCommandService(EventStore store, MaintenanceTemplateRepository templates, AircraftGateway aircraft,
                                EventPublisher events, Clock clock, InstanceProperties instance) {
        this.store = store;
        this.templates = templates;
        this.aircraft = aircraft;
        this.events = events;
        this.clock = clock;
        this.instanceId = instance.id();
    }

    public record OpenRecord(String aircraftRegistration, String templateId, String description, LocalDate startDate,
                             Integer expectedDurationMinutes, String component) {}

    public record CompleteRecord(String recordId, String notes, Double cost, Integer actualDurationMinutes, Long version) {}

    public record CategorizeRecord(String recordId, String component, Long version) {}

    /** US115a — pede manutenção: registo REQUESTED e início da Saga. */
    @Transactional
    public RecordView open(OpenRecord cmd) {
        if (cmd.aircraftRegistration() == null || cmd.aircraftRegistration().isBlank()) {
            throw new IllegalArgumentException("Aircraft registration is required.");
        }
        String registration = cmd.aircraftRegistration().trim().toUpperCase();
        RecordDetails details = new RecordDetails(cmd.description(), cmd.startDate(), cmd.expectedDurationMinutes());
        ComponentCategory component = ComponentCategory.parse(cmd.component());
        MaintenanceTemplate template = templates.findById(cmd.templateId() == null ? "" : cmd.templateId().trim())
                .orElseThrow(() -> new IllegalStateException("Maintenance template '" + cmd.templateId() + "' does not exist."));
        AircraftInfo info = aircraft.findAircraft(registration)
                .orElseThrow(() -> new UnknownAircraftException(registration));
        MaintenanceRecord record = MaintenanceRecord.request(registration, info.modelName(), template, details,
                component, clock.instant(), instanceId);
        return save(record);
    }

    /** US119 — conclui (If-Match = versão lida). A aeronave é libertada pelo Aircraft ao receber o evento. */
    @Transactional
    public RecordView complete(CompleteRecord cmd) {
        MaintenanceRecord record = load(cmd.recordId());
        record.requireVersion(cmd.version());
        Integer actual = cmd.actualDurationMinutes() != null ? cmd.actualDurationMinutes()
                : record.getDetails().expectedDurationMinutes();
        record.complete(new CompletionNotes(LocalDate.now(clock.withZone(ZoneOffset.UTC)), cmd.notes(),
                cmd.cost() == null ? 0.0 : cmd.cost(), actual, null), clock.instant());
        return save(record);
    }

    /** US217 — (re)classifica o componente (versão opcional). */
    @Transactional
    public RecordView categorize(CategorizeRecord cmd) {
        MaintenanceRecord record = load(cmd.recordId());
        if (cmd.version() != null) record.requireVersion(cmd.version());
        record.categorize(ComponentCategory.parse(cmd.component()), clock.instant());
        return save(record);
    }

    /** Saga: o Aircraft aceitou. Ignorado se o registo já não estiver REQUESTED (ex. cancelado por timeout). */
    @Transactional
    public void start(String recordId) {
        MaintenanceRecord record = load(recordId);
        if (record.start(clock.instant())) {
            save(record);
            log.info("Saga[{}] aircraft {} under maintenance → record ONGOING", recordId, record.getAircraftRegistration());
        } else {
            log.info("Saga[{}] late confirmation ignored (record is {})", recordId, record.getStatus());
        }
    }

    /** Saga — compensação: o Aircraft recusou ou não respondeu a tempo. */
    @Transactional
    public void cancel(String recordId, String reason) {
        MaintenanceRecord record = load(recordId);
        if (record.cancel(reason, clock.instant())) {
            save(record);
            log.warn("Saga[{}] compensated: record CANCELLED ({})", recordId, reason);
        }
    }

    /** Auditoria: todos os eventos de um registo, na dona. */
    public List<EventStore.StoredEvent> history(String recordId) {
        return store.history(recordId);
    }

    private MaintenanceRecord load(String recordId) {
        String id = RecordQueryService.validId(recordId);
        return store.load(id).orElseThrow(() -> new NotFoundException("Maintenance record '" + id + "'", List.of()));
    }

    /** Grava os eventos novos no event store e publica cada um (estado depois desse evento) pela outbox. */
    public RecordView save(MaintenanceRecord record) {
        List<EventStore.StoredEvent> stored = store.append(record);
        RecordView after = RecordView.of(record);
        for (EventStore.StoredEvent s : stored) {
            RecordView state = s.version() == record.getVersion() ? after : stateAt(record, s.version());
            events.publish(MaintenanceEvents.record(RecordEvent.typeOf(s.event())), record.getId(), s.version(), state);
        }
        return after;
    }

    /** Estado numa versão intermédia (só acontece quando se gravam vários eventos de uma vez, como no seed). */
    private RecordView stateAt(MaintenanceRecord record, long version) {
        List<RecordEvent> upTo = store.history(record.getId()).stream()
                .filter(s -> s.version() <= version).map(EventStore.StoredEvent::event).toList();
        return RecordView.of(MaintenanceRecord.rehydrate(upTo));
    }
}
