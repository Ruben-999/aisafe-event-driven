package pt.isep.sidis.aisafe.airports.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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

import java.time.Clock;
import java.util.List;

/**
 * Escritas de aeroportos (US106, US106a, US109, US207, US208), executadas nesta instância.
 *
 * <p>Fase 0 do A2: o reencaminhamento síncrono para a réplica dona (A1) foi retirado. Na versão final, os comandos
 * chegam à instância dona pelo broker ({@code aisafe.commands}, dona = hash do código IATA) e cada alteração
 * publica um evento {@code airports.airport.*} via outbox.</p>
 */
@Service
public class AirportCommandService {

    private final AirportRepository repository;
    private final AircraftModelDirectory models;
    private final Clock clock;
    private final String replicaId;

    public AirportCommandService(AirportRepository repository, AircraftModelDirectory models, Clock clock,
                                 InstanceProperties instance) {
        this.repository = repository;
        this.models = models;
        this.clock = clock;
        this.replicaId = instance.id();
    }

    public record RegisterAirport(String iataCode, String name, String city, String country, String region,
                                  String timezone, Double latitude, Double longitude, List<Runway> runways,
                                  List<Facility> facilities, List<Photo> photos) {}

    /** US106 — regista um aeroporto. */
    @Transactional
    public Aggregated<AirportView> register(RegisterAirport cmd) {
        IataCode code = new IataCode(cmd.iataCode());
        AirportDetails details = new AirportDetails(cmd.name(), cmd.city(), cmd.country(), cmd.region(),
                cmd.timezone(), cmd.latitude(), cmd.longitude());
        Airport airport = Airport.register(code, details, cmd.runways(), cmd.facilities(), cmd.photos(),
                clock.instant(), replicaId);
        if (repository.existsById(code)) {
            throw new AirportAlreadyExistsException(code.value(), "stored on replica " + replicaId);
        }
        return Aggregated.local(AirportView.of(repository.save(airport)), replicaId);
    }

    /** Executa uma alteração sobre um aeroporto guardado nesta instância. */
    @Transactional
    public Aggregated<AirportView> execute(String iata, AirportCommand command) {
        IataCode code = new IataCode(iata);
        command.validate();
        if (command.type() == AirportCommand.Type.CERTIFY_MODEL) {
            models.requireModel(command.modelName(), command.manufacturer());
        }
        Airport airport = repository.findById(code)
                .orElseThrow(() -> new AirportNotFoundException(code.value(), List.of()));
        command.applyTo(airport, clock.instant());
        return Aggregated.local(AirportView.of(repository.saveAndFlush(airport)), replicaId);
    }
}
