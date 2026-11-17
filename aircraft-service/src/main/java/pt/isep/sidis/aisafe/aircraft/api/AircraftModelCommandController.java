package pt.isep.sidis.aisafe.aircraft.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.CreateAircraftModelRequest;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.UpdateSpecificationsRequest;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelService.RegisterModel;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelService.UpdateSpecifications;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.command.AircraftEvents;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Escritas de modelos: comando para a instância dona do nome do modelo (que depois replica pelos eventos). */
@Tag(name = "Aircraft models", description = "US101, US201, US202, US204")
@RestController
@ConditionalOnCommandSide
@RequestMapping("/api/v1/aircraft-models")
public class AircraftModelCommandController {

    private final CommandGateway commands;
    private final ObjectMapper json;

    public AircraftModelCommandController(CommandGateway commands, ObjectMapper json) {
        this.commands = commands;
        this.json = json;
    }

    @Operation(summary = "US101/US202 — register an aircraft model (optional image)")
    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateAircraftModelRequest req) {
        String name = req.modelName().trim();
        var outcome = commands.send(AircraftEvents.CMD_REGISTER_MODEL, name, new RegisterModel(req.manufacturer(), name,
                req.standardCapacity(), req.fuelCapacity(), req.maximumRange(), req.cruisingSpeed(), req.image()));
        return CommandResponses.toResponse(outcome, owner(name), this::render);
    }

    @Operation(summary = "US201 — update model specifications (If-Match: current version)")
    @PatchMapping("/{modelName}/specifications")
    public ResponseEntity<?> updateSpecifications(@PathVariable String modelName, @RequestHeader("If-Match") String ifMatch,
                                                  @Valid @RequestBody UpdateSpecificationsRequest req) {
        String name = modelName.trim();
        var outcome = commands.send(AircraftEvents.CMD_UPDATE_SPECS, name, new UpdateSpecifications(name,
                AircraftModelController.parseVersion(ifMatch), req.standardCapacity(), req.fuelCapacity(),
                req.maximumRange(), req.cruisingSpeed()));
        return CommandResponses.toResponse(outcome, owner(name), this::render);
    }

    private CommandResponses.Rendered render(JsonNode body) {
        AircraftModelState state = json.treeToValue(body, AircraftModelState.class);
        var model = AircraftModelController.toModel(state);
        return new CommandResponses.Rendered(model, model.getRequiredLink("self").toUri(),
                AircraftModelController.etag(state.revision()));
    }

    private String owner(String modelName) {
        return "aircraft-r" + commands.ownerOf(modelName);
    }
}
