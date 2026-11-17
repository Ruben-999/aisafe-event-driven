package pt.isep.sidis.aisafe.aircraft.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.domain.Aircraft;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftAlreadyExistsException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftNotFoundException;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftStatus;
import pt.isep.sidis.aisafe.aircraft.domain.ManufacturingDate;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;
import pt.isep.sidis.aisafe.aircraft.domain.SeatingCapacity;
import pt.isep.sidis.aisafe.aircraft.infrastructure.InstanceProperties;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * Escritas de aeronaves (US102 registar, US105 mudar estado) nesta instância. Fase 0 do A2: sem verificação de
 * unicidade nos pares nem reencaminhamento; na versão CQRS os comandos chegam à dona (hash da matrícula) pelo broker.
 */
@Service
public class AircraftCommandService {

    private final AircraftRepository repository;
    private final AircraftModelService models;
    private final Clock clock;
    private final String replicaId;

    public AircraftCommandService(AircraftRepository repository, AircraftModelService models, Clock clock,
                                  InstanceProperties instance) {
        this.repository = repository;
        this.models = models;
        this.clock = clock;
        this.replicaId = instance.id();
    }

    public record RegisterAircraft(String registrationNumber, String modelName, LocalDate manufacturingDate,
                                   Integer seatingCapacity, String status) {}

    /** US102 — regista uma aeronave. */
    @Transactional
    public Aggregated<AircraftView> register(RegisterAircraft cmd) {
        RegistrationNumber reg = new RegistrationNumber(cmd.registrationNumber());
        ManufacturingDate date = new ManufacturingDate(cmd.manufacturingDate());
        SeatingCapacity seats = new SeatingCapacity(cmd.seatingCapacity());
        AircraftStatus status = cmd.status() == null || cmd.status().isBlank()
                ? AircraftStatus.AVAILABLE : AircraftStatus.parse(cmd.status());
        if (repository.existsById(reg)) {
            throw new AircraftAlreadyExistsException(reg.value(), "stored on replica " + replicaId);
        }
        AircraftModel model = models.requireModel(cmd.modelName());
        Aircraft aircraft = Aircraft.register(reg, model, date, seats, status, clock.instant(), replicaId);
        return Aggregated.local(AircraftView.of(repository.save(aircraft)), replicaId);
    }

    /** US105 — altera o estado (optimistic locking com a versão lida pelo cliente). */
    @Transactional
    public Aggregated<AircraftView> changeStatus(String registration, String newStatus, Long expectedVersion) {
        RegistrationNumber reg = new RegistrationNumber(registration);
        AircraftStatus status = AircraftStatus.parse(newStatus);
        if (expectedVersion == null) {
            throw new IllegalArgumentException("version is required (optimistic locking).");
        }
        Aircraft aircraft = repository.findById(reg)
                .orElseThrow(() -> new AircraftNotFoundException(reg.value(), List.of()));
        aircraft.changeStatus(status, expectedVersion, clock.instant());
        return Aggregated.local(AircraftView.of(repository.saveAndFlush(aircraft)), replicaId);
    }
}
