package pt.isep.sidis.aisafe.auth.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.isep.sidis.aisafe.auth.infrastructure.security.JwtTokenProvider;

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

    private static final String SERVICE_KEY = "test-service-key";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JwtTokenProvider tokenProvider;

    private String bearer(String username, String role) {
        return "Bearer " + tokenProvider.generate(username, role).token();
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    // --- Login ---

    @Test
    void loginWithBootstrapUserReturnsToken() throws Exception {
        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"atcc\",\"password\":\"atcc123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value(notNullValue()))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.role").value("ATCC"));
    }

    @Test
    void loginWithWrongPasswordReturns401() throws Exception {
        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"atcc\",\"password\":\"nope\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginWithMissingFieldsReturns400() throws Exception {
        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"atcc\"}"))
                .andExpect(status().isBadRequest());
    }

    // --- Gestão de utilizadores (ADMIN) ---

    @Test
    void usersEndpointRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/auth/users")).andExpect(status().isUnauthorized());
    }

    @Test
    void usersEndpointForbidsNonAdmins() throws Exception {
        mvc.perform(get("/api/auth/users").header("Authorization", bearer("atcc", "ATCC")))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidTokenIsTreatedAsUnauthenticated() throws Exception {
        mvc.perform(get("/api/auth/users").header("Authorization", "Bearer garbage"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminCreatesUserWhoCanThenLogin() throws Exception {
        mvc.perform(json(post("/api/auth/users"), "{\"username\":\"new.tech\",\"password\":\"secret123\",\"role\":\"MAINTENANCE_TECHNICIAN\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.endsWith("/api/auth/users/new.tech")))
                .andExpect(jsonPath("$.username").value("new.tech"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"new.tech\",\"password\":\"secret123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("MAINTENANCE_TECHNICIAN"));
    }

    @Test
    void duplicateUserReturns409() throws Exception {
        mvc.perform(json(post("/api/auth/users"), "{\"username\":\"admin\",\"password\":\"secret123\",\"role\":\"ADMIN\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isConflict());
    }

    @Test
    void invalidCreateRequestReturns400() throws Exception {
        mvc.perform(json(post("/api/auth/users"), "{\"username\":\"x y\",\"password\":\"secret123\",\"role\":\"ADMIN\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/auth/users"), "{\"username\":\"shortpw\",\"password\":\"123\",\"role\":\"ADMIN\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void disabledUserCannotLogin() throws Exception {
        mvc.perform(json(post("/api/auth/users"), "{\"username\":\"temp.user\",\"password\":\"secret123\",\"role\":\"ATCC\"}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isCreated());

        mvc.perform(json(patch("/api/auth/users/temp.user/status"), "{\"enabled\":false}")
                        .header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        mvc.perform(json(post("/api/auth/login"), "{\"username\":\"temp.user\",\"password\":\"secret123\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownUserReturns404() throws Exception {
        mvc.perform(get("/api/auth/users/ghost").header("Authorization", bearer("admin", "ADMIN")))
                .andExpect(status().isNotFound());
    }

    // --- API interna entre réplicas ---

    @Test
    void internalEndpointsRequireServiceKey() throws Exception {
        mvc.perform(get("/internal/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/users").header("X-Service-Key", "wrong")).andExpect(status().isUnauthorized());
        // Um JWT de utilizador (mesmo ADMIN) não dá acesso à API interna.
        mvc.perform(get("/internal/users").header("Authorization", bearer("admin", "ADMIN"))).andExpect(status().isForbidden());
    }

    @Test
    void internalSnapshotListsUsersWithHashes() throws Exception {
        mvc.perform(get("/internal/users").header("X-Service-Key", SERVICE_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].username", hasItem("admin")))
                .andExpect(jsonPath("$[0].passwordHash").value(notNullValue()));
    }

    @Test
    void internalPutAppliesReplicatedUser() throws Exception {
        String body = "{\"username\":\"replicated\",\"passwordHash\":\"$2a$04$abcdefghijklmnopqrstuuM5N6ZyfFzY7qvx0zP3aF1vR8kqYyBqW\","
                + "\"role\":\"ATCC\",\"enabled\":true,\"updatedAt\":\"2026-09-28T10:00:00Z\",\"originReplica\":\"auth-r2\"}";

        mvc.perform(json(put("/internal/users/replicated"), body).header("X-Service-Key", SERVICE_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("CREATED"));
        mvc.perform(json(put("/internal/users/replicated"), body).header("X-Service-Key", SERVICE_KEY))
                .andExpect(jsonPath("$.result").value("IGNORED"));
    }

    // --- Observabilidade ---

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
