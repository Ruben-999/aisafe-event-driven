package pt.isep.sidis.aisafe.routes.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.Instant;

/**
 * Value Object — entrada imutável do histórico de uma rota (US111), como no monólito: regista sempre a data e a
 * descrição e, para os atributos efetivamente alterados, o valor anterior e o novo (os restantes ficam a null).
 */
@Embeddable
public class RouteHistory {

    @Column(nullable = false)
    private Instant changedAt;
    @Column(nullable = false)
    private String description;
    private Double previousMinRangeKm;
    private Integer previousMinCapacity;
    private Integer previousEstimatedFlightTimeMinutes;
    private String previousStatus;
    private Double newMinRangeKm;
    private Integer newMinCapacity;
    private Integer newEstimatedFlightTimeMinutes;
    private String newStatus;

    protected RouteHistory() {} // JPA

    private RouteHistory(Instant changedAt, String description,
                         Double previousMinRangeKm, Integer previousMinCapacity, Integer previousTime, String previousStatus,
                         Double newMinRangeKm, Integer newMinCapacity, Integer newTime, String newStatus) {
        this.changedAt = changedAt;
        this.description = description;
        this.previousMinRangeKm = previousMinRangeKm;
        this.previousMinCapacity = previousMinCapacity;
        this.previousEstimatedFlightTimeMinutes = previousTime;
        this.previousStatus = previousStatus;
        this.newMinRangeKm = newMinRangeKm;
        this.newMinCapacity = newMinCapacity;
        this.newEstimatedFlightTimeMinutes = newTime;
        this.newStatus = newStatus;
    }

    static RouteHistory created(Instant at, Double minRange, Integer minCapacity, Integer time, RouteStatus status) {
        return new RouteHistory(at, "Route created.", null, null, null, null, minRange, minCapacity, time, status.name());
    }

    static RouteHistory detailsUpdated(Instant at, Double prevRange, Integer prevCapacity, Integer prevTime,
                                       Double newRange, Integer newCapacity, Integer newTime) {
        return new RouteHistory(at, "Route details updated.", prevRange, prevCapacity, prevTime, null,
                newRange, newCapacity, newTime, null);
    }

    static RouteHistory statusChanged(Instant at, RouteStatus previous, RouteStatus current) {
        String description = current == RouteStatus.INACTIVE ? "Route deactivated." : "Route activated.";
        return new RouteHistory(at, description, null, null, null, previous.name(), null, null, null, current.name());
    }

    public Instant changedAt() { return changedAt; }
    public String description() { return description; }
    public Double previousMinRangeKm() { return previousMinRangeKm; }
    public Integer previousMinCapacity() { return previousMinCapacity; }
    public Integer previousEstimatedFlightTimeMinutes() { return previousEstimatedFlightTimeMinutes; }
    public String previousStatus() { return previousStatus; }
    public Double newMinRangeKm() { return newMinRangeKm; }
    public Integer newMinCapacity() { return newMinCapacity; }
    public Integer newEstimatedFlightTimeMinutes() { return newEstimatedFlightTimeMinutes; }
    public String newStatus() { return newStatus; }
}
