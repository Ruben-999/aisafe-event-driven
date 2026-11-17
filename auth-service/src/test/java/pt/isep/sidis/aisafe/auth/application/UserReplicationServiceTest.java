package pt.isep.sidis.aisafe.auth.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pt.isep.sidis.aisafe.auth.domain.Role;
import pt.isep.sidis.aisafe.auth.domain.SystemUser;
import pt.isep.sidis.aisafe.auth.domain.SystemUserRepository;
import pt.isep.sidis.aisafe.auth.domain.Username;
import pt.isep.sidis.aisafe.auth.infrastructure.peers.PeerClient;
import pt.isep.sidis.aisafe.auth.infrastructure.peers.ReplicaProperties;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class UserReplicationServiceTest {

    private static final Instant T0 = Instant.parse("2026-09-28T10:00:00Z");
    private static final String PEER_A = "http://peer-a";
    private static final String PEER_B = "http://peer-b";

    private final SystemUserRepository repository = mock(SystemUserRepository.class);
    private final PeerClient peerClient = mock(PeerClient.class);
    private UserReplicationService service;

    @BeforeEach
    void setUp() {
        ReplicaProperties props = new ReplicaProperties("auth-r1", List.of(PEER_A, PEER_B), "k", null, null, null);
        service = new UserReplicationService(repository, peerClient, props);
        when(repository.findById(any())).thenReturn(Optional.empty());
    }

    private ReplicatedUserState state(String username, boolean enabled, Instant updatedAt, String origin) {
        return new ReplicatedUserState(username, "hash", Role.ATCC, enabled, updatedAt, origin);
    }

    private SystemUser localUser(boolean enabled, Instant updatedAt, String origin) {
        SystemUser user = SystemUser.fromReplica(new Username("atcc"), "hash", Role.ATCC, enabled, updatedAt, origin);
        when(repository.findById(new Username("atcc"))).thenReturn(Optional.of(user));
        return user;
    }

    @Test
    void unknownUserIsCreated() {
        assertThat(service.apply(state("newuser", true, T0, "auth-r2"))).isEqualTo(UserReplicationService.ApplyResult.CREATED);
        verify(repository).save(any());
    }

    @Test
    void newerStateOverwritesLocal() {
        SystemUser local = localUser(true, T0, "auth-r1");

        var result = service.apply(state("atcc", false, T0.plusSeconds(1), "auth-r2"));

        assertThat(result).isEqualTo(UserReplicationService.ApplyResult.UPDATED);
        assertThat(local.isEnabled()).isFalse();
        verify(repository).save(local);
    }

    @Test
    void olderStateIsIgnored() {
        SystemUser local = localUser(false, T0, "auth-r1");

        var result = service.apply(state("atcc", true, T0.minusSeconds(1), "auth-r2"));

        assertThat(result).isEqualTo(UserReplicationService.ApplyResult.IGNORED);
        assertThat(local.isEnabled()).isFalse();
        verify(repository, never()).save(any());
    }

    @Test
    void propagateSendsToEveryPeer() {
        service.propagate(SystemUser.create(new Username("atcc"), "hash", Role.ATCC, T0, "auth-r1"));

        verify(peerClient).pushUser(eq(PEER_A), any());
        verify(peerClient).pushUser(eq(PEER_B), any());
    }

    @Test
    void propagateRetriesAFailingPeerAndStillReachesTheOthers() {
        doThrow(new RuntimeException("down")).when(peerClient).pushUser(eq(PEER_A), any());

        service.propagate(SystemUser.create(new Username("atcc"), "hash", Role.ATCC, T0, "auth-r1"));

        verify(peerClient, times(3)).pushUser(eq(PEER_A), any());
        verify(peerClient).pushUser(eq(PEER_B), any());
    }

    @Test
    void antiEntropyMergesAvailablePeersAndSkipsUnavailableOnes() {
        when(peerClient.fetchAllUsers(PEER_A)).thenThrow(new RuntimeException("connection refused"));
        when(peerClient.fetchAllUsers(PEER_B)).thenReturn(List.of(state("missed", true, T0, "auth-r2")));

        service.syncFromPeers();

        verify(repository).save(argThatUsername("missed"));
    }

    private static SystemUser argThatUsername(String username) {
        return org.mockito.ArgumentMatchers.argThat(u -> u != null && u.getUsername().value().equals(username));
    }
}
