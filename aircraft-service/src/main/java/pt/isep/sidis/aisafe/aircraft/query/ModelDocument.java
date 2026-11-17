package pt.isep.sidis.aisafe.aircraft.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;

import java.time.Instant;

/** Modelo de leitura de um modelo de aeronave (coleção {@code model_view}). {@code revision} = versão do agregado. */
@Document("model_view")
public record ModelDocument(@Id String modelName, String manufacturer, Integer standardCapacity, Double fuelCapacity,
                            Double maximumRange, Double cruisingSpeed, String image, long revision, Instant updatedAt,
                            String originInstance) {

    public static ModelDocument of(AircraftModelState s) {
        return new ModelDocument(s.modelName(), s.manufacturer(), s.standardCapacity(), s.fuelCapacity(),
                s.maximumRange(), s.cruisingSpeed(), s.image(), s.revision(), s.updatedAt(), s.originReplica());
    }

    public AircraftModelState toState() {
        return new AircraftModelState(modelName, manufacturer, standardCapacity, fuelCapacity, maximumRange,
                cruisingSpeed, image, revision, updatedAt, originInstance);
    }
}
