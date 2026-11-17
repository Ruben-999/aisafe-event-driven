package pt.isep.sidis.aisafe.aircraft.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Modelo de leitura de uma aeronave (coleção {@code aircraft_view}): já desnormalizado com os dados do modelo de que
 * as consultas precisam (fabricante, alcance), por isso responder é ler um documento, sem joins.
 *
 * @param version versão do agregado na dona; a projeção ignora eventos com versão ≤ a esta
 */
@Document("aircraft_view")
public record AircraftDocument(@Id String registrationNumber, @Indexed String modelName, String manufacturer,
                               LocalDate manufacturingDate, int seatingCapacity, @Indexed String status, Long version,
                               Double maximumRange, String ownerInstance, Instant createdAt) {

    public static AircraftDocument of(AircraftView v) {
        return new AircraftDocument(v.registrationNumber(), v.modelName(), v.manufacturer(), v.manufacturingDate(),
                v.seatingCapacity(), v.status(), v.version(), v.maximumRange(), v.homeReplica(), v.createdAt());
    }

    public AircraftView toView() {
        return new AircraftView(registrationNumber, modelName, manufacturer, manufacturingDate, seatingCapacity, status,
                version, maximumRange, ownerInstance, createdAt);
    }
}
