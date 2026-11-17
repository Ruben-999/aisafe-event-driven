package pt.isep.sidis.aisafe.aircraft.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Dados iniciais (os do monólito PSOFT, mais alguns para a demonstração):
 * <ul>
 *   <li><b>Modelos</b> — iguais em todas as réplicas (replicação total), com updatedAt = EPOCH e origem
 *       "bootstrap": qualquer alteração real ganha-lhes no last-writer-wins.</li>
 *   <li><b>Aeronaves</b> — cada réplica recebe um conjunto diferente ({@code aisafe.bootstrap.seed-set}),
 *       para que o sharding e o reencaminhamento P2P se vejam logo na demo.</li>
 * </ul>
 */
@Component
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

    private static final Map<String, List<AircraftSeed>> AIRCRAFT = Map.of(
            "1", List.of(
                    new AircraftSeed("CS-TVA", "737-800", LocalDate.of(2020, 1, 1), 150, AircraftStatus.AVAILABLE),
                    new AircraftSeed("CS-TVB", "737-800", LocalDate.of(2022, 5, 10), 150, AircraftStatus.AVAILABLE),
                    new AircraftSeed("CS-TNA", "A320", LocalDate.of(2018, 3, 15), 174, AircraftStatus.UNDER_MAINTENANCE)),
            "2", List.of(
                    new AircraftSeed("CS-TOA", "A330-900", LocalDate.of(2019, 9, 1), 298, AircraftStatus.AVAILABLE),
                    new AircraftSeed("CS-TNB", "A320", LocalDate.of(2021, 7, 20), 180, AircraftStatus.IN_FLIGHT),
                    new AircraftSeed("PR-AXA", "E195-E2", LocalDate.of(2023, 2, 1), 132, AircraftStatus.INACTIVE)));

    private final AircraftModelRepository models;
    private final AircraftRepository aircraft;
    private final String seedSet;
    private final String replicaId;

    public AircraftBootstrapper(AircraftModelRepository models, AircraftRepository aircraft,
                                @Value("${aisafe.bootstrap.seed-set:}") String seedSet,
                                @Value("${aisafe.instance.id}") String replicaId) {
        this.models = models;
        this.aircraft = aircraft;
        this.seedSet = seedSet == null ? "" : seedSet.trim();
        this.replicaId = replicaId;
    }

    @Override
    @Transactional
    public void run(String... args) {
        for (ModelSeed s : MODELS) {
            if (!models.existsById(s.name())) {
                models.save(AircraftModel.fromReplica(s.name(), s.manufacturer(),
                        new ModelSpecifications(s.capacity(), s.fuel(), s.range(), s.speed()), null, 0,
                        Instant.EPOCH, ORIGIN));
                log.info("Bootstrap aircraft model '{}' created", s.name());
            }
        }
        for (AircraftSeed s : AIRCRAFT.getOrDefault(seedSet, List.of())) {
            RegistrationNumber reg = new RegistrationNumber(s.reg());
            if (!aircraft.existsById(reg)) {
                aircraft.save(Aircraft.register(reg, models.getReferenceById(s.model()), new ManufacturingDate(s.built()),
                        new SeatingCapacity(s.seats()), s.status(), Instant.EPOCH, replicaId));
                log.info("Bootstrap aircraft {} stored on this shard ({})", s.reg(), replicaId);
            }
        }
    }
}
