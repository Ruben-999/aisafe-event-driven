package pt.isep.sidis.aisafe.aircraft.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;
import pt.isep.sidis.aisafe.aircraft.command.AircraftEvents;
import pt.isep.sidis.aisafe.aircraft.domain.Aircraft;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModelRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftRepository;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftStatus;
import pt.isep.sidis.aisafe.aircraft.domain.Manufacturer;
import pt.isep.sidis.aisafe.aircraft.domain.ManufacturingDate;
import pt.isep.sidis.aisafe.aircraft.domain.ModelSpecifications;
import pt.isep.sidis.aisafe.aircraft.domain.RegistrationNumber;
import pt.isep.sidis.aisafe.aircraft.domain.SeatingCapacity;
import pt.isep.sidis.aisafe.aircraft.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Dados iniciais (os do monólito PSOFT, mais alguns para a demonstração), só no lado de escrita:
 * <ul>
 *   <li><b>Modelos</b> — gravados em todas as instâncias de escrita (todas precisam deles); só a dona de cada modelo
 *       publica {@code aircraft.model.registered}, para chegar às projeções.</li>
 *   <li><b>Aeronaves</b> — cada instância semeia só as aeronaves de que é <b>dona</b> (hash da matrícula) e publica
 *       {@code aircraft.aircraft.registered}: o lado de leitura de todas as instâncias fica com a frota completa.</li>
 * </ul>
 * Idempotente: num novo arranque não volta a criar nem a publicar o que já existe.
 */
@Component
@ConditionalOnCommandSide
public class AircraftBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(AircraftBootstrapper.class);
    private static final String ORIGIN = "bootstrap";

    private record ModelSeed(String name, Manufacturer manufacturer, int capacity, double fuel, double range, double speed) {}

    private record AircraftSeed(String reg, String model, LocalDate built, int seats, AircraftStatus status) {}

    private static final List<ModelSeed> MODELS = List.of(
            new ModelSeed("737-800", Manufacturer.BOEING, 180, 26000, 5765, 842),
            new ModelSeed("A320", Manufacturer.AIRBUS, 150, 24000, 6100, 840),
            new ModelSeed("A330-900", Manufacturer.AIRBUS, 287, 139090, 13334, 871),
            new ModelSeed("E195-E2", Manufacturer.EMBRAER, 132, 16150, 4815, 833));

    private static final List<AircraftSeed> AIRCRAFT = List.of(
            new AircraftSeed("CS-TVA", "737-800", LocalDate.of(2020, 1, 1), 150, AircraftStatus.AVAILABLE),
            new AircraftSeed("CS-TVB", "737-800", LocalDate.of(2022, 5, 10), 150, AircraftStatus.AVAILABLE),
            new AircraftSeed("CS-TNA", "A320", LocalDate.of(2018, 3, 15), 174, AircraftStatus.UNDER_MAINTENANCE),
            new AircraftSeed("CS-TOA", "A330-900", LocalDate.of(2019, 9, 1), 298, AircraftStatus.AVAILABLE),
            new AircraftSeed("CS-TNB", "A320", LocalDate.of(2021, 7, 20), 180, AircraftStatus.IN_FLIGHT),
            new AircraftSeed("PR-AXA", "E195-E2", LocalDate.of(2023, 2, 1), 132, AircraftStatus.INACTIVE));

    private final AircraftModelRepository models;
    private final AircraftRepository aircraft;
    private final EventPublisher events;
    private final Partitioner partitioner;
    private final int myIndex;
    private final String instanceId;

    public AircraftBootstrapper(AircraftModelRepository models, AircraftRepository aircraft, EventPublisher events,
                                Partitioner partitioner, MessagingProperties messaging, InstanceProperties instance) {
        this.models = models;
        this.aircraft = aircraft;
        this.events = events;
        this.partitioner = partitioner;
        this.myIndex = messaging.instanceIndex();
        this.instanceId = instance.id();
    }

    @Override
    @Transactional
    public void run(String... args) {
        for (ModelSeed s : MODELS) {
            if (models.existsById(s.name())) continue;
            AircraftModel model = models.save(AircraftModel.fromReplica(s.name(), s.manufacturer(),
                    new ModelSpecifications(s.capacity(), s.fuel(), s.range(), s.speed()), null, 0, Instant.EPOCH, ORIGIN));
            if (partitioner.ownerOf(s.name()) == myIndex) {
                AircraftModelState state = AircraftModelState.of(model);
                events.publish(AircraftEvents.MODEL_REGISTERED, state.modelName(), state.revision(), state);
            }
            log.info("Bootstrap aircraft model '{}' stored", s.name());
        }
        for (AircraftSeed s : AIRCRAFT) {
            RegistrationNumber reg = new RegistrationNumber(s.reg());
            if (partitioner.ownerOf(reg.value()) != myIndex || aircraft.existsById(reg)) continue;
            Aircraft a = aircraft.saveAndFlush(Aircraft.register(reg, models.getReferenceById(s.model()),
                    new ManufacturingDate(s.built()), new SeatingCapacity(s.seats()), s.status(), Instant.EPOCH, instanceId));
            AircraftView view = AircraftView.of(a);
            events.publish(AircraftEvents.AIRCRAFT_REGISTERED, view.registrationNumber(), view.version(), view);
            log.info("Bootstrap aircraft {} stored on its owner {}", s.reg(), instanceId);
        }
    }
}
