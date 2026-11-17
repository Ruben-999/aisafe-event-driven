package pt.isep.sidis.aisafe.routes.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Aggregate Root — rota entre dois aeroportos (US110–US114, US214–US216).
 *
 * <p><b>Particionada (sharding):</b> cada rota vive só na réplica que a criou ({@code homeReplica}); a identidade e
 * chave de partição é o {@link RouteId} (UUID). GETs noutras réplicas são reencaminhados aos pares e as alterações
 * são executadas na réplica dona.</p>
 *
 * <p>No monólito a rota tinha {@code @ManyToOne Airport}. Os aeroportos pertencem agora a outro componente, por isso
 * a rota guarda apenas os códigos IATA (referência por identidade) e uma <b>cópia da distância</b> calculada na
 * criação com as coordenadas pedidas ao Airports — consultar a rota não obriga a chamar o Airports.</p>
 *
 * <p>O histórico (US111) faz parte do agregado: só muda através de {@link #updateDetails} e {@link #changeStatus}.</p>
 */
@Entity
@Table(name = "flight_routes",
        uniqueConstraints = @UniqueConstraint(name = "uk_route_origin_destination", columnNames = {"origin_iata", "destination_iata"}))
public class FlightRoute {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "origin_iata", nullable = false, length = 3)
    private String originIata;

    @Column(name = "destination_iata", nullable = false, length = 3)
    private String destinationIata;

    @Column(nullable = false)
    private Double distanceKm;

    @Embedded
    private RouteRequirements requirements;

    @Column(nullable = false)
    private Integer estimatedFlightTimeMinutes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RouteStatus status;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "route_history", joinColumns = @JoinColumn(name = "route_id"))
    @OrderColumn(name = "position")
    private List<RouteHistory> history = new ArrayList<>();

    /** Réplica dona deste registo (onde foi criado). */
    @Column(nullable = false, length = 50)
    private String homeReplica;

    @Column(nullable = false)
    private Instant createdAt;

    // Optimistic locking para escritas concorrentes na réplica dona.
    @Version
    private Long version;

    protected FlightRoute() {} // JPA

    private FlightRoute(RouteId id, IataCode origin, IataCode destination, double distanceKm,
                        RouteRequirements requirements, Integer estimatedFlightTimeMinutes, Instant now, String homeReplica) {
        if (id == null || origin == null || destination == null || requirements == null || now == null
                || homeReplica == null || homeReplica.isBlank()) {
            throw new IllegalArgumentException("Route attributes cannot be null.");
        }
        if (origin.equals(destination)) {
            throw new IllegalArgumentException("Origin and destination must be different airports.");
        }
        if (distanceKm <= 0) {
            throw new IllegalArgumentException("Route distance must be greater than zero.");
        }
        this.id = id.value();
        this.originIata = origin.value();
        this.destinationIata = destination.value();
        this.distanceKm = distanceKm;
        this.requirements = requirements;
        this.estimatedFlightTimeMinutes = validTime(estimatedFlightTimeMinutes);
        this.status = RouteStatus.ACTIVE; // uma rota nasce sempre ativa
        this.homeReplica = homeReplica;
        this.createdAt = now;
        this.history.add(RouteHistory.created(now, requirements.minRangeKm(), requirements.minCapacity(),
                this.estimatedFlightTimeMinutes, this.status));
    }

    /** US110 — nova rota, criada na réplica que recebe o pedido. */
    public static FlightRoute create(RouteId id, IataCode origin, IataCode destination, double distanceKm,
                                     RouteRequirements requirements, Integer estimatedFlightTimeMinutes,
                                     Instant now, String homeReplica) {
        return new FlightRoute(id, origin, destination, distanceKm, requirements, estimatedFlightTimeMinutes, now, homeReplica);
    }

    /**
     * US112 — atualização parcial dos detalhes operacionais (null = não alterado). Só regista no histórico os
     * atributos que mudaram de facto, com o valor anterior e o novo. Devolve false se nada mudou.
     */
    public boolean updateDetails(Double newMinRangeKm, Integer newMinCapacity, Integer newTimeMinutes, Instant now) {
        Double range = requirements.minRangeKm();
        Integer capacity = requirements.minCapacity();
        Integer time = estimatedFlightTimeMinutes;
        boolean rangeChanged = newMinRangeKm != null && !newMinRangeKm.equals(range);
        boolean capacityChanged = newMinCapacity != null && !newMinCapacity.equals(capacity);
        boolean timeChanged = newTimeMinutes != null && !newTimeMinutes.equals(time);
        if (!rangeChanged && !capacityChanged && !timeChanged) {
            return false;
        }
        RouteRequirements updated = new RouteRequirements(rangeChanged ? newMinRangeKm : range,
                capacityChanged ? newMinCapacity : capacity); // valida antes de alterar o estado
        Integer updatedTime = timeChanged ? validTime(newTimeMinutes) : time;
        this.requirements = updated;
        this.estimatedFlightTimeMinutes = updatedTime;
        this.history.add(RouteHistory.detailsUpdated(now,
                rangeChanged ? range : null, capacityChanged ? capacity : null, timeChanged ? time : null,
                rangeChanged ? newMinRangeKm : null, capacityChanged ? newMinCapacity : null, timeChanged ? newTimeMinutes : null));
        return true;
    }

    /** US112 — ativar/desativar ("deactivate a route" = INACTIVE). Mudar para o estado atual é um conflito (409). */
    public void changeStatus(RouteStatus newStatus, Instant now) {
        if (newStatus == null) {
            throw new IllegalArgumentException("Route status is required.");
        }
        if (newStatus == status) {
            throw new RouteStateConflictException("Route is already " + status + ".");
        }
        RouteStatus previous = status;
        this.status = newStatus;
        this.history.add(RouteHistory.statusChanged(now, previous, newStatus));
    }

    public boolean isActive() {
        return status == RouteStatus.ACTIVE;
    }

    private static Integer validTime(Integer minutes) {
        if (minutes == null || minutes <= 0) {
            throw new IllegalArgumentException("Estimated flight time must be a positive number of minutes.");
        }
        return minutes;
    }

    public RouteId getId() { return new RouteId(id); }
    public IataCode getOrigin() { return new IataCode(originIata); }
    public IataCode getDestination() { return new IataCode(destinationIata); }
    public Double getDistanceKm() { return distanceKm; }
    public RouteRequirements getRequirements() { return requirements; }
    public Integer getEstimatedFlightTimeMinutes() { return estimatedFlightTimeMinutes; }
    public RouteStatus getStatus() { return status; }
    public List<RouteHistory> getHistory() { return List.copyOf(history); }
    public String getHomeReplica() { return homeReplica; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getVersion() { return version; }
}
