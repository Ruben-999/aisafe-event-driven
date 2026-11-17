package pt.isep.sidis.aisafe.airports.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AirportDomainTest {

    private static final Instant T0 = Instant.parse("2026-10-07T10:00:00Z");

    private static Airport opo() {
        return Airport.register(new IataCode("OPO"),
                new AirportDetails("Porto Airport", "Porto", "Portugal", "Europe", "Europe/Lisbon", 41.24, -8.68),
                List.of(new Runway("17/35", 3480.0, "17")), null, null, T0, "airports-r1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPO", "opo", " lis "})
    void iataCodesAreNormalized(String raw) {
        assertThat(new IataCode(raw).value()).isEqualTo(raw.trim().toUpperCase());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "OP", "OPOR", "O1O", "OP-"})
    void invalidIataCodesAreRejected(String raw) {
        assertThatThrownBy(() -> new IataCode(raw)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void detailsAreValidated() {
        assertThatThrownBy(() -> new AirportDetails("X", "Y", "Z", null, "Mars/Olympus", 0.0, 0.0))
                .hasMessageContaining("timezone");
        assertThatThrownBy(() -> new AirportDetails("X", "Y", "Z", null, "UTC", 91.0, 0.0)).hasMessageContaining("Latitude");
        assertThatThrownBy(() -> new AirportDetails("X", "Y", "Z", null, "UTC", 0.0, 181.0)).hasMessageContaining("Longitude");
        assertThatThrownBy(() -> new AirportDetails(" ", "Y", "Z", null, "UTC", 0.0, 0.0)).hasMessageContaining("name");
    }

    @Test
    void anAirportNeedsAtLeastOneRunwayAndStartsOperational() {
        assertThat(opo().getStatus()).isEqualTo(AirportState.OPERATIONAL);
        assertThat(opo().getHomeReplica()).isEqualTo("airports-r1");
        assertThatThrownBy(() -> Airport.register(new IataCode("XXX"),
                new AirportDetails("X", "Y", "Z", null, "UTC", 0.0, 0.0), List.of(), null, null, T0, "r1"))
                .hasMessageContaining("runway");
    }

    @Test
    void statusTransitions() {
        Airport a = opo();
        a.changeStatus(AirportState.UNDER_MAINTENANCE, T0.plusSeconds(1));
        assertThat(a.getStatus().acceptsTraffic()).isFalse();
        a.changeStatus(AirportState.CLOSED, T0.plusSeconds(2));
        a.changeStatus(AirportState.OPERATIONAL, T0.plusSeconds(3));
        assertThat(a.getUpdatedAt()).isEqualTo(T0.plusSeconds(3));
        assertThatThrownBy(() -> a.changeStatus(AirportState.OPERATIONAL, T0)).isInstanceOf(InvalidStatusTransitionException.class);
        assertThatThrownBy(() -> AirportState.parse("OPEN")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void certificationsCannotBeRepeatedIgnoringCase() {
        Airport a = opo();
        a.certify(new ModelCertification("Airbus", "A320"), T0);
        assertThat(a.isCertifiedFor("a320")).isTrue();
        assertThatThrownBy(() -> a.certify(new ModelCertification("airbus", "a320"), T0))
                .isInstanceOf(ModelAlreadyCertifiedException.class);
    }

    @Test
    void facilitiesAreUniqueByTypeAndIdentifier() {
        Airport a = opo();
        a.addFacility(new Facility("gate", "A1", "Gate A1"), T0);
        a.addFacility(new Facility("GATE", "A2", null), T0);
        assertThatThrownBy(() -> a.addFacility(new Facility("Gate", "A1", "again"), T0))
                .isInstanceOf(DuplicateFacilityException.class);
        assertThat(a.getFacilities()).hasSize(2);
    }

    @Test
    void operatingHoursAndContacts() {
        Airport a = opo();
        assertThatThrownBy(() -> new OperatingHours(false, LocalTime.of(22, 0), LocalTime.of(6, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> a.updateDetails(null, null, T0)).isInstanceOf(IllegalArgumentException.class);
        a.updateDetails(new OperatingHours(true, null, null),
                List.of(new AirportContact("phone", "+351 229 432 400", "Info desk")), T0);
        assertThat(a.getOperatingHours().operates24Hours()).isTrue();
        assertThat(a.getContacts().getFirst().type()).isEqualTo("PHONE");
    }
}
