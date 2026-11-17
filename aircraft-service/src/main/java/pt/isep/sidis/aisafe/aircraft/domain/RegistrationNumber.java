package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Value Object — matrícula da aeronave (ex.: CS-TVA). É a identidade da aeronave e a chave de partição
 * (sharding): é igual em todas as réplicas, ao contrário de um id gerado pela BD.
 */
@Embeddable
public class RegistrationNumber implements Serializable {

    private static final Pattern FORMAT = Pattern.compile("^[A-Z]{1,3}-[A-Z0-9]{3,5}$");

    @Column(name = "registration_number", length = 12)
    private String number;

    protected RegistrationNumber() {} // JPA

    public RegistrationNumber(String number) {
        String normalized = number == null ? null : number.trim().toUpperCase();
        if (normalized == null || !FORMAT.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Invalid registration number '" + number
                    + "'. Expected format like 'CS-TVA' (1-3 letters, dash, 3-5 letters/digits).");
        }
        this.number = normalized;
    }

    public String value() {
        return number;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof RegistrationNumber other && Objects.equals(number, other.number));
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(number);
    }

    @Override
    public String toString() {
        return number;
    }
}
