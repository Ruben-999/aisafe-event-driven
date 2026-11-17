package pt.isep.sidis.aisafe.maintenance.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.maintenance.api.dto.MaintenanceDtos.CategorizeRequest;
import pt.isep.sidis.aisafe.maintenance.api.dto.MaintenanceDtos.CompleteRecordRequest;
import pt.isep.sidis.aisafe.maintenance.api.dto.MaintenanceDtos.CreateRecordRequest;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService.CategorizeRecord;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService.CompleteRecord;
import pt.isep.sidis.aisafe.maintenance.application.RecordCommandService.OpenRecord;
import pt.isep.sidis.aisafe.maintenance.application.RecordQueryService;
import pt.isep.sidis.aisafe.maintenance.application.RecordView;
import pt.isep.sidis.aisafe.maintenance.command.MaintenanceEvents;
import pt.isep.sidis.aisafe.maintenance.domain.ComponentCategory;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Escritas de registos de manutenção: comando para a instância <b>dona da matrícula</b> (que tem o event store desses
 * registos). Abrir responde 201 com o registo <b>REQUESTED</b>: a Saga com o Aircraft continua por eventos e o cliente
 * acompanha o registo até ONGOING (aceite) ou CANCELLED (recusado / sem resposta).
 *
 * <p>Os pedidos sobre um registo só trazem o id; a matrícula (chave de partição) vem da projeção local. Por isso
 * este controlador precisa do lado de leitura (o Maintenance corre em modo {@code all}).</p>
 */
@Tag(name = "Maintenance records", description = "US115a, US116-US119, US217-US222")
@RestController
@ConditionalOnCommandSide
@RequestMapping("/api/v1/maintenance-records")
public class MaintenanceRecordCommandController {

    private final CommandGateway commands;
    private final RecordQueryService queries;
    private final ObjectMapper json;

    public MaintenanceRecordCommandController(CommandGateway commands, RecordQueryService queries, ObjectMapper json) {
        this.commands = commands;
        this.queries = queries;
        this.json = json;
    }

    @Operation(summary = "US115a — request maintenance (Saga: the record is REQUESTED until Aircraft accepts → ONGOING)")
    @PostMapping
    public ResponseEntity<?> open(@Valid @RequestBody CreateRecordRequest req) {
        String reg = req.aircraftRegistration().trim().toUpperCase();
        ComponentCategory.parse(req.componentCategory()); // 400 antes de ir ao broker
        var outcome = commands.send(MaintenanceEvents.CMD_OPEN, reg, new OpenRecord(reg, req.templateId(),
                req.description(), req.startDate(), req.expectedDurationMinutes(), req.componentCategory()));
        return CommandResponses.toResponse(outcome, owner(reg), this::render);
    }

    @Operation(summary = "US119 — complete (If-Match: version). Aircraft releases the aircraft when it gets the event")
    @PatchMapping("/{id}/complete")
    public ResponseEntity<?> complete(@PathVariable String id,
                                      @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                      @Valid @RequestBody CompleteRecordRequest req) {
        String reg = registrationOf(id);
        var outcome = commands.send(MaintenanceEvents.CMD_COMPLETE, reg, new CompleteRecord(RecordQueryService.validId(id),
                req.notes(), req.cost(), req.actualDurationMinutes(), parseVersion(ifMatch)));
        return CommandResponses.toResponse(outcome, owner(reg), this::render);
    }

    @Operation(summary = "US217 — categorize the maintenance component (optional If-Match: version)")
    @PatchMapping("/{id}/component")
    public ResponseEntity<?> categorize(@PathVariable String id,
                                        @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                        @Valid @RequestBody CategorizeRequest req) {
        String reg = registrationOf(id);
        ComponentCategory.parse(req.componentCategory());
        var outcome = commands.send(MaintenanceEvents.CMD_CATEGORIZE, reg, new CategorizeRecord(RecordQueryService.validId(id),
                req.componentCategory(), ifMatch == null ? null : parseVersion(ifMatch)));
        return CommandResponses.toResponse(outcome, owner(reg), this::render);
    }

    /** Chave de partição de um registo existente: a matrícula, lida da projeção (404 se não existir). */
    private String registrationOf(String id) {
        return queries.find(id).value().aircraftRegistration();
    }

    private CommandResponses.Rendered render(JsonNode body) {
        RecordView view = json.treeToValue(body, RecordView.class);
        var model = MaintenanceRecordController.toModel(view);
        return new CommandResponses.Rendered(model, model.getRequiredLink("self").toUri(), "\"" + view.version() + "\"");
    }

    private String owner(String registration) {
        return "maintenance-r" + commands.ownerOf(registration);
    }

    static Long parseVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new IllegalArgumentException("The record version is required in the If-Match header (e.g. If-Match: \"1\").");
        }
        try {
            return Long.parseLong(ifMatch.replace("W/", "").replace("\"", "").trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid If-Match header: " + ifMatch);
        }
    }
}
