package pt.isep.sidis.aisafe.airports.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

/**
 * Value Object — código IATA do aeroporto (3 letras, ex.: OPO). É a identidade do aeroporto e a chave de
 * partição (sharding): é igual em todas as réplicas e em todos os componentes que referem aeroportos.
 */
@Embeddable
public class IataCode implements Serializable {

    @Column(name = "iata_code", length = 3)
    private String code;

    protected IataCode() {} // JPA

    public IataCode(String code) {
        String normalized = code == null ? null : code.trim().toUpperCase();
        if (normalized == null || !normalized.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("IATA code must be exactly 3 letters, got: " + code);
        }
        this.code = normalized;
    }

    public String value() {
        return code;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof IataCode other && Objects.equals(code, other.code));
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(code);
    }

    @Override
    public String toString() {
        return code;
    }
}
