package pt.isep.sidis.aisafe.maintenance.domain;

import java.time.LocalDate;

/**
 * Filtros de pesquisa de registos (todos opcionais): matrícula (US116), componente e estado (US218/US219) e intervalo
 * de datas de início (US218 — "date range", que o monólito não tinha).
 */
public record RecordSearchCriteria(String aircraft, ComponentCategory component, RecordStatus status,
                                   LocalDate from, LocalDate to) {

    public RecordSearchCriteria {
        aircraft = aircraft == null || aircraft.isBlank() ? null : aircraft.trim().toUpperCase();
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("'from' must not be after 'to'.");
        }
    }

    public static RecordSearchCriteria all() {
        return new RecordSearchCriteria(null, null, null, null, null);
    }

    public static RecordSearchCriteria ofAircraft(String registration) {
        return new RecordSearchCriteria(registration, null, null, null, null);
    }

    public static RecordSearchCriteria withStatus(RecordStatus status) {
        return new RecordSearchCriteria(null, null, status, null, null);
    }
}
