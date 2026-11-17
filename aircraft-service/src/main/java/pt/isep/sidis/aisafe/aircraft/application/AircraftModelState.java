package pt.isep.sidis.aisafe.aircraft.application;

import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.Manufacturer;
import pt.isep.sidis.aisafe.aircraft.domain.ModelImage;
import pt.isep.sidis.aisafe.aircraft.domain.ModelSpecifications;

import java.time.Instant;

/** Estado completo de um modelo, tal como é replicado entre réplicas (e devolvido pela API). */
public record AircraftModelState(String modelName, String manufacturer, Integer standardCapacity, Double fuelCapacity,
                                 Double maximumRange, Double cruisingSpeed, String image, long revision,
                                 Instant updatedAt, String originReplica) {

    public static AircraftModelState of(AircraftModel m) {
        ModelSpecifications s = m.getSpecifications();
        return new AircraftModelState(m.getModelName(), m.getManufacturer().displayName(), s.standardCapacity(),
                s.fuelCapacity(), s.maximumRange(), s.cruisingSpeed(),
                m.getImage() == null ? null : m.getImage().value(), m.getRevision(), m.getUpdatedAt(),
                m.getOriginReplica());
    }

    public AircraftModel toDomain() {
        return AircraftModel.fromReplica(modelName, Manufacturer.fromName(manufacturer),
                new ModelSpecifications(standardCapacity, fuelCapacity, maximumRange, cruisingSpeed),
                image == null ? null : new ModelImage(image), revision, updatedAt, originReplica);
    }

    /** Mesma regra last-writer-wins do domínio, para escolher entre estados vindos de réplicas diferentes. */
    public boolean newerThan(AircraftModelState other) {
        int cmp = updatedAt.compareTo(other.updatedAt);
        return cmp > 0 || (cmp == 0 && originReplica.compareTo(other.originReplica) > 0);
    }
}
