package pt.isep.sidis.aisafe.aircraft.api;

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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.AircraftModelDto;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.CreateAircraftModelRequest;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.ModelUtilizationDto;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.UpdateSpecificationsRequest;
import pt.isep.sidis.aisafe.aircraft.application.Aggregated;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelService;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.application.FleetReportService;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;

import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

@Tag(name = "Aircraft models", description = "US101, US201, US202, US204")
@RestController
@RequestMapping("/api/aircraft-models")
public class AircraftModelController {

    private final AircraftModelService models;
    private final FleetReportService reports;
    private final String replicaId;

    public AircraftModelController(AircraftModelService models, FleetReportService reports, ReplicaProperties replica) {
        this.models = models;
        this.reports = reports;
        this.replicaId = replica.id();
    }

    @Operation(summary = "US101/US202 — register an aircraft model (optional image); replicated to all replicas")
    @PostMapping
    public ResponseEntity<EntityModel<AircraftModelDto>> create(@Valid @RequestBody CreateAircraftModelRequest req) {
        AircraftModelState created = models.register(new AircraftModelService.RegisterModel(req.manufacturer(),
                req.modelName(), req.standardCapacity(), req.fuelCapacity(), req.maximumRange(), req.cruisingSpeed(),
                req.image()));
        EntityModel<AircraftModelDto> body = toModel(created);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(body.getRequiredLink("self").toUri())
                .eTag(etag(created.revision()))
                .header(ReplicaHeaders.SERVED_BY, replicaId)
                .body(body);
    }

    @Operation(summary = "List aircraft models (local ∪ peers)")
    @GetMapping
    public ResponseEntity<CollectionModel<EntityModel<AircraftModelDto>>> list() {
        Aggregated<List<AircraftModelState>> result = models.list();
        var items = result.value().stream().map(AircraftModelController::toModel).toList();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .body(CollectionModel.of(items, linkTo(methodOn(AircraftModelController.class).list()).withSelfRel()));
    }

    @Operation(summary = "View an aircraft model by name")
    @GetMapping("/{modelName}")
    public ResponseEntity<EntityModel<AircraftModelDto>> get(@PathVariable String modelName) {
        Aggregated<AircraftModelState> result = models.find(modelName);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .eTag(etag(result.value().revision()))
                .body(toModel(result.value()));
    }

    @Operation(summary = "US201 — update model specifications (If-Match: current version)")
    @PatchMapping("/{modelName}/specifications")
    public ResponseEntity<EntityModel<AircraftModelDto>> updateSpecifications(
            @PathVariable String modelName,
            @RequestHeader("If-Match") String ifMatch,
            @Valid @RequestBody UpdateSpecificationsRequest req) {
        AircraftModelState updated = models.updateSpecifications(modelName, parseVersion(ifMatch),
                req.standardCapacity(), req.fuelCapacity(), req.maximumRange(), req.cruisingSpeed());
        return ResponseEntity.ok().eTag(etag(updated.revision())).header(ReplicaHeaders.SERVED_BY, replicaId)
                .body(toModel(updated));
    }

    @Operation(summary = "US204 — top 5 models by assignments or flight hours (uses Flight Operations)")
    @GetMapping("/top-utilized")
    public ResponseEntity<List<ModelUtilizationDto>> topUtilized(
            @RequestParam(defaultValue = "assignments") String metric) {
        var result = reports.topUtilizedModels(metric);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result).body(result.value().stream()
                .map(m -> new ModelUtilizationDto(m.modelName(), m.value(), m.metric())).toList());
    }

    static EntityModel<AircraftModelDto> toModel(AircraftModelState s) {
        return EntityModel.of(AircraftModelDto.of(s),
                linkTo(methodOn(AircraftModelController.class).get(s.modelName())).withSelfRel(),
                linkTo(methodOn(AircraftModelController.class).list()).withRel("aircraft-models"),
                linkTo(AircraftController.class).slash("?model=" + s.modelName()).withRel("aircrafts"));
    }

    private static String etag(long revision) {
        return "\"" + revision + "\"";
    }

    /** Aceita If-Match: 3 ou "3" (forma ETag). */
    static Long parseVersion(String ifMatch) {
        String v = ifMatch == null ? "" : ifMatch.trim().replace("W/", "").replace("\"", "");
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("If-Match must contain the model version (e.g. If-Match: \"1\").");
        }
    }
}
