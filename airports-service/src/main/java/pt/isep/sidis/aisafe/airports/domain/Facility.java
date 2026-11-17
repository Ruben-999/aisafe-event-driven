package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.util.Objects;

/** Value Object — instalação do aeroporto (US207: terminal, porta, serviço). Igualdade por (tipo, identificador). */
@Embeddable
public class Facility {

    @Column(name = "facility_type")
    private String type;
    @Column(name = "facility_identifier")
    private String identifier;
    @Column(name = "facility_description")
    private String description;

    protected Facility() {} // JPA

    public Facility(String type, String identifier, String description) {
        if (type == null || type.isBlank()) throw new IllegalArgumentException("Facility type is required.");
        if (identifier == null || identifier.isBlank()) throw new IllegalArgumentException("Facility identifier is required.");
        this.type = type.trim().toUpperCase();
        this.identifier = identifier.trim();
        this.description = description;
    }

    public String type() { return type; }
    public String identifier() { return identifier; }
    public String description() { return description; }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof Facility that && Objects.equals(type, that.type)
                && Objects.equals(identifier, that.identifier));
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, identifier);
    }
}
