package pt.isep.sidis.aisafe.routes.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.routes.api.dto.RouteDtos.RouteDto;
import pt.isep.sidis.aisafe.routes.application.*;
import pt.isep.sidis.aisafe.routes.application.network.Itinerary;
import pt.isep.sidis.aisafe.routes.application.network.RouteNetworkService;
import pt.isep.sidis.aisafe.routes.application.network.RouteNetworkService.AirportRouteCount;
import pt.isep.sidis.aisafe.routes.application.network.RouteNetworkService.NetworkDistance;
import pt.isep.sidis.aisafe.routes.domain.RouteSearchCriteria;

import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

@Tag(name = "Flight routes", description = "US110–US114, US209, US214–US216")
/**
 * Leituras de rotas (lado de consulta do CQRS): servidas pelas projeções em MongoDB desta instância (rotas, catálogo de
 * aeroportos e voos), que todas as instâncias montam a partir de todos os eventos. As escritas estão em
 * {@link RouteCommandController}. Cabeçalho {@code X-Projection-Version}: versão da rota que esta instância já conhece.
 */
@RestController
@ConditionalOnQuerySide
@RequestMapping("/api/v1/routes")
public class RouteController {

    private final RouteQueryService queries;
    private final RouteNetworkService network;

    public RouteController(RouteQueryService queries, RouteNetworkService network) {
        this.queries = queries;
        this.network = network;
    }

    @Operation(summary = "US113 — route details by id")
    @GetMapping("/{id}")
    public ResponseEntity<EntityModel<RouteDto>> get(@PathVariable String id) {
        Aggregated<RouteView> result = queries.find(id);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .header(ReplicaHeaders.PROJECTION_VERSION, String.valueOf(result.value().version()))
                .body(toModel(result.value(), null));
    }

    @Operation(summary = "US111 — route change history")
    @GetMapping("/{id}/history")
    public ResponseEntity<List<HistoryView>> history(@PathVariable String id) {
        Aggregated<List<HistoryView>> result = queries.history(id);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "US114 — search routes by origin, destination or both")
    @GetMapping("/search")
    public ResponseEntity<CollectionModel<EntityModel<RouteDto>>> search(@RequestParam(required = false) String origin,
                                                                       @RequestParam(required = false) String destination) {
        return collection(queries.search(RouteSearchCriteria.between(origin, destination)),
                linkTo(methodOn(RouteController.class).search(origin, destination)).withSelfRel());
    }

    @Operation(summary = "US209 — routes departing from or arriving at an airport")
    @GetMapping("/by-airport/{iataCode}")
    public ResponseEntity<CollectionModel<EntityModel<RouteDto>>> byAirport(@PathVariable String iataCode) {
        return collection(network.byAirport(iataCode),
                linkTo(methodOn(RouteController.class).byAirport(iataCode)).withSelfRel());
    }

    @Operation(summary = "US214 — active routes sorted by popularity (local projection of flightops.flight.*) or distance")
    @GetMapping("/active")
    public ResponseEntity<List<RouteDto>> active(@RequestParam(defaultValue = "popularity") String sortBy) {
        var result = network.activeRoutes(sortBy);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .body(result.value().stream().map(u -> RouteDto.of(u.route(), u.usageCount())).toList());
    }

    @Operation(summary = "US215 — total distance of the active route network")
    @GetMapping("/network/total-distance")
    public ResponseEntity<NetworkDistance> totalDistance() {
        var result = network.totalDistance();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "US216 — alternative routes (fewest stops) between two airports")
    @GetMapping("/alternatives")
    public ResponseEntity<List<Itinerary>> alternatives(@RequestParam String origin, @RequestParam String destination) {
        var result = network.alternatives(origin, destination);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "Active routes an aircraft with this range/capacity can fly (the Aircraft keeps its own projection for US203)")
    @GetMapping("/compatible")
    public ResponseEntity<List<RouteView>> compatible(@RequestParam double range, @RequestParam int capacity) {
        var result = network.compatible(range, capacity);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "Number of routes per airport (the Airports keeps its own projection for US210)")
    @GetMapping("/stats/by-airport")
    public ResponseEntity<List<AirportRouteCount>> countsByAirport() {
        var result = network.countsByAirport();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    private static ResponseEntity<CollectionModel<EntityModel<RouteDto>>> collection(Aggregated<List<RouteView>> result,
                                                                                   org.springframework.hateoas.Link self) {
        var items = result.value().stream()
                .map(v -> EntityModel.of(RouteDto.of(v), linkTo(methodOn(RouteController.class).get(v.id())).withSelfRel()))
                .toList();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(CollectionModel.of(items, self));
    }

    static EntityModel<RouteDto> toModel(RouteView v, Long usageCount) {
        String id = v.id();
        return EntityModel.of(RouteDto.of(v, usageCount),
                linkTo(methodOn(RouteController.class).get(id)).withSelfRel(),
                linkTo(methodOn(RouteController.class).history(id)).withRel("history"),
                linkTo(methodOn(RouteCommandController.class).update(id, null)).withRel("update"),
                linkTo(methodOn(RouteController.class).byAirport(v.originIata())).withRel("origin-routes"),
                linkTo(methodOn(RouteController.class).byAirport(v.destinationIata())).withRel("destination-routes"));
    }
}
