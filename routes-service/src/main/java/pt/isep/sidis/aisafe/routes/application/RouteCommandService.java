package pt.isep.sidis.aisafe.routes.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.routes.domain.*;
import pt.isep.sidis.aisafe.routes.infrastructure.InstanceProperties;

import java.time.Clock;
import java.util.List;

/**
 * Escritas de rotas (US110 criar, US112 atualizar/ativar/desativar), executadas nesta instância.
 *
 * <p>Fase 0 do A2: o reencaminhamento síncrono para a réplica dona e a verificação de unicidade nos pares (A1)
 * foram retirados. Na versão final os comandos chegam à dona pelo broker (dona = hash do par origem-destino, o que
 * torna a unicidade do par uma verificação local) e cada alteração publica {@code routes.route.*} via outbox.</p>
 */
@Service
public class RouteCommandService {

    private final FlightRouteRepository repository;
    private final AirportDirectory airports;
    private final Clock clock;
    private final String replicaId;

    public RouteCommandService(FlightRouteRepository repository, AirportDirectory airports, Clock clock,
                               InstanceProperties instance) {
        this.repository = repository;
        this.airports = airports;
        this.clock = clock;
        this.replicaId = instance.id();
    }

    public record CreateRoute(String originIata, String destinationIata, Integer estimatedFlightTimeMinutes,
                              Double minimumRangeKm, Integer minimumCapacity) {}

    /** US110 — cria uma rota. */
    @Transactional
    public Aggregated<RouteView> create(CreateRoute cmd) {
        // 1. Validação local (400) antes de qualquer pedido na rede.
        IataCode origin = new IataCode(cmd.originIata());
        IataCode destination = new IataCode(cmd.destinationIata());
        if (origin.equals(destination)) {
            throw new IllegalArgumentException("Origin and destination must be different airports.");
        }
        RouteRequirements requirements = new RouteRequirements(cmd.minimumRangeKm(), cmd.minimumCapacity());
        if (cmd.estimatedFlightTimeMinutes() == null || cmd.estimatedFlightTimeMinutes() <= 0) {
            throw new IllegalArgumentException("Estimated flight time must be a positive number of minutes.");
        }

        // 2. Unicidade do par origem-destino.
        repository.findByOriginIataAndDestinationIata(origin.value(), destination.value()).ifPresent(r -> {
            throw new RouteAlreadyExistsException(origin.value(), destination.value(), "stored on replica " + replicaId);
        });

        // 3. Aeroportos (coordenadas e estado), da cópia local do Airports.
        AirportInfo from = operationalAirport(origin);
        AirportInfo to = operationalAirport(destination);
        double distance = GreatCircleDistance.km(from.latitude(), from.longitude(), to.latitude(), to.longitude());

        // 4. Criação local.
        FlightRoute route = FlightRoute.create(RouteId.generate(), origin, destination, distance, requirements,
                cmd.estimatedFlightTimeMinutes(), clock.instant(), replicaId);
        return Aggregated.local(RouteView.of(repository.save(route)), replicaId);
    }

    /** US112 — atualiza e/ou ativa/desativa uma rota guardada nesta instância. */
    @Transactional
    public Aggregated<RouteView> update(String id, RouteUpdate update) {
        RouteId routeId = new RouteId(id);
        validate(update);
        FlightRoute route = repository.findById(routeId.value())
                .orElseThrow(() -> new RouteNotFoundException(routeId.value(), List.of()));
        var now = clock.instant();
        route.updateDetails(update.minimumRangeKm(), update.minimumCapacity(), update.estimatedFlightTimeMinutes(), now);
        if (update.status() != null) {
            route.changeStatus(RouteStatus.parse(update.status()), now);
        }
        return Aggregated.local(RouteView.of(repository.saveAndFlush(route)), replicaId);
    }

    private static void validate(RouteUpdate update) {
        if (update == null || update.isEmpty()) {
            throw new IllegalArgumentException(
                    "Nothing to update: send minimumRangeKm, minimumCapacity, estimatedFlightTimeMinutes and/or status.");
        }
        if (update.status() != null) RouteStatus.parse(update.status());
    }

    private AirportInfo operationalAirport(IataCode code) {
        AirportInfo airport = airports.findAirport(code.value())
                .orElseThrow(() -> new IllegalStateException("Airport " + code + " does not exist."));
        if (!airport.operational()) {
            throw new IllegalStateException("Airport " + code + " is not operational (status: " + airport.status() + ").");
        }
        if (airport.latitude() == null || airport.longitude() == null) {
            throw new IllegalStateException("Airport " + code + " has no coordinates.");
        }
        return airport;
    }
}
