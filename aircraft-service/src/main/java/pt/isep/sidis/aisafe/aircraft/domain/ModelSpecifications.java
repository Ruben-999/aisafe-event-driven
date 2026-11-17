package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.Embeddable;

/** Value Object — especificações técnicas de um modelo (US101, US201). Todas estritamente positivas. */
@Embeddable
public class ModelSpecifications {

    private Integer standardCapacity;
    private Double fuelCapacity;
    private Double maximumRange;
    private Double cruisingSpeed;

    protected ModelSpecifications() {} // JPA

    public ModelSpecifications(Integer standardCapacity, Double fuelCapacity, Double maximumRange, Double cruisingSpeed) {
        requirePositive(standardCapacity, "Standard capacity");
        requirePositive(fuelCapacity, "Fuel capacity");
        requirePositive(maximumRange, "Maximum range");
        requirePositive(cruisingSpeed, "Cruising speed");
        this.standardCapacity = standardCapacity;
        this.fuelCapacity = fuelCapacity;
        this.maximumRange = maximumRange;
        this.cruisingSpeed = cruisingSpeed;
    }

    private static void requirePositive(Number value, String field) {
        if (value == null || value.doubleValue() <= 0) {
            throw new IllegalArgumentException(field + " must be strictly positive.");
        }
    }

    public Integer standardCapacity() { return standardCapacity; }
    public Double fuelCapacity() { return fuelCapacity; }
    public Double maximumRange() { return maximumRange; }
    public Double cruisingSpeed() { return cruisingSpeed; }
}
