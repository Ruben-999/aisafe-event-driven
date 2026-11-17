package pt.isep.sidis.aisafe.aircraft.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.Link;
import org.springframework.hateoas.PagedModel;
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
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.AircraftDto;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.AircraftStatusDto;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.CreateAircraftRequest;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.OperationalHoursDto;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.PageDto;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.UpdateStatusRequest;
import pt.isep.sidis.aisafe.aircraft.application.Aggregated;
import pt.isep.sidis.aisafe.aircraft.application.AircraftCommandService;
import pt.isep.sidis.aisafe.aircraft.application.AircraftQueryService;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;
import pt.isep.sidis.aisafe.aircraft.application.FleetReportService;
import pt.isep.sidis.aisafe.aircraft.application.RouteSummary;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftStatus;

import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

@Tag(name = "Aircraft", description = "US102–US105, US203, US205, US206")
@RestController
@RequestMapping("/api/v1/aircrafts")
public class AircraftController {

    static final int MAX_PAGE_SIZE = 100;

    private final AircraftCommandService commands;
    private final AircraftQueryService queries;
    private final FleetReportService reports;

    public AircraftController(AircraftCommandService commands, AircraftQueryService queries, FleetReportService reports) {
        this.commands = commands;
        this.queries = queries;
        this.reports = reports;
    }

    @Operation(summary = "US102 — register an aircraft (stored on the replica that receives the request)")
    @PostMapping
    public ResponseEntity<EntityModel<AircraftDto>> create(@Valid @RequestBody CreateAircraftRequest req) {
        Aggregated<AircraftView> result = commands.register(new AircraftCommandService.RegisterAircraft(
                req.registrationNumber(), req.modelName(), req.manufacturingDate(), req.seatingCapacity(), req.status()));
        EntityModel<AircraftDto> body = toModel(result.value());
        var builder = ResponseEntity.status(HttpStatus.CREATED).location(body.getRequiredLink("self").toUri());
        if (result.partial()) {
            // A matrícula não pôde ser confirmada em todos os shards (algum par em baixo).
            builder.header("X-Uniqueness-Check", "partial");
        }
        return ReplicaHeaders.apply(builder, result).body(body);
    }

    @Operation(summary = "US104 — search aircraft by model, status and/or manufacturing year (all shards, paginated)")
    @GetMapping
    public ResponseEntity<PagedModel<EntityModel<AircraftDto>>> search(
            @RequestParam(required = false) String model,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer year,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        checkPaging(page, size);
        Aggregated<List<AircraftView>> result = queries.search(AircraftSearchCriteria.of(model, status, year));
        List<AircraftView> all = result.value();
        int from = Math.min(page * size, all.size());
        int to = Math.min(from + size, all.size());
        var content = all.subList(from, to).stream().map(AircraftController::toModel).toList();
        var metadata = new PagedModel.PageMetadata(size, page, all.size());
        PagedModel<EntityModel<AircraftDto>> body = PagedModel.of(content, metadata,
                linkTo(methodOn(AircraftController.class).search(model, status, year, page, size)).withSelfRel());
        if (to < all.size()) {
            body.add(linkTo(methodOn(AircraftController.class).search(model, status, year, page + 1, size)).withRel("next"));
        }
        if (page > 0) {
            body.add(linkTo(methodOn(AircraftController.class).search(model, status, year, page - 1, size)).withRel("prev"));
        }
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(body);
    }

    @Operation(summary = "US103 — view an aircraft by registration (forwarded to peers if not stored here)")
    @GetMapping("/{registrationNumber}")
    public ResponseEntity<EntityModel<AircraftDto>> get(@PathVariable String registrationNumber) {
        Aggregated<AircraftView> result = queries.find(registrationNumber);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(toModel(result.value()));
    }

    @Operation(summary = "US205 — real-time aircraft status")
    @GetMapping("/{registrationNumber}/status")
    public ResponseEntity<AircraftStatusDto> getStatus(@PathVariable String registrationNumber) {
        Aggregated<AircraftView> result = queries.find(registrationNumber);
        AircraftView v = result.value();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(new AircraftStatusDto(v.registrationNumber(),
                v.status(), AircraftStatus.parse(v.status()).isAssignable(), v.version()));
    }

    @Operation(summary = "US105 — update operational status (forwarded to the owner replica if needed)")
    @PatchMapping("/{registrationNumber}/status")
    public ResponseEntity<EntityModel<AircraftDto>> updateStatus(@PathVariable String registrationNumber,
                                                                 @Valid @RequestBody UpdateStatusRequest req) {
        Aggregated<AircraftView> result = commands.changeStatus(registrationNumber, req.status(), req.version());
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(toModel(result.value()));
    }

    @Operation(summary = "US203 — routes compatible with this aircraft's range and seats (uses Routes)")
    @GetMapping("/{registrationNumber}/compatible-routes")
    public ResponseEntity<PageDto<RouteSummary>> compatibleRoutes(@PathVariable String registrationNumber,
                                                                  @RequestParam(defaultValue = "0") int page,
                                                                  @RequestParam(defaultValue = "20") int size) {
        checkPaging(page, size);
        var result = reports.compatibleRoutes(registrationNumber);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(PageDto.of(result.value(), page, size));
    }

    @Operation(summary = "US206 — total operational hours per aircraft (all shards + Flight Operations)")
    @GetMapping("/operational-hours")
    public ResponseEntity<PageDto<OperationalHoursDto>> operationalHours(@RequestParam(defaultValue = "0") int page,
                                                                         @RequestParam(defaultValue = "20") int size) {
        checkPaging(page, size);
        var result = reports.operationalHours();
        var rows = result.value().stream().map(h -> new OperationalHoursDto(h.registrationNumber(), h.modelName(),
                h.flights(), h.totalMinutes(), h.totalHours())).toList();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(PageDto.of(rows, page, size));
    }

    static EntityModel<AircraftDto> toModel(AircraftView v) {
        String reg = v.registrationNumber();
        return EntityModel.of(AircraftDto.of(v),
                linkTo(methodOn(AircraftController.class).get(reg)).withSelfRel(),
                linkTo(methodOn(AircraftController.class).getStatus(reg)).withRel("status"),
                linkTo(methodOn(AircraftController.class).compatibleRoutes(reg, 0, 20)).withRel("compatible-routes"),
                Link.of(linkTo(AircraftModelController.class).toUriComponentsBuilder()
                        .pathSegment(v.modelName()).toUriString()).withRel("aircraft-model"));
    }

    private static void checkPaging(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("page must be >= 0 and size between 1 and " + MAX_PAGE_SIZE + ".");
        }
    }
}
