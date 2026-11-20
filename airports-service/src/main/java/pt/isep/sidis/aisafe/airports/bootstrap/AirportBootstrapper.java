package pt.isep.sidis.aisafe.airports.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.airports.application.AirportEventPayload;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.airports.command.AirportEvents;
import pt.isep.sidis.aisafe.airports.domain.Airport;
import pt.isep.sidis.aisafe.airports.domain.AirportDetails;
import pt.isep.sidis.aisafe.airports.domain.AirportRepository;
import pt.isep.sidis.aisafe.airports.domain.Facility;
import pt.isep.sidis.aisafe.airports.domain.IataCode;
import pt.isep.sidis.aisafe.airports.domain.ModelCertification;
import pt.isep.sidis.aisafe.airports.domain.Runway;
import pt.isep.sidis.aisafe.airports.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;

import java.time.Instant;
import java.util.List;

/**
 * Aeroportos iniciais, só no lado de escrita: cada instância semeia os aeroportos de que é <b>dona</b> (hash do código
 * IATA, a mesma regra dos comandos) e publica {@code airports.airport.registered} pela outbox. O lado de leitura de
 * todas as instâncias — e as cópias locais do Routes e do Flight Ops — ficam com todos os aeroportos. Os modelos
 * certificados são os do bootstrap do Aircraft. Idempotente: num novo arranque não volta a criar nem a publicar.
 */
@Component
@ConditionalOnCommandSide
public class AirportBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(AirportBootstrapper.class);

    private record Seed(String iata, String name, String city, String country, String region, String tz,
                        double lat, double lon, String runway, double length, List<String> certifiedModels) {}

    private static final List<Seed> SEEDS = List.of(
            new Seed("OPO", "Francisco Sá Carneiro Airport", "Porto", "Portugal", "Europe", "Europe/Lisbon",
                    41.2481, -8.6814, "17/35", 3480, List.of("Airbus:A320", "Boeing:737-800")),
            new Seed("LIS", "Humberto Delgado Airport", "Lisbon", "Portugal", "Europe", "Europe/Lisbon",
                    38.7742, -9.1342, "02/20", 3805, List.of("Airbus:A320", "Airbus:A330-900", "Boeing:737-800")),
            new Seed("FAO", "Faro Airport", "Faro", "Portugal", "Europe", "Europe/Lisbon",
                    37.0144, -7.9659, "10/28", 2490, List.of("Airbus:A320")),
            new Seed("MAD", "Adolfo Suárez Madrid-Barajas Airport", "Madrid", "Spain", "Europe", "Europe/Madrid",
                    40.4936, -3.5668, "14R/32L", 4100, List.of("Airbus:A320", "Airbus:A330-900")),
            new Seed("LHR", "Heathrow Airport", "London", "United Kingdom", "Europe", "Europe/London",
                    51.4700, -0.4543, "09L/27R", 3902, List.of("Airbus:A330-900", "Boeing:737-800")),
            new Seed("JFK", "John F. Kennedy International Airport", "New York", "United States",
                    "North America", "America/New_York", 40.6413, -73.7781, "04L/22R", 3682,
                    List.of("Airbus:A330-900")));

    private final AirportRepository airports;
    private final EventPublisher events;
    private final Partitioner partitioner;
    private final int myIndex;
    private final String instanceId;

    public AirportBootstrapper(AirportRepository airports, EventPublisher events, Partitioner partitioner,
                       MessagingProperties messaging, InstanceProperties instance) {
        this.airports = airports;
        this.events = events;
        this.partitioner = partitioner;
        this.myIndex = messaging.instanceIndex();
        this.instanceId = instance.id();
    }

    @Override
    @Transactional
    public void run(String... args) {
        for (Seed s : SEEDS) {
            IataCode code = new IataCode(s.iata());
            if (partitioner.ownerOf(code.value()) != myIndex || airports.existsById(code)) continue;
            Airport airport = Airport.register(code,
                    new AirportDetails(s.name(), s.city(), s.country(), s.region(), s.tz(), s.lat(), s.lon()),
                    List.of(new Runway(s.runway(), s.length(), s.runway().split("/")[0])),
                    List.of(new Facility("TERMINAL", "T1", "Main terminal")), List.of(), Instant.EPOCH, instanceId);
            for (String m : s.certifiedModels()) {
                String[] parts = m.split(":");
                airport.certify(new ModelCertification(parts[0], parts[1]), Instant.EPOCH);
            }
            AirportView view = AirportView.of(airports.saveAndFlush(airport));
            events.publish(AirportEvents.AIRPORT_REGISTERED, view.iataCode(), view.version(),
                    AirportEventPayload.of(view, "REGISTER"));
            log.info("Bootstrap airport {} stored on its owner {}", s.iata(), instanceId);
        }
    }
}
