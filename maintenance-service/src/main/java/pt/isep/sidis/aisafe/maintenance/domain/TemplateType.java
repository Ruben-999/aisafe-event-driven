package pt.isep.sidis.aisafe.maintenance.domain;

/** Tipo de template de manutenção (US115), como no monólito. */
public enum TemplateType {
    INSPECTION, SCHEDULED_MAINTENANCE, OVERHAUL, MODIFICATION;

    public static TemplateType parse(String value) {
        try {
            return TemplateType.valueOf(value == null ? "" : value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid template type '" + value
                    + "' (must be INSPECTION, SCHEDULED_MAINTENANCE, OVERHAUL or MODIFICATION).");
        }
    }
}
