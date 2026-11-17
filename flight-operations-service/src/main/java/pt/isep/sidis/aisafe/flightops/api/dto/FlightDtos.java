package pt.isep.sidis.aisafe.flightops.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.time.LocalTime;

/** DTOs da API pública do Flight Ops (campos do monólito PSOFT; {@code routeID} passa a {@code routeId}). */
public final class FlightDtos {

    private FlightDtos() {}

    /** US212 — atribuir uma aeronave a uma rota numa data/hora. */
    public record CreateFlightRequest(@NotBlank String aircraftRegistration, @NotBlank String routeId,
                                      @NotNull LocalDate date, @NotNull LocalTime time) {}

    public record UpdateFlightStatusRequest(@jakarta.validation.constraints.NotBlank String status) {}
}
