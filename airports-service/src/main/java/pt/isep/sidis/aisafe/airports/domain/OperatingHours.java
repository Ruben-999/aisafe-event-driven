package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.LocalTime;

/** Value Object — horário de funcionamento (US208): 24 h, ou abertura antes do fecho. */
@Embeddable
public class OperatingHours {

    @Column(name = "operates_24_hours")
    private boolean operates24Hours;
    @Column(name = "opens")
    private LocalTime opens;
    @Column(name = "closes")
    private LocalTime closes;

    protected OperatingHours() {} // JPA

    public OperatingHours(boolean operates24Hours, LocalTime opens, LocalTime closes) {
        if (!operates24Hours) {
            if (opens == null || closes == null) {
                throw new IllegalArgumentException("Opens and closes times are required when not operating 24 hours.");
            }
            if (!opens.isBefore(closes)) {
                throw new IllegalArgumentException("Opens time must be before closes time.");
            }
        }
        this.operates24Hours = operates24Hours;
        this.opens = operates24Hours ? null : opens;
        this.closes = operates24Hours ? null : closes;
    }

    public boolean operates24Hours() { return operates24Hours; }
    public LocalTime opens() { return opens; }
    public LocalTime closes() { return closes; }
}
