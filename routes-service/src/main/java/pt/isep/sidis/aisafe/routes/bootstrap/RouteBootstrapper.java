package pt.isep.sidis.aisafe.routes.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.MessagingProperties;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.messaging.events.EventPublisher;
import pt.isep.sidis.aisafe.routes.application.RouteEventPayload;
import pt.isep.sidis.aisafe.routes.application.RouteView;
import pt.isep.sidis.aisafe.routes.command.RouteEvents;
import pt.isep.sidis.aisafe.routes.domain.*;
import pt.isep.sidis.aisafe.routes.infrastructure.InstanceProperties;

import java.time.Instant;
import java.util.List;

/**
 * Rotas iniciais, só no lado de escrita: cada instância semeia as rotas de que é <b>dona</b> (hash do id determinístico
 * do par, a mesma regra dos comandos) e publica {@code routes.route.created} pela outbox — o lado de leitura de todas
 * as instâncias e as cópias locais do Flight Ops, do Aircraft e do Airports ficam com a rede completa. Os aeroportos são
 * os do bootstrap do Airports e as distâncias já vêm calculadas (Haversine com as mesmas coordenadas), para o arranque
 * não depender de eventos do Airports. Idempotente. OPO→MAD fica de fora de propósito, para ser criada na demonstração.
 */
@Component
@ConditionalOnCommandSide
public class RouteBootstrapper implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(RouteBootstrapper.class);

    private record Seed(String origin, String destination, double distanceKm, int minutes, double minRangeKm, int minCapacity) {}

    private static final List<Seed> SEEDS = List.of(
            new Seed("LIS", "OPO", 277.8, 55, 500, 100),
            new Seed("OPO", "LIS", 277.8, 55, 500, 100),
            new Seed("LIS", "FAO", 220.9, 45, 500, 100),
            new Seed("LIS", "MAD", 513.5, 80, 1000, 120),
            new Seed("MAD", "LHR", 1243.7, 140, 2000, 150),
            new Seed("LHR", "JFK", 5540.0, 480, 6000, 200),
            new Seed("MAD", "JFK", 5760.7, 500, 6000, 200));

    private final FlightRouteRepository routes;
    private final EventPublisher events;
    private final Partitioner partitioner;
    private final int myIndex;
    private final String instanceId;

    public RouteBootstrapper(FlightRouteRepository routes, EventPublisher events, Partitioner partitioner,
                             MessagingProperties messaging, InstanceProperties instance) {
        this.routes = routes;
        this.events = events;
        this.partitioner = partitioner;
        this.myIndex = messaging.instanceIndex();
        this.instanceId = instance.id();
    }

    @Override
    @Transactional
    public void run(String... args) {
        for (Seed s : SEEDS) {
            IataCode origin = new IataCode(s.origin());
            IataCode destination = new IataCode(s.destination());
            RouteId id = RouteId.forPair(origin, destination);
            if (partitioner.ownerOf(id.value()) != myIndex || routes.existsById(id.value())) continue;
            FlightRoute route = routes.saveAndFlush(FlightRoute.create(id, origin, destination, s.distanceKm(),
                    new RouteRequirements(s.minRangeKm(), s.minCapacity()), s.minutes(), Instant.EPOCH, instanceId));
            RouteView view = RouteView.of(route);
            events.publish(RouteEvents.ROUTE_CREATED, view.id(), view.version(), RouteEventPayload.of(view, List.of()));
            log.info("Bootstrap route {}-{} stored on its owner {}", s.origin(), s.destination(), instanceId);
        }
    }
}
