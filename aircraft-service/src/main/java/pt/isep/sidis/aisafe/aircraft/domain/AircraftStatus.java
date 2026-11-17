package pt.isep.sidis.aisafe.aircraft.domain;

import java.util.Arrays;
import java.util.stream.Collectors;

/** Estado operacional de uma aeronave (US102, US105, US205). */
public enum AircraftStatus {
    AVAILABLE, IN_FLIGHT, UNDER_MAINTENANCE, INACTIVE;

    public static AircraftStatus parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Aircraft status is required. " + allowed());
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid aircraft status '" + value + "'. " + allowed());
        }
    }

    /** Só uma aeronave disponível pode ser atribuída a voos (regra usada pelo Flight Ops). */
    public boolean isAssignable() {
        return this == AVAILABLE;
    }

    private static String allowed() {
        return "Must be one of: " + Arrays.stream(values()).map(Enum::name).collect(Collectors.joining(", ")) + ".";
    }
}
