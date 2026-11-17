package pt.isep.sidis.aisafe.maintenance.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.maintenance.api.dto.MaintenanceDtos.CreateTemplateRequest;
import pt.isep.sidis.aisafe.maintenance.application.TemplateService;
import pt.isep.sidis.aisafe.maintenance.application.TemplateState;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

/** US115 — templates de manutenção (replicados em todas as réplicas: a leitura é sempre local). */
@Tag(name = "Maintenance templates", description = "US115 — replicated on every replica")
@RestController
@RequestMapping("/api/v1/maintenance-templates")
public class MaintenanceTemplateController {

    private final TemplateService templates;

    public MaintenanceTemplateController(TemplateService templates) {
        this.templates = templates;
    }

    @Operation(summary = "US115 — create a template (models validated with Aircraft; replicated to the peers)")
    @PostMapping
    public ResponseEntity<EntityModel<TemplateState>> create(@Valid @RequestBody CreateTemplateRequest req) {
        TemplateState created = templates.create(new TemplateService.CreateTemplate(req.templateName(), req.templateType(),
                req.flightHours(), req.calendarDays(), req.checklist(), req.applicableModels()));
        EntityModel<TemplateState> body = toModel(created);
        return ResponseEntity.status(HttpStatus.CREATED).location(body.getRequiredLink("self").toUri()).body(body);
    }

    @Operation(summary = "List templates")
    @GetMapping
    public CollectionModel<EntityModel<TemplateState>> list() {
        return CollectionModel.of(templates.list().stream().map(MaintenanceTemplateController::toModel).toList(),
                linkTo(methodOn(MaintenanceTemplateController.class).list()).withSelfRel());
    }

    @Operation(summary = "Template by id")
    @GetMapping("/{id}")
    public EntityModel<TemplateState> get(@PathVariable String id) {
        return toModel(templates.get(id));
    }

    static EntityModel<TemplateState> toModel(TemplateState t) {
        return EntityModel.of(t, linkTo(methodOn(MaintenanceTemplateController.class).get(t.id())).withSelfRel());
    }
}
