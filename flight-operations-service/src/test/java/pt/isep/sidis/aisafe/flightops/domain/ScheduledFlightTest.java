package pt.isep.sidis.aisafe.flightops.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScheduledFlightTest {

    private static final String ROUTE = "6f2c8a3e-0000-0000-0000-000000000001";
    private static final LocalDate DAY = LocalDate.of(2026, 11, 1);

    private static ScheduledFlight flight(String time, int minutes) {
        return ScheduledFlight.schedule("cs-tva", "737-800", new RouteSnapshot(ROUTE, "lis", "opo", minutes),
                new FlightSchedule(DAY, LocalTime.parse(time)), Instant.EPOCH, "flightops-r1");
    }

    private static LocalDateTime at(String time) {
        return LocalDateTime.of(DAY, LocalTime.parse(time));
    }

    @Test
    void bornScheduledWithSnapshotOfTheRoute() {
        ScheduledFlight f = flight("08:00", 55);
        assertThat(f.getStatus()).isEqualTo(FlightStatus.SCHEDULED);
        assertThat(f.getAircraftRegistration()).isEqualTo("CS-TVA");
        assertThat(f.getRoute().originIata()).isEqualTo("LIS");
        assertThat(f.arrival()).isEqualTo(at("08:55"));
    }

    @Test
    void overlapComparesIntervalsNotJustTheDepartureTime() {
        ScheduledFlight f = flight("08:00", 55); // ocupa [08:00, 08:55)

        assertThat(f.overlaps(at("08:00"), at("09:00"))).isTrue();   // mesma hora (regra do monólito)
        assertThat(f.overlaps(at("08:30"), at("09:30"))).isTrue();   // começa a meio — o monólito não detetava
        assertThat(f.overlaps(at("07:30"), at("08:10"))).isTrue();   // acaba a meio
        assertThat(f.overlaps(at("08:55"), at("10:00"))).isFalse();  // parte quando o outro chega
        assertThat(f.overlaps(at("06:00"), at("08:00"))).isFalse();  // chega quando o outro parte
    }

    @Test
    void validation() {
        assertThatThrownBy(() -> new FlightSchedule(null, LocalTime.NOON)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FlightSchedule(DAY, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RouteSnapshot(ROUTE, "LIS", "OPO", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RouteSnapshot(" ", "LIS", "OPO", 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ScheduledFlight.schedule(" ", "A320", new RouteSnapshot(ROUTE, "LIS", "OPO", 10),
                new FlightSchedule(DAY, LocalTime.NOON), Instant.EPOCH, "r1")).isInstanceOf(IllegalArgumentException.class);
        assertThat(FlightStatus.CANCELED.occupiesAircraft()).isFalse();
        assertThat(FlightStatus.DELAYED.occupiesAircraft()).isTrue();
    }

    @Test
    void statusTransitions() {
        ScheduledFlight f = flight("08:00", 55);
        f.changeStatus(FlightStatus.DELAYED);
        f.changeStatus(FlightStatus.IN_FLIGHT);
        assertThatThrownBy(() -> f.changeStatus(FlightStatus.SCHEDULED)).isInstanceOf(FlightConflictException.class);
        f.changeStatus(FlightStatus.COMPLETED);
        assertThatThrownBy(() -> f.changeStatus(FlightStatus.CANCELED)).isInstanceOf(FlightConflictException.class);

        ScheduledFlight canceled = flight("12:00", 55);
        canceled.changeStatus(FlightStatus.CANCELED);
        assertThat(canceled.overlaps(at("12:00"), at("12:30"))).isFalse(); // cancelado já não ocupa a aeronave
        assertThatThrownBy(() -> FlightStatus.parse("LANDED")).isInstanceOf(IllegalArgumentException.class);
    }
}
