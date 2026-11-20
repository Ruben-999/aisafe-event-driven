package pt.isep.sidis.aisafe.airports.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AirportDetailsDto;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AirportGroupDto;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AirportRouteCountDto;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AirportSummaryDto;
import pt.isep.sidis.aisafe.airports.application.Aggregated;
import pt.isep.sidis.aisafe.airports.application.AirportQueryService;
import pt.isep.sidis.aisafe.airports.application.AirportStatsService;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

/**
 * Leituras de aeroportos (lado de consulta do CQRS): servidas pela projeção em MongoDB desta instância, que todas as
 * instâncias montam a partir de todos os eventos. As escritas estão em {@link AirportCommandController}. Cabeçalho
 * {@code X-Projection-Version}: versão do aeroporto que esta instância já conhece (consistência eventual).
 */
@Tag(name = "Airports", description = "US106–US109, US106a, US207, US208, US210, US211")
@RestController
@ConditionalOnQuerySide
@RequestMapping("/api/v1/airports")
public class AirportController {

    private final AirportQueryService queries;
    private final AirportStatsService stats;

    public AirportController(AirportQueryService queries, AirportStatsService stats) {
        this.queries = queries;
        this.stats = stats;
    }

    @Operation(summary = "US108 — search airports by name, city and/or country")
    @GetMapping
    public ResponseEntity<CollectionModel<EntityModel<AirportSummaryDto>>> search(
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String country) {
        Aggregated<List<AirportView>> result = queries.search(new AirportSearchCriteria(name, city, country));
        var items = result.value().stream().map(AirportController::toSummaryModel).toList();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(CollectionModel.of(items,
                linkTo(methodOn(AirportController.class).search(name, city, country)).withSelfRel()));
    }

    @Operation(summary = "US107 — airport details by IATA code")
    @GetMapping("/{iataCode}")
    public ResponseEntity<EntityModel<AirportDetailsDto>> get(@PathVariable String iataCode) {
        Aggregated<AirportView> result = queries.find(iataCode);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .header(ReplicaHeaders.PROJECTION_VERSION, String.valueOf(result.value().version()))
                .body(toModel(result.value()));
    }

    @Operation(summary = "US210 — airports ranked by number of routes (local projection of routes.route.*); optional ?limit=")
    @GetMapping("/statistics/busiest")
    public ResponseEntity<List<AirportRouteCountDto>> busiest(@RequestParam(required = false) Integer limit) {
        var result = stats.busiest(limit);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value().stream()
                .map(b -> new AirportRouteCountDto(b.iataCode(), b.name(), b.routeCount())).toList());
    }

    @Operation(summary = "US211 — airports grouped by region or country (?by=region|country)")
    @GetMapping("/grouped")
    public ResponseEntity<List<AirportGroupDto>> grouped(@RequestParam String by) {
        var result = stats.grouped(by);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value().stream()
                .map(g -> new AirportGroupDto(g.groupKey(), g.airports().size(),
                        g.airports().stream().map(AirportSummaryDto::of).toList())).toList());
    }

    static EntityModel<AirportDetailsDto> toModel(AirportView v) {
        String code = v.iataCode();
        return EntityModel.of(AirportDetailsDto.of(v),
                linkTo(methodOn(AirportController.class).get(code)).withSelfRel(),
                linkTo(methodOn(AirportCommandController.class).updateStatus(code, null)).withRel("update-status"),
                linkTo(methodOn(AirportCommandController.class).certify(code, null)).withRel("add-certification"),
                linkTo(methodOn(AirportCommandController.class).addFacility(code, null)).withRel("add-facility"),
                linkTo(methodOn(AirportCommandController.class).addPhoto(code, null)).withRel("add-photo"),
                linkTo(methodOn(AirportCommandController.class).updateDetails(code, null)).withRel("update-details"),
                linkTo(methodOn(AirportController.class).search(null, null, null)).withRel("search"));
    }

    static EntityModel<AirportSummaryDto> toSummaryModel(AirportView v) {
        return EntityModel.of(AirportSummaryDto.of(v), linkTo(methodOn(AirportController.class).get(v.iataCode())).withSelfRel());
    }
}
