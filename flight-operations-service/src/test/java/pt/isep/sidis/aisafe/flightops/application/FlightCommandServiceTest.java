package pt.isep.sidis.aisafe.flightops.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.*;
import pt.isep.sidis.aisafe.flightops.domain.FlightConflictException;
import pt.isep.sidis.aisafe.flightops.domain.RequirementsNotMetException;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlightRepository;
import pt.isep.sidis.aisafe.flightops.infrastructure.remote.OtherComponentsClient;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * US212 com a BD real (H2) e Aircraft, Routes e Airports simulados: cada regra do monólito e as novas (certificação,
 * sobreposição de intervalos), e os 503 quando falta um componente.
 */
@SpringBootTest(properties = "aisafe.bootstrap.seed-set=")
class FlightCommandServiceTest {

    private static final String ROUTE = "6f2c8a3e-0000-0000-0000-000000000001";
    private static final LocalDate DAY = LocalDate.of(2026, 11, 1);

    @Autowired
    private FlightCommandService commands;

    @Autowired
    private ScheduledFlightRepository repository;

    @MockitoBean
    private OtherComponentsClient others;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        aircraft("CS-TVA", "737-800", 150, "AVAILABLE");
        when(others.findAircraftModel("737-800")).thenReturn(Optional.of(new AircraftModelInfo("737-800", "Boeing", 5765.0)));
        route(ROUTE, "LIS", "OPO", 1000.0, 120, "ACTIVE");
        airport("LIS", "OPERATIONAL", "737-800", "A320");
        airport("OPO", "OPERATIONAL", "737-800");
    }

    private void aircraft(String reg, String model, int seats, String status) {
        when(others.findAircraft(reg)).thenReturn(Optional.of(new AircraftInfo(reg, model, seats, status)));
    }

    private void route(String id, String from, String to, double range, int capacity, String status) {
        when(others.findRoute(id)).thenReturn(Optional.of(new RouteInfo(id, from, to, 55, range, capacity, status)));
    }

    private void airport(String iata, String status, String... models) {
        when(others.findAirport(iata)).thenReturn(Optional.of(new AirportInfo(iata, status,
                java.util.Arrays.stream(models).map(m -> new CertifiedModel("X", m)).toList())));
    }

    private FlightView create(String reg, String time) {
        return commands.create(new FlightCommandService.CreateFlight(reg, ROUTE, DAY, LocalTime.parse(time)));
    }

    @Test
    void createsAFlightWithASnapshotOfTheRoute() {
        FlightView f = create("cs-tva", "08:00");

        assertThat(f.status()).isEqualTo("SCHEDULED");
        assertThat(f.aircraftRegistration()).isEqualTo("CS-TVA");
        assertThat(f.aircraftModel()).isEqualTo("737-800");
        assertThat(f.originIata()).isEqualTo("LIS");
        assertThat(f.estimatedFlightTimeMinutes()).isEqualTo(55);
        assertThat(f.homeReplica()).isEqualTo("flightops-test");
    }

    @Test
    void missingAircraftOrRouteIsNotFound() {
        when(others.findAircraft("CS-NOP")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> create("CS-NOP", "08:00")).isInstanceOf(UnknownReferenceException.class);

        when(others.findRoute(ROUTE)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> create("CS-TVA", "08:00")).isInstanceOf(UnknownReferenceException.class);
        assertThatThrownBy(() -> commands.create(new FlightCommandService.CreateFlight("CS-TVA", "not-a-uuid", DAY, LocalTime.NOON)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void conflictsWithTheStateOfOtherComponents() {
        aircraft("CS-TNA", "737-800", 150, "UNDER_MAINTENANCE");
        assertThatThrownBy(() -> create("CS-TNA", "08:00")).isInstanceOf(FlightConflictException.class).hasMessageContaining("not available");

        airport("OPO", "CLOSED", "737-800");
        assertThatThrownBy(() -> create("CS-TVA", "08:00")).isInstanceOf(FlightConflictException.class).hasMessageContaining("OPO");

        route(ROUTE, "LIS", "OPO", 1000.0, 120, "INACTIVE");
        assertThatThrownBy(() -> create("CS-TVA", "08:00")).isInstanceOf(FlightConflictException.class).hasMessageContaining("not active");
        assertThat(repository.count()).isZero();
    }

    @Test
    void requirementsAndCertification() {
        route(ROUTE, "LIS", "OPO", 6000.0, 120, "ACTIVE");
        assertThatThrownBy(() -> create("CS-TVA", "08:00")).isInstanceOf(RequirementsNotMetException.class).hasMessageContaining("range");

        route(ROUTE, "LIS", "OPO", 1000.0, 200, "ACTIVE");
        assertThatThrownBy(() -> create("CS-TVA", "08:00")).isInstanceOf(RequirementsNotMetException.class).hasMessageContaining("seats");

        route(ROUTE, "LIS", "OPO", 1000.0, 120, "ACTIVE");
        airport("OPO", "OPERATIONAL", "A320");
        assertThatThrownBy(() -> create("CS-TVA", "08:00")).isInstanceOf(RequirementsNotMetException.class).hasMessageContaining("not certified");
    }

    @Test
    void overlappingFlightOfTheSameAircraftIsAConflict() {
        create("CS-TVA", "08:00");                              // [08:00, 08:55)
        assertThatThrownBy(() -> create("CS-TVA", "08:30")).isInstanceOf(FlightConflictException.class).hasMessageContaining("already has flight");
        assertThat(create("CS-TVA", "08:55").time()).isEqualTo(LocalTime.of(8, 55)); // logo a seguir: OK

        aircraft("CS-TVB", "737-800", 150, "AVAILABLE");
        assertThat(create("CS-TVB", "08:30").aircraftRegistration()).isEqualTo("CS-TVB"); // outra aeronave: OK
    }

    @Test
    void anyDependencyDownIsUnavailable() {
        when(others.findAirport("OPO")).thenThrow(new DependencyUnavailableException("Airports", "down"));
        assertThatThrownBy(() -> create("CS-TVA", "08:00")).isInstanceOf(DependencyUnavailableException.class);

        when(others.findRoute(ROUTE)).thenThrow(new DependencyUnavailableException("Routes", "down"));
        assertThatThrownBy(() -> create("CS-TVA", "08:00")).isInstanceOf(DependencyUnavailableException.class);
        assertThat(repository.count()).isZero();
    }
}
