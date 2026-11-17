package pt.isep.sidis.aisafe.aircraft.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pt.isep.sidis.aisafe.aircraft.TestTokens.bearer;

/**
 * API de ponta a ponta numa réplica isolada (H2, sem pares): RBAC, validação, códigos HTTP, HATEOAS,
 * optimistic locking e API interna. Os dados do bootstrap (seed-set 1) estão disponíveis.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AircraftApiIntegrationTest {

    private static final String SERVICE_KEY = "test-service-key";
    private static final String BO = bearer("backoffice", "BACKOFFICE_OPERATOR");
    private static final String ATCC = bearer("atcc", "ATCC");
    private static final String TECH = bearer("technician", "MAINTENANCE_TECHNICIAN");

    @Autowired
    private MockMvc mvc;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
        return b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    // --- Autenticação / autorização ---

    @Test
    void requestsWithoutTokenAre401() throws Exception {
        mvc.perform(get("/api/aircrafts/CS-TVA")).andExpect(status().isUnauthorized());
    }

    @Test
    void expiredOrForgedTokensAre401() throws Exception {
        String expired = "Bearer " + pt.isep.sidis.aisafe.aircraft.TestTokens.token("atcc", "ATCC",
                pt.isep.sidis.aisafe.aircraft.TestTokens.SECRET, Instant.now().minusSeconds(10));
        String forged = "Bearer " + pt.isep.sidis.aisafe.aircraft.TestTokens.token("atcc", "ATCC",
                "another-secret-that-is-at-least-32-bytes-long!!", Instant.now().plusSeconds(60));
        mvc.perform(get("/api/aircrafts/CS-TVA").header("Authorization", expired)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/aircrafts/CS-TVA").header("Authorization", forged)).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongRoleIs403() throws Exception {
        mvc.perform(json(post("/api/aircraft-models"), TECH, "{}")).andExpect(status().isForbidden());
        mvc.perform(json(patch("/api/aircrafts/CS-TVA/status"), TECH, "{\"status\":\"INACTIVE\",\"version\":0}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void internalApiRequiresTheServiceIdentity() throws Exception {
        mvc.perform(get("/internal/aircrafts/CS-TVA").header("Authorization", BO)).andExpect(status().isForbidden());
        mvc.perform(get("/internal/aircrafts/CS-TVA").header("X-Service-Key", "wrong")).andExpect(status().isUnauthorized());
        mvc.perform(get("/internal/aircrafts/CS-TVA").header("X-Service-Key", SERVICE_KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.homeReplica").value("aircraft-test"));
    }

    @Test
    void otherComponentsCanReadWithTheServiceIdentity() throws Exception {
        mvc.perform(get("/api/aircrafts/CS-TVA").header("X-Service-Key", SERVICE_KEY)).andExpect(status().isOk());
    }

    // --- Modelos ---

    @Test
    void createModelReturns201WithLinksAndEtag() throws Exception {
        mvc.perform(json(post("/api/aircraft-models"), BO, """
                        {"manufacturer":"boeing","modelName":"787-9","standardCapacity":290,
                         "fuelCapacity":126206,"maximumRange":14140,"cruisingSpeed":903,"image":"https://img/787.png"}"""))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/aircraft-models/787-9")))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.manufacturer").value("Boeing"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$._links.self.href").exists());
    }

    @Test
    void duplicateModelIs409AndInvalidModelIs400() throws Exception {
        mvc.perform(json(post("/api/aircraft-models"), BO, """
                        {"manufacturer":"Airbus","modelName":"A320","standardCapacity":150,
                         "fuelCapacity":24000,"maximumRange":6100,"cruisingSpeed":840}"""))
                .andExpect(status().isConflict());
        mvc.perform(json(post("/api/aircraft-models"), BO, """
                        {"manufacturer":"Cessna","modelName":"172","standardCapacity":4,
                         "fuelCapacity":200,"maximumRange":1200,"cruisingSpeed":200}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/aircraft-models"), BO, """
                        {"manufacturer":"Airbus","modelName":"A999","standardCapacity":-1,
                         "fuelCapacity":200,"maximumRange":1200,"cruisingSpeed":200}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("standardCapacity")));
    }

    @Test
    void updateSpecificationsUsesIfMatchForOptimisticLocking() throws Exception {
        mvc.perform(json(post("/api/aircraft-models"), BO, """
                        {"manufacturer":"Embraer","modelName":"E175","standardCapacity":76,
                         "fuelCapacity":9400,"maximumRange":4074,"cruisingSpeed":829}"""))
                .andExpect(status().isCreated());
        String specs = """
                {"standardCapacity":80,"fuelCapacity":9400,"maximumRange":4100,"cruisingSpeed":829}""";
        mvc.perform(json(patch("/api/aircraft-models/E175/specifications"), BO, specs).header("If-Match", "\"1\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.standardCapacity").value(80));
        mvc.perform(json(patch("/api/aircraft-models/E175/specifications"), BO, specs).header("If-Match", "\"1\""))
                .andExpect(status().isConflict());
        mvc.perform(json(patch("/api/aircraft-models/E175/specifications"), BO, specs))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listAndGetModels() throws Exception {
        mvc.perform(get("/api/aircraft-models").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.aircraftModels[*].modelName", hasItem("A320")));
        mvc.perform(get("/api/aircraft-models/NOPE").header("Authorization", ATCC)).andExpect(status().isNotFound());
    }

    // --- Aeronaves ---

    @Test
    void registerAndReadAnAircraft() throws Exception {
        mvc.perform(json(post("/api/aircrafts"), ATCC, """
                        {"registrationNumber":"cs-tzz","modelName":"A320","manufacturingDate":"2021-04-01",
                         "seatingCapacity":168}"""))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/aircrafts/CS-TZZ")))
                .andExpect(header().string("X-Served-By", "aircraft-test"))
                .andExpect(jsonPath("$.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.storedOn").value("aircraft-test"))
                .andExpect(jsonPath("$._links.aircraft-model.href", containsString("/api/aircraft-models/A320")));
        mvc.perform(get("/api/aircrafts/CS-TZZ").header("Authorization", BO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seatingCapacity").value(168));
    }

    @Test
    void registrationErrors() throws Exception {
        mvc.perform(json(post("/api/aircrafts"), BO, """
                        {"registrationNumber":"CS-TVA","modelName":"A320","manufacturingDate":"2021-04-01","seatingCapacity":150}"""))
                .andExpect(status().isConflict());
        mvc.perform(json(post("/api/aircrafts"), BO, """
                        {"registrationNumber":"BAD","modelName":"A320","manufacturingDate":"2021-04-01","seatingCapacity":150}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/aircrafts"), BO, """
                        {"registrationNumber":"CS-TQQ","modelName":"Concorde","manufacturingDate":"2021-04-01","seatingCapacity":100}"""))
                .andExpect(status().isNotFound());
        mvc.perform(json(post("/api/aircrafts"), BO, """
                        {"registrationNumber":"CS-TQR","modelName":"A320","manufacturingDate":"2999-01-01","seatingCapacity":100}"""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchIsPaginatedWithLinks() throws Exception {
        mvc.perform(get("/api/aircrafts?model=737-800&size=1").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Partial-Result", "false"))
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$._embedded.aircrafts[0].registrationNumber").value("CS-TVA"))
                .andExpect(jsonPath("$._links.next.href").exists());
        mvc.perform(get("/api/aircrafts?status=UNDER_MAINTENANCE").header("Authorization", ATCC))
                .andExpect(jsonPath("$._embedded.aircrafts[0].registrationNumber").value("CS-TNA"));
        mvc.perform(get("/api/aircrafts?status=FLYING").header("Authorization", ATCC)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/aircrafts?size=1000").header("Authorization", ATCC)).andExpect(status().isBadRequest());
    }

    @Test
    void statusUpdateWithOptimisticLocking() throws Exception {
        mvc.perform(json(post("/api/aircrafts"), BO, """
                        {"registrationNumber":"CS-TST","modelName":"A320","manufacturingDate":"2021-04-01","seatingCapacity":150}"""))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/aircrafts/CS-TST/status").header("Authorization", ATCC))
                .andExpect(jsonPath("$.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.assignableToFlights").value(true));
        mvc.perform(json(patch("/api/aircrafts/CS-TST/status"), ATCC, "{\"status\":\"UNDER_MAINTENANCE\",\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_MAINTENANCE"))
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(json(patch("/api/aircrafts/CS-TST/status"), ATCC, "{\"status\":\"AVAILABLE\",\"version\":0}"))
                .andExpect(status().isConflict());
        mvc.perform(json(patch("/api/aircrafts/CS-TST/status"), ATCC, "{\"status\":\"BROKEN\",\"version\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(patch("/api/aircrafts/CS-NONE/status"), ATCC, "{\"status\":\"INACTIVE\",\"version\":0}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void reportsDependingOnUnavailableComponentsAre503() throws Exception {
        // Nos testes não há réplicas de Routes nem de Flight Ops configuradas: degradação graciosa → 503.
        mvc.perform(get("/api/aircrafts/CS-TVA/compatible-routes").header("Authorization", ATCC))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail", containsString("Routes")));
        mvc.perform(get("/api/aircrafts/operational-hours").header("Authorization", ATCC))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/aircraft-models/top-utilized").header("Authorization", BO))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void healthAndReplicaInfo() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/api/replica").header("Authorization", BO))
                .andExpect(jsonPath("$.replicaId").value("aircraft-test"));
    }
}
