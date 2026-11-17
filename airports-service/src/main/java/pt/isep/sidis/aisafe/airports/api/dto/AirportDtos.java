package pt.isep.sidis.aisafe.airports.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.hateoas.server.core.Relation;
import pt.isep.sidis.aisafe.airports.application.AirportView;

import java.time.LocalTime;
import java.util.List;

/** DTOs da API pública do Airports (mesmos campos do monólito PSOFT, para não partir clientes). */
public final class AirportDtos {

    private AirportDtos() {}

    public record RunwayRequest(@NotBlank String name, @NotNull @Positive Double length, @NotBlank String orientation) {}

    public record FacilityRequest(@NotBlank String type, @NotBlank String identifier, String description) {}

    public record PhotoRequest(@NotBlank String url, String caption) {}

    public record RegisterAirportRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z]{3}", message = "must be exactly 3 letters") String iataCode,
            @NotBlank String name,
            @NotBlank String city,
            @NotBlank String country,
            String region,
            @NotBlank String timezone,
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double latitude,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double longitude,
            @NotEmpty @Valid List<RunwayRequest> runways,
            @Valid List<FacilityRequest> facilities,
            @Valid List<PhotoRequest> photos) {}

    public record AddCertificationRequest(@NotBlank String manufacturer, @NotBlank String modelName) {}

    public record UpdateAirportStatusRequest(@NotBlank String state) {}

    public record OperatingHoursRequest(@NotNull Boolean operates24Hours, LocalTime opens, LocalTime closes) {}

    public record ContactRequest(@NotBlank String type, @NotBlank String value, String description) {}

    public record UpdateAirportDetailsRequest(@Valid OperatingHoursRequest operatingHours,
                                              @Valid List<ContactRequest> contacts) {}

    /** Detalhe completo (US107). {@code storedOn} = réplica dona (shard) — torna visível o reencaminhamento. */
    @Relation(collectionRelation = "airports", itemRelation = "airport")
    public record AirportDetailsDto(String iataCode, String name, String city, String country, String region,
                                    String timezone, Double latitude, Double longitude, String status,
                                    List<AirportView.RunwayView> runways, List<AirportView.ModelRef> certifiedModels,
                                    List<AirportView.FacilityView> facilities, List<AirportView.PhotoView> photos,
                                    AirportView.HoursView operatingHours, List<AirportView.ContactView> contacts,
                                    Long version, String storedOn) {
        public static AirportDetailsDto of(AirportView v) {
            return new AirportDetailsDto(v.iataCode(), v.name(), v.city(), v.country(), v.region(), v.timezone(),
                    v.latitude(), v.longitude(), v.status(), v.runways(), v.certifiedModels(), v.facilities(),
                    v.photos(), v.operatingHours(), v.contacts(), v.version(), v.homeReplica());
        }
    }

    /** Resumo usado nas listas (US108, US211). */
    @Relation(collectionRelation = "airports", itemRelation = "airport")
    public record AirportSummaryDto(String iataCode, String name, String city, String country, String region,
                                    String status, String storedOn) {
        public static AirportSummaryDto of(AirportView v) {
            return new AirportSummaryDto(v.iataCode(), v.name(), v.city(), v.country(), v.region(), v.status(),
                    v.homeReplica());
        }
    }

    public record AirportRouteCountDto(String iataCode, String name, long routeCount) {}

    public record AirportGroupDto(String groupKey, int count, List<AirportSummaryDto> airports) {}
}
