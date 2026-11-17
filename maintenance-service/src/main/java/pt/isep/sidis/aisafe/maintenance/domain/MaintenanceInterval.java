package pt.isep.sidis.aisafe.maintenance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * Value Object — de quanto em quanto tempo a manutenção deve ser feita: horas de voo e/ou dias de calendário
 * (pelo menos um). Usado nos alertas (US222).
 */
@Embeddable
public class MaintenanceInterval {

    @Column(name = "interval_flight_hours")
    private Integer flightHours;

    @Column(name = "interval_calendar_days")
    private Integer calendarDays;

    protected MaintenanceInterval() {} // JPA

    public MaintenanceInterval(Integer flightHours, Integer calendarDays) {
        if (flightHours != null && flightHours <= 0) {
            throw new IllegalArgumentException("Flight hours interval must be positive.");
        }
        if (calendarDays != null && calendarDays <= 0) {
            throw new IllegalArgumentException("Calendar days interval must be positive.");
        }
        if (flightHours == null && calendarDays == null) {
            throw new IllegalArgumentException("At least one interval (flightHours or calendarDays) must be provided.");
        }
        this.flightHours = flightHours;
        this.calendarDays = calendarDays;
    }

    public Integer flightHours() { return flightHours; }
    public Integer calendarDays() { return calendarDays; }
}
