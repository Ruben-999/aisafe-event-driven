package pt.isep.sidis.aisafe.aircraft.domain;

import java.util.Arrays;

/** Fabricantes aceites (os mesmos do monólito PSOFT: ManufacturerConfig). */
public enum Manufacturer {
    AIRBUS("Airbus"),
    BOEING("Boeing"),
    EMBRAER("Embraer");

    private final String displayName;

    Manufacturer(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    /** Aceita o nome sem diferenciar maiúsculas ("airbus", "Airbus", "AIRBUS"). */
    public static Manufacturer fromName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Manufacturer is required.");
        }
        String trimmed = name.trim();
        return Arrays.stream(values())
                .filter(m -> m.displayName.equalsIgnoreCase(trimmed) || m.name().equalsIgnoreCase(trimmed))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Invalid manufacturer '" + name + "'. Must be one of: Airbus, Boeing, Embraer."));
    }
}
