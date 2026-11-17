package pt.isep.sidis.aisafe.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Value Object — identidade do agregado SystemUser.
 * É uma chave natural (como o código IATA ou a matrícula noutros componentes): todas as réplicas
 * identificam o mesmo utilizador da mesma forma, sem colisões de IDs gerados localmente.
 */
@Embeddable
public class Username implements Serializable {

    private static final Pattern FORMAT = Pattern.compile("^[a-z0-9._-]{3,30}$");

    @Column(name = "username", length = 30)
    private String value;

    protected Username() {} // JPA

    public Username(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Username is required.");
        }
        String normalized = value.trim().toLowerCase();
        if (!FORMAT.matcher(normalized).matches()) {
            throw new IllegalArgumentException(
                    "Invalid username: must have 3-30 characters (letters, digits, '.', '_' or '-').");
        }
        this.value = normalized;
    }

    public String value() { return value; }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof Username other && value.equals(other.value));
    }

    @Override
    public int hashCode() { return Objects.hash(value); }

    @Override
    public String toString() { return value; }
}
