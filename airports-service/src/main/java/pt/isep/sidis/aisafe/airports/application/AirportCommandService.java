package pt.isep.sidis.aisafe.airports.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.airports.command.AirportEvents;
import pt.isep.sidis.aisafe.airports.domain.Airport;
import pt.isep.sidis.aisafe.airports.domain.AirportAlreadyExistsException;
import pt.isep.sidis.aisafe.airports.domain.AirportDetails;
import pt.isep.sidis.aisafe.airports.domain.AirportNotFoundException;
import pt.isep.sidis.aisafe.airports.domain.AirportRepository;
import pt.isep.sidis.aisafe.airports.domain.Facility;
import pt.isep.sidis.aisafe.airports.domain.IataCode;
import pt.isep.sidis.aisafe.airports.domain.Photo;
import pt.isep.sidis.aisafe.airports.domain.Runway;
import pt.isep.sidis.aisafe.airports.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.time.Clock;
import java.util.List;

/**
 * Lado de escrita dos aeroportos (US106, US106a, US109, US207, US208). Corre <b>na instância dona</b> do código IATA:
 * os comandos chegam pelo broker ({@code AirportCommandHandlers}, fila {@code airports.commands.<n>}), por isso a
 * unicidade do código é uma verificação local. Cada alteração grava o agregado e publica o evento na outbox <b>na
 * mesma transação</b> (Desenho §6.3): ou ficam os dois, ou nenhum.
 */
@Service
@ConditionalOnCommandSide
public class AirportCommandService {

    private final AirportRepository repository;
    private final AircraftModelDirectory models;
    private final EventPublisher events;
    private final Clock clock;
    private final String instanceId;

    public AirportCommandService(AirportRepository repository, AircraftModelDirectory models, EventPublisher events,
                                 Clock clock, InstanceProperties instance) {
        this.repository = repository;
        this.models = models;
        this.events = events;
        this.clock = clock;
        this.instanceId = instance.id();
    }

    public record RegisterAirport(String iataCode, String name, String city, String country, String region,
                                  String timezone, Double latitude, Double longitude, List<AirportView.RunwayView> runways,
                                  List<AirportView.FacilityView> facilities, List<AirportView.PhotoView> photos) {

        /** Valida tudo o que se pode validar sem a BD (400 antes de ir ao broker). */
        public void validate() {
            new IataCode(iataCode);
            new AirportDetails(name, city, country, region, timezone, latitude, longitude);
            domainRunways();
            domainFacilities();
            domainPhotos();
        }

        List<Runway> domainRunways() {
            return runways == null ? List.of() : runways.stream().map(r -> new Runway(r.name(), r.length(), r.orientation())).toList();
        }

        List<Facility> domainFacilities() {
            return facilities == null ? null : facilities.stream().map(f -> new Facility(f.type(), f.identifier(), f.description())).toList();
        }

        List<Photo> domainPhotos() {
            return photos == null ? null : photos.stream().map(p -> new Photo(p.url(), p.caption())).toList();
        }
    }

    /** Uma alteração a um aeroporto, tal como viaja no comando {@code airports.airport.change}. */
    public record ChangeAirport(String iataCode, AirportCommand change) {}

    /** US106 — regista um aeroporto e publica {@code airports.airport.registered}. */
    @Transactional
    public AirportView register(RegisterAirport cmd) {
        IataCode code = new IataCode(cmd.iataCode());
        AirportDetails details = new AirportDetails(cmd.name(), cmd.city(), cmd.country(), cmd.region(),
                cmd.timezone(), cmd.latitude(), cmd.longitude());
        Airport airport = Airport.register(code, details, cmd.domainRunways(), cmd.domainFacilities(), cmd.domainPhotos(),
                clock.instant(), instanceId);
        if (repository.existsById(code)) {
            throw new AirportAlreadyExistsException(code.value(), "stored on " + instanceId);
        }
        AirportView view = AirportView.of(repository.saveAndFlush(airport));
        events.publish(AirportEvents.AIRPORT_REGISTERED, view.iataCode(), view.version(), AirportEventPayload.of(view, "REGISTER"));
        return view;
    }

    /** US106a/US109/US207/US208 — aplica uma alteração e publica {@code airports.airport.updated}. */
    @Transactional
    public AirportView execute(ChangeAirport cmd) {
        IataCode code = new IataCode(cmd.iataCode());
        AirportCommand change = cmd.change();
        if (change == null) {
            throw new IllegalArgumentException("Command is required.");
        }
        change.validate();
        if (change.type() == AirportCommand.Type.CERTIFY_MODEL) {
            // Cópia local dos modelos (aircraft.model.*): no A1 era um GET síncrono ao Aircraft.
            models.requireModel(change.modelName(), change.manufacturer());
        }
        Airport airport = repository.findById(code)
                .orElseThrow(() -> new AirportNotFoundException(code.value(), List.of()));
        change.applyTo(airport, clock.instant());
        AirportView view = AirportView.of(repository.saveAndFlush(airport));
        events.publish(AirportEvents.AIRPORT_UPDATED, view.iataCode(), view.version(),
                AirportEventPayload.of(view, change.type().name()));
        return view;
    }
}
