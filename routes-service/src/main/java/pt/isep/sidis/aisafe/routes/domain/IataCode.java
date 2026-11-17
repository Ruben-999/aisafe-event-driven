package pt.isep.sidis.aisafe.routes.domain;

import java.util.Objects;

/**
 * Value Object — código IATA de um aeroporto (3 letras). Os aeroportos pertencem ao componente Airports: aqui só
 * se guarda a sua identidade (referência por identidade entre bounded contexts, sem cópia do agregado).
 */
public final class IataCode {

    private final String code;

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
        return this == o || (o instanceof IataCode other && code.equals(other.code));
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
