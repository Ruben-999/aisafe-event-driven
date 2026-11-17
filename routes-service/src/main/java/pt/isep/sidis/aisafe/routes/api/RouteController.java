package pt.isep.sidis.aisafe.routes.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.routes.api.dto.RouteDtos.CreateRouteRequest;
import pt.isep.sidis.aisafe.routes.api.dto.RouteDtos.RouteDto;
import pt.isep.sidis.aisafe.routes.api.dto.RouteDtos.UpdateRouteRequest;
import pt.isep.sidis.aisafe.routes.application.*;
import pt.isep.sidis.aisafe.routes.application.network.Itinerary;
import pt.isep.sidis.aisafe.routes.application.network.RouteNetworkService;
import pt.isep.sidis.aisafe.routes.application.network.RouteNetworkService.AirportRouteCount;
import pt.isep.sidis.aisafe.routes.application.network.RouteNetworkService.NetworkDistance;
import pt.isep.sidis.aisafe.routes.domain.RouteSearchCriteria;

import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

@Tag(name = "Flight routes", description = "US110–US114, US209, US214–US216 e contratos para Aircraft (US203) e Airports (US210)")
@RestController
@RequestMapping("/api/v1/routes")
public class RouteController {

    private final RouteCommandService commands;
    private final RouteQueryService queries;
    private final RouteNetworkService network;

    public RouteController(RouteCommandService commands, RouteQueryService queries, RouteNetworkService network) {
        this.commands = commands;
        this.queries = queries;
        this.network = network;
    }

    @Operation(summary = "US110 — create a route (airports validated with Airports; stored on the replica that receives it)")
    @PostMapping
    public ResponseEntity<EntityModel<RouteDto>> create(@Valid @RequestBody CreateRouteRequest req) {
        Aggregated<RouteView> result = commands.create(new RouteCommandService.CreateRoute(req.originIata(),
                req.destinationIata(), req.estimatedFlightTimeMinutes(), req.minimumRangeKm(), req.minimumCapacity()));
        EntityModel<RouteDto> body = toModel(result.value(), null);
        var builder = ResponseEntity.status(HttpStatus.CREATED).location(body.getRequiredLink("self").toUri());
        if (result.partial()) builder.header("X-Uniqueness-Check", "partial");
        return ReplicaHeaders.apply(builder, result).body(body);
    }

    @Operation(summary = "US113 — route details by id (forwarded to peers if not stored here)")
    @GetMapping("/{id}")
    public ResponseEntity<EntityModel<RouteDto>> get(@PathVariable String id) {
        Aggregated<RouteView> result = queries.find(id);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(toModel(result.value(), null));
    }

    @Operation(summary = "US111 — route change history")
    @GetMapping("/{id}/history")
    public ResponseEntity<List<HistoryView>> history(@PathVariable String id) {
        Aggregated<List<HistoryView>> result = queries.history(id);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "US112 — update details and/or activate/deactivate (executed on the owner replica)")
    @PatchMapping("/{id}")
    public ResponseEntity<EntityModel<RouteDto>> update(@PathVariable String id, @Valid @RequestBody UpdateRouteRequest req) {
        Aggregated<RouteView> result = commands.update(id, new RouteUpdate(req.minimumRangeKm(), req.minimumCapacity(),
                req.estimatedFlightTimeMinutes(), req.status()));
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(toModel(result.value(), null));
    }

    @Operation(summary = "US114 — search routes by origin, destination or both (all shards)")
    @GetMapping("/search")
    public ResponseEntity<CollectionModel<EntityModel<RouteDto>>> search(@RequestParam(required = false) String origin,
                                                                       @RequestParam(required = false) String destination) {
        return collection(queries.search(RouteSearchCriteria.between(origin, destination)),
                linkTo(methodOn(RouteController.class).search(origin, destination)).withSelfRel());
    }

    @Operation(summary = "US209 — routes departing from or arriving at an airport (all shards)")
    @GetMapping("/by-airport/{iataCode}")
    public ResponseEntity<CollectionModel<EntityModel<RouteDto>>> byAirport(@PathVariable String iataCode) {
        return collection(network.byAirport(iataCode),
                linkTo(methodOn(RouteController.class).byAirport(iataCode)).withSelfRel());
    }

    @Operation(summary = "US214 — active routes sorted by popularity (uses Flight Ops) or distance")
    @GetMapping("/active")
    public ResponseEntity<List<RouteDto>> active(@RequestParam(defaultValue = "popularity") String sortBy) {
        var result = network.activeRoutes(sortBy);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .body(result.value().stream().map(u -> RouteDto.of(u.route(), u.usageCount())).toList());
    }

    @Operation(summary = "US215 — total distance of the active route network (all shards)")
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

    @Operation(summary = "Contract for Aircraft (US203) — active routes an aircraft with this range/capacity can fly")
    @GetMapping("/compatible")
    public ResponseEntity<List<RouteView>> compatible(@RequestParam double range, @RequestParam int capacity) {
        var result = network.compatible(range, capacity);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "Contract for Airports (US210) — number of routes per airport (origin + destination)")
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
                linkTo(methodOn(RouteController.class).update(id, null)).withRel("update"),
                linkTo(methodOn(RouteController.class).byAirport(v.originIata())).withRel("origin-routes"),
                linkTo(methodOn(RouteController.class).byAirport(v.destinationIata())).withRel("destination-routes"));
    }
}
