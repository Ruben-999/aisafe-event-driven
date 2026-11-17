package pt.isep.sidis.aisafe.routes.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.isep.sidis.aisafe.routes.application.AirportDirectory;
import pt.isep.sidis.aisafe.routes.application.AirportInfo;
import pt.isep.sidis.aisafe.routes.application.FlightUsageDirectory;
import pt.isep.sidis.aisafe.routes.application.DependencyUnavailableException;
import pt.isep.sidis.aisafe.routes.application.RouteFlightCount;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pt.isep.sidis.aisafe.routes.TestTokens.bearer;

/**
 * API de ponta a ponta numa réplica isolada (H2, sem pares; Airports e Flight Ops simulados): RBAC, validação,
 * códigos HTTP, HATEOAS, histórico, contratos e dependências em baixo.
 * Bootstrap seed-set 1: LIS→OPO, OPO→LIS, LIS→FAO, LIS→MAD.
 */
@SpringBootTest(properties = "aisafe.bootstrap.seed-set=1")
@AutoConfigureMockMvc
class RouteApiIntegrationTest {

    private static final String ATCC = bearer("atcc", "ATCC");
    private static final String BO = bearer("backoffice", "BACKOFFICE_OPERATOR");
    private static final String TECH = bearer("technician", "MAINTENANCE_TECHNICIAN");
    private static final String SEED_LIS_OPO = UUID.nameUUIDFromBytes("seed:LIS-OPO".getBytes(StandardCharsets.UTF_8)).toString();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AirportDirectory airportsDir;

    @MockitoBean
    private FlightUsageDirectory usageDir;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
        return b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String newRoute(String from, String to) {
        return """
                {"originIata":"%s","destinationIata":"%s","estimatedFlightTimeMinutes":75,
                 "minimumRangeKm":1000,"minimumCapacity":120}""".formatted(from, to);
    }

    private void airport(String iata, double lat, double lon, String status) {
        when(airportsDir.findAirport(iata)).thenReturn(Optional.of(new AirportInfo(iata, lat, lon, status)));
    }

    @Test
    void authenticationAndRoles() throws Exception {
        mvc.perform(get("/api/v1/routes/" + SEED_LIS_OPO)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/routes/" + SEED_LIS_OPO).header("Authorization", TECH)).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/v1/routes"), BO, newRoute("OPO", "FAO"))).andExpect(status().isForbidden());
        mvc.perform(get("/internal/routes/" + SEED_LIS_OPO).header("Authorization", ATCC)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/routes/stats/by-airport").header("Authorization", BO)).andExpect(status().isOk());
    }

    @Test
    void getByIdWithHateoasLinksAndReplicaHeaders() throws Exception {
        mvc.perform(get("/api/v1/routes/" + SEED_LIS_OPO).header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Served-By", "routes-test"))
                .andExpect(header().string("X-Partial-Result", "false"))
                .andExpect(jsonPath("$.originIata").value("LIS"))
                .andExpect(jsonPath("$.distanceKm").value(277.8))
                .andExpect(jsonPath("$.storedOn").value("routes-test"))
                .andExpect(jsonPath("$._links.history.href").exists());
        mvc.perform(get("/api/v1/routes/" + UUID.randomUUID()).header("Authorization", ATCC)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/routes/not-a-uuid").header("Authorization", ATCC)).andExpect(status().isBadRequest());
    }

    @Test
    void createRouteValidatedWithAirports() throws Exception {
        airport("OPO", 41.2481, -8.6814, "OPERATIONAL");
        airport("MAD", 40.4936, -3.5668, "OPERATIONAL");

        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("opo", "mad")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/routes/")))
                .andExpect(jsonPath("$.originIata").value("OPO"))
                .andExpect(jsonPath("$.distanceKm").value(438.1))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("OPO", "MAD"))).andExpect(status().isConflict());
    }

    @Test
    void createRouteErrors() throws Exception {
        airport("FAO", 37.0144, -7.9659, "CLOSED");
        when(airportsDir.findAirport("XYZ")).thenReturn(Optional.empty());
        when(airportsDir.findAirport("LHR")).thenThrow(new DependencyUnavailableException("Airports", "all 2 replicas failed or are unavailable"));

        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("FAO", "OPO"))).andExpect(status().isUnprocessableContent());
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("XYZ", "OPO"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail", containsString("does not exist")));
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("LHR", "OPO"))).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail", containsString("Airports")));
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("LIS", "LIS"))).andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/routes"), ATCC, "{\"originIata\":\"LISBON\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void updateDeactivateAndHistory() throws Exception {
        airport("FAO", 37.0144, -7.9659, "OPERATIONAL");
        airport("OPO", 41.2481, -8.6814, "OPERATIONAL");
        MvcResult created = mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("FAO", "OPO")))
                .andExpect(status().isCreated()).andReturn();
        String location = created.getResponse().getHeader("Location");
        String path = location.substring(location.indexOf("/api/v1/routes/"));

        mvc.perform(json(patch(path), BO, "{\"minimumRangeKm\":1500,\"estimatedFlightTimeMinutes\":75}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.minimumRangeKm").value(1500.0));
        mvc.perform(json(patch(path), ATCC, "{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(json(patch(path), ATCC, "{\"status\":\"INACTIVE\"}")).andExpect(status().isConflict());
        mvc.perform(json(patch(path), ATCC, "{}")).andExpect(status().isBadRequest());

        mvc.perform(get(path + "/history").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[1].previousMinimumRangeKm").value(1000.0))
                .andExpect(jsonPath("$[1].newMinimumRangeKm").value(1500.0))
                .andExpect(jsonPath("$[1].previousEstimatedFlightTimeMinutes").doesNotExist())
                .andExpect(jsonPath("$[2].newStatus").value("INACTIVE"));
    }

    @Test
    void searchAndRoutesByAirport() throws Exception {
        mvc.perform(get("/api/v1/routes/search?origin=LIS").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.routes[*].destinationIata", hasItems("FAO", "MAD", "OPO")));
        airport("OPO", 41.2481, -8.6814, "OPERATIONAL");
        mvc.perform(get("/api/v1/routes/by-airport/OPO").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.routes", hasSize(greaterThanOrEqualTo(2))));
        when(airportsDir.findAirport("ZZZ")).thenReturn(Optional.empty());
        mvc.perform(get("/api/v1/routes/by-airport/ZZZ").header("Authorization", ATCC)).andExpect(status().isNotFound());
        // Airports em baixo: a consulta responde na mesma (leitura → disponibilidade)
        when(airportsDir.findAirport("LIS")).thenThrow(new DependencyUnavailableException("Airports", "down"));
        mvc.perform(get("/api/v1/routes/by-airport/LIS").header("Authorization", ATCC)).andExpect(status().isOk());
    }

    @Test
    void networkOperations() throws Exception {
        mvc.perform(get("/api/v1/routes/active?sortBy=distance").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].destinationIata").value("MAD"))
                .andExpect(jsonPath("$[0].usageCount").doesNotExist());

        when(usageDir.flightsByRoute()).thenReturn(List.of(new RouteFlightCount(SEED_LIS_OPO, 7)));
        mvc.perform(get("/api/v1/routes/active?sortBy=popularity").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(SEED_LIS_OPO))
                .andExpect(jsonPath("$[0].usageCount").value(7));
        when(usageDir.flightsByRoute()).thenThrow(new DependencyUnavailableException("Flight Operations", "down"));
        mvc.perform(get("/api/v1/routes/active").header("Authorization", ATCC)).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/v1/routes/active?sortBy=price").header("Authorization", ATCC)).andExpect(status().isBadRequest());

        mvc.perform(get("/api/v1/routes/network/total-distance").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeRoutes", greaterThanOrEqualTo(4)));

        airport("OPO", 41.2481, -8.6814, "OPERATIONAL");
        airport("MAD", 40.4936, -3.5668, "OPERATIONAL");
        mvc.perform(get("/api/v1/routes/alternatives?origin=OPO&destination=MAD").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].numberOfStops").value(1))
                .andExpect(jsonPath("$[0].legs[1].destinationIata").value("MAD"));
    }

    @Test
    void contractsUsedByAircraftAndAirports() throws Exception {
        // US203 (Aircraft): A320 — alcance 6100 km, 150 lugares → cumpre as rotas de 500/1000 km do seed 1
        mvc.perform(get("/api/v1/routes/compatible?range=6100&capacity=150").header("Authorization", BO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].originIata", hasItem("LIS")))
                .andExpect(jsonPath("$[0].minimumRangeKm").exists())
                .andExpect(jsonPath("$[0].estimatedFlightTimeMinutes").exists());
        mvc.perform(get("/api/v1/routes/compatible?range=100&capacity=50").header("Authorization", BO))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        // US210 (Airports): nº de rotas por aeroporto (origem + destino)
        mvc.perform(get("/api/v1/routes/stats/by-airport").header("Authorization", BO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].iataCode").value("LIS"))
                .andExpect(jsonPath("$[0].routeCount", greaterThanOrEqualTo(4)));
    }
}
