package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Value Object — pista (US106): designação, comprimento em metros e orientação. */
@Embeddable
public class Runway {

    @Column(name = "runway_name")
    private String name;
    @Column(name = "runway_length")
    private Double length;
    @Column(name = "runway_orientation")
    private String orientation;

    protected Runway() {} // JPA

    public Runway(String name, Double length, String orientation) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Runway name is required.");
        if (length == null || length <= 0) throw new IllegalArgumentException("Runway length must be a positive value (metres).");
        if (orientation == null || orientation.isBlank()) throw new IllegalArgumentException("Runway orientation is required.");
        this.name = name.trim();
        this.length = length;
        this.orientation = orientation.trim();
    }

    public String name() { return name; }
    public Double length() { return length; }
    public String orientation() { return orientation; }
}
