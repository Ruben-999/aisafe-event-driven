package pt.isep.sidis.aisafe.maintenance.api.dto;

import jakarta.validation.constraints.*;

import java.time.LocalDate;
import java.util.List;

/** DTOs da API pública do Maintenance (campos do monólito PSOFT, com os acrescentos documentados no README). */
public final class MaintenanceDtos {

    private MaintenanceDtos() {}

    /** US115a — abrir um registo de manutenção (Saga: põe a aeronave UNDER_MAINTENANCE no Aircraft). */
    public record CreateRecordRequest(
            @NotBlank String aircraftRegistration,
            @NotBlank String templateId,
            @NotBlank String description,
            @NotNull LocalDate startDate,
            @NotNull @Positive Integer expectedDurationMinutes,
            @NotBlank String componentCategory) {}

    /** US119 — concluir (versão no cabeçalho If-Match). {@code cost} e {@code actualDurationMinutes} são opcionais. */
    public record CompleteRecordRequest(@NotBlank String notes, @PositiveOrZero Double cost,
                                        @Positive Integer actualDurationMinutes) {}

    /** US217 — (re)classificar o componente. */
    public record CategorizeRequest(@NotBlank String componentCategory) {}

    /** US115 — criar template. Pelo menos um de {@code flightHours} / {@code calendarDays}. */
    public record CreateTemplateRequest(
            @NotBlank String templateName,
            @NotBlank String templateType,
            @Positive Integer flightHours,
            @Positive Integer calendarDays,
            @NotEmpty List<@NotBlank String> checklist,
            @NotEmpty List<@NotBlank String> applicableModels) {}
}
