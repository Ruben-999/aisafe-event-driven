package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * Value Object — lugares desta aeronave em concreto. O mesmo modelo pode ter configurações de cabine
 * diferentes (US203), por isso a capacidade é da instância e não só do modelo.
 */
@Embeddable
public class SeatingCapacity {

    @Column(name = "total_seats")
    private Integer totalSeats;

    protected SeatingCapacity() {} // JPA

    public SeatingCapacity(Integer totalSeats) {
        if (totalSeats == null || totalSeats <= 0) {
            throw new IllegalArgumentException("Seating capacity must be strictly positive.");
        }
        if (totalSeats > 1000) {
            throw new IllegalArgumentException("Seating capacity cannot exceed 1000 seats.");
        }
        this.totalSeats = totalSeats;
    }

    public int value() {
        return totalSeats;
    }
}
