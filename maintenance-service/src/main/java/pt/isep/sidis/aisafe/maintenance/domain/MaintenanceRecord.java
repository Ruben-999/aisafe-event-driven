package pt.isep.sidis.aisafe.maintenance.domain;

import pt.isep.sidis.aisafe.maintenance.domain.RecordEvent.ComponentCategorized;
import pt.isep.sidis.aisafe.maintenance.domain.RecordEvent.MaintenanceCancelled;
import pt.isep.sidis.aisafe.maintenance.domain.RecordEvent.MaintenanceCompleted;
import pt.isep.sidis.aisafe.maintenance.domain.RecordEvent.MaintenanceRequested;
import pt.isep.sidis.aisafe.maintenance.domain.RecordEvent.MaintenanceStarted;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Aggregate Root — registo de manutenção de uma aeronave (US115a, US116, US119, US217–US221), com
 * <b>Event Sourcing</b> (Desenho §6.5): não há tabela com o estado; o agregado é reconstruído a partir dos seus
 * {@link RecordEvent}s ({@link #rehydrate}) e cada operação valida as invariantes e <b>emite</b> um evento novo
 * (que também se aplica a si próprio). O serviço grava os eventos novos no event store.
 *
 * <p>Estados: REQUESTED → ONGOING (o Aircraft aceitou) → COMPLETED; REQUESTED → CANCELLED (o Aircraft recusou ou
 * não respondeu: compensação da Saga). A aeronave pertence ao Aircraft: guarda-se a matrícula e o modelo lido na
 * criação (snapshot), que chega para os relatórios por modelo.</p>
 *
 * <p>{@code version}: número do último evento aplicado (o primeiro é 0). Concorrência otimista: o event store só
 * aceita o evento seguinte se ninguém tiver escrito a mesma versão entretanto.</p>
 */
public class MaintenanceRecord {

    private String id;
    private String aircraftRegistration;
    private String modelName;
    private String templateId;
    private RecordDetails details;
    private ComponentCategory component;
    private RecordStatus status;
    private CompletionNotes completion;
    private String cancellationReason;
    private String homeReplica;
    private Instant createdAt;
    private long version = -1;

    private final List<RecordEvent> newEvents = new ArrayList<>();

    private MaintenanceRecord() {}

    // ------------------------------------------------------------------------------------------------ comportamento

    /** US115a — pede manutenção para uma aeronave, segundo um template aplicável ao seu modelo. */
    public static MaintenanceRecord request(String aircraftRegistration, String modelName, MaintenanceTemplate template,
                                            RecordDetails details, ComponentCategory component, Instant now,
                                            String ownerInstance) {
        return request(UUID.randomUUID().toString(), aircraftRegistration, modelName, template, details, component, now,
                ownerInstance);
    }

    public static MaintenanceRecord request(String id, String aircraftRegistration, String modelName,
                                            MaintenanceTemplate template, RecordDetails details,
                                            ComponentCategory component, Instant now, String ownerInstance) {
        if (template == null) {
            throw new IllegalArgumentException("Maintenance template is required.");
        }
        if (aircraftRegistration == null || aircraftRegistration.isBlank() || modelName == null || modelName.isBlank()
                || details == null || component == null || now == null || ownerInstance == null) {
            throw new IllegalArgumentException("Maintenance record attributes cannot be null.");
        }
        if (!template.appliesTo(modelName)) {
            throw new IllegalStateException("Template '" + template.getName() + "' does not apply to aircraft model "
                    + modelName + " (applies to " + template.getApplicableModels() + ").");
        }
        MaintenanceRecord record = new MaintenanceRecord();
        record.emit(new MaintenanceRequested(id, aircraftRegistration.trim().toUpperCase(), modelName,
                template.getId(), details.description(), details.startDate(), details.expectedDurationMinutes(),
                component, ownerInstance, now));
        return record;
    }

    /** Saga: o Aircraft pôs a aeronave em manutenção. Devolve false se já não estiver à espera (ex. cancelado). */
    public boolean start(Instant now) {
        if (status != RecordStatus.REQUESTED) return false;
        emit(new MaintenanceStarted(id, now));
        return true;
    }

    /** Compensação da Saga: só um pedido ainda à espera pode ser cancelado. */
    public boolean cancel(String reason, Instant now) {
        if (status != RecordStatus.REQUESTED) return false;
        emit(new MaintenanceCancelled(id, reason == null || reason.isBlank() ? "Cancelled" : reason, now));
        return true;
    }

    /** US119 — conclui a manutenção (as validações das notas estão em {@link CompletionNotes}). */
    public void complete(CompletionNotes notes, Instant now) {
        if (notes == null) {
            throw new IllegalArgumentException("Completion notes are required.");
        }
        requireOngoing("complete");
        emit(new MaintenanceCompleted(id, notes.completionDate(), notes.notes(), notes.cost(),
                notes.actualDurationMinutes(), notes.aircraftFlightHoursAtCompletion(), now));
    }

    /** US217 — (re)classifica o componente; só enquanto a manutenção está em curso. */
    public void categorize(ComponentCategory newComponent, Instant now) {
        if (newComponent == null) {
            throw new IllegalArgumentException("Component category is required.");
        }
        requireOngoing("categorize");
        emit(new ComponentCategorized(id, newComponent, now));
    }

    public void requireVersion(Long expected) {
        if (expected == null) {
            throw new IllegalArgumentException("The record version is required (If-Match header).");
        }
        if (expected != version) {
            throw new RecordStateException("The record was modified meanwhile (version " + version
                    + ", expected " + expected + "). Reload it and retry.");
        }
    }

    private void requireOngoing(String action) {
        if (status != RecordStatus.ONGOING) {
            throw new RecordStateException("Cannot " + action + " a maintenance record that is " + status + ".");
        }
    }

    // ------------------------------------------------------------------------------------------------ event sourcing

    /** Reconstrói o agregado a partir de todos os seus eventos, por ordem. */
    public static MaintenanceRecord rehydrate(List<RecordEvent> history) {
        if (history == null || history.isEmpty()) {
            throw new IllegalArgumentException("A maintenance record needs at least one event.");
        }
        MaintenanceRecord record = new MaintenanceRecord();
        history.forEach(record::apply);
        return record;
    }

    /** Reconstrói a partir de um snapshot (estado na versão N) mais os eventos posteriores. */
    public static MaintenanceRecord fromSnapshot(Snapshot snapshot, List<RecordEvent> laterEvents) {
        MaintenanceRecord r = new MaintenanceRecord();
        r.id = snapshot.id();
        r.aircraftRegistration = snapshot.aircraftRegistration();
        r.modelName = snapshot.modelName();
        r.templateId = snapshot.templateId();
        r.details = new RecordDetails(snapshot.description(), snapshot.startDate(), snapshot.expectedDurationMinutes());
        r.component = snapshot.component();
        r.status = snapshot.status();
        r.completion = snapshot.completionDate() == null ? null : new CompletionNotes(snapshot.completionDate(),
                snapshot.completionNotes(), snapshot.cost(), snapshot.actualDurationMinutes(),
                snapshot.flightHoursAtCompletion());
        r.cancellationReason = snapshot.cancellationReason();
        r.homeReplica = snapshot.ownerInstance();
        r.createdAt = snapshot.createdAt();
        r.version = snapshot.version();
        laterEvents.forEach(r::apply);
        return r;
    }

    /** Estado completo numa versão (para os snapshots do event store). */
    public record Snapshot(String id, String aircraftRegistration, String modelName, String templateId,
                           String description, java.time.LocalDate startDate, Integer expectedDurationMinutes,
                           ComponentCategory component, RecordStatus status, java.time.LocalDate completionDate,
                           String completionNotes, Double cost, Integer actualDurationMinutes,
                           Double flightHoursAtCompletion, String cancellationReason, String ownerInstance,
                           Instant createdAt, long version) {}

    public Snapshot snapshot() {
        CompletionNotes c = completion;
        return new Snapshot(id, aircraftRegistration, modelName, templateId, details.description(), details.startDate(),
                details.expectedDurationMinutes(), component, status, c == null ? null : c.completionDate(),
                c == null ? null : c.notes(), c == null ? null : c.cost(), c == null ? null : c.actualDurationMinutes(),
                c == null ? null : c.aircraftFlightHoursAtCompletion(), cancellationReason, homeReplica, createdAt, version);
    }

    /** Eventos emitidos desde que o agregado foi carregado (a gravar no event store). */
    public List<RecordEvent> pullNewEvents() {
        List<RecordEvent> events = List.copyOf(newEvents);
        newEvents.clear();
        return events;
    }

    /** Versão antes dos eventos novos (a que o event store espera encontrar). */
    public long versionBeforeNewEvents() {
        return version - newEvents.size();
    }

    private void emit(RecordEvent event) {
        apply(event);
        newEvents.add(event);
    }

    private void apply(RecordEvent event) {
        switch (event) {
            case MaintenanceRequested e -> {
                id = e.recordId();
                aircraftRegistration = e.aircraftRegistration();
                modelName = e.modelName();
                templateId = e.templateId();
                details = new RecordDetails(e.description(), e.startDate(), e.expectedDurationMinutes());
                component = e.component();
                status = RecordStatus.REQUESTED;
                homeReplica = e.ownerInstance();
                createdAt = e.at();
            }
            case MaintenanceStarted e -> status = RecordStatus.ONGOING;
            case MaintenanceCancelled e -> {
                status = RecordStatus.CANCELLED;
                cancellationReason = e.reason();
            }
            case MaintenanceCompleted e -> {
                status = RecordStatus.COMPLETED;
                completion = new CompletionNotes(e.completionDate(), e.notes(), e.cost(), e.actualDurationMinutes(),
                        e.flightHoursAtCompletion());
            }
            case ComponentCategorized e -> component = e.component();
        }
        version++;
    }

    // ------------------------------------------------------------------------------------------------ leitura

    public boolean isOngoing() { return status == RecordStatus.ONGOING; }
    public String getId() { return id; }
    public String getAircraftRegistration() { return aircraftRegistration; }
    public String getModelName() { return modelName; }
    public String getTemplateId() { return templateId; }
    public RecordDetails getDetails() { return details; }
    public ComponentCategory getComponent() { return component; }
    public RecordStatus getStatus() { return status; }
    public CompletionNotes getCompletion() { return completion; }
    public String getCancellationReason() { return cancellationReason; }
    public String getHomeReplica() { return homeReplica; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getVersion() { return version; }
}
