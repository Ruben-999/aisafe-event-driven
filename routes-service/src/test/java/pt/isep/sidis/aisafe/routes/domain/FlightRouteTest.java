package pt.isep.sidis.aisafe.routes.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlightRouteTest {

    private static final Instant T0 = Instant.parse("2026-10-14T10:00:00Z");

    private FlightRoute route() {
        return FlightRoute.create(RouteId.generate(), new IataCode("lis"), new IataCode("OPO"), 277.8,
                new RouteRequirements(500.0, 100), 55, T0, "routes-r1");
    }

    @Test
    void newRouteIsActiveAndRecordsCreationInHistory() {
        FlightRoute r = route();

        assertThat(r.getStatus()).isEqualTo(RouteStatus.ACTIVE);
        assertThat(r.getOrigin().value()).isEqualTo("LIS");
        assertThat(r.getHomeReplica()).isEqualTo("routes-r1");
        assertThat(r.getHistory()).singleElement().satisfies(h -> {
            assertThat(h.description()).isEqualTo("Route created.");
            assertThat(h.newMinRangeKm()).isEqualTo(500.0);
            assertThat(h.newStatus()).isEqualTo("ACTIVE");
            assertThat(h.previousMinRangeKm()).isNull();
        });
    }

    @Test
    void originAndDestinationMustDiffer() {
        assertThatThrownBy(() -> FlightRoute.create(RouteId.generate(), new IataCode("LIS"), new IataCode("LIS"), 10.0,
                new RouteRequirements(500.0, 100), 55, T0, "r1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invalidValuesAreRejected() {
        assertThatThrownBy(() -> new RouteRequirements(0.0, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RouteRequirements(500.0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IataCode("LI")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RouteId("not-a-uuid")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FlightRoute.create(RouteId.generate(), new IataCode("LIS"), new IataCode("OPO"), 277.8,
                new RouteRequirements(500.0, 100), 0, T0, "r1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void updateRecordsOnlyTheChangedAttributesWithPreviousAndNewValues() {
        FlightRoute r = route();

        boolean changed = r.updateDetails(800.0, 100, null, T0.plusSeconds(60)); // capacidade igual → não regista

        assertThat(changed).isTrue();
        assertThat(r.getRequirements().minRangeKm()).isEqualTo(800.0);
        assertThat(r.getHistory()).hasSize(2);
        RouteHistory last = r.getHistory().get(1);
        assertThat(last.previousMinRangeKm()).isEqualTo(500.0);
        assertThat(last.newMinRangeKm()).isEqualTo(800.0);
        assertThat(last.previousMinCapacity()).isNull();
        assertThat(last.newEstimatedFlightTimeMinutes()).isNull();
    }

    @Test
    void updateWithoutRealChangesDoesNothing() {
        FlightRoute r = route();
        assertThat(r.updateDetails(500.0, 100, 55, T0)).isFalse();
        assertThat(r.getHistory()).hasSize(1);
    }

    @Test
    void invalidUpdateDoesNotChangeTheRoute() {
        FlightRoute r = route();
        assertThatThrownBy(() -> r.updateDetails(-5.0, null, null, T0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(r.getRequirements().minRangeKm()).isEqualTo(500.0);
        assertThat(r.getHistory()).hasSize(1);
    }

    @Test
    void deactivateAndReactivateAreRecorded() {
        FlightRoute r = route();

        r.changeStatus(RouteStatus.INACTIVE, T0.plusSeconds(1));
        assertThat(r.isActive()).isFalse();
        assertThatThrownBy(() -> r.changeStatus(RouteStatus.INACTIVE, T0.plusSeconds(2)))
                .isInstanceOf(RouteStateConflictException.class);
        r.changeStatus(RouteStatus.ACTIVE, T0.plusSeconds(3));

        assertThat(r.getHistory()).extracting(RouteHistory::description)
                .containsExactly("Route created.", "Route deactivated.", "Route activated.");
        assertThat(r.getHistory().get(1).previousStatus()).isEqualTo("ACTIVE");
        assertThat(r.getHistory().get(1).newStatus()).isEqualTo("INACTIVE");
    }

    @Test
    void requirementsKnowIfAnAircraftQualifies() {
        RouteRequirements req = new RouteRequirements(1000.0, 150);
        assertThat(req.isMetBy(6100, 180)).isTrue();
        assertThat(req.isMetBy(900, 180)).isFalse();
        assertThat(req.isMetBy(6100, 120)).isFalse();
    }

    @Test
    void greatCircleDistanceMatchesKnownAirportPairs() {
        // LIS (38.7742, -9.1342) → OPO (41.2481, -8.6814)
        assertThat(GreatCircleDistance.km(38.7742, -9.1342, 41.2481, -8.6814)).isEqualTo(277.8);
        assertThat(RouteStatus.parse("inactive")).isEqualTo(RouteStatus.INACTIVE);
        assertThatThrownBy(() -> RouteStatus.parse("CLOSED")).isInstanceOf(IllegalArgumentException.class);
    }
}
