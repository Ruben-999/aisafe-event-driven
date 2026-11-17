package pt.isep.sidis.aisafe.routes.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.hateoas.server.core.Relation;
import pt.isep.sidis.aisafe.routes.application.RouteView;

/** DTOs da API pública do Routes. Os nomes dos campos são os do contrato (docs/Contratos-API.md). */
public final class RouteDtos {

    private RouteDtos() {}

    /** US110 — criar rota. */
    public record CreateRouteRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z]{3}", message = "must be exactly 3 letters") String originIata,
            @NotBlank @Pattern(regexp = "[A-Za-z]{3}", message = "must be exactly 3 letters") String destinationIata,
            @NotNull @Positive Integer estimatedFlightTimeMinutes,
            @NotNull @Positive Double minimumRangeKm,
            @NotNull @Positive Integer minimumCapacity) {}

    /** US112 — atualização parcial e/ou ativar/desativar ({@code status}: ACTIVE | INACTIVE). null = não alterar. */
    public record UpdateRouteRequest(@Positive Double minimumRangeKm, @Positive Integer minimumCapacity,
                                     @Positive Integer estimatedFlightTimeMinutes, String status) {}

    /**
     * Rota (US110, US112, US113, US114, US209, US214). {@code storedOn} = réplica dona (shard), torna visível o
     * reencaminhamento; {@code usageCount} = nº de voos agendados (só em US214 por popularidade).
     */
    @Relation(collectionRelation = "routes", itemRelation = "route")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RouteDto(String id, String originIata, String destinationIata, Double distanceKm,
                           Integer estimatedFlightTimeMinutes, Double minimumRangeKm, Integer minimumCapacity,
                           String status, Long usageCount, Long version, String storedOn) {

        public static RouteDto of(RouteView v) {
            return of(v, null);
        }

        public static RouteDto of(RouteView v, Long usageCount) {
            return new RouteDto(v.id(), v.originIata(), v.destinationIata(), v.distanceKm(),
                    v.estimatedFlightTimeMinutes(), v.minimumRangeKm(), v.minimumCapacity(), v.status(), usageCount,
                    v.version(), v.homeReplica());
        }
    }
}
