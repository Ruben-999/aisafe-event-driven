package pt.isep.sidis.aisafe.flightops.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AirportInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.RouteInfo;
import pt.isep.sidis.aisafe.flightops.command.FlightEvents;
import pt.isep.sidis.aisafe.flightops.domain.*;
import pt.isep.sidis.aisafe.flightops.infrastructure.InstanceProperties;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * US212 — criar voo agendado. As regras do monólito ({@code CreateScheduledFlightService}) mantêm-se, mas cada dado
 * vem de uma cópia local dos dados do serviço dono (port {@link FlightReferenceData}):
 * <ol>
 *   <li>Aircraft: a aeronave existe (404) e está AVAILABLE (409); lugares; alcance do modelo;</li>
 *   <li>Routes: a rota existe (404) e está ACTIVE (409); requisitos, duração, origem e destino;</li>
 *   <li>alcance e lugares cumprem os requisitos da rota (422);</li>
 *   <li>Airports: origem e destino OPERATIONAL (409) e <b>modelo certificado</b> nos dois (422, novo);</li>
 *   <li><b>sobreposição</b> no intervalo [partida, chegada) (409). No A2 a instância dona de um voo é escolhida pela
 *       matrícula da aeronave, por isso todos os voos de uma aeronave estão na mesma instância e esta verificação é
 *       local (no A1 exigia perguntar a todos os shards);</li>
 *   <li>grava com snapshot da rota e do modelo.</li>
 * </ol>
 */
@Service
@ConditionalOnCommandSide
public class FlightCommandService {

    private static final Logger log = LoggerFactory.getLogger(FlightCommandService.class);

    public record CreateFlight(String aircraftRegistration, String routeId, LocalDate date, LocalTime time) {}

    private final ScheduledFlightRepository repository;
    private final FlightReferenceData others;
    private final EventPublisher events;
    private final Clock clock;
    private final String replicaId;

    public FlightCommandService(ScheduledFlightRepository repository, FlightReferenceData others, EventPublisher events, Clock clock,
                                InstanceProperties replica) {
        this.repository = repository;
        this.others = others;
        this.events = events;
        this.clock = clock;
        this.replicaId = replica.id();
    }

    @Transactional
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

        ScheduledFlight saved = repository.saveAndFlush(ScheduledFlight.schedule(registration, aircraft.modelName(), snapshot,
                schedule, clock.instant(), replicaId));
        log.info("Scheduled flight {}: {} on {}→{} at {} stored on {}", saved.getId(), registration,
                snapshot.originIata(), snapshot.destinationIata(), departure, replicaId);
        return publish(FlightEvents.SCHEDULED, saved);
    }

    public record ChangeStatus(String flightId, String status) {}

    /** Muda o estado de um voo guardado nesta instância (a dona da matrícula) e publica o evento. */
    @Transactional
    public FlightView changeStatus(ChangeStatus cmd) {
        FlightStatus status = FlightStatus.parse(cmd.status());
        ScheduledFlight flight = repository.findById(FlightQueryService.validId(cmd.flightId()))
                .orElseThrow(() -> new NotFoundException("Scheduled flight '" + cmd.flightId() + "'", java.util.List.of()));
        flight.changeStatus(status);
        return publish(FlightEvents.STATUS_CHANGED, repository.saveAndFlush(flight));
    }

    /** Publica o estado completo do voo pela outbox (mesma transação). */
    public FlightView publish(String eventType, ScheduledFlight flight) {
        FlightView view = FlightView.of(flight);
        events.publish(eventType, view.id(), view.version(), view);
        return view;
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

    /** Sobreposição com os voos da mesma aeronave (todos nesta instância, pela chave de partição). */
    private void checkOverlap(String registration, LocalDateTime departure, LocalDateTime arrival) {
        for (ScheduledFlight f : repository.findByAircraftRegistrationOrderByScheduleDateAscScheduleTimeAsc(registration)) {
            if (f.overlaps(departure, arrival)) {
                throw overlap(registration, f.getId(), f.departure(), f.arrival(), replicaId);
            }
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
