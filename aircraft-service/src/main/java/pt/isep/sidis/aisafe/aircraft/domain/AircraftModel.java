package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Aggregate Root — modelo de aeronave (US101, US201, US202).
 *
 * <p>Ao contrário das aeronaves (particionadas por réplica), os modelos são <b>replicados em todas as réplicas</b>:
 * são poucos, mudam raramente e são lidos sempre que se regista uma aeronave. Cada alteração fica marcada com
 * {@code updatedAt} + {@code originReplica}, que decidem conflitos entre réplicas por last-writer-wins
 * (o mesmo mecanismo do componente Auth). Ver docs/Decisoes.md (D3).</p>
 *
 * <p>Identidade = nome do modelo (chave natural, igual em todas as réplicas). O monólito usava um id
 * IDENTITY gerado pela BD, que daria números diferentes em cada réplica.</p>
 */
@Entity
@Table(name = "aircraft_models")
public class AircraftModel {

    @Id
    @Column(name = "model_name", length = 60)
    private String modelName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Manufacturer manufacturer;

    @Embedded
    private ModelSpecifications specifications;

    @Embedded
    private ModelImage image; // opcional (US202)

    /** Versão lógica replicada: aumenta em cada alteração e é a mesma em todas as réplicas (If-Match). */
    @Column(nullable = false)
    private long revision;

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(nullable = false, length = 50)
    private String originReplica;

    // Optimistic locking para escritas concorrentes dentro da mesma réplica.
    @Version
    private Long version;

    protected AircraftModel() {} // JPA

    private AircraftModel(String modelName, Manufacturer manufacturer, ModelSpecifications specifications,
                          ModelImage image, long revision, Instant updatedAt, String originReplica) {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("Model name is required.");
        }
        if (modelName.trim().length() > 60) {
            throw new IllegalArgumentException("Model name cannot exceed 60 characters.");
        }
        if (manufacturer == null || specifications == null || updatedAt == null
                || originReplica == null || originReplica.isBlank()) {
            throw new IllegalArgumentException("Aircraft model attributes cannot be null.");
        }
        this.modelName = modelName.trim();
        this.manufacturer = manufacturer;
        this.specifications = specifications;
        this.image = image;
        this.revision = revision;
        this.updatedAt = truncate(updatedAt);
        this.originReplica = originReplica;
    }

    /** Novo modelo registado nesta réplica (US101/US202). */
    public static AircraftModel register(String modelName, Manufacturer manufacturer, ModelSpecifications specs,
                                         ModelImage image, Instant now, String replicaId) {
        return new AircraftModel(modelName, manufacturer, specs, image, 1, now, replicaId);
    }

    /** Reconstrói o estado recebido de uma réplica par (ou do bootstrap). */
    public static AircraftModel fromReplica(String modelName, Manufacturer manufacturer, ModelSpecifications specs,
                                            ModelImage image, long revision, Instant updatedAt, String originReplica) {
        return new AircraftModel(modelName, manufacturer, specs, image, revision, updatedAt, originReplica);
    }

    /**
     * US201 — atualiza as especificações. {@code expectedRevision} vem do cabeçalho If-Match: se outro
     * utilizador já alterou o modelo, a alteração é recusada (optimistic locking).
     */
    public void updateSpecifications(ModelSpecifications newSpecs, Long expectedRevision, Instant now, String replicaId) {
        if (newSpecs == null) {
            throw new IllegalArgumentException("New specifications cannot be null.");
        }
        if (expectedRevision != null && expectedRevision != revision) {
            throw new StaleVersionException("Aircraft model '" + modelName + "'", expectedRevision, revision);
        }
        this.specifications = newSpecs;
        this.revision++;
        this.updatedAt = truncate(now);
        this.originReplica = replicaId;
    }

    /**
     * Last-writer-wins: o estado recebido só substitui o local se for mais recente. Em empate de instante,
     * desempata pelo identificador da réplica, para que todas as réplicas cheguem à mesma decisão.
     */
    public boolean isOlderThan(Instant otherUpdatedAt, String otherOriginReplica) {
        Instant other = truncate(otherUpdatedAt);
        int cmp = this.updatedAt.compareTo(other);
        return cmp < 0 || (cmp == 0 && this.originReplica.compareTo(otherOriginReplica) < 0);
    }

    public void overwriteWith(AircraftModel newer) {
        if (!modelName.equals(newer.modelName)) {
            throw new IllegalArgumentException("Cannot overwrite a model with a different name.");
        }
        this.manufacturer = newer.manufacturer;
        this.specifications = newer.specifications;
        this.image = newer.image;
        this.revision = newer.revision;
        this.updatedAt = newer.updatedAt;
        this.originReplica = newer.originReplica;
    }

    // O PostgreSQL guarda microssegundos: truncar evita que o mesmo estado pareça diferente após ser lido da BD.
    private static Instant truncate(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    public String getModelName() { return modelName; }
    public Manufacturer getManufacturer() { return manufacturer; }
    public ModelSpecifications getSpecifications() { return specifications; }
    public ModelImage getImage() { return image; }
    public long getRevision() { return revision; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getOriginReplica() { return originReplica; }
}
