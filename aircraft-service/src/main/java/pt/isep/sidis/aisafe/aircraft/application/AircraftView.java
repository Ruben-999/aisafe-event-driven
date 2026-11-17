package pt.isep.sidis.aisafe.aircraft.application;

import pt.isep.sidis.aisafe.aircraft.domain.Aircraft;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Representação de uma aeronave trocada entre réplicas (API interna) e usada para construir as respostas
 * públicas. Leva {@code homeReplica} (dona do registo) e o alcance do modelo, para que quem a recebe não
 * precise de mais pedidos.
 */
public record AircraftView(String registrationNumber, String modelName, String manufacturer,
                           LocalDate manufacturingDate, int seatingCapacity, String status, Long version,
                           Double maximumRange, String homeReplica, Instant createdAt) {

    public static AircraftView of(Aircraft a) {
        return new AircraftView(a.getRegistrationNumber().value(), a.getModel().getModelName(),
                a.getModel().getManufacturer().displayName(), a.getManufacturingDate().value(),
                a.getSeatingCapacity().value(), a.getStatus().name(), a.getVersion(),
                a.getModel().getSpecifications().maximumRange(), a.getHomeReplica(), a.getCreatedAt());
    }

    /** Em caso de matrícula duplicada em dois shards, ganha a mais antiga (regra determinística). */
    public boolean createdBefore(AircraftView other) {
        int cmp = createdAt.compareTo(other.createdAt);
        return cmp < 0 || (cmp == 0 && homeReplica.compareTo(other.homeReplica) < 0);
    }
}
