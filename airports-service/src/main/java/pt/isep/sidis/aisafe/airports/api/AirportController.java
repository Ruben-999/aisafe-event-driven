package pt.isep.sidis.aisafe.airports.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AddCertificationRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AirportDetailsDto;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AirportGroupDto;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AirportRouteCountDto;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AirportSummaryDto;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.FacilityRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.PhotoRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.RegisterAirportRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.UpdateAirportDetailsRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.UpdateAirportStatusRequest;
import pt.isep.sidis.aisafe.airports.application.Aggregated;
import pt.isep.sidis.aisafe.airports.application.AirportCommand;
import pt.isep.sidis.aisafe.airports.application.AirportCommandService;
import pt.isep.sidis.aisafe.airports.application.AirportQueryService;
import pt.isep.sidis.aisafe.airports.application.AirportStatsService;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.airports.domain.AirportSearchCriteria;
import pt.isep.sidis.aisafe.airports.domain.Facility;
import pt.isep.sidis.aisafe.airports.domain.Photo;
import pt.isep.sidis.aisafe.airports.domain.Runway;

import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

@Tag(name = "Airports", description = "US106–US109, US106a, US207, US208, US210, US211")
@RestController
@RequestMapping("/api/v1/airports")
public class AirportController {

    private final AirportCommandService commands;
    private final AirportQueryService queries;
    private final AirportStatsService stats;

    public AirportController(AirportCommandService commands, AirportQueryService queries, AirportStatsService stats) {
        this.commands = commands;
        this.queries = queries;
        this.stats = stats;
    }

    @Operation(summary = "US106/US207 — register an airport (stored on the replica that receives the request)")
    @PostMapping
    public ResponseEntity<EntityModel<AirportDetailsDto>> register(@Valid @RequestBody RegisterAirportRequest req) {
        Aggregated<AirportView> result = commands.register(new AirportCommandService.RegisterAirport(
                req.iataCode(), req.name(), req.city(), req.country(), req.region(), req.timezone(),
                req.latitude(), req.longitude(),
                req.runways().stream().map(r -> new Runway(r.name(), r.length(), r.orientation())).toList(),
                req.facilities() == null ? null : req.facilities().stream()
                        .map(f -> new Facility(f.type(), f.identifier(), f.description())).toList(),
                req.photos() == null ? null : req.photos().stream().map(p -> new Photo(p.url(), p.caption())).toList()));
        EntityModel<AirportDetailsDto> body = toModel(result.value());
        var builder = ResponseEntity.status(HttpStatus.CREATED).location(body.getRequiredLink("self").toUri());
        if (result.partial()) builder.header("X-Uniqueness-Check", "partial");
        return ReplicaHeaders.apply(builder, result).body(body);
    }

    @Operation(summary = "US108 — search airports by name, city and/or country (all shards)")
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

    @Operation(summary = "US107 — airport details by IATA code (forwarded to peers if not stored here)")
    @GetMapping("/{iataCode}")
    public ResponseEntity<EntityModel<AirportDetailsDto>> get(@PathVariable String iataCode) {
        Aggregated<AirportView> result = queries.find(iataCode);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(toModel(result.value()));
    }

    @Operation(summary = "US106a — certify an aircraft model for this airport (model validated with Aircraft)")
    @PostMapping("/{iataCode}/certifications")
    public ResponseEntity<EntityModel<AirportDetailsDto>> certify(@PathVariable String iataCode,
                                                                  @Valid @RequestBody AddCertificationRequest req) {
        return executed(commands.execute(iataCode, AirportCommand.certify(req.manufacturer(), req.modelName())));
    }

    @Operation(summary = "US109 — update operational status (OPERATIONAL, CLOSED, UNDER_MAINTENANCE)")
    @PatchMapping("/{iataCode}/status")
    public ResponseEntity<EntityModel<AirportDetailsDto>> updateStatus(@PathVariable String iataCode,
                                                                       @Valid @RequestBody UpdateAirportStatusRequest req) {
        return executed(commands.execute(iataCode, AirportCommand.changeStatus(req.state())));
    }

    @Operation(summary = "US207 — add a facility (terminal, gate, service)")
    @PostMapping("/{iataCode}/facilities")
    public ResponseEntity<EntityModel<AirportDetailsDto>> addFacility(@PathVariable String iataCode,
                                                                      @Valid @RequestBody FacilityRequest req) {
        return executed(commands.execute(iataCode, AirportCommand.addFacility(req.type(), req.identifier(), req.description())));
    }

    @Operation(summary = "US207 — add a photo")
    @PostMapping("/{iataCode}/photos")
    public ResponseEntity<EntityModel<AirportDetailsDto>> addPhoto(@PathVariable String iataCode,
                                                                   @Valid @RequestBody PhotoRequest req) {
        return executed(commands.execute(iataCode, AirportCommand.addPhoto(req.url(), req.caption())));
    }

    @Operation(summary = "US208 — update operating hours and/or contacts")
    @PatchMapping("/{iataCode}/details")
    public ResponseEntity<EntityModel<AirportDetailsDto>> updateDetails(@PathVariable String iataCode,
                                                                        @Valid @RequestBody UpdateAirportDetailsRequest req) {
        var hours = req.operatingHours() == null ? null : new AirportView.HoursView(
                req.operatingHours().operates24Hours(), req.operatingHours().opens(), req.operatingHours().closes());
        var contacts = req.contacts() == null ? null : req.contacts().stream()
                .map(c -> new AirportView.ContactView(c.type(), c.value(), c.description())).toList();
        return executed(commands.execute(iataCode, AirportCommand.updateDetails(hours, contacts)));
    }

    @Operation(summary = "US210 — airports ranked by number of routes (uses Routes); optional ?limit=")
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

    private static ResponseEntity<EntityModel<AirportDetailsDto>> executed(Aggregated<AirportView> result) {
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(toModel(result.value()));
    }

    static EntityModel<AirportDetailsDto> toModel(AirportView v) {
        String code = v.iataCode();
        return EntityModel.of(AirportDetailsDto.of(v),
                linkTo(methodOn(AirportController.class).get(code)).withSelfRel(),
                linkTo(methodOn(AirportController.class).updateStatus(code, null)).withRel("update-status"),
                linkTo(methodOn(AirportController.class).certify(code, null)).withRel("add-certification"),
                linkTo(methodOn(AirportController.class).addFacility(code, null)).withRel("add-facility"),
                linkTo(methodOn(AirportController.class).addPhoto(code, null)).withRel("add-photo"),
                linkTo(methodOn(AirportController.class).updateDetails(code, null)).withRel("update-details"),
                linkTo(methodOn(AirportController.class).search(null, null, null)).withRel("search"));
    }

    static EntityModel<AirportSummaryDto> toSummaryModel(AirportView v) {
        return EntityModel.of(AirportSummaryDto.of(v), linkTo(methodOn(AirportController.class).get(v.iataCode())).withSelfRel());
    }
}
