package pt.isep.sidis.aisafe.airports.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import pt.isep.sidis.aisafe.airports.application.AirportView;

import java.time.Instant;
import java.util.List;

/**
 * Modelo de leitura de um aeroporto (coleção {@code airport_view}): o estado completo, já pronto para responder a
 * US107/US108/US211 com a leitura de um documento. Campos {@code *Lower} servem a pesquisa "contém" sem diferenciar
 * maiúsculas (US108).
 *
 * @param version versão do agregado na dona; a projeção ignora eventos com versão ≤ a esta
 */
@Document("airport_view")
public record AirportDocument(@Id String iataCode, String name, String city, String country, @Indexed String region,
                              String timezone, Double latitude, Double longitude, @Indexed String status,
                              List<AirportView.RunwayView> runways, List<AirportView.ModelRef> certifiedModels,
                              List<AirportView.FacilityView> facilities, List<AirportView.PhotoView> photos,
                              AirportView.HoursView operatingHours, List<AirportView.ContactView> contacts,
                              Long version, String ownerInstance, Instant createdAt,
                              String nameLower, String cityLower, String countryLower) {

    public static AirportDocument of(AirportView v) {
        return new AirportDocument(v.iataCode(), v.name(), v.city(), v.country(), v.region(), v.timezone(),
                v.latitude(), v.longitude(), v.status(), v.runways(), v.certifiedModels(), v.facilities(), v.photos(),
                v.operatingHours(), v.contacts(), v.version(), v.homeReplica(), v.createdAt(),
                lower(v.name()), lower(v.city()), lower(v.country()));
    }

    public AirportView toView() {
        return new AirportView(iataCode, name, city, country, region, timezone, latitude, longitude, status,
                nonNull(runways), nonNull(certifiedModels), nonNull(facilities), nonNull(photos), operatingHours,
                nonNull(contacts), version, ownerInstance, createdAt);
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase();
    }

    private static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }
}
