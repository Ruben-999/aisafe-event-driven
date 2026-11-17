package pt.isep.sidis.aisafe.flightops.command.reference;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.flightops.application.FlightReferenceData;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.AirportInfo;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.CertifiedModel;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.RouteInfo;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Lado de escrita do Flight Ops: cópias locais dos dados de Aircraft, Routes e Airports (substituem os quatro GETs
 * síncronos do A1 em US212) e o índice voo → matrícula. Atualiza só com versões maiores (idempotente). É também a
 * implementação do port {@link FlightReferenceData}.
 */
@Component
@ConditionalOnCommandSide
public class ReferenceDataProjector implements EventHandler, FlightReferenceData {

    private final AircraftRefRepository aircraft;
    private final ModelRefRepository models;
    private final RouteRefRepository routes;
    private final AirportRefRepository airports;
    private final FlightIndexRepository flights;

    public ReferenceDataProjector(AircraftRefRepository aircraft, ModelRefRepository models, RouteRefRepository routes,
                                  AirportRefRepository airports, FlightIndexRepository flights) {
        this.aircraft = aircraft;
        this.models = models;
        this.routes = routes;
        this.airports = airports;
        this.flights = flights;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of("aircraft.aircraft.*", "aircraft.model.*", "routes.route.*", "airports.airport.*", "flightops.flight.*");
    }

    @Override
    @Transactional
    public void handle(EventEnvelope event) {
        JsonNode p = event.payload();
        long v = event.aggregateVersion();
        String type = event.eventType();
        if (type.startsWith("aircraft.model.")) {
            String name = p.get("modelName").asString();
            long revision = p.path("revision").asLong(v);
            Double range = p.hasNonNull("maximumRange") ? p.get("maximumRange").asDouble() : null;
            String manufacturer = p.path("manufacturer").asString(null);
            models.findById(name).ifPresentOrElse(
                    m -> { if (revision > m.getSourceVersion()) m.update(manufacturer, range, revision); },
                    () -> models.save(new ModelRef(name, manufacturer, range, revision)));
        } else if (type.startsWith("aircraft.aircraft.") && p.hasNonNull("modelName")) {
            String reg = p.get("registrationNumber").asString();
            Integer seats = p.hasNonNull("seatingCapacity") ? p.get("seatingCapacity").asInt() : null;
            String model = p.get("modelName").asString();
            String status = p.get("status").asString();
            aircraft.findById(reg).ifPresentOrElse(
                    a -> { if (v > a.getSourceVersion()) a.update(model, seats, status, v); },
                    () -> aircraft.save(new AircraftRef(reg, model, seats, status, v)));
        } else if (type.startsWith("routes.route.")) {
            String id = p.get("id").asString();
            Integer minutes = p.hasNonNull("estimatedFlightTimeMinutes") ? p.get("estimatedFlightTimeMinutes").asInt() : null;
            Double range = p.hasNonNull("minimumRangeKm") ? p.get("minimumRangeKm").asDouble() : null;
            Integer capacity = p.hasNonNull("minimumCapacity") ? p.get("minimumCapacity").asInt() : null;
            String origin = p.get("originIata").asString();
            String destination = p.get("destinationIata").asString();
            String status = p.get("status").asString();
            routes.findById(id).ifPresentOrElse(
                    r -> { if (v > r.getSourceVersion()) r.update(origin, destination, minutes, range, capacity, status, v); },
                    () -> routes.save(new RouteRef(id, origin, destination, minutes, range, capacity, status, v)));
        } else if (type.startsWith("airports.airport.")) {
            String iata = p.get("iataCode").asString().toUpperCase();
            String status = p.get("status").asString();
            List<String> certified = new ArrayList<>();
            for (JsonNode m : p.path("certifiedModels")) {
                certified.add(m.path("manufacturer").asString("") + "|" + m.path("modelName").asString(""));
            }
            String joined = String.join(";", certified);
            airports.findById(iata).ifPresentOrElse(
                    a -> { if (v > a.getSourceVersion()) a.update(status, joined, v); },
                    () -> airports.save(new AirportRef(iata, status, joined, v)));
        } else if (type.startsWith("flightops.flight.")) {
            String id = p.get("id").asString();
            String reg = p.get("aircraftRegistration").asString();
            flights.findById(id).ifPresentOrElse(
                    f -> { if (v > f.getSourceVersion()) f.update(reg, v); },
                    () -> flights.save(new FlightIndex(id, reg, v)));
        }
    }

    // ------------------------------------------------------------------------------------------- port

    @Override
    public Optional<AircraftInfo> findAircraft(String registration) {
        return aircraft.findById(registration.trim().toUpperCase())
                .map(a -> new AircraftInfo(a.getRegistration(), a.getModelName(), a.getSeatingCapacity(), a.getStatus()));
    }

    @Override
    public Optional<AircraftModelInfo> findAircraftModel(String modelName) {
        return models.findById(modelName.trim())
                .map(m -> new AircraftModelInfo(m.getModelName(), m.getManufacturer(), m.getMaximumRange()));
    }

    @Override
    public Optional<RouteInfo> findRoute(String routeId) {
        return routes.findById(routeId).map(r -> new RouteInfo(r.getId(), r.getOriginIata(), r.getDestinationIata(),
                r.getEstimatedFlightTimeMinutes(), r.getMinimumRangeKm(), r.getMinimumCapacity(), r.getStatus()));
    }

    @Override
    public Optional<AirportInfo> findAirport(String iata) {
        return airports.findById(iata.trim().toUpperCase()).map(a -> new AirportInfo(a.getIataCode(), a.getStatus(),
                a.getCertifiedModels() == null || a.getCertifiedModels().isBlank() ? List.of()
                        : Arrays.stream(a.getCertifiedModels().split(";")).map(s -> {
                            String[] parts = s.split("\\|", 2);
                            return new CertifiedModel(parts[0], parts.length > 1 ? parts[1] : "");
                        }).toList()));
    }

    /** Matrícula de um voo (chave de partição dos comandos sobre um voo existente). */
    public Optional<String> registrationOfFlight(String flightId) {
        return flights.findById(flightId).map(FlightIndex::getRegistration);
    }
}
