package pt.isep.sidis.aisafe.maintenance.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.Link;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.maintenance.application.*;
import pt.isep.sidis.aisafe.maintenance.application.RecordQueryService.HistoryEntry;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.AlertReport;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.CostReport;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.MaintenanceHours;
import pt.isep.sidis.aisafe.maintenance.application.ReportService.TurnaroundItem;
import pt.isep.sidis.aisafe.maintenance.domain.ComponentCategory;
import pt.isep.sidis.aisafe.maintenance.domain.RecordSearchCriteria;
import pt.isep.sidis.aisafe.maintenance.domain.RecordStatus;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

/**
 * Leituras de registos de manutenção (lado de consulta): projeções em MongoDB desta instância, incluindo o
 * <b>histórico</b> de eventos de um registo e o seu estado num instante passado (Event Sourcing). As escritas estão em
 * {@link MaintenanceRecordCommandController}.
 */
@Tag(name = "Maintenance records", description = "US115a, US116-US119, US217-US222")
@RestController
@ConditionalOnQuerySide
@RequestMapping("/api/v1/maintenance-records")
public class MaintenanceRecordController {

    private final RecordQueryService queries;
    private final ReportService reports;

    public MaintenanceRecordController(RecordQueryService queries, ReportService reports) {
        this.queries = queries;
        this.reports = reports;
    }

    @Operation(summary = "Maintenance record by id; ?at=<ISO instant> returns its state at that moment (event sourcing)")
    @GetMapping("/{id}")
    public ResponseEntity<EntityModel<RecordView>> get(@PathVariable String id,
                                                       @RequestParam(required = false) Instant at) {
        Aggregated<RecordView> result = at == null ? queries.find(id) : queries.findAt(id, at);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .eTag("\"" + result.value().version() + "\"")
                .header(ReplicaHeaders.PROJECTION_VERSION, String.valueOf(result.value().version()))
                .body(toModel(result.value()));
    }

    @Operation(summary = "Full event history of a maintenance record (audit trail)")
    @GetMapping("/{id}/history")
    public ResponseEntity<List<HistoryEntry>> history(@PathVariable String id) {
        var result = queries.history(id);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value());
    }

    @Operation(summary = "US116 — all maintenance records of an aircraft")
    @GetMapping("/aircraft/{registration}")
    public ResponseEntity<CollectionModel<EntityModel<RecordView>>> byAircraft(@PathVariable String registration) {
        if (!queries.aircraftKnown(registration)) {
            throw new UnknownAircraftException(registration);
        }
        return collection(queries.search(RecordSearchCriteria.ofAircraft(registration)),
                linkTo(methodOn(MaintenanceRecordController.class).byAircraft(registration)).withSelfRel());
    }

    @Operation(summary = "US218 — search by aircraft, component, status and/or start-date range")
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

    @Operation(summary = "US219 — ongoing maintenance across the fleet")
    @GetMapping("/ongoing")
    public ResponseEntity<CollectionModel<EntityModel<RecordView>>> ongoing() {
        return collection(queries.search(RecordSearchCriteria.withStatus(RecordStatus.ONGOING)),
                linkTo(methodOn(MaintenanceRecordController.class).ongoing()).withSelfRel());
    }

    @Operation(summary = "US117 — total maintenance hours of the fleet")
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

    @Operation(summary = "US222 — aircraft due for maintenance (depends on the current time: computed and cached 30 s in Redis)")
    @GetMapping("/alerts")
    public ResponseEntity<AlertReport> alerts() {
        return ResponseEntity.ok(reports.alerts().value());
    }

    private static ResponseEntity<CollectionModel<EntityModel<RecordView>>> collection(Aggregated<List<RecordView>> result, Link self) {
        var items = result.value().stream().map(MaintenanceRecordController::toModel).toList();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(CollectionModel.of(items, self));
    }

    static EntityModel<RecordView> toModel(RecordView v) {
        return EntityModel.of(v,
                linkTo(methodOn(MaintenanceRecordController.class).get(v.id(), null)).withSelfRel(),
                linkTo(methodOn(MaintenanceRecordController.class).history(v.id())).withRel("history"),
                linkTo(methodOn(MaintenanceRecordController.class).byAircraft(v.aircraftRegistration())).withRel("aircraft-records"),
                linkTo(methodOn(MaintenanceTemplateController.class).get(v.templateId())).withRel("template"));
    }
}
