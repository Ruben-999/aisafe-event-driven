package pt.isep.sidis.aisafe.aircraft.api.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.hateoas.server.core.Relation;
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.application.AircraftView;

import java.time.LocalDate;
import java.util.List;

/** DTOs da API pública do Aircraft (pedidos validados com Bean Validation; respostas sem entidades JPA). */
public final class AircraftDtos {

    private AircraftDtos() {}

    // --- Modelos ---

    public record CreateAircraftModelRequest(
            @NotBlank String manufacturer,
            @NotBlank String modelName,
            @NotNull @Positive Integer standardCapacity,
            @NotNull @Positive Double fuelCapacity,
            @NotNull @Positive Double maximumRange,
            @NotNull @Positive Double cruisingSpeed,
            String image) {}

    public record UpdateSpecificationsRequest(
            @NotNull @Positive Integer standardCapacity,
            @NotNull @Positive Double fuelCapacity,
            @NotNull @Positive Double maximumRange,
            @NotNull @Positive Double cruisingSpeed) {}

    @Relation(collectionRelation = "aircraftModels", itemRelation = "aircraftModel")
    public record AircraftModelDto(String modelName, String manufacturer, Integer standardCapacity, Double fuelCapacity,
                                   Double maximumRange, Double cruisingSpeed, String image, long version) {
        public static AircraftModelDto of(AircraftModelState s) {
            return new AircraftModelDto(s.modelName(), s.manufacturer(), s.standardCapacity(), s.fuelCapacity(),
                    s.maximumRange(), s.cruisingSpeed(), s.image(), s.revision());
        }
    }

    public record ModelUtilizationDto(String modelName, long value, String metric) {}

    // --- Aeronaves ---

    public record CreateAircraftRequest(
            @NotBlank String registrationNumber,
            @NotBlank String modelName,
            @NotNull @JsonFormat(pattern = "yyyy-MM-dd") LocalDate manufacturingDate,
            @NotNull @Positive Integer seatingCapacity,
            String status) {}

    public record UpdateStatusRequest(@NotBlank String status, @NotNull @PositiveOrZero Long version) {}

    /**
     * @param storedOn réplica onde a aeronave está guardada (shard dono) — torna visível o reencaminhamento P2P
     */
    @Relation(collectionRelation = "aircrafts", itemRelation = "aircraft")
    public record AircraftDto(String registrationNumber, String modelName, String manufacturer,
                              LocalDate manufacturingDate, int seatingCapacity, String status, Long version,
                              String storedOn) {
        public static AircraftDto of(AircraftView v) {
            return new AircraftDto(v.registrationNumber(), v.modelName(), v.manufacturer(), v.manufacturingDate(),
                    v.seatingCapacity(), v.status(), v.version(), v.homeReplica());
        }
    }

    /** US205 — estado em tempo real (available, in-flight, under maintenance, inactive). */
    public record AircraftStatusDto(String registrationNumber, String status, boolean assignableToFlights,
                                    Long version) {}

    public record OperationalHoursDto(String registrationNumber, String modelName, long flights, long totalMinutes,
                                      double totalHours) {}

    /** Página de resultados (paginação feita depois de agregar os shards). */
    public record PageDto<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

        public static <T> PageDto<T> of(List<T> all, int page, int size) {
            int from = Math.min(page * size, all.size());
            int to = Math.min(from + size, all.size());
            int totalPages = size == 0 ? 0 : (int) Math.ceil(all.size() / (double) size);
            return new PageDto<>(all.subList(from, to), page, size, all.size(), totalPages);
        }
    }
}
