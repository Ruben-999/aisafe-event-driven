package pt.isep.sidis.aisafe.maintenance.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.maintenance.api.dto.MaintenanceDtos.CreateTemplateRequest;
import pt.isep.sidis.aisafe.maintenance.application.RecordQueryService;
import pt.isep.sidis.aisafe.maintenance.application.TemplateService;
import pt.isep.sidis.aisafe.maintenance.application.TemplateState;
import pt.isep.sidis.aisafe.maintenance.command.MaintenanceEvents;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.linkTo;
import static org.springframework.hateoas.server.mvc.WebMvcLinkBuilder.methodOn;

/** Templates de manutenção: leituras da projeção {@code template_view}; criação por comando para a dona do nome. */
@Tag(name = "Maintenance templates", description = "US115")
@RestController
@ConditionalOnQuerySide
@RequestMapping("/api/v1/maintenance-templates")
public class MaintenanceTemplateController {

    private final RecordQueryService queries;

    public MaintenanceTemplateController(RecordQueryService queries) {
        this.queries = queries;
    }

    @Operation(summary = "List templates")
    @GetMapping
    public CollectionModel<EntityModel<TemplateState>> list() {
        return CollectionModel.of(queries.templates().stream().map(MaintenanceTemplateController::toModel).toList(),
                linkTo(methodOn(MaintenanceTemplateController.class).list()).withSelfRel());
    }

    @Operation(summary = "Template by id")
    @GetMapping("/{id}")
    public EntityModel<TemplateState> get(@PathVariable String id) {
        return toModel(queries.template(id));
    }

    static EntityModel<TemplateState> toModel(TemplateState t) {
        return EntityModel.of(t, linkTo(methodOn(MaintenanceTemplateController.class).get(t.id())).withSelfRel());
    }

    /** Escrita: comando para a instância dona do nome do template (que o replica pelas outras). */
    @RestController
    @ConditionalOnCommandSide
    @RequestMapping("/api/v1/maintenance-templates")
    public static class Commands {

        private final CommandGateway commands;
        private final ObjectMapper json;

        public Commands(CommandGateway commands, ObjectMapper json) {
            this.commands = commands;
            this.json = json;
        }

        @Operation(summary = "US115 — create a template (models validated against the local copy of Aircraft)")
        @PostMapping
        public ResponseEntity<?> create(@Valid @RequestBody CreateTemplateRequest req) {
            String name = req.templateName().trim();
            var outcome = commands.send(MaintenanceEvents.CMD_CREATE_TEMPLATE, name, new TemplateService.CreateTemplate(
                    name, req.templateType(), req.flightHours(), req.calendarDays(), req.checklist(), req.applicableModels()));
            return CommandResponses.toResponse(outcome, "maintenance-r" + commands.ownerOf(name), body -> {
                TemplateState t = json.treeToValue(body, TemplateState.class);
                var model = toModel(t);
                return new CommandResponses.Rendered(model, model.getRequiredLink("self").toUri(), null);
            });
        }
    }
}
