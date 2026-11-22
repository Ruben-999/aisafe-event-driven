package pt.isep.sidis.aisafe.flightops.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.flightops.application.FlightCommandService;
import pt.isep.sidis.aisafe.flightops.command.FlightEvents;
import pt.isep.sidis.aisafe.flightops.domain.FlightSchedule;
import pt.isep.sidis.aisafe.flightops.domain.RouteSnapshot;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlight;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlightRepository;
import pt.isep.sidis.aisafe.flightops.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * Voos iniciais (lado de escrita), coerentes com os seeds dos outros serviços (aeronaves do Aircraft, rotas com ids
 * determinísticos {@code UUID("route:ORIG-DEST")}, como o Routes ({@code docs/Eventos.md})). Cada instância semeia só os voos das aeronaves de que é
 * <b>dona</b> e publica {@code flightops.flight.scheduled}, para chegarem às projeções (Flight Ops leitura, Aircraft
 * horas de operação, Routes popularidade, Maintenance alertas). Ids determinísticos: arrancar outra vez não duplica.
 */
@Component
@ConditionalOnCommandSide
public class FlightBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(FlightBootstrapper.class);

    private record FlightSeed(String key, String registration, String model, String origin, String destination,
                              int minutes, int dayOffset, String time) {}

    private static final List<FlightSeed> FLIGHTS = List.of(
            new FlightSeed("r1-tva-1", "CS-TVA", "737-800", "LIS", "OPO", 55, -2, "08:00"),
            new FlightSeed("r1-tva-2", "CS-TVA", "737-800", "OPO", "LIS", 55, -2, "10:00"),
            new FlightSeed("r1-tvb-1", "CS-TVB", "737-800", "LIS", "MAD", 80, -1, "09:00"),
            new FlightSeed("r1-tva-3", "CS-TVA", "737-800", "LIS", "OPO", 55, 1, "08:00"),
            new FlightSeed("r2-toa-1", "CS-TOA", "A330-900", "MAD", "JFK", 500, -3, "11:00"),
            new FlightSeed("r2-toa-2", "CS-TOA", "A330-900", "MAD", "LHR", 140, 1, "07:00"),
            new FlightSeed("r2-tnb-1", "CS-TNB", "A320", "LIS", "MAD", 80, -5, "06:00"),
            new FlightSeed("r2-tvb-1", "CS-TVB", "737-800", "LIS", "FAO", 45, 2, "14:00"));

    private final ScheduledFlightRepository flights;
    private final FlightCommandService commands;
    private final Partitioner partitioner;
    private final int myIndex;
    private final String instanceId;

    public FlightBootstrapper(ScheduledFlightRepository flights, FlightCommandService commands, Partitioner partitioner,
                              MessagingProperties messaging, InstanceProperties instance) {
        this.flights = flights;
        this.commands = commands;
        this.partitioner = partitioner;
        this.myIndex = messaging.instanceIndex();
        this.instanceId = instance.id();
    }

    @Override
    @Transactional
    public void run(String... args) {
        LocalDate today = LocalDate.now();
        for (FlightSeed s : FLIGHTS) {
            if (partitioner.ownerOf(s.registration()) != myIndex) continue;
            String id = uuid("seed-flight:" + s.key());
            if (flights.existsById(id)) continue;
            RouteSnapshot route = new RouteSnapshot(uuid("route:" + s.origin() + "-" + s.destination()), s.origin(),
                    s.destination(), s.minutes());
            ScheduledFlight f = flights.saveAndFlush(ScheduledFlight.seed(id, s.registration(), s.model(), route,
                    new FlightSchedule(today.plusDays(s.dayOffset()), LocalTime.parse(s.time())), instanceId));
            commands.publish(FlightEvents.SCHEDULED, f);
            log.info("Bootstrap flight {} {}→{} stored on its owner {}", s.registration(), s.origin(), s.destination(), instanceId);
        }
    }

    private static String uuid(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
