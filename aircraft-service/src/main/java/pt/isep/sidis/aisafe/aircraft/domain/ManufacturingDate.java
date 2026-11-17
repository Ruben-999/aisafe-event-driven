package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.LocalDate;

/** Value Object — data de fabrico (obrigatória, não pode ser no futuro). */
@Embeddable
public class ManufacturingDate {

    @Column(name = "manufacturing_date")
    private LocalDate date;

    protected ManufacturingDate() {} // JPA

    public ManufacturingDate(LocalDate date) {
        if (date == null) {
            throw new IllegalArgumentException("Manufacturing date is required.");
        }
        if (date.isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("Manufacturing date cannot be in the future.");
        }
        this.date = date;
    }

    public LocalDate value() {
        return date;
    }
}
