package pt.isep.sidis.aisafe.routes.api;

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
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.commands.CommandGateway;
import pt.isep.sidis.aisafe.routes.api.dto.RouteDtos.CreateRouteRequest;
import pt.isep.sidis.aisafe.routes.api.dto.RouteDtos.UpdateRouteRequest;
import pt.isep.sidis.aisafe.routes.application.RouteCommandService.CreateRoute;
import pt.isep.sidis.aisafe.routes.application.RouteCommandService.UpdateRoute;
import pt.isep.sidis.aisafe.routes.application.RouteUpdate;
import pt.isep.sidis.aisafe.routes.application.RouteView;
import pt.isep.sidis.aisafe.routes.command.RouteEvents;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Escritas de rotas (lado de escrita do CQRS). O pedido pode chegar a qualquer instância: o comando é enviado pelo
 * broker para a instância <b>dona</b> do id da rota ({@code routes.commands.<n>}), que o executa e responde. O id é
 * determinístico do par origem-destino, por isso criar o mesmo par em qualquer instância vai sempre parar à mesma dona.
 * Se a dona não responder a tempo → {@code 202 Accepted} + {@code Location} do estado do comando.
 */
@Tag(name = "Flight routes", description = "US110–US114, US209, US214–US216")
@RestController
@ConditionalOnCommandSide
@RequestMapping("/api/v1/routes")
public class RouteCommandController {

    private final CommandGateway commands;
    private final ObjectMapper json;

    public RouteCommandController(CommandGateway commands, ObjectMapper json) {
        this.commands = commands;
        this.json = json;
    }

    @Operation(summary = "US110 — create a route (executed by the owner instance of the deterministic route id)")
    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateRouteRequest req) {
        var cmd = new CreateRoute(req.originIata(), req.destinationIata(), req.estimatedFlightTimeMinutes(),
                req.minimumRangeKm(), req.minimumCapacity());
        String id = cmd.validate().value(); // 400 antes de ir ao broker
        return CommandResponses.toResponse(commands.send(RouteEvents.CMD_CREATE, id, cmd), owner(id), this::render);
    }

    @Operation(summary = "US112 — update details and/or activate/deactivate (executed by the owner instance)")
    @PatchMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable String id, @Valid @RequestBody UpdateRouteRequest req) {
        var cmd = new UpdateRoute(id, new RouteUpdate(req.minimumRangeKm(), req.minimumCapacity(),
                req.estimatedFlightTimeMinutes(), req.status()));
        cmd.validate();
        String routeId = new RouteId(id).value();
        return CommandResponses.toResponse(commands.send(RouteEvents.CMD_UPDATE, routeId, cmd), owner(routeId), this::render);
    }

    private CommandResponses.Rendered render(JsonNode body) {
        RouteView view = json.treeToValue(body, RouteView.class);
        var model = RouteController.toModel(view, null);
        return new CommandResponses.Rendered(model, model.getRequiredLink("self").toUri(), null);
    }

    private String owner(String routeId) {
        return "routes-r" + commands.ownerOf(routeId);
    }
}
