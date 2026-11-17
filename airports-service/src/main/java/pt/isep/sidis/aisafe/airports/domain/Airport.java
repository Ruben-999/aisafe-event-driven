package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Aggregate Root — aeroporto (US106–US109, US106a, US207, US208).
 *
 * <p><b>Particionado (sharding):</b> cada aeroporto vive só na réplica que o registou ({@code homeReplica});
 * a chave de partição é o código IATA. GETs noutras réplicas são reencaminhados aos pares e as alterações
 * são executadas na réplica dona.</p>
 *
 * <p>Pistas, certificações, instalações, fotos e contactos são value objects do agregado (coleções de
 * elementos): só mudam através do Airport, que garante as invariantes (pelo menos uma pista, sem
 * certificações nem instalações repetidas, transições de estado válidas).</p>
 */
@Entity
@Table(name = "airports")
public class Airport {

    @EmbeddedId
    private IataCode iataCode;

    @Embedded
    private AirportDetails details;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AirportState status;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "airport_runways", joinColumns = @JoinColumn(name = "airport_iata_code"))
    @OrderColumn(name = "position")
    private List<Runway> runways = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "airport_certified_models", joinColumns = @JoinColumn(name = "airport_iata_code"))
    private Set<ModelCertification> certifiedModels = new LinkedHashSet<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "airport_facilities", joinColumns = @JoinColumn(name = "airport_iata_code"))
    @OrderColumn(name = "position")
    private List<Facility> facilities = new ArrayList<>();

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "airport_photos", joinColumns = @JoinColumn(name = "airport_iata_code"))
    @OrderColumn(name = "position")
    private List<Photo> photos = new ArrayList<>();

    @Embedded
    private OperatingHours operatingHours;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "airport_contacts", joinColumns = @JoinColumn(name = "airport_iata_code"))
    @OrderColumn(name = "position")
    private List<AirportContact> contacts = new ArrayList<>();

    /** Réplica dona deste registo (onde foi criado). */
    @Column(nullable = false, length = 50)
    private String homeReplica;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    // Optimistic locking: duas alterações concorrentes ao mesmo aeroporto → a segunda recebe 409.
    @Version
    private Long version;

    protected Airport() {} // JPA

    private Airport(IataCode iataCode, AirportDetails details, List<Runway> runways, Instant now, String homeReplica) {
        if (iataCode == null || details == null || now == null || homeReplica == null || homeReplica.isBlank()) {
            throw new IllegalArgumentException("Airport attributes cannot be null.");
        }
        if (runways == null || runways.isEmpty()) {
            throw new IllegalArgumentException("At least one runway is required.");
        }
        this.iataCode = iataCode;
        this.details = details;
        this.status = AirportState.OPERATIONAL;
        this.runways = new ArrayList<>(runways);
        this.homeReplica = homeReplica;
        this.createdAt = truncate(now);
        this.updatedAt = this.createdAt;
    }

    /** US106 — regista um aeroporto nesta réplica (nasce OPERATIONAL). */
    public static Airport register(IataCode iataCode, AirportDetails details, List<Runway> runways,
                                   List<Facility> facilities, List<Photo> photos, Instant now, String replicaId) {
        Airport airport = new Airport(iataCode, details, runways, now, replicaId);
        if (facilities != null) facilities.forEach(f -> airport.addFacility(f, now));
        if (photos != null) photos.forEach(p -> airport.addPhoto(p, now));
        return airport;
    }

    /** US106a — certifica um modelo de aeronave para operar neste aeroporto. */
    public void certify(ModelCertification model, Instant now) {
        if (certifiedModels.contains(model)) {
            throw new ModelAlreadyCertifiedException(model.manufacturer(), model.modelName());
        }
        certifiedModels.add(model);
        touch(now);
    }

    public boolean isCertifiedFor(String modelName) {
        return certifiedModels.stream().anyMatch(c -> c.modelName().equalsIgnoreCase(modelName));
    }

    /** US109 — altera o estado operacional (transições válidas definidas em AirportState). */
    public void changeStatus(AirportState newState, Instant now) {
        if (!status.canTransitionTo(newState)) {
            throw new InvalidStatusTransitionException(status, newState);
        }
        this.status = newState;
        touch(now);
    }

    /** US207 — acrescenta uma instalação (sem repetir tipo + identificador). */
    public void addFacility(Facility facility, Instant now) {
        if (facilities.contains(facility)) {
            throw new DuplicateFacilityException(facility.type(), facility.identifier());
        }
        facilities.add(facility);
        touch(now);
    }

    /** US207 — acrescenta uma fotografia. */
    public void addPhoto(Photo photo, Instant now) {
        photos.add(photo);
        touch(now);
    }

    /** US208 — atualiza horário e/ou contactos (null = não altera). */
    public void updateDetails(OperatingHours newHours, List<AirportContact> newContacts, Instant now) {
        if (newHours == null && newContacts == null) {
            throw new IllegalArgumentException("At least one of operatingHours or contacts must be supplied.");
        }
        if (newHours != null) this.operatingHours = newHours;
        if (newContacts != null) this.contacts = new ArrayList<>(newContacts);
        touch(now);
    }

    private void touch(Instant now) {
        this.updatedAt = truncate(now);
    }

    private static Instant truncate(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    public IataCode getIataCode() { return iataCode; }
    public AirportDetails getDetails() { return details; }
    public AirportState getStatus() { return status; }
    public List<Runway> getRunways() { return List.copyOf(runways); }
    public Set<ModelCertification> getCertifiedModels() { return Set.copyOf(certifiedModels); }
    public List<Facility> getFacilities() { return List.copyOf(facilities); }
    public List<Photo> getPhotos() { return List.copyOf(photos); }
    public OperatingHours getOperatingHours() { return operatingHours; }
    public List<AirportContact> getContacts() { return List.copyOf(contacts); }
    public String getHomeReplica() { return homeReplica; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
