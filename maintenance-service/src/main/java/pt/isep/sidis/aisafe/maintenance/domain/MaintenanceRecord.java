package pt.isep.sidis.aisafe.maintenance.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Aggregate Root — registo de manutenção de uma aeronave (US115a, US116, US119, US217–US221).
 *
 * <p><b>Particionado (sharding):</b> cada registo vive só na réplica que o criou ({@code homeReplica}); identidade
 * UUID. GETs noutras réplicas são reencaminhados aos pares e as alterações são executadas na réplica dona.</p>
 *
 * <p>A aeronave pertence ao Aircraft: guarda-se a matrícula (referência por identidade) e o nome do modelo lido na
 * criação (snapshot), que chega para os relatórios por modelo (US220, US221) sem consultar o Aircraft.</p>
 *
 * <p>Estados: ONGOING → COMPLETED (US119). CANCELLED e a reabertura só acontecem como <b>compensação</b> das Sagas
 * que mantêm o estado da aeronave coerente no Aircraft (ver docs/Decisoes.md).</p>
 */
@Entity
@Table(name = "maintenance_records")
public class MaintenanceRecord {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 20)
    private String aircraftRegistration;

    @Column(nullable = false, length = 50)
    private String modelName;

    @Column(nullable = false, length = 36)
    private String templateId;

    @Embedded
    private RecordDetails details;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ComponentCategory component;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RecordStatus status;

    @Embedded
    private CompletionNotes completion;

    @Column(length = 500)
    private String cancellationReason;

    @Column(nullable = false, length = 50)
    private String homeReplica;

    @Column(nullable = false)
    private Instant createdAt;

    @Version
    private Long version;

    protected MaintenanceRecord() {} // JPA

    private MaintenanceRecord(String id, String aircraftRegistration, String modelName, String templateId,
                              RecordDetails details, ComponentCategory component, Instant now, String homeReplica) {
        if (aircraftRegistration == null || aircraftRegistration.isBlank() || modelName == null || modelName.isBlank()
                || templateId == null || details == null || component == null || now == null || homeReplica == null) {
            throw new IllegalArgumentException("Maintenance record attributes cannot be null.");
        }
        this.id = id;
        this.aircraftRegistration = aircraftRegistration.trim().toUpperCase();
        this.modelName = modelName;
        this.templateId = templateId;
        this.details = details;
        this.component = component;
        this.status = RecordStatus.ONGOING;
        this.homeReplica = homeReplica;
        this.createdAt = now;
    }

    /** US115a — novo registo (em curso) para uma aeronave, segundo um template aplicável ao seu modelo. */
    public static MaintenanceRecord open(String aircraftRegistration, String modelName, MaintenanceTemplate template,
                                         RecordDetails details, ComponentCategory component, Instant now, String homeReplica) {
        if (template == null) {
            throw new IllegalArgumentException("Maintenance template is required.");
        }
        if (!template.appliesTo(modelName)) {
            throw new IllegalStateException("Template '" + template.getName() + "' does not apply to aircraft model "
                    + modelName + " (applies to " + template.getApplicableModels() + ").");
        }
        return new MaintenanceRecord(UUID.randomUUID().toString(), aircraftRegistration, modelName, template.getId(),
                details, component, now, homeReplica);
    }

    /** Usado pelo bootstrap (id e data conhecidos). */
    public static MaintenanceRecord seed(String id, String aircraftRegistration, String modelName, String templateId,
                                         RecordDetails details, ComponentCategory component, Instant createdAt, String homeReplica) {
        return new MaintenanceRecord(id, aircraftRegistration, modelName, templateId, details, component, createdAt, homeReplica);
    }

    /** US119 — conclui a manutenção. */
    public void complete(CompletionNotes notes) {
        if (notes == null) {
            throw new IllegalArgumentException("Completion notes are required.");
        }
        requireOngoing("complete");
        this.completion = notes;
        this.status = RecordStatus.COMPLETED;
    }

    /** US217 — (re)classifica o componente; só enquanto a manutenção está em curso. */
    public void categorize(ComponentCategory newComponent) {
        if (newComponent == null) {
            throw new IllegalArgumentException("Component category is required.");
        }
        requireOngoing("categorize");
        this.component = newComponent;
    }

    /** Compensação da Saga de criação: a aeronave não pôde ser posta em manutenção no Aircraft. */
    public void cancel(String reason) {
        requireOngoing("cancel");
        this.status = RecordStatus.CANCELLED;
        this.cancellationReason = reason;
    }

    /** Compensação da Saga de conclusão: a aeronave não pôde voltar a ficar disponível no Aircraft. */
    public void reopen() {
        if (status != RecordStatus.COMPLETED) {
            throw new RecordStateException("Only a completed record can be reopened.");
        }
        this.status = RecordStatus.ONGOING;
        this.completion = null;
    }

    public void requireVersion(Long expected) {
        if (expected == null) {
            throw new IllegalArgumentException("The record version is required (If-Match header).");
        }
        if (!expected.equals(version)) {
            throw new RecordStateException("The record was modified meanwhile (version " + version
                    + ", expected " + expected + "). Reload it and retry.");
        }
    }

    private void requireOngoing(String action) {
        if (status != RecordStatus.ONGOING) {
            throw new RecordStateException("Cannot " + action + " a maintenance record that is " + status + ".");
        }
    }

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
