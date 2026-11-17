package pt.isep.sidis.aisafe.flightops.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.isep.sidis.aisafe.flightops.api.dto.FlightDtos.CreateFlightRequest;
import pt.isep.sidis.aisafe.flightops.api.dto.FlightDtos.UpdateFlightStatusRequest;
import pt.isep.sidis.aisafe.flightops.application.FlightCommandService.ChangeStatus;
import pt.isep.sidis.aisafe.flightops.application.FlightCommandService.CreateFlight;
import pt.isep.sidis.aisafe.flightops.application.FlightQueryService;
import pt.isep.sidis.aisafe.flightops.application.FlightView;
import pt.isep.sidis.aisafe.flightops.command.FlightEvents;
import pt.isep.sidis.aisafe.flightops.command.reference.ReferenceDataProjector;
import pt.isep.sidis.aisafe.flightops.domain.FlightStatus;
import pt.isep.sidis.aisafe.flightops.domain.NotFoundException;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Escritas de voos (instâncias {@code flightops-cmd}): comando para a dona da <b>matrícula</b>, por isso todos os voos
 * de uma aeronave estão na mesma instância e a verificação de sobreposição é local. Para um voo existente, a
 * matrícula vem do índice local voo → matrícula (as instâncias de escrita não têm o lado de leitura).
 */
@Tag(name = "Scheduled flights", description = "US212, US213")
@RestController
@ConditionalOnCommandSide
@RequestMapping("/api/v1/scheduled-flights")
public class ScheduledFlightCommandController {

    private final CommandGateway commands;
    private final ReferenceDataProjector references;
    private final ObjectMapper json;

    public ScheduledFlightCommandController(CommandGateway commands, ReferenceDataProjector references, ObjectMapper json) {
        this.commands = commands;
        this.references = references;
        this.json = json;
    }

    @Operation(summary = "US212 — assign an aircraft to a route (validated against local copies of Aircraft, Routes, Airports)")
    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateFlightRequest req) {
        String reg = req.aircraftRegistration().trim().toUpperCase();
        var outcome = commands.send(FlightEvents.CMD_SCHEDULE, reg,
                new CreateFlight(reg, req.routeId(), req.date(), req.time()));
        return CommandResponses.toResponse(outcome, owner(reg), this::render);
    }

    @Operation(summary = "Change the status of a flight (SCHEDULED, DELAYED, IN_FLIGHT, COMPLETED, CANCELED)")
    @PatchMapping("/{id}/status")
    public ResponseEntity<?> changeStatus(@PathVariable String id, @Valid @RequestBody UpdateFlightStatusRequest req) {
        String flightId = FlightQueryService.validId(id);
        FlightStatus.parse(req.status());
        String reg = references.registrationOfFlight(flightId)
                .orElseThrow(() -> new NotFoundException("Scheduled flight '" + flightId + "'", List.of()));
        var outcome = commands.send(FlightEvents.CMD_CHANGE_STATUS, reg, new ChangeStatus(flightId, req.status()));
        return CommandResponses.toResponse(outcome, owner(reg), this::render);
    }

    private CommandResponses.Rendered render(JsonNode body) {
        FlightView view = json.treeToValue(body, FlightView.class);
        var model = ScheduledFlightController.toModel(view);
        return new CommandResponses.Rendered(model, model.getRequiredLink("self").toUri(), "\"" + view.version() + "\"");
    }

    private String owner(String registration) {
        return "flightops-cmd-r" + commands.ownerOf(registration);
    }
}
