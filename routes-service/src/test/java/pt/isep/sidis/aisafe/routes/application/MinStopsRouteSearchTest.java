package pt.isep.sidis.aisafe.routes.application;

import org.junit.jupiter.api.Test;
import pt.isep.sidis.aisafe.routes.application.network.Itinerary;
import pt.isep.sidis.aisafe.routes.application.network.MinStopsRouteSearch;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class MinStopsRouteSearchTest {

    private static RouteView r(String from, String to, double km) {
        return new RouteView(UUID.randomUUID().toString(), from, to, km, 60, 500.0, 100, "ACTIVE", 0L, "r1", Instant.EPOCH);
    }

    private final MinStopsRouteSearch search = new MinStopsRouteSearch();
    private final List<RouteView> network = List.of(
            r("LIS", "MAD", 513.5), r("MAD", "JFK", 5760.7), r("MAD", "LHR", 1243.7), r("LHR", "JFK", 5540.0),
            r("LIS", "OPO", 277.8), r("OPO", "LIS", 277.8));

    @Test
    void findsItinerariesWithFewestStopsAcrossTheNetwork() {
        List<Itinerary> result = search.search(network, "LIS", "JFK");

        assertThat(result).singleElement().satisfies(it -> {
            assertThat(it.numberOfStops()).isEqualTo(1); // LIS→MAD→JFK, não LIS→MAD→LHR→JFK
            assertThat(it.legs()).extracting(RouteView::destinationIata).containsExactly("MAD", "JFK");
            assertThat(it.totalDistanceKm()).isEqualTo(6274.2);
            assertThat(it.totalFlightTimeMinutes()).isEqualTo(120);
        });
    }

    @Test
    void directRouteHasZeroStops() {
        assertThat(search.search(network, "LIS", "OPO")).singleElement()
                .satisfies(it -> assertThat(it.numberOfStops()).isZero());
    }

    @Test
    void noPathGivesEmptyResultAndCyclesAreAvoided() {
        assertThat(search.search(network, "JFK", "LIS")).isEmpty();
        assertThat(search.search(network, "OPO", "FAO")).isEmpty();
    }
}
