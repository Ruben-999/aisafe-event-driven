package pt.isep.sidis.aisafe.auth.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SystemUserTest {

    private static final Instant T0 = Instant.parse("2026-09-28T10:00:00Z");

    private SystemUser user(Instant updatedAt, String origin) {
        return SystemUser.fromReplica(new Username("atcc"), "hash", Role.ATCC, true, updatedAt, origin);
    }

    @Test
    void newUserIsEnabledAndRecordsOrigin() {
        SystemUser u = SystemUser.create(new Username("atcc"), "hash", Role.ATCC, T0, "auth-r1");
        assertThat(u.isEnabled()).isTrue();
        assertThat(u.getOriginReplica()).isEqualTo("auth-r1");
        assertThat(u.getUpdatedAt()).isEqualTo(T0);
    }

    @Test
    void changeStatusUpdatesTimestampAndOrigin() {
        SystemUser u = user(T0, "auth-r1");
        u.changeStatus(false, T0.plusSeconds(5), "auth-r2");
        assertThat(u.isEnabled()).isFalse();
        assertThat(u.getUpdatedAt()).isEqualTo(T0.plusSeconds(5));
        assertThat(u.getOriginReplica()).isEqualTo("auth-r2");
    }

    @Test
    void lastWriterWinsByTimestamp() {
        SystemUser local = user(T0, "auth-r1");
        assertThat(local.isOlderThan(T0.plusMillis(1), "auth-r1")).isTrue();
        assertThat(local.isOlderThan(T0.minusMillis(1), "auth-r2")).isFalse();
    }

    @Test
    void tieIsBrokenByReplicaIdSoAllReplicasAgree() {
        SystemUser fromR1 = user(T0, "auth-r1");
        SystemUser fromR2 = user(T0, "auth-r2");
        assertThat(fromR1.isOlderThan(T0, "auth-r2")).isTrue();
        assertThat(fromR2.isOlderThan(T0, "auth-r1")).isFalse();
        assertThat(fromR1.isOlderThan(T0, "auth-r1")).isFalse(); // mesmo estado → não reaplica
    }

    @Test
    void timestampsAreTruncatedToMicrosLikePostgres() {
        SystemUser u = user(Instant.parse("2026-09-28T10:00:00.123456789Z"), "auth-r1");
        assertThat(u.getUpdatedAt()).isEqualTo(Instant.parse("2026-09-28T10:00:00.123456Z"));
        assertThat(u.isOlderThan(Instant.parse("2026-09-28T10:00:00.123456999Z"), "auth-r1")).isFalse();
    }

    @Test
    void overwriteCopiesReplicatedState() {
        SystemUser local = user(T0, "auth-r1");
        SystemUser newer = SystemUser.fromReplica(new Username("atcc"), "hash2", Role.ADMIN, false, T0.plusSeconds(1), "auth-r2");
        local.overwriteWith(newer);
        assertThat(local.getPasswordHash()).isEqualTo("hash2");
        assertThat(local.getRole()).isEqualTo(Role.ADMIN);
        assertThat(local.isEnabled()).isFalse();
        assertThat(local.getOriginReplica()).isEqualTo("auth-r2");
    }

    @Test
    void cannotOverwriteWithDifferentUser() {
        SystemUser other = SystemUser.fromReplica(new Username("admin"), "h", Role.ADMIN, true, T0, "auth-r1");
        assertThatThrownBy(() -> user(T0, "auth-r1").overwriteWith(other)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingAttributes() {
        assertThatThrownBy(() -> SystemUser.create(new Username("atcc"), " ", Role.ATCC, T0, "r1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SystemUser.create(new Username("atcc"), "h", null, T0, "r1"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
