package pt.isep.sidis.aisafe.routes.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import pt.isep.sidis.aisafe.routes.domain.RouteHistory;

import java.time.Instant;

/** Entrada do histórico de uma rota (US111). Como no monólito, os campos não alterados (null) não aparecem no JSON. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HistoryView(Instant changedAt, String description,
                          Double previousMinimumRangeKm, Integer previousMinimumCapacity,
                          Integer previousEstimatedFlightTimeMinutes, String previousStatus,
                          Double newMinimumRangeKm, Integer newMinimumCapacity,
                          Integer newEstimatedFlightTimeMinutes, String newStatus) {

    public static HistoryView of(RouteHistory h) {
        return new HistoryView(h.changedAt(), h.description(), h.previousMinRangeKm(), h.previousMinCapacity(),
                h.previousEstimatedFlightTimeMinutes(), h.previousStatus(), h.newMinRangeKm(), h.newMinCapacity(),
                h.newEstimatedFlightTimeMinutes(), h.newStatus());
    }
}
