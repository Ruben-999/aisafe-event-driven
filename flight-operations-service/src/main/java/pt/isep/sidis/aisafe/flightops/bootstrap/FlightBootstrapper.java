package pt.isep.sidis.aisafe.flightops.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.flightops.domain.FlightSchedule;
import pt.isep.sidis.aisafe.flightops.domain.RouteSnapshot;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlight;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlightRepository;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Voos iniciais, diferentes por réplica ({@code aisafe.bootstrap.seed-set}) para se ver o sharding, e coerentes com o
 * bootstrap dos outros componentes: aeronaves do Aircraft (CS-TVA, CS-TVB 737-800; CS-TOA A330-900; CS-TNB A320) e
 * rotas do Routes (ids determinísticos {@code UUID("seed:ORIG-DEST")}, com a mesma duração). Assim, os relatórios que
 * dependem do Flight Ops (Aircraft US204/US206, Routes US214, alertas do Maintenance US222) têm dados.
 * Ids determinísticos: arrancar outra vez não duplica nada.
 */
@Component
public class FlightBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(FlightBootstrapper.class);

    private record FlightSeed(String key, String registration, String model, String origin, String destination,
                              int minutes, int dayOffset, String time) {}

    private static final Map<String, List<FlightSeed>> FLIGHTS = Map.of(
            "1", List.of(
                    new FlightSeed("r1-tva-1", "CS-TVA", "737-800", "LIS", "OPO", 55, -2, "08:00"),
                    new FlightSeed("r1-tva-2", "CS-TVA", "737-800", "OPO", "LIS", 55, -2, "10:00"),
                    new FlightSeed("r1-tvb-1", "CS-TVB", "737-800", "LIS", "MAD", 80, -1, "09:00"),
                    new FlightSeed("r1-tva-3", "CS-TVA", "737-800", "LIS", "OPO", 55, 1, "08:00")),
            "2", List.of(
                    new FlightSeed("r2-toa-1", "CS-TOA", "A330-900", "MAD", "JFK", 500, -3, "11:00"),
                    new FlightSeed("r2-toa-2", "CS-TOA", "A330-900", "MAD", "LHR", 140, 1, "07:00"),
                    new FlightSeed("r2-tnb-1", "CS-TNB", "A320", "LIS", "MAD", 80, -5, "06:00"),
                    new FlightSeed("r2-tvb-1", "CS-TVB", "737-800", "LIS", "FAO", 45, 2, "14:00")));

    private final ScheduledFlightRepository flights;
    private final String seedSet;
    private final String replicaId;

    public FlightBootstrapper(ScheduledFlightRepository flights, @Value("${aisafe.bootstrap.seed-set:}") String seedSet,
                              @Value("${aisafe.instance.id}") String replicaId) {
        this.flights = flights;
        this.seedSet = seedSet == null ? "" : seedSet.trim();
        this.replicaId = replicaId;
    }

    @Override
    @Transactional
    public void run(String... args) {
        LocalDate today = LocalDate.now();
        for (FlightSeed s : FLIGHTS.getOrDefault(seedSet, List.of())) {
            String id = uuid("seed-flight:" + s.key());
            if (flights.existsById(id)) continue;
            RouteSnapshot route = new RouteSnapshot(uuid("seed:" + s.origin() + "-" + s.destination()), s.origin(),
                    s.destination(), s.minutes());
            flights.save(ScheduledFlight.seed(id, s.registration(), s.model(), route,
                    new FlightSchedule(today.plusDays(s.dayOffset()), LocalTime.parse(s.time())), replicaId));
            log.info("Bootstrap flight {} {}→{} stored on {}", s.registration(), s.origin(), s.destination(), replicaId);
        }
    }

    private static String uuid(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
