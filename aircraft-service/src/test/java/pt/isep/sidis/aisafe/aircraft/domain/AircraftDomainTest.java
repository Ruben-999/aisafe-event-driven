package pt.isep.sidis.aisafe.aircraft.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AircraftDomainTest {

    private static final Instant T0 = Instant.parse("2026-10-01T10:00:00Z");

    private static AircraftModel a320() {
        return AircraftModel.register("A320", Manufacturer.AIRBUS, new ModelSpecifications(150, 24000.0, 6100.0, 840.0),
                null, T0, "aircraft-r1");
    }

    // --- Value objects ---

    @ParameterizedTest
    @ValueSource(strings = {"CS-TVA", "cs-tva", "N-12345", "PR-AXA", " D-ABCD "})
    void validRegistrationNumbersAreNormalized(String raw) {
        assertThat(new RegistrationNumber(raw).value()).isEqualTo(raw.trim().toUpperCase());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "CSTVA", "CS-", "ABCD-TVA", "CS-TV", "CS-TOOLONG", "CS_TVA"})
    void invalidRegistrationNumbersAreRejected(String raw) {
        assertThatThrownBy(() -> new RegistrationNumber(raw)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void manufacturerIsCaseInsensitiveAndValidated() {
        assertThat(Manufacturer.fromName("airbus")).isEqualTo(Manufacturer.AIRBUS);
        assertThat(Manufacturer.fromName("BOEING").displayName()).isEqualTo("Boeing");
        assertThatThrownBy(() -> Manufacturer.fromName("Cessna")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void statusParsingAndAssignability() {
        assertThat(AircraftStatus.parse("under_maintenance")).isEqualTo(AircraftStatus.UNDER_MAINTENANCE);
        assertThat(AircraftStatus.AVAILABLE.isAssignable()).isTrue();
        assertThat(AircraftStatus.UNDER_MAINTENANCE.isAssignable()).isFalse();
        assertThatThrownBy(() -> AircraftStatus.parse("BROKEN")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void specificationsMustBePositive() {
        assertThatThrownBy(() -> new ModelSpecifications(0, 1.0, 1.0, 1.0)).hasMessageContaining("Standard capacity");
        assertThatThrownBy(() -> new ModelSpecifications(1, 1.0, -5.0, 1.0)).hasMessageContaining("Maximum range");
        assertThatThrownBy(() -> new ModelSpecifications(1, 1.0, 1.0, null)).hasMessageContaining("Cruising speed");
    }

    @Test
    void manufacturingDateCannotBeInTheFuture() {
        assertThatThrownBy(() -> new ManufacturingDate(LocalDate.now().plusDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void seatingCapacityMustBePositiveAndRealistic() {
        assertThatThrownBy(() -> new SeatingCapacity(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SeatingCapacity(5000)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new SeatingCapacity(180).value()).isEqualTo(180);
    }

    // --- AircraftModel: revisão replicada e last-writer-wins ---

    @Test
    void updatingSpecificationsIncrementsTheReplicatedRevision() {
        AircraftModel m = a320();
        m.updateSpecifications(new ModelSpecifications(160, 24000.0, 6200.0, 840.0), 1L, T0.plusSeconds(5), "aircraft-r2");
        assertThat(m.getRevision()).isEqualTo(2);
        assertThat(m.getSpecifications().standardCapacity()).isEqualTo(160);
        assertThat(m.getOriginReplica()).isEqualTo("aircraft-r2");
    }

    @Test
    void updatingWithAStaleRevisionIsRejected() {
        AircraftModel m = a320();
        assertThatThrownBy(() -> m.updateSpecifications(new ModelSpecifications(160, 1.0, 1.0, 1.0), 7L, T0, "r1"))
                .isInstanceOf(StaleVersionException.class);
    }

    @Test
    void lastWriterWinsUsesTimestampThenReplicaId() {
        AircraftModel m = a320();
        assertThat(m.isOlderThan(T0.plusMillis(1), "aircraft-r0")).isTrue();
        assertThat(m.isOlderThan(T0.minusMillis(1), "aircraft-r9")).isFalse();
        // empate de instante: ganha o maior identificador de réplica (decisão igual em todas as réplicas)
        assertThat(m.isOlderThan(T0, "aircraft-r2")).isTrue();
        assertThat(m.isOlderThan(T0, "aircraft-r0")).isFalse();
    }

    @Test
    void overwriteCopiesTheNewerState() {
        AircraftModel local = a320();
        AircraftModel newer = AircraftModel.fromReplica("A320", Manufacturer.AIRBUS,
                new ModelSpecifications(186, 24000.0, 6300.0, 840.0), new ModelImage("http://img/a320.png"), 3,
                T0.plusSeconds(60), "aircraft-r2");
        local.overwriteWith(newer);
        assertThat(local.getRevision()).isEqualTo(3);
        assertThat(local.getSpecifications().standardCapacity()).isEqualTo(186);
        assertThat(local.getImage().value()).isEqualTo("http://img/a320.png");
    }

    // --- Aircraft ---

    @Test
    void aircraftRemembersItsHomeReplica() {
        Aircraft a = Aircraft.register(new RegistrationNumber("CS-TVA"), a320(), new ManufacturingDate(LocalDate.of(2020, 1, 1)),
                new SeatingCapacity(150), AircraftStatus.AVAILABLE, T0, "aircraft-r2");
        assertThat(a.getHomeReplica()).isEqualTo("aircraft-r2");
        assertThat(a.getCreatedAt()).isEqualTo(T0);
    }

    @Test
    void changingStatusRequiresTheCurrentVersion() {
        Aircraft a = Aircraft.register(new RegistrationNumber("CS-TVA"), a320(), new ManufacturingDate(LocalDate.of(2020, 1, 1)),
                new SeatingCapacity(150), AircraftStatus.AVAILABLE, T0, "aircraft-r1");
        // antes de persistir a versão é null: qualquer versão enviada está desatualizada
        assertThatThrownBy(() -> a.changeStatus(AircraftStatus.INACTIVE, 0L, T0)).isInstanceOf(StaleVersionException.class);
        assertThatThrownBy(() -> a.changeStatus(AircraftStatus.INACTIVE, null, T0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void searchCriteriaValidatesYearAndStatus() {
        assertThat(AircraftSearchCriteria.of(" A320 ", "available", 2020))
                .isEqualTo(new AircraftSearchCriteria("A320", AircraftStatus.AVAILABLE, 2020));
        assertThatThrownBy(() -> AircraftSearchCriteria.of(null, null, 1800)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AircraftSearchCriteria.of(null, "flying", null)).isInstanceOf(IllegalArgumentException.class);
    }
}
