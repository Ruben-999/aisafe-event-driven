package pt.isep.sidis.aisafe.auth.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.isep.sidis.aisafe.auth.application.UserEventPayload;
import pt.isep.sidis.aisafe.auth.application.UserReplicaEventHandler;
import pt.isep.sidis.aisafe.auth.infrastructure.security.JwtTokenProvider;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import pt.isep.sidis.aisafe.messaging.outbox.Outbox;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Testes de ponta a ponta da API (contexto Spring completo, H2 em memória, sem pares).
 * Os utilizadores do bootstrap estão disponíveis (admin/admin123, atcc/atcc123, ...).
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthApiIntegrationTest {


    @Autowired
    private MockMvc mvc;

    @Autowired
    private JwtTokenProvider tokenProvider;

    @Autowired
    private Outbox outbox;

    @Autowired
    private UserReplicaEventHandler replicaEventHandler;

    @Autowired
    private ObjectMapper json;

    private String bearer(String username, String role) {
        return "Bearer " + tokenProvider.generate(username, role).token();
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    // --- Login ---

    @Test
    void loginWithBootstrapUserReturnsToken() throws Exception {
        mvc.perform(json(post("/api/v1/auth/login"), "{\"username\":\"atcc\",\"password\":\"atcc123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value(notNullValue()))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.role").value("ATCC"));
    }

    @Test
    void loginWithWrongPasswordReturns401() throws Exception {
        mvc.perform(json(post("/api/v1/auth/login"), "{\"username\":\"atcc\",\"password\":\"nope\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginWithMissingFieldsReturns400() throws Exception {
        mvc.perform(json(post("/api/v1/auth/login"), "{\"username\":\"atcc\"}"))
                .andExpect(status().isBadRequest());
    }

    // --- Gestão de utilizadores (ADMIN) ---

    @Test
    void usersEndpointRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/auth/users")).andExpect(status().isUnauthorized());
    }

    @Test
    void usersEndpointForbidsNonAdmins() throws Exception {
        mvc.perform(get("/api/v1/auth/users").header("Authorization", bearer("atcc", "ATCC")))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidTokenIsTreatedAsUnauthenticated() throws Exception {
        mvc.perform(get("/api/v1/auth/users").header("Authorization", "Bearer garbage"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminCreatesUserWhoCanThenLogin() throws Exception {
        mvc.perform(json(post("/api/v1/auth/users"), "{\"username\":\"new.tech\",\"password\":\"secret123\",\"role\":\"MAINTENANCE_TECHNICIAN\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.endsWith("/api/v1/auth/users/new.tech")))
                .andExpect(jsonPath("$.username").value("new.tech"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        mvc.perform(json(post("/api/v1/auth/login"), "{\"username\":\"new.tech\",\"password\":\"secret123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MAINTENANCE_TECHNICIAN"));
    }

    @Test
    void duplicateUserReturns409() throws Exception {
        mvc.perform(json(post("/api/v1/auth/users"), "{\"username\":\"admin\",\"password\":\"secret123\",\"role\":\"ADMIN\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isConflict());
    }

    @Test
    void invalidCreateRequestReturns400() throws Exception {
        mvc.perform(json(post("/api/v1/auth/users"), "{\"username\":\"x y\",\"password\":\"secret123\",\"role\":\"ADMIN\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/auth/users"), "{\"username\":\"shortpw\",\"password\":\"123\",\"role\":\"ADMIN\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void disabledUserCannotLogin() throws Exception {
        mvc.perform(json(post("/api/v1/auth/users"), "{\"username\":\"temp.user\",\"password\":\"secret123\",\"role\":\"ATCC\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isCreated());

        mvc.perform(json(patch("/api/v1/auth/users/temp.user/status"), "{\"enabled\":false}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        mvc.perform(json(post("/api/v1/auth/login"), "{\"username\":\"temp.user\",\"password\":\"secret123\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownUserReturns404() throws Exception {
        mvc.perform(get("/api/v1/auth/users/ghost").header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isNotFound());
    }

    @Test
    void internalApiOfA1NoLongerExists() throws Exception {
        // No A2 a replicação entre instâncias é por eventos (AMQP); não há /internal/** por HTTP.
        mvc.perform(get("/internal/users").header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isForbidden());
    }

    // --- Replicação por eventos (outbox + LWW) ---

    @Test
    void creatingAndUpdatingUserWritesAuthUserChangedEventsToOutbox() throws Exception {
        mvc.perform(json(post("/api/v1/auth/users"), "{\"username\":\"evt.user\",\"password\":\"secret123\",\"role\":\"ATCC\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isCreated());

        mvc.perform(json(patch("/api/v1/auth/users/evt.user/status"), "{\"enabled\":false}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isOk());

        var events = outbox.history(MessagingNames.EVENTS_EXCHANGE).stream()
                .filter(e -> UserEventPayload.EVENT_USER_CHANGED.equals(e.type()))
                .filter(e -> e.body().contains("\"username\":\"evt.user\""))
                .toList();
        assertThat(events).hasSize(2);
        assertThat(events.get(0).routingKey()).isEqualTo("auth.user.changed");
        assertThat(events.get(1).body()).contains("\"enabled\":false");
    }

    @Test
    void receivingRemoteUserEventReplicatesWithLwwAndInboxIdempotency() throws Exception {
        String hash = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4).encode("remote123");
        Instant t1 = Instant.parse("2026-11-22T10:00:00Z");
        Instant t0 = Instant.parse("2026-11-22T09:00:00Z");
        Instant t2 = Instant.parse("2026-11-22T11:00:00Z");

        String createEventId = UUID.randomUUID().toString();
        EventEnvelope created = new EventEnvelope(createEventId, UserEventPayload.EVENT_USER_CHANGED, 1, "remote.op", 0,
                t1, "auth-r2", UUID.randomUUID().toString(), null,
                json.valueToTree(Map.of("username", "remote.op", "passwordHash", hash, "role", "BACKOFFICE_OPERATOR",
                        "enabled", true, "updatedAt", t1.toString(), "originInstance", "auth-r2", "extraField", "ignored")));
        replicaEventHandler.handle(created);
        // Duplicado com o mesmo eventId → ignorado pela Inbox
        replicaEventHandler.handle(created);

        mvc.perform(json(post("/api/v1/auth/login"), "{\"username\":\"remote.op\",\"password\":\"remote123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("BACKOFFICE_OPERATOR"));

        // Evento mais antigo (t0 < t1) → ignorado por LWW (utilizador continua ativo)
        EventEnvelope stale = new EventEnvelope(UUID.randomUUID().toString(), UserEventPayload.EVENT_USER_CHANGED, 1,
                "remote.op", 0, t0, "auth-r2", UUID.randomUUID().toString(), null,
                json.valueToTree(new UserEventPayload("remote.op", hash, "BACKOFFICE_OPERATOR", false, t0, "auth-r2")));
        replicaEventHandler.handle(stale);
        mvc.perform(json(post("/api/v1/auth/login"), "{\"username\":\"remote.op\",\"password\":\"remote123\"}"))
                .andExpect(status().isOk());

        // Evento mais recente (t2 > t1) desativa o utilizador → login passa a devolver 401
        EventEnvelope disabled = new EventEnvelope(UUID.randomUUID().toString(), UserEventPayload.EVENT_USER_CHANGED, 1,
                "remote.op", 1, t2, "auth-r2", UUID.randomUUID().toString(), null,
                json.valueToTree(new UserEventPayload("remote.op", hash, "BACKOFFICE_OPERATOR", false, t2, "auth-r2")));
        replicaEventHandler.handle(disabled);
        mvc.perform(json(post("/api/v1/auth/login"), "{\"username\":\"remote.op\",\"password\":\"remote123\"}"))
                .andExpect(status().isUnauthorized());
    }

    // --- Observabilidade ---

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void prometheusMetricsEndpointIsPublicAndExposesOutboxGauge() throws Exception {
        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("aisafe_outbox_pending")));
    }
}
