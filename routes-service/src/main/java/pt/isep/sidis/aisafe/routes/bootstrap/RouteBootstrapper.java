package pt.isep.sidis.aisafe.routes.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.routes.domain.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Rotas iniciais: cada réplica recebe um conjunto diferente ({@code aisafe.bootstrap.seed-set}), para que o sharding e
 * o reencaminhamento P2P se vejam logo na demonstração. Os aeroportos são os do bootstrap do Airports
 * (r1: OPO, LIS, FAO · r2: MAD, LHR, JFK) e as distâncias já vêm calculadas (Haversine com as mesmas coordenadas),
 * para o arranque não depender do Airports. Ids determinísticos: arrancar outra vez não duplica nada.
 * OPO→MAD fica de fora de propósito, para ser criada na demonstração (US110).
 */
@Component
public class RouteBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(RouteBootstrapper.class);

    private record Seed(String origin, String destination, double distanceKm, int minutes, double minRangeKm, int minCapacity) {}

    private static final Map<String, List<Seed>> SEEDS = Map.of(
            "1", List.of(
                    new Seed("LIS", "OPO", 277.8, 55, 500, 100),
                    new Seed("OPO", "LIS", 277.8, 55, 500, 100),
                    new Seed("LIS", "FAO", 220.9, 45, 500, 100),
                    new Seed("LIS", "MAD", 513.5, 80, 1000, 120)),
            "2", List.of(
                    new Seed("MAD", "LHR", 1243.7, 140, 2000, 150),
                    new Seed("LHR", "JFK", 5540.0, 480, 6000, 200),
                    new Seed("MAD", "JFK", 5760.7, 500, 6000, 200)));

    private final FlightRouteRepository routes;
    private final String seedSet;
    private final String replicaId;

    public RouteBootstrapper(FlightRouteRepository routes,
                             @Value("${aisafe.bootstrap.seed-set:}") String seedSet,
                             @Value("${aisafe.instance.id}") String replicaId) {
        this.routes = routes;
        this.seedSet = seedSet == null ? "" : seedSet.trim();
        this.replicaId = replicaId;
    }

    @Override
    @Transactional
    public void run(String... args) {
        for (Seed s : SEEDS.getOrDefault(seedSet, List.of())) {
            RouteId id = new RouteId(UUID.nameUUIDFromBytes(("seed:" + s.origin() + "-" + s.destination())
                    .getBytes(StandardCharsets.UTF_8)).toString());
            if (routes.existsById(id.value())) continue;
            routes.save(FlightRoute.create(id, new IataCode(s.origin()), new IataCode(s.destination()), s.distanceKm(),
                    new RouteRequirements(s.minRangeKm(), s.minCapacity()), s.minutes(), Instant.EPOCH, replicaId));
            log.info("Bootstrap route {}-{} stored on {}", s.origin(), s.destination(), replicaId);
        }
    }
}
