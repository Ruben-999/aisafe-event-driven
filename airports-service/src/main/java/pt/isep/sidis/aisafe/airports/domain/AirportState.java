package pt.isep.sidis.aisafe.airports.domain;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Estado operacional de um aeroporto (US109), com as transições permitidas do monólito:
 * qualquer estado pode passar a qualquer outro, mas não a si próprio.
 */
public enum AirportState {
    OPERATIONAL, CLOSED, UNDER_MAINTENANCE;

    public boolean canTransitionTo(AirportState target) {
        return target != null && target != this;
    }

    /** Só aeroportos operacionais podem ser origem/destino de rotas e voos (usado por Routes e Flight Ops). */
    public boolean acceptsTraffic() {
        return this == OPERATIONAL;
    }

    public static AirportState parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Airport state is required. " + allowed());
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid airport state '" + value + "'. " + allowed());
        }
    }

    private static String allowed() {
        return "Must be one of: " + Arrays.stream(values()).map(Enum::name).collect(Collectors.joining(", ")) + ".";
    }
}
