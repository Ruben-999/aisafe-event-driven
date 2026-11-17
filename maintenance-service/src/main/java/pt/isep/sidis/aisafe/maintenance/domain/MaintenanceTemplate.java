package pt.isep.sidis.aisafe.maintenance.domain;

import jakarta.persistence.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Aggregate Root — template de manutenção (US115): nome, tipo, intervalo, checklist e modelos de aeronave a que se
 * aplica.
 *
 * <p><b>Replicado em todas as réplicas</b> (não particionado): há poucos templates, são lidos em cada registo novo e
 * nos alertas, e quase nunca mudam — o mesmo raciocínio dos modelos do Aircraft e dos utilizadores do Auth.
 * A identidade é um UUID <b>derivado do nome</b> ({@link #idFor}): o mesmo nome dá o mesmo id em qualquer réplica,
 * por isso duas criações simultâneas do mesmo template convergem para um só (last-writer-wins por
 * {@code updatedAt} + {@code originReplica}).</p>
 *
 * <p>No monólito era {@code @ManyToMany AircraftModel}; os modelos pertencem ao Aircraft, por isso aqui guardam-se só
 * os seus nomes (referência por identidade, validados na criação pela API do Aircraft).</p>
 */
@Entity
@Table(name = "maintenance_templates")
public class MaintenanceTemplate {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, unique = true, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TemplateType type;

    @Embedded
    private MaintenanceInterval interval;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "template_checklist", joinColumns = @JoinColumn(name = "template_id"))
    @OrderColumn(name = "position")
    @Column(name = "item", nullable = false)
    private List<String> checklist = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "template_models", joinColumns = @JoinColumn(name = "template_id"))
    @OrderColumn(name = "position")
    @Column(name = "model_name", nullable = false, length = 50)
    private List<String> applicableModels = new ArrayList<>();

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(nullable = false, length = 50)
    private String originReplica;

    @Version
    private Long version;

    protected MaintenanceTemplate() {} // JPA

    private MaintenanceTemplate(String name, TemplateType type, MaintenanceInterval interval, List<String> checklist,
                                List<String> applicableModels, Instant updatedAt, String originReplica) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Template name cannot be empty.");
        }
        if (type == null || interval == null || updatedAt == null || originReplica == null) {
            throw new IllegalArgumentException("Template type, interval and replication data are required.");
        }
        if (checklist == null || checklist.isEmpty() || checklist.stream().anyMatch(i -> i == null || i.isBlank())) {
            throw new IllegalArgumentException("Checklist must have at least one non-empty item.");
        }
        if (applicableModels == null || applicableModels.isEmpty()
                || applicableModels.stream().anyMatch(m -> m == null || m.isBlank())) {
            throw new IllegalArgumentException("Template must apply to at least one aircraft model.");
        }
        this.name = name.trim();
        this.id = idFor(this.name);
        this.type = type;
        this.interval = interval;
        this.checklist = new ArrayList<>(checklist.stream().map(String::trim).toList());
        this.applicableModels = new ArrayList<>(applicableModels.stream().map(String::trim).distinct().toList());
        this.updatedAt = updatedAt.truncatedTo(ChronoUnit.MICROS); // precisão do PostgreSQL
        this.originReplica = originReplica;
    }

    /** US115 — novo template criado nesta réplica. */
    public static MaintenanceTemplate create(String name, TemplateType type, MaintenanceInterval interval,
                                             List<String> checklist, List<String> applicableModels,
                                             Instant now, String replicaId) {
        return new MaintenanceTemplate(name, type, interval, checklist, applicableModels, now, replicaId);
    }

    /** Reconstrói o estado recebido de uma réplica par. */
    public static MaintenanceTemplate fromReplica(String name, TemplateType type, MaintenanceInterval interval,
                                                  List<String> checklist, List<String> applicableModels,
                                                  Instant updatedAt, String originReplica) {
        return new MaintenanceTemplate(name, type, interval, checklist, applicableModels, updatedAt, originReplica);
    }

    /** Identidade estável derivada do nome (sem diferenciar maiúsculas): igual em todas as réplicas. */
    public static String idFor(String name) {
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        return UUID.nameUUIDFromBytes(("template:" + normalized).getBytes(StandardCharsets.UTF_8)).toString();
    }

    public boolean appliesTo(String modelName) {
        return modelName != null && applicableModels.stream().anyMatch(m -> m.equalsIgnoreCase(modelName));
    }

    /** Last-writer-wins: o estado recebido só ganha se for mais recente (desempate pela réplica de origem). */
    public boolean isOlderThan(Instant otherUpdatedAt, String otherOriginReplica) {
        int cmp = updatedAt.compareTo(otherUpdatedAt.truncatedTo(ChronoUnit.MICROS));
        return cmp < 0 || (cmp == 0 && originReplica.compareTo(otherOriginReplica) < 0);
    }

    public void overwriteWith(MaintenanceTemplate newer) {
        if (!id.equals(newer.id)) {
            throw new IllegalArgumentException("Cannot overwrite a template with a different identity.");
        }
        this.name = newer.name;
        this.type = newer.type;
        this.interval = newer.interval;
        this.checklist = new ArrayList<>(newer.checklist);
        this.applicableModels = new ArrayList<>(newer.applicableModels);
        this.updatedAt = newer.updatedAt;
        this.originReplica = newer.originReplica;
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public TemplateType getType() { return type; }
    public MaintenanceInterval getInterval() { return interval; }
    public List<String> getChecklist() { return List.copyOf(checklist); }
    public List<String> getApplicableModels() { return List.copyOf(applicableModels); }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getOriginReplica() { return originReplica; }
    public Long getVersion() { return version; }
}
