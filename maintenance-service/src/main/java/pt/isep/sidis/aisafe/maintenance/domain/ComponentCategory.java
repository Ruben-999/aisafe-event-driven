package pt.isep.sidis.aisafe.maintenance.domain;

/** Componente da aeronave a que a manutenção diz respeito (US217), como no monólito. */
public enum ComponentCategory {
    ENGINE, AIRFRAME, AVIONICS, INTERIOR, EXTERIOR;

    public static ComponentCategory parse(String value) {
        try {
            return ComponentCategory.valueOf(value == null ? "" : value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid component category '" + value
                    + "' (must be ENGINE, AIRFRAME, AVIONICS, INTERIOR or EXTERIOR).");
        }
    }
}
