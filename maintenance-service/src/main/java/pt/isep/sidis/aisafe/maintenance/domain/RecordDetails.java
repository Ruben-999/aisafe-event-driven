package pt.isep.sidis.aisafe.maintenance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.LocalDate;

/** Value Object — descrição, data de início e duração prevista de uma manutenção (US115a). */
@Embeddable
public class RecordDetails {

    @Column(nullable = false, length = 1000)
    private String description;

    @Column(nullable = false)
    private LocalDate startDate;

    @Column(nullable = false)
    private Integer expectedDurationMinutes;

    protected RecordDetails() {} // JPA

    public RecordDetails(String description, LocalDate startDate, Integer expectedDurationMinutes) {
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("Description cannot be empty.");
        }
        if (startDate == null) {
            throw new IllegalArgumentException("Start date is required.");
        }
        if (expectedDurationMinutes == null || expectedDurationMinutes <= 0) {
            throw new IllegalArgumentException("Expected duration must be greater than zero.");
        }
        this.description = description.trim();
        this.startDate = startDate;
        this.expectedDurationMinutes = expectedDurationMinutes;
    }

    public String description() { return description; }
    public LocalDate startDate() { return startDate; }
    public Integer expectedDurationMinutes() { return expectedDurationMinutes; }
}
