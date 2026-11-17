package pt.isep.sidis.aisafe.flightops.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AirportInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.RouteInfo;
import pt.isep.sidis.aisafe.flightops.domain.*;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.PeerFanOut;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.flightops.infrastructure.remote.OtherComponentsClient;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * US212 — criar voo agendado. As regras do monólito ({@code CreateScheduledFlightService}) mantêm-se, mas cada dado
 * vem agora do componente dono, por REST:
 * <ol>
 *   <li>Aircraft: a aeronave existe (404) e está AVAILABLE (409); lugares; alcance do modelo;</li>
 *   <li>Routes: a rota existe (404) e está ACTIVE (409); requisitos, duração, origem e destino;</li>
 *   <li>alcance e lugares cumprem os requisitos da rota (422);</li>
 *   <li>Airports: origem e destino OPERATIONAL (409) e <b>modelo certificado</b> nos dois (422, novo);</li>
 *   <li><b>sobreposição</b> no intervalo [partida, chegada) em <b>todos os shards</b> (409); se um par não responder,
 *       não se cria (503) — ver docs/Decisoes.md D4;</li>
 *   <li>grava na réplica que recebeu o pedido, com snapshot da rota e do modelo.</li>
 * </ol>
 * Um componente todo em baixo → 503 (sem os seus dados não se pode garantir nenhuma regra). Nada é escrito noutros
 * componentes, por isso não há nada a compensar (ao contrário das Sagas do Maintenance).
 */
@Service
public class FlightCommandService {

    private static final Logger log = LoggerFactory.getLogger(FlightCommandService.class);

    public record CreateFlight(String aircraftRegistration, String routeId, LocalDate date, LocalTime time) {}

    private final ScheduledFlightRepository repository;
    private final OtherComponentsClient others;
    private final FlightQueryService queries;
    private final PeerClient peerClient;
    private final PeerFanOut fanOut;
    private final Clock clock;
    private final String replicaId;

    public FlightCommandService(ScheduledFlightRepository repository, OtherComponentsClient others,
                                FlightQueryService queries, PeerClient peerClient, PeerFanOut fanOut, Clock clock,
                                ReplicaProperties replica) {
        this.repository = repository;
        this.others = others;
        this.queries = queries;
        this.peerClient = peerClient;
        this.fanOut = fanOut;
        this.clock = clock;
        this.replicaId = replica.id();
    }

    public FlightView create(CreateFlight cmd) {
        String registration = FlightQueryService.normalize(cmd.aircraftRegistration());
        String routeId = validRouteId(cmd.routeId());
        FlightSchedule schedule = new FlightSchedule(cmd.date(), cmd.time());

        AircraftInfo aircraft = others.findAircraft(registration)
                .orElseThrow(() -> new UnknownReferenceException("Aircraft not found: " + registration));
        RouteInfo route = others.findRoute(routeId)
                .orElseThrow(() -> new UnknownReferenceException("Route not found: " + routeId));

        if (!aircraft.available()) {
            throw new FlightConflictException("Aircraft " + registration + " is not available (status: " + aircraft.status() + ").");
        }
        if (!route.active()) {
            throw new FlightConflictException("Route " + routeId + " is not active (status: " + route.status() + ").");
        }

        AircraftModelInfo model = others.findAircraftModel(aircraft.modelName())
                .orElseThrow(() -> new UnknownReferenceException("Aircraft model not found: " + aircraft.modelName()));
        checkRequirements(registration, aircraft, model, route);

        checkAirport(route.originIata(), "Origin", aircraft.modelName());
        checkAirport(route.destinationIata(), "Destination", aircraft.modelName());

        RouteSnapshot snapshot = new RouteSnapshot(routeId, route.originIata(), route.destinationIata(),
                route.estimatedFlightTimeMinutes());
        LocalDateTime departure = schedule.departure();
        LocalDateTime arrival = departure.plusMinutes(snapshot.estimatedFlightTimeMinutes());
        checkOverlap(registration, departure, arrival);

        ScheduledFlight saved = repository.save(ScheduledFlight.schedule(registration, aircraft.modelName(), snapshot,
                schedule, clock.instant(), replicaId));
        log.info("Scheduled flight {}: {} on {}→{} at {} stored on {}", saved.getId(), registration,
                snapshot.originIata(), snapshot.destinationIata(), departure, replicaId);
        return FlightView.of(saved);
    }

    private static void checkRequirements(String registration, AircraftInfo aircraft, AircraftModelInfo model, RouteInfo route) {
        double range = model.maximumRange() == null ? 0 : model.maximumRange();
        int seats = aircraft.seatingCapacity() == null ? 0 : aircraft.seatingCapacity();
        double minRange = route.minimumRangeKm() == null ? 0 : route.minimumRangeKm();
        int minSeats = route.minimumCapacity() == null ? 0 : route.minimumCapacity();
        if (range < minRange || seats < minSeats) {
            throw new RequirementsNotMetException("Aircraft " + registration + " does not meet the route requirements "
                    + "(range " + range + " km / required " + minRange + " km; seats " + seats + " / required " + minSeats + ").");
        }
    }

    private void checkAirport(String iata, String role, String modelName) {
        AirportInfo airport = others.findAirport(iata)
                .orElseThrow(() -> new UnknownReferenceException(role + " airport not found: " + iata));
        if (!airport.operational()) {
            throw new FlightConflictException(role + " airport " + iata + " is not operational (status: " + airport.status() + ").");
        }
        if (!airport.certifies(modelName)) {
            throw new RequirementsNotMetException("Aircraft model " + modelName + " is not certified at "
                    + role.toLowerCase() + " airport " + iata + ".");
        }
    }

    /**
     * A aeronave pode ter voos em qualquer shard: verifica-se o local e todos os pares. Ao contrário das leituras,
     * aqui uma resposta parcial não chega — sem a certeza de que está livre, o voo não é criado.
     */
    private void checkOverlap(String registration, LocalDateTime departure, LocalDateTime arrival) {
        for (ScheduledFlight f : repository.findByAircraftRegistrationOrderByScheduleDateAscScheduleTimeAsc(registration)) {
            if (f.overlaps(departure, arrival)) {
                throw overlap(registration, f.getId(), f.departure(), f.arrival(), replicaId);
            }
        }
        var remote = fanOut.askAll("overlap check " + registration, p -> peerClient.flightsOfAircraft(p, registration));
        for (var flights : remote.responses().values()) {
            for (FlightView f : flights) {
                if (f.overlaps(departure, arrival)) {
                    throw overlap(registration, f.id(), f.departure(), f.arrival(), f.homeReplica());
                }
            }
        }
        if (!remote.unavailable().isEmpty()) {
            log.warn("Flight for {} refused: overlap check incomplete (unavailable: {})", registration, remote.unavailable());
            throw new OverlapCheckUnavailableException(registration, remote.unavailable());
        }
    }

    private static FlightConflictException overlap(String registration, String id, LocalDateTime dep, LocalDateTime arr,
                                                   String storedOn) {
        return new FlightConflictException("Aircraft " + registration + " already has flight " + id + " from " + dep
                + " to " + arr + " (stored on " + storedOn + ").");
    }

    private static String validRouteId(String routeId) {
        try {
            return java.util.UUID.fromString(routeId == null ? "" : routeId.trim()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid route id (expected a UUID): " + routeId);
        }
    }
}
