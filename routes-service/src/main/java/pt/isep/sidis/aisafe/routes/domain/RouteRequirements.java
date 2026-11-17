package pt.isep.sidis.aisafe.routes.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Value Object — requisitos mínimos de uma aeronave para operar a rota (alcance em km e lugares). */
@Embeddable
public class RouteRequirements {

    @Column(name = "min_range_km", nullable = false)
    private Double minRangeKm;

    @Column(name = "min_capacity", nullable = false)
    private Integer minCapacity;

    protected RouteRequirements() {} // JPA

    public RouteRequirements(Double minRangeKm, Integer minCapacity) {
        if (minRangeKm == null || minRangeKm <= 0) {
            throw new IllegalArgumentException("Minimum range must be greater than zero.");
        }
        if (minCapacity == null || minCapacity <= 0) {
            throw new IllegalArgumentException("Minimum capacity must be greater than zero.");
        }
        this.minRangeKm = minRangeKm;
        this.minCapacity = minCapacity;
    }

    /** Information Expert: os requisitos sabem se uma aeronave com este alcance e lugares pode operar a rota. */
    public boolean isMetBy(double aircraftRangeKm, int aircraftCapacity) {
        return aircraftRangeKm >= minRangeKm && aircraftCapacity >= minCapacity;
    }

    public Double minRangeKm() { return minRangeKm; }
    public Integer minCapacity() { return minCapacity; }
}
