package pt.isep.sidis.aisafe.airports.api;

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
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.AddCertificationRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.FacilityRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.PhotoRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.RegisterAirportRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.UpdateAirportDetailsRequest;
import pt.isep.sidis.aisafe.airports.api.dto.AirportDtos.UpdateAirportStatusRequest;
import pt.isep.sidis.aisafe.airports.application.AirportCommand;
import pt.isep.sidis.aisafe.airports.application.AirportCommandService.ChangeAirport;
import pt.isep.sidis.aisafe.airports.application.AirportCommandService.RegisterAirport;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.airports.command.AirportEvents;
import pt.isep.sidis.aisafe.airports.domain.IataCode;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Escritas de aeroportos (lado de escrita do CQRS). O pedido pode chegar a qualquer instância: o comando é enviado
 * pelo broker para a instância <b>dona</b> do código IATA ({@code airports.commands.<n>}), que o executa e responde.
 * Se a dona não responder a tempo → {@code 202 Accepted} + {@code Location} do estado do comando (fica na fila durável
 * e é aplicado quando ela voltar). As leituras estão em {@link AirportController}.
 */
@Tag(name = "Airports", description = "US106–US109, US106a, US207, US208, US210, US211")
@RestController
@ConditionalOnCommandSide
@RequestMapping("/api/v1/airports")
public class AirportCommandController {

    private final CommandGateway commands;
    private final ObjectMapper json;

    public AirportCommandController(CommandGateway commands, ObjectMapper json) {
        this.commands = commands;
        this.json = json;
    }

    @Operation(summary = "US106/US207 — register an airport (executed by the owner instance of the IATA code)")
    @PostMapping
    public ResponseEntity<?> register(@Valid @RequestBody RegisterAirportRequest req) {
        String code = new IataCode(req.iataCode()).value();
        var cmd = new RegisterAirport(code, req.name(), req.city(), req.country(), req.region(), req.timezone(),
                req.latitude(), req.longitude(),
                req.runways() == null ? null : req.runways().stream()
                        .map(r -> new AirportView.RunwayView(r.name(), r.length(), r.orientation())).toList(),
                req.facilities() == null ? null : req.facilities().stream()
                        .map(f -> new AirportView.FacilityView(f.type(), f.identifier(), f.description())).toList(),
                req.photos() == null ? null : req.photos().stream()
                        .map(p -> new AirportView.PhotoView(p.url(), p.caption())).toList());
        cmd.validate(); // 400 antes de ir ao broker
        return CommandResponses.toResponse(commands.send(AirportEvents.CMD_REGISTER, code, cmd), owner(code), this::render);
    }

    @Operation(summary = "US106a — certify an aircraft model (validated against the local copy of aircraft.model.*)")
    @PostMapping("/{iataCode}/certifications")
    public ResponseEntity<?> certify(@PathVariable String iataCode, @Valid @RequestBody AddCertificationRequest req) {
        return change(iataCode, AirportCommand.certify(req.manufacturer(), req.modelName()));
    }

    @Operation(summary = "US109 — update operational status (OPERATIONAL, CLOSED, UNDER_MAINTENANCE)")
    @PatchMapping("/{iataCode}/status")
    public ResponseEntity<?> updateStatus(@PathVariable String iataCode, @Valid @RequestBody UpdateAirportStatusRequest req) {
        return change(iataCode, AirportCommand.changeStatus(req.state()));
    }

    @Operation(summary = "US207 — add a facility (terminal, gate, service)")
    @PostMapping("/{iataCode}/facilities")
    public ResponseEntity<?> addFacility(@PathVariable String iataCode, @Valid @RequestBody FacilityRequest req) {
        return change(iataCode, AirportCommand.addFacility(req.type(), req.identifier(), req.description()));
    }

    @Operation(summary = "US207 — add a photo")
    @PostMapping("/{iataCode}/photos")
    public ResponseEntity<?> addPhoto(@PathVariable String iataCode, @Valid @RequestBody PhotoRequest req) {
        return change(iataCode, AirportCommand.addPhoto(req.url(), req.caption()));
    }

    @Operation(summary = "US208 — update operating hours and/or contacts")
    @PatchMapping("/{iataCode}/details")
    public ResponseEntity<?> updateDetails(@PathVariable String iataCode, @Valid @RequestBody UpdateAirportDetailsRequest req) {
        var hours = req.operatingHours() == null ? null : new AirportView.HoursView(
                req.operatingHours().operates24Hours(), req.operatingHours().opens(), req.operatingHours().closes());
        var contacts = req.contacts() == null ? null : req.contacts().stream()
                .map(c -> new AirportView.ContactView(c.type(), c.value(), c.description())).toList();
        return change(iataCode, AirportCommand.updateDetails(hours, contacts));
    }

    private ResponseEntity<?> change(String iataCode, AirportCommand change) {
        String code = new IataCode(iataCode).value();
        change.validate(); // 400 antes de ir ao broker
        return CommandResponses.toResponse(commands.send(AirportEvents.CMD_CHANGE, code, new ChangeAirport(code, change)),
                owner(code), this::render);
    }

    private CommandResponses.Rendered render(JsonNode body) {
        AirportView view = json.treeToValue(body, AirportView.class);
        var model = AirportController.toModel(view);
        return new CommandResponses.Rendered(model, model.getRequiredLink("self").toUri(), null);
    }

    private String owner(String iataCode) {
        return "airports-r" + commands.ownerOf(iataCode);
    }
}
