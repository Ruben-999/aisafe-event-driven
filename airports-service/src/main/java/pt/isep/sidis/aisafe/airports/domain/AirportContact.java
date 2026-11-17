package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Value Object — contacto do aeroporto (US208): tipo (PHONE, EMAIL...), valor e descrição. */
@Embeddable
public class AirportContact {

    @Column(name = "contact_type")
    private String type;
    @Column(name = "contact_value")
    private String value;
    @Column(name = "contact_description")
    private String description;

    protected AirportContact() {} // JPA

    public AirportContact(String type, String value, String description) {
        if (type == null || type.isBlank()) throw new IllegalArgumentException("Contact type is required.");
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Contact value is required.");
        this.type = type.trim().toUpperCase();
        this.value = value.trim();
        this.description = description;
    }

    public String type() { return type; }
    public String value() { return value; }
    public String description() { return description; }
}
