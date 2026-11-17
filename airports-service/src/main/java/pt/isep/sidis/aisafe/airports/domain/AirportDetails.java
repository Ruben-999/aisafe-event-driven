package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.DateTimeException;
import java.time.ZoneId;

/**
 * Value Object — dados de identificação do aeroporto (US106): nome, cidade, país, região, fuso horário e
 * coordenadas. As coordenadas são usadas pelo Routes para calcular distâncias.
 */
@Embeddable
public class AirportDetails {

    @Column(nullable = false)
    private String name;
    @Column(nullable = false)
    private String city;
    @Column(nullable = false)
    private String country;
    private String region;
    @Column(nullable = false)
    private String timezone;
    private Double latitude;
    private Double longitude;

    protected AirportDetails() {} // JPA

    public AirportDetails(String name, String city, String country, String region, String timezone,
                          Double latitude, Double longitude) {
        this.name = required(name, "Airport name");
        this.city = required(city, "City");
        this.country = required(country, "Country");
        this.region = region == null || region.isBlank() ? null : region.trim();
        this.timezone = validTimezone(timezone);
        if (latitude == null || latitude < -90 || latitude > 90) {
            throw new IllegalArgumentException("Latitude must be between -90 and 90.");
        }
        if (longitude == null || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Longitude must be between -180 and 180.");
        }
        this.latitude = latitude;
        this.longitude = longitude;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required.");
        }
        return value.trim();
    }

    private static String validTimezone(String timezone) {
        String tz = required(timezone, "Timezone");
        try {
            ZoneId.of(tz);
            return tz;
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Invalid timezone '" + timezone + "' (expected e.g. Europe/Lisbon or UTC).");
        }
    }

    public String name() { return name; }
    public String city() { return city; }
    public String country() { return country; }
    public String region() { return region; }
    public String timezone() { return timezone; }
    public Double latitude() { return latitude; }
    public Double longitude() { return longitude; }
}
