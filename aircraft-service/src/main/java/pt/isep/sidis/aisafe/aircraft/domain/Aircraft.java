package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Aggregate Root — aeronave concreta (US102–US105, US205).
 *
 * <p><b>Particionada (sharding):</b> cada aeronave vive só na réplica que a registou ({@code homeReplica}).
 * Um GET que chegue a outra réplica é reencaminhado para os pares (ver AircraftQueryService).</p>
 *
 * <p>A ligação ao modelo é uma associação dentro do mesmo bounded context: como os modelos estão replicados
 * em todas as réplicas, o modelo de qualquer aeronave existe sempre localmente.</p>
 */
@Entity
@Table(name = "aircraft")
public class Aircraft {

    @EmbeddedId
    private RegistrationNumber registrationNumber;

    @ManyToOne(optional = false)
    @JoinColumn(name = "model_name", nullable = false)
    private AircraftModel model;

    @Embedded
    private ManufacturingDate manufacturingDate;

    @Embedded
    private SeatingCapacity seatingCapacity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AircraftStatus status;

    /** Réplica dona deste registo (onde foi criado). */
    @Column(nullable = false, length = 50)
    private String homeReplica;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    // Optimistic locking (US105): o cliente envia a versão que leu; se mudou entretanto → 409.
    @Version
    private Long version;

    protected Aircraft() {} // JPA

    private Aircraft(RegistrationNumber registrationNumber, AircraftModel model, ManufacturingDate manufacturingDate,
                     SeatingCapacity seatingCapacity, AircraftStatus status, Instant now, String homeReplica) {
        if (registrationNumber == null || model == null || manufacturingDate == null || seatingCapacity == null
                || status == null || now == null || homeReplica == null || homeReplica.isBlank()) {
            throw new IllegalArgumentException("Aircraft attributes cannot be null.");
        }
        this.registrationNumber = registrationNumber;
        this.model = model;
        this.manufacturingDate = manufacturingDate;
        this.seatingCapacity = seatingCapacity;
        this.status = status;
        this.homeReplica = homeReplica;
        this.createdAt = truncate(now);
        this.updatedAt = this.createdAt;
    }

    /** US102 — regista uma aeronave nesta réplica. */
    public static Aircraft register(RegistrationNumber registrationNumber, AircraftModel model,
                                    ManufacturingDate manufacturingDate, SeatingCapacity seatingCapacity,
                                    AircraftStatus status, Instant now, String replicaId) {
        return new Aircraft(registrationNumber, model, manufacturingDate, seatingCapacity, status, now, replicaId);
    }

    /**
     * US105 — altera o estado operacional. {@code expectedVersion} é a versão que o cliente leu
     * (obrigatória, tal como no monólito): impede que duas pessoas alterem o estado sem se verem.
     */
    public void changeStatus(AircraftStatus newStatus, Long expectedVersion, Instant now) {
        if (newStatus == null) {
            throw new IllegalArgumentException("New status cannot be null.");
        }
        if (expectedVersion == null) {
            throw new IllegalArgumentException("version is required (optimistic locking).");
        }
        if (!expectedVersion.equals(version)) {
            throw new StaleVersionException("Aircraft '" + registrationNumber + "'", expectedVersion, version);
        }
        this.status = newStatus;
        this.updatedAt = truncate(now);
    }

    private static Instant truncate(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    public RegistrationNumber getRegistrationNumber() { return registrationNumber; }
    public AircraftModel getModel() { return model; }
    public ManufacturingDate getManufacturingDate() { return manufacturingDate; }
    public SeatingCapacity getSeatingCapacity() { return seatingCapacity; }
    public AircraftStatus getStatus() { return status; }
    public String getHomeReplica() { return homeReplica; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
