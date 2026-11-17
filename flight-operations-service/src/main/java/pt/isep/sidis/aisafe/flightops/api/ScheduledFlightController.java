package pt.isep.sidis.aisafe.flightops.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.flightops.api.dto.FlightDtos.CreateFlightRequest;
import pt.isep.sidis.aisafe.flightops.application.*;
import pt.isep.sidis.aisafe.flightops.application.FlightReferenceData;

import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

@Tag(name = "Scheduled flights", description = "US212, US213 and flight statistics for Aircraft, Routes and Maintenance")
@RestController
@ConditionalOnQuerySide
@RequestMapping("/api/v1/scheduled-flights")
public class ScheduledFlightController {

    private static final int MAX_PAGE_SIZE = 100;

    private final FlightQueryService queries;
    private final FlightStatsService stats;

    public ScheduledFlightController(FlightQueryService queries, FlightStatsService stats) {
        this.queries = queries;
        this.stats = stats;
    }

    @Operation(summary = "Scheduled flight by id (read model, flightops-qry)")
    @GetMapping("/{id}")
    public ResponseEntity<EntityModel<FlightView>> get(@PathVariable String id) {
        Aggregated<FlightView> result = queries.find(id);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).eTag("\"" + result.value().version() + "\"")
                .header(ReplicaHeaders.PROJECTION_VERSION, String.valueOf(result.value().version()))
                .body(toModel(result.value()));
    }

    @Operation(summary = "US213 — scheduled flights of an aircraft, by departure (paginated)")
    @GetMapping
    public ResponseEntity<PagedModel<EntityModel<FlightView>>> byAircraft(@RequestParam String aircraft,
                                                                          @RequestParam(defaultValue = "0") int page,
                                                                          @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("page must be ≥ 0 and size between 1 and " + MAX_PAGE_SIZE + ".");
        }
        String registration = aircraft.trim().toUpperCase();
        Aggregated<List<FlightView>> result = queries.byAircraft(registration);
        List<FlightView> all = result.value();
        int from = Math.min(page * size, all.size());
        var content = all.subList(from, Math.min(from + size, all.size())).stream()
                .map(ScheduledFlightController::toModel).toList();
        var metadata = new PagedModel.PageMetadata(size, page, all.size());
        var body = PagedModel.of(content, metadata,
                linkTo(methodOn(ScheduledFlightController.class).byAircraft(aircraft, page, size)).withSelfRel());
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(body);
    }

    @Operation(summary = "Contract (Aircraft US204/US206, Maintenance US222) — flights and flight minutes per aircraft, all shards")
    @GetMapping("/stats/by-aircraft")
    public ResponseEntity<List<FlightStats.ByAircraft>> statsByAircraft() {
        var result = stats.byAircraft();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "Contract (Routes US214) — number of flights per route, all shards")
    @GetMapping("/stats/by-route")
    public ResponseEntity<List<FlightStats.ByRoute>> statsByRoute() {
        var result = stats.byRoute();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    static EntityModel<FlightView> toModel(FlightView v) {
        return EntityModel.of(v,
                linkTo(methodOn(ScheduledFlightController.class).get(v.id())).withSelfRel(),
                linkTo(methodOn(ScheduledFlightController.class).byAircraft(v.aircraftRegistration(), 0, 20)).withRel("aircraft-flights"));
    }
}
