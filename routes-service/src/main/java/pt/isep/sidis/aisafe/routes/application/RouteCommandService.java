package pt.isep.sidis.aisafe.routes.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;
import pt.isep.sidis.aisafe.routes.command.RouteEvents;
import pt.isep.sidis.aisafe.routes.domain.FlightRoute;
import pt.isep.sidis.aisafe.routes.domain.FlightRouteRepository;
import pt.isep.sidis.aisafe.routes.domain.GreatCircleDistance;
import pt.isep.sidis.aisafe.routes.domain.IataCode;
import pt.isep.sidis.aisafe.routes.domain.RouteAlreadyExistsException;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import pt.isep.sidis.aisafe.routes.domain.RouteNotFoundException;
import pt.isep.sidis.aisafe.routes.domain.RouteRequirements;
import pt.isep.sidis.aisafe.routes.domain.RouteStatus;
import pt.isep.sidis.aisafe.routes.infrastructure.InstanceProperties;

import java.time.Clock;
import java.util.List;

/**
 * Lado de escrita das rotas (US110 criar, US112 atualizar/ativar/desativar). Corre <b>na instância dona</b> do id
 * da rota, que é determinístico do par origem-destino ({@link RouteId#forPair}): os comandos chegam pelo broker
 * ({@code RouteCommandHandlers}, fila {@code routes.commands.<n>}), por isso a unicidade do par é uma verificação local.
 * Os aeroportos (estado e coordenadas) vêm da cópia local alimentada por {@code airports.airport.*} — no A1 era um GET
 * síncrono ao Airports. Cada alteração grava o agregado e publica o evento na outbox <b>na mesma transação</b>.
 */
@Service
@ConditionalOnCommandSide
public class RouteCommandService {

    private final FlightRouteRepository repository;
    private final AirportDirectory airports;
    private final EventPublisher events;
    private final Clock clock;
    private final String instanceId;

    public RouteCommandService(FlightRouteRepository repository, AirportDirectory airports, EventPublisher events,
                               Clock clock, InstanceProperties instance) {
        this.repository = repository;
        this.airports = airports;
        this.events = events;
        this.clock = clock;
        this.instanceId = instance.id();
    }

    public record CreateRoute(String originIata, String destinationIata, Integer estimatedFlightTimeMinutes,
                              Double minimumRangeKm, Integer minimumCapacity) {

        /** Validação sem a BD (400 antes de ir ao broker); devolve o id determinístico do par. */
        public RouteId validate() {
            IataCode origin = new IataCode(originIata);
            IataCode destination = new IataCode(destinationIata);
            if (origin.equals(destination)) {
                throw new IllegalArgumentException("Origin and destination must be different airports.");
            }
            new RouteRequirements(minimumRangeKm, minimumCapacity);
            if (estimatedFlightTimeMinutes == null || estimatedFlightTimeMinutes <= 0) {
                throw new IllegalArgumentException("Estimated flight time must be a positive number of minutes.");
            }
            return RouteId.forPair(origin, destination);
        }
    }

    /** Uma alteração a uma rota, tal como viaja no comando {@code routes.route.update}. */
    public record UpdateRoute(String id, RouteUpdate update) {

        public void validate() {
            new RouteId(id);
            if (update == null || update.isEmpty()) {
                throw new IllegalArgumentException(
                        "Nothing to update: send minimumRangeKm, minimumCapacity, estimatedFlightTimeMinutes and/or status.");
            }
            if (update.status() != null) RouteStatus.parse(update.status());
        }
    }

    /** US110 — cria uma rota e publica {@code routes.route.created}. */
    @Transactional
    public RouteView create(CreateRoute cmd) {
        RouteId id = cmd.validate();
        IataCode origin = new IataCode(cmd.originIata());
        IataCode destination = new IataCode(cmd.destinationIata());
        if (repository.existsById(id.value())
                || repository.findByOriginIataAndDestinationIata(origin.value(), destination.value()).isPresent()) {
            throw new RouteAlreadyExistsException(origin.value(), destination.value(), "stored on " + instanceId);
        }
        AirportInfo from = operationalAirport(origin);
        AirportInfo to = operationalAirport(destination);
        double distance = GreatCircleDistance.km(from.latitude(), from.longitude(), to.latitude(), to.longitude());
        FlightRoute route = FlightRoute.create(id, origin, destination, distance,
                new RouteRequirements(cmd.minimumRangeKm(), cmd.minimumCapacity()), cmd.estimatedFlightTimeMinutes(),
                clock.instant(), instanceId);
        return publish(RouteEvents.ROUTE_CREATED, repository.saveAndFlush(route));
    }

    /** US112 — atualiza detalhes e/ou estado e publica {@code routes.route.updated}. */
    @Transactional
    public RouteView update(UpdateRoute cmd) {
        cmd.validate();
        RouteId routeId = new RouteId(cmd.id());
        RouteUpdate update = cmd.update();
        FlightRoute route = repository.findById(routeId.value())
                .orElseThrow(() -> new RouteNotFoundException(routeId.value(), List.of()));
        var now = clock.instant();
        route.updateDetails(update.minimumRangeKm(), update.minimumCapacity(), update.estimatedFlightTimeMinutes(), now);
        if (update.status() != null) {
            route.changeStatus(RouteStatus.parse(update.status()), now);
        }
        return publish(RouteEvents.ROUTE_UPDATED, repository.saveAndFlush(route));
    }

    private RouteView publish(String eventType, FlightRoute route) {
        RouteView view = RouteView.of(route);
        List<HistoryView> history = route.getHistory().stream().map(HistoryView::of).toList();
        events.publish(eventType, view.id(), view.version() == null ? 0 : view.version(), RouteEventPayload.of(view, history));
        return view;
    }

    private AirportInfo operationalAirport(IataCode code) {
        AirportInfo airport = airports.findAirport(code.value())
                .orElseThrow(() -> new IllegalStateException("Airport " + code
                        + " does not exist (local copy from airports.airport.* events)."));
        if (!airport.operational()) {
            throw new IllegalStateException("Airport " + code + " is not operational (status: " + airport.status() + ").");
        }
        if (airport.latitude() == null || airport.longitude() == null) {
            throw new IllegalStateException("Airport " + code + " has no coordinates.");
        }
        return airport;
    }
}
