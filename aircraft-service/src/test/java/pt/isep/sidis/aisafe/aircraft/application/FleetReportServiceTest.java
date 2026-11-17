package pt.isep.sidis.aisafe.aircraft.application;

import org.junit.jupiter.api.Test;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.infrastructure.remote.OtherComponentsClient;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Relatórios por composição via API (substituem os JOINs JPQL do monólito com a tabela de voos). */
class FleetReportServiceTest {

    private final AircraftQueryService queries = mock(AircraftQueryService.class);
    private final OtherComponentsClient others = mock(OtherComponentsClient.class);
    private final FleetReportService reports = new FleetReportService(queries, others);

    private static AircraftView a(String reg, String model, int seats, double range) {
        return new AircraftView(reg, model, "Airbus", LocalDate.of(2020, 1, 1), seats, "AVAILABLE", 0L, range,
                "aircraft-r1", Instant.EPOCH);
    }

    private void fleet(AircraftView... aircraft) {
        when(queries.search(AircraftSearchCriteria.all()))
                .thenReturn(new Aggregated<>(List.of(aircraft), List.of(), "aircraft-r1"));
    }

    @Test
    void topModelsByAssignmentsAndByFlightHours() {
        fleet(a("CS-TVA", "737-800", 150, 5765), a("CS-TVB", "737-800", 150, 5765), a("CS-TNA", "A320", 174, 6100));
        when(others.flightStatsByAircraft()).thenReturn(List.of(
                new FlightStats("CS-TVA", 3, 300), new FlightStats("CS-TVB", 1, 100),
                new FlightStats("CS-TNA", 5, 200), new FlightStats("XX-UNKNOWN", 9, 999)));

        assertThat(reports.topUtilizedModels("assignments").value())
                .extracting(FleetReportService.ModelUtilization::modelName, FleetReportService.ModelUtilization::value)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("A320", 5L), org.assertj.core.groups.Tuple.tuple("737-800", 4L));
        assertThat(reports.topUtilizedModels("flight_hours").value().getFirst().modelName()).isEqualTo("737-800");
    }

    @Test
    void invalidMetricIsRejected() {
        assertThatThrownBy(() -> reports.topUtilizedModels("popularity")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void operationalHoursIncludeAircraftWithoutFlights() {
        fleet(a("CS-TVA", "737-800", 150, 5765), a("CS-TNA", "A320", 174, 6100));
        when(others.flightStatsByAircraft()).thenReturn(List.of(new FlightStats("CS-TVA", 2, 90)));

        var rows = reports.operationalHours().value();

        assertThat(rows).hasSize(2);
        assertThat(rows.getFirst().registrationNumber()).isEqualTo("CS-TVA");
        assertThat(rows.getFirst().totalHours()).isEqualTo(1.5);
        assertThat(rows.get(1).totalMinutes()).isZero();
    }

    @Test
    void compatibleRoutesUseModelRangeAndInstanceSeats() {
        when(queries.find("CS-TNA")).thenReturn(new Aggregated<>(a("CS-TNA", "A320", 174, 6100), List.of(), "aircraft-r2"));
        RouteSummary route = new RouteSummary("r-1", "OPO", "LIS", 274.0, 55, 500.0, 100, "ACTIVE");
        when(others.compatibleRoutes(6100, 174)).thenReturn(List.of(route));

        var result = reports.compatibleRoutes("CS-TNA");

        assertThat(result.value()).containsExactly(route);
        assertThat(result.servedBy()).isEqualTo("aircraft-r2");
    }
}
