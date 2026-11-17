package pt.isep.sidis.aisafe.maintenance.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.Link;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.maintenance.api.dto.MaintenanceDtos.CategorizeRequest;
import pt.isep.sidis.aisafe.maintenance.api.dto.MaintenanceDtos.CompleteRecordRequest;
import pt.isep.sidis.aisafe.maintenance.api.dto.MaintenanceDtos.CreateRecordRequest;
import pt.isep.sidis.aisafe.maintenance.application.*;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.AlertReport;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.CostReport;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.MaintenanceHours;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.TurnaroundItem;
import pt.isep.sidis.aisafe.maintenance.domain.ComponentCategory;
import pt.isep.sidis.aisafe.maintenance.domain.RecordSearchCriteria;
import pt.isep.sidis.aisafe.maintenance.domain.RecordStatus;
import pt.isep.sidis.aisafe.maintenance.infrastructure.remote.OtherComponentsClient;

import java.time.LocalDate;
import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

@Tag(name = "Maintenance records", description = "US115a, US116, US117, US119, US217–US222")
@RestController
@RequestMapping("/api/maintenance-records")
public class MaintenanceRecordController {

    static final String SAGA_HEADER = "X-Aircraft-Status-Action";

    private final RecordCommandService commands;
    private final RecordQueryService queries;
    private final ReportService reports;
    private final OtherComponentsClient others;

    public MaintenanceRecordController(RecordCommandService commands, RecordQueryService queries, ReportService reports,
                                       OtherComponentsClient others) {
        this.commands = commands;
        this.queries = queries;
        this.reports = reports;
        this.others = others;
    }

    @Operation(summary = "US115a — open a maintenance record (Saga: also sets the aircraft UNDER_MAINTENANCE in Aircraft)")
    @PostMapping
    public ResponseEntity<EntityModel<RecordView>> open(@Valid @RequestBody CreateRecordRequest req) {
        CommandResult result = commands.open(new RecordCommandService.OpenRecord(req.aircraftRegistration(),
                req.templateId(), req.description(), req.startDate(), req.expectedDurationMinutes(), req.componentCategory()));
        EntityModel<RecordView> body = toModel(result.record());
        return ResponseEntity.status(HttpStatus.CREATED).location(body.getRequiredLink("self").toUri())
                .header(SAGA_HEADER, result.aircraftStatusAction())
                .header(ReplicaHeaders.SERVED_BY, result.record().homeReplica())
                .body(body);
    }

    @Operation(summary = "Maintenance record by id (forwarded to peers if not stored here)")
    @GetMapping("/{id}")
    public ResponseEntity<EntityModel<RecordView>> get(@PathVariable String id) {
        Aggregated<RecordView> result = queries.find(id);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).eTag("\"" + result.value().version() + "\"")
                .body(toModel(result.value()));
    }

    @Operation(summary = "US119 — complete (If-Match: version; Saga: releases the aircraft if nothing else is ongoing)")
    @PatchMapping("/{id}/complete")
    public ResponseEntity<EntityModel<RecordView>> complete(@PathVariable String id,
                                                            @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                                            @Valid @RequestBody CompleteRecordRequest req) {
        var result = commands.execute(id, RecordCommand.complete(req.notes(), req.cost(), req.actualDurationMinutes(),
                parseVersion(ifMatch)));
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .header(SAGA_HEADER, result.value().aircraftStatusAction())
                .body(toModel(result.value().record()));
    }

    @Operation(summary = "US217 — categorize the maintenance component (optional If-Match: version)")
    @PatchMapping("/{id}/component")
    public ResponseEntity<EntityModel<RecordView>> categorize(@PathVariable String id,
                                                              @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                                              @Valid @RequestBody CategorizeRequest req) {
        var result = commands.execute(id, RecordCommand.categorize(req.componentCategory(),
                ifMatch == null ? null : parseVersion(ifMatch)));
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(toModel(result.value().record()));
    }

    @Operation(summary = "US116 — all maintenance records of an aircraft (all shards)")
    @GetMapping("/aircraft/{registration}")
    public ResponseEntity<CollectionModel<EntityModel<RecordView>>> byAircraft(@PathVariable String registration) {
        try {
            if (others.findAircraft(registration).isEmpty()) {
                throw new UnknownAircraftException(registration);
            }
        } catch (DependencyUnavailableException e) {
            // Leitura: sem o Aircraft responde-se na mesma com os registos encontrados (disponibilidade).
        }
        return collection(queries.search(RecordSearchCriteria.ofAircraft(registration)),
                linkTo(methodOn(MaintenanceRecordController.class).byAircraft(registration)).withSelfRel());
    }

    @Operation(summary = "US218 — search by aircraft, component, status and/or start-date range (all shards)")
    @GetMapping("/search")
    public ResponseEntity<CollectionModel<EntityModel<RecordView>>> search(
            @RequestParam(required = false) String aircraft,
            @RequestParam(required = false) String component,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var criteria = new RecordSearchCriteria(aircraft,
                component == null || component.isBlank() ? null : ComponentCategory.parse(component),
                status == null || status.isBlank() ? null : RecordStatus.parse(status), from, to);
        return collection(queries.search(criteria),
                linkTo(methodOn(MaintenanceRecordController.class).search(aircraft, component, status, from, to)).withSelfRel());
    }

    @Operation(summary = "US219 — ongoing maintenance across the fleet (all shards)")
    @GetMapping("/ongoing")
    public ResponseEntity<CollectionModel<EntityModel<RecordView>>> ongoing() {
        return collection(queries.search(RecordSearchCriteria.withStatus(RecordStatus.ONGOING)),
                linkTo(methodOn(MaintenanceRecordController.class).ongoing()).withSelfRel());
    }

    @Operation(summary = "US117 — total maintenance hours of the fleet (all shards)")
    @GetMapping("/fleet/maintenance-hours")
    public ResponseEntity<MaintenanceHours> maintenanceHours() {
        var result = reports.maintenanceHours();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "US220 — maintenance costs per aircraft or per model (?type=AIRCRAFT|MODEL)")
    @GetMapping("/reports/costs")
    public ResponseEntity<CostReport> costs(@RequestParam String type) {
        var result = reports.costs(type);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "US221 — average maintenance turnaround time per aircraft model")
    @GetMapping("/reports/turnaround-time")
    public ResponseEntity<List<TurnaroundItem>> turnaround() {
        var result = reports.turnaround();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "US222 — aircraft due for scheduled maintenance (computed now: fleet from Aircraft, flight hours from Flight Ops)")
    @GetMapping("/alerts")
    public ResponseEntity<AlertReport> alerts() {
        var result = reports.alerts();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    private static Long parseVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new IllegalArgumentException("The record version is required in the If-Match header (e.g. If-Match: \"0\").");
        }
        try {
            return Long.parseLong(ifMatch.replace("W/", "").replace("\"", "").trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid If-Match header: " + ifMatch);
        }
    }

    private static ResponseEntity<CollectionModel<EntityModel<RecordView>>> collection(Aggregated<List<RecordView>> result, Link self) {
        var items = result.value().stream().map(MaintenanceRecordController::toModel).toList();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(CollectionModel.of(items, self));
    }

    static EntityModel<RecordView> toModel(RecordView v) {
        return EntityModel.of(v,
                linkTo(methodOn(MaintenanceRecordController.class).get(v.id())).withSelfRel(),
                linkTo(methodOn(MaintenanceRecordController.class).byAircraft(v.aircraftRegistration())).withRel("aircraft-records"),
                linkTo(methodOn(MaintenanceTemplateController.class).get(v.templateId())).withRel("template"));
    }
}
