package pt.isep.sidis.aisafe.aircraft.api;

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
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.AircraftModelDto;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.ModelUtilizationDto;
import pt.isep.sidis.aisafe.aircraft.application.Aggregated;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.application.AircraftQueryService;
import pt.isep.sidis.aisafe.aircraft.application.FleetReportService;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.util.List;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

@Tag(name = "Aircraft models", description = "US101, US201, US202, US204")
/** Leituras de modelos (projeção {@code model_view}); as escritas estão em {@link AircraftModelCommandController}. */
@RestController
@ConditionalOnQuerySide
@RequestMapping("/api/v1/aircraft-models")
public class AircraftModelController {

    private final AircraftQueryService queries;
    private final FleetReportService reports;

    public AircraftModelController(AircraftQueryService queries, FleetReportService reports) {
        this.queries = queries;
        this.reports = reports;
    }

    @Operation(summary = "List aircraft models")
    @GetMapping
    public ResponseEntity<CollectionModel<EntityModel<AircraftModelDto>>> list() {
        Aggregated<List<AircraftModelState>> result = queries.listModels();
        var items = result.value().stream().map(AircraftModelController::toModel).toList();
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .body(CollectionModel.of(items, linkTo(methodOn(AircraftModelController.class).list()).withSelfRel()));
    }

    @Operation(summary = "View an aircraft model by name")
    @GetMapping("/{modelName}")
    public ResponseEntity<EntityModel<AircraftModelDto>> get(@PathVariable String modelName) {
        Aggregated<AircraftModelState> result = queries.findModel(modelName);
        return ReplicaHeaders.apply(ResponseEntity.ok(), result)
                .eTag(etag(result.value().revision()))
                .body(toModel(result.value()));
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

    static String etag(long revision) {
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
