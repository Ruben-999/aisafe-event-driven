package pt.isep.sidis.aisafe.aircraft.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.CreateAircraftRequest;
import pt.isep.sidis.aisafe.aircraft.api.dto.AircraftDtos.UpdateStatusRequest;
import pt.isep.sidis.aisafe.aircraft.application.AircraftCommandService.ChangeStatus;
import pt.isep.sidis.aisafe.aircraft.application.AircraftCommandService.RegisterAircraft;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;
import pt.isep.sidis.aisafe.aircraft.command.AircraftEvents;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftStatus;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import tools.jackson.databind.ObjectMapper;

/**
 * Escritas de aeronaves (lado de escrita do CQRS). O pedido pode chegar a qualquer instância: o comando é enviado
 * pelo broker para a instância <b>dona</b> da matrícula ({@code aircraft.commands.<n>}), que o executa e responde.
 */
@Tag(name = "Aircraft", description = "US102-US105, US203, US205, US206")
@RestController
@ConditionalOnCommandSide
@RequestMapping("/api/v1/aircrafts")
public class AircraftCommandController {

    private final CommandGateway commands;
    private final ObjectMapper json;

    public AircraftCommandController(CommandGateway commands, ObjectMapper json) {
        this.commands = commands;
        this.json = json;
    }

    @Operation(summary = "US102 — register an aircraft (executed by the owner instance of the registration)")
    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateAircraftRequest req) {
        String reg = new RegistrationNumber(req.registrationNumber()).value(); // 400 antes de ir ao broker
        if (req.status() != null && !req.status().isBlank()) AircraftStatus.parse(req.status());
        var outcome = commands.send(AircraftEvents.CMD_REGISTER_AIRCRAFT, reg, new RegisterAircraft(reg,
                req.modelName(), req.manufacturingDate(), req.seatingCapacity(), req.status()));
        return CommandResponses.toResponse(outcome, owner(reg), this::render);
    }

    @Operation(summary = "US105 — update operational status (optimistic locking with the version read)")
    @PatchMapping("/{registrationNumber}/status")
    public ResponseEntity<?> updateStatus(@PathVariable String registrationNumber, @Valid @RequestBody UpdateStatusRequest req) {
        String reg = new RegistrationNumber(registrationNumber).value();
        AircraftStatus.parse(req.status());
        var outcome = commands.send(AircraftEvents.CMD_CHANGE_STATUS, reg, new ChangeStatus(reg, req.status(), req.version()));
        return CommandResponses.toResponse(outcome, owner(reg), this::render);
    }

    private CommandResponses.Rendered render(tools.jackson.databind.JsonNode body) {
        AircraftView view = json.treeToValue(body, AircraftView.class);
        var model = AircraftController.toModel(view);
        return new CommandResponses.Rendered(model, model.getRequiredLink("self").toUri(), null);
    }

    private String owner(String registration) {
        return "aircraft-r" + commands.ownerOf(registration);
    }
}
