package pt.isep.sidis.aisafe.flightops.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/** Value Object — data e hora de partida do voo (como no monólito). */
@Embeddable
public class FlightSchedule {

    @Column(name = "flight_date", nullable = false)
    private LocalDate date;

    @Column(name = "flight_time", nullable = false)
    private LocalTime time;

    protected FlightSchedule() {} // JPA

    public FlightSchedule(LocalDate date, LocalTime time) {
        if (date == null) throw new IllegalArgumentException("Flight date is required.");
        if (time == null) throw new IllegalArgumentException("Flight time is required.");
        this.date = date;
        this.time = time.withSecond(0).withNano(0);
    }

    public LocalDate date() { return date; }

    public LocalTime time() { return time; }

    public LocalDateTime departure() {
        return LocalDateTime.of(date, time);
    }
}
