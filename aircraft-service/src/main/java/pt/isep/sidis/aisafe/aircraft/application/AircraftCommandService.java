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
import pt.isep.sidis.aisafe.aircraft.domain.MaintenanceHold;
import pt.isep.sidis.aisafe.aircraft.domain.MaintenanceHoldRepository;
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
    private final MaintenanceHoldRepository holds;
    private final EventPublisher events;
    private final Clock clock;
    private final String instanceId;

    public AircraftCommandService(AircraftRepository repository, AircraftModelService models,
                                  MaintenanceHoldRepository holds, EventPublisher events, Clock clock,
                                  InstanceProperties instance) {
        this.repository = repository;
        this.models = models;
        this.holds = holds;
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

    // ------------------------------------------------------------------------------------ Saga com o Maintenance

    /**
     * Saga — pedido de manutenção: se a aeronave pode entrar em manutenção (AVAILABLE ou já UNDER_MAINTENANCE), guarda
     * o hold, põe-na UNDER_MAINTENANCE e publica {@code maintenance-started}; senão publica {@code maintenance-rejected}
     * com o motivo. Idempotente: um hold que já existe não muda nada.
     */
    @Transactional
    public void startMaintenance(String registration, String recordId) {
        RegistrationNumber reg = new RegistrationNumber(registration);
        Aircraft aircraft = repository.findById(reg).orElse(null);
        if (aircraft == null) {
            events.publish(AircraftEvents.MAINTENANCE_REJECTED, reg.value(), 0,
                    sagaPayload(null, reg.value(), recordId, "Unknown aircraft " + reg.value()));
            return;
        }
        AircraftStatus status = aircraft.getStatus();
        if (status != AircraftStatus.AVAILABLE && status != AircraftStatus.UNDER_MAINTENANCE) {
            AircraftView view = AircraftView.of(aircraft);
            events.publish(AircraftEvents.MAINTENANCE_REJECTED, view.registrationNumber(), view.version(),
                    sagaPayload(view, view.registrationNumber(), recordId, "Aircraft is " + status));
            return;
        }
        if (!holds.existsById(recordId)) {
            holds.save(new MaintenanceHold(recordId, reg.value(), clock.instant()));
        }
        if (status != AircraftStatus.UNDER_MAINTENANCE) {
            aircraft.changeStatus(AircraftStatus.UNDER_MAINTENANCE, aircraft.getVersion(), clock.instant());
            aircraft = repository.saveAndFlush(aircraft);
        }
        AircraftView view = AircraftView.of(aircraft);
        events.publish(AircraftEvents.MAINTENANCE_STARTED, view.registrationNumber(), view.version(),
                sagaPayload(view, view.registrationNumber(), recordId, null));
    }

    /**
     * Saga — fim de uma manutenção (concluída ou cancelada): tira o hold; sem holds, a aeronave volta a AVAILABLE e
     * publica {@code released}. Nunca falha, por isso a conclusão não precisa de compensação.
     */
    @Transactional
    public void releaseMaintenance(String registration, String recordId) {
        RegistrationNumber reg = new RegistrationNumber(registration);
        holds.findById(recordId).ifPresent(holds::delete);
        holds.flush();
        Aircraft aircraft = repository.findById(reg).orElse(null);
        if (aircraft == null || aircraft.getStatus() != AircraftStatus.UNDER_MAINTENANCE
                || holds.countByRegistration(reg.value()) > 0) {
            return;
        }
        aircraft.changeStatus(AircraftStatus.AVAILABLE, aircraft.getVersion(), clock.instant());
        AircraftView view = AircraftView.of(repository.saveAndFlush(aircraft));
        events.publish(AircraftEvents.MAINTENANCE_RELEASED, view.registrationNumber(), view.version(),
                sagaPayload(view, view.registrationNumber(), recordId, null));
    }

    /** Payload dos eventos da Saga: o estado da aeronave (como os outros aircraft.aircraft.*) + o registo e o motivo. */
    private Object sagaPayload(AircraftView view, String registration, String recordId, String reason) {
        var map = new java.util.LinkedHashMap<String, Object>();
        if (view != null) {
            map.put("registrationNumber", view.registrationNumber());
            map.put("modelName", view.modelName());
            map.put("manufacturer", view.manufacturer());
            map.put("manufacturingDate", view.manufacturingDate());
            map.put("seatingCapacity", view.seatingCapacity());
            map.put("status", view.status());
            map.put("version", view.version());
            map.put("maximumRange", view.maximumRange());
            map.put("homeReplica", view.homeReplica());
            map.put("createdAt", view.createdAt());
        } else {
            map.put("registrationNumber", registration);
        }
        map.put("maintenanceRecordId", recordId);
        if (reason != null) map.put("reason", reason);
        return map;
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
