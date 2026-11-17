package pt.isep.sidis.aisafe.aircraft.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.command.AircraftEvents;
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
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * Lado de escrita das aeronaves (US102 registar, US105 mudar estado). Corre <b>na instância dona</b> da matrícula:
 * os comandos chegam pelo broker ({@code AircraftCommandHandlers}), por isso a unicidade da matrícula é uma
 * verificação local. Cada alteração grava o agregado e publica o evento na outbox <b>na mesma transação</b>.
 */
@Service
@ConditionalOnCommandSide
public class AircraftCommandService {

    private final AircraftRepository repository;
    private final AircraftModelService models;
    private final EventPublisher events;
    private final Clock clock;
    private final String instanceId;

    public AircraftCommandService(AircraftRepository repository, AircraftModelService models, EventPublisher events,
                                  Clock clock, InstanceProperties instance) {
        this.repository = repository;
        this.models = models;
        this.events = events;
        this.clock = clock;
        this.instanceId = instance.id();
    }

    public record RegisterAircraft(String registrationNumber, String modelName, LocalDate manufacturingDate,
                                   Integer seatingCapacity, String status) {}

    public record ChangeStatus(String registrationNumber, String status, Long version) {}

    /** US102 — regista uma aeronave e publica {@code aircraft.aircraft.registered}. */
    @Transactional
    public AircraftView register(RegisterAircraft cmd) {
        RegistrationNumber reg = new RegistrationNumber(cmd.registrationNumber());
        ManufacturingDate date = new ManufacturingDate(cmd.manufacturingDate());
        SeatingCapacity seats = new SeatingCapacity(cmd.seatingCapacity());
        AircraftStatus status = cmd.status() == null || cmd.status().isBlank()
                ? AircraftStatus.AVAILABLE : AircraftStatus.parse(cmd.status());
        if (repository.existsById(reg)) {
            throw new AircraftAlreadyExistsException(reg.value(), "stored on " + instanceId);
        }
        AircraftModel model = models.requireModel(cmd.modelName());
        Aircraft aircraft = Aircraft.register(reg, model, date, seats, status, clock.instant(), instanceId);
        AircraftView view = AircraftView.of(repository.saveAndFlush(aircraft));
        events.publish(AircraftEvents.AIRCRAFT_REGISTERED, view.registrationNumber(), view.version(), view);
        return view;
    }

    /** US105 — altera o estado (optimistic locking com a versão lida pelo cliente) e publica o evento. */
    @Transactional
    public AircraftView changeStatus(ChangeStatus cmd) {
        RegistrationNumber reg = new RegistrationNumber(cmd.registrationNumber());
        AircraftStatus status = AircraftStatus.parse(cmd.status());
        if (cmd.version() == null) {
            throw new IllegalArgumentException("version is required (optimistic locking).");
        }
        Aircraft aircraft = repository.findById(reg)
                .orElseThrow(() -> new AircraftNotFoundException(reg.value(), List.of()));
        aircraft.changeStatus(status, cmd.version(), clock.instant());
        AircraftView view = AircraftView.of(repository.saveAndFlush(aircraft));
        events.publish(AircraftEvents.AIRCRAFT_STATUS_CHANGED, view.registrationNumber(), view.version(), view);
        return view;
    }
}
