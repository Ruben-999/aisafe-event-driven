package pt.isep.sidis.aisafe.maintenance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.LocalDate;

/**
 * Value Object — conclusão de uma manutenção (US119): data, notas, custo (US220), duração real (US221) e horas de
 * voo da aeronave nesse momento (base para os alertas por horas de voo, US222; null se o Flight Ops não respondeu).
 * No monólito o custo e a duração ficavam sempre a 0, o que tornava os relatórios vazios; aqui podem ser indicados
 * na conclusão (por omissão: custo 0 e duração real = duração prevista).
 */
@Embeddable
public class CompletionNotes {

    @Column(name = "completion_date")
    private LocalDate completionDate;

    @Column(name = "completion_notes", length = 2000)
    private String notes;

    @Column(name = "cost")
    private Double cost;

    @Column(name = "actual_duration_minutes")
    private Integer actualDurationMinutes;

    @Column(name = "flight_hours_at_completion")
    private Double aircraftFlightHoursAtCompletion;

    protected CompletionNotes() {} // JPA

    public CompletionNotes(LocalDate completionDate, String notes, Double cost, Integer actualDurationMinutes,
                           Double aircraftFlightHoursAtCompletion) {
        if (completionDate == null) {
            throw new IllegalArgumentException("Completion date is required.");
        }
        if (notes == null || notes.isBlank()) {
            throw new IllegalArgumentException("Completion notes cannot be empty.");
        }
        if (cost == null || cost < 0) {
            throw new IllegalArgumentException("Cost cannot be negative.");
        }
        if (actualDurationMinutes == null || actualDurationMinutes <= 0) {
            throw new IllegalArgumentException("Actual duration must be greater than zero.");
        }
        if (aircraftFlightHoursAtCompletion != null && aircraftFlightHoursAtCompletion < 0) {
            throw new IllegalArgumentException("Flight hours cannot be negative.");
        }
        this.completionDate = completionDate;
        this.notes = notes.trim();
        this.cost = cost;
        this.actualDurationMinutes = actualDurationMinutes;
        this.aircraftFlightHoursAtCompletion = aircraftFlightHoursAtCompletion;
    }

    public LocalDate completionDate() { return completionDate; }
    public String notes() { return notes; }
    public Double cost() { return cost; }
    public Integer actualDurationMinutes() { return actualDurationMinutes; }
    public Double aircraftFlightHoursAtCompletion() { return aircraftFlightHoursAtCompletion; }
}
