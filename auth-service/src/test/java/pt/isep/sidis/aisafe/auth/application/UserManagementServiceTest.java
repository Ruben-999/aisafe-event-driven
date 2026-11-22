package pt.isep.sidis.aisafe.auth.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import pt.isep.sidis.aisafe.auth.domain.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserManagementServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-28T10:00:00Z");

    private final SystemUserRepository repository = mock(SystemUserRepository.class);
    private final UserEventPublisher replication = mock(UserEventPublisher.class);
    private UserManagementService service;

    @BeforeEach
    void setUp() {
        service = new UserManagementService(repository, new BCryptPasswordEncoder(4), replication,
                Clock.fixed(NOW, ZoneOffset.UTC), "auth-r1");
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void createStoresHashedPasswordAndPropagates() {
        SystemUser created = service.create("newuser", "secret123", Role.ATCC);

        assertThat(created.getPasswordHash()).isNotEqualTo("secret123").startsWith("$2");
        assertThat(created.getOriginReplica()).isEqualTo("auth-r1");
        assertThat(created.getUpdatedAt()).isEqualTo(NOW);
        verify(replication).userChanged(created);
    }

    @Test
    void createRejectsDuplicates() {
        when(repository.existsById(new Username("atcc"))).thenReturn(true);

        assertThatThrownBy(() -> service.create("atcc", "secret123", Role.ATCC)).isInstanceOf(UserAlreadyExistsException.class);
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(replication);
    }

    @Test
    void changeStatusUpdatesAndPropagates() {
        SystemUser existing = SystemUser.fromReplica(new Username("atcc"), "h", Role.ATCC, true, Instant.EPOCH, "bootstrap");
        when(repository.findById(new Username("atcc"))).thenReturn(Optional.of(existing));

        SystemUser updated = service.changeStatus("atcc", false);

        assertThat(updated.isEnabled()).isFalse();
        assertThat(updated.getOriginReplica()).isEqualTo("auth-r1");
        verify(replication).userChanged(updated);
    }

    @Test
    void getUnknownUserThrowsNotFound() {
        when(repository.findById(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get("ghost")).isInstanceOf(UserNotFoundException.class);
    }
}
