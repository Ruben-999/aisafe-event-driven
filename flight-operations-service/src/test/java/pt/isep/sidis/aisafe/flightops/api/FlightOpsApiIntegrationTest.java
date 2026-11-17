package pt.isep.sidis.aisafe.flightops.api;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.isep.sidis.aisafe.flightops.application.DependencyUnavailableException;
import pt.isep.sidis.aisafe.flightops.application.RemoteData.*;
import pt.isep.sidis.aisafe.flightops.infrastructure.remote.OtherComponentsClient;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pt.isep.sidis.aisafe.flightops.TestTokens.bearer;

/**
 * API de ponta a ponta numa réplica isolada (H2, sem pares; Aircraft, Routes e Airports simulados): RBAC, validação,
 * códigos HTTP, HATEOAS, paginação e os contratos de estatísticas.
 * Bootstrap seed-set 1: CS-TVA (LIS→OPO, OPO→LIS, LIS→OPO amanhã) e CS-TVB (LIS→MAD).
 */
@SpringBootTest
@AutoConfigureMockMvc
class FlightOpsApiIntegrationTest {

    private static final String ATCC = bearer("atcc", "ATCC");
    private static final String BO = bearer("backoffice", "BACKOFFICE_OPERATOR");
    private static final String TECH = bearer("technician", "MAINTENANCE_TECHNICIAN");
    private static final String LIS_OPO = UUID.nameUUIDFromBytes("seed:LIS-OPO".getBytes(StandardCharsets.UTF_8)).toString();
    private static final String SEED_TVA = UUID.nameUUIDFromBytes("seed-flight:r1-tva-1".getBytes(StandardCharsets.UTF_8)).toString();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private OtherComponentsClient others;

    @BeforeEach
    void dependencies() {
        when(others.findAircraft("CS-TVA")).thenReturn(Optional.of(new AircraftInfo("CS-TVA", "737-800", 150, "AVAILABLE")));
        when(others.findAircraftModel("737-800")).thenReturn(Optional.of(new AircraftModelInfo("737-800", "Boeing", 5765.0)));
        when(others.findRoute(LIS_OPO)).thenReturn(Optional.of(new RouteInfo(LIS_OPO, "LIS", "OPO", 55, 500.0, 100, "ACTIVE")));
        when(others.findAirport("LIS")).thenReturn(Optional.of(new AirportInfo("LIS", "OPERATIONAL", List.of(new CertifiedModel("Boeing", "737-800")))));
        when(others.findAirport("OPO")).thenReturn(Optional.of(new AirportInfo("OPO", "OPERATIONAL", List.of(new CertifiedModel("Boeing", "737-800")))));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
        return b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String newFlight(String reg, String date, String time) {
        return """
                {"aircraftRegistration":"%s","routeId":"%s","date":"%s","time":"%s"}""".formatted(reg, LIS_OPO, date, time);
    }

    @Test
    void authenticationAndRoles() throws Exception {
        mvc.perform(get("/api/scheduled-flights/" + SEED_TVA)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/scheduled-flights/" + SEED_TVA).header("Authorization", TECH)).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/scheduled-flights"), BO, newFlight("CS-TVA", "2026-12-01", "08:00"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/scheduled-flights/stats/by-aircraft").header("Authorization", TECH)).andExpect(status().isForbidden());
        mvc.perform(get("/api/scheduled-flights/stats/by-aircraft").header("Authorization", BO)).andExpect(status().isOk());
        mvc.perform(get("/api/scheduled-flights/stats/by-route").header("X-Service-Key", "test-service-key")).andExpect(status().isOk());
        mvc.perform(get("/internal/scheduled-flights/" + SEED_TVA).header("Authorization", ATCC)).andExpect(status().isForbidden());
        mvc.perform(get("/internal/scheduled-flights/" + SEED_TVA).header("X-Service-Key", "test-service-key")).andExpect(status().isOk());
    }

    @Test
    void createReturnsLocationAndLinksAndRejectsOverlap() throws Exception {
        var created = mvc.perform(json(post("/api/scheduled-flights"), ATCC, newFlight("cs-tva", "2026-12-01", "08:00")))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("X-Served-By", "flightops-test"))
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.arrival").value("2026-12-01T08:55:00"))
                .andExpect(jsonPath("$._links.aircraft-flights.href").value(containsString("aircraft=CS-TVA")))
                .andReturn();
        String id = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mvc.perform(get("/api/scheduled-flights/" + id).header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(header().string("X-Partial-Result", "false"));
        mvc.perform(json(post("/api/scheduled-flights"), ATCC, newFlight("CS-TVA", "2026-12-01", "08:40")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString(id)));
    }

    @Test
    void validationAndErrorCodes() throws Exception {
        when(others.findAircraft("CS-NOP")).thenReturn(Optional.empty());
        when(others.findAircraft("CS-TNA")).thenReturn(Optional.of(new AircraftInfo("CS-TNA", "A320", 174, "UNDER_MAINTENANCE")));
        when(others.findAircraft("CS-DWN")).thenThrow(new DependencyUnavailableException("Aircraft", "down"));

        mvc.perform(json(post("/api/scheduled-flights"), ATCC, "{\"aircraftRegistration\":\"CS-TVA\"}")).andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/scheduled-flights"), ATCC, newFlight("CS-NOP", "2026-12-02", "08:00"))).andExpect(status().isNotFound());
        mvc.perform(json(post("/api/scheduled-flights"), ATCC, newFlight("CS-TNA", "2026-12-02", "08:00"))).andExpect(status().isConflict());
        mvc.perform(json(post("/api/scheduled-flights"), ATCC, newFlight("CS-DWN", "2026-12-02", "08:00"))).andExpect(status().isServiceUnavailable());
        when(others.findAirport("OPO")).thenReturn(Optional.of(new AirportInfo("OPO", "OPERATIONAL", List.of())));
        mvc.perform(json(post("/api/scheduled-flights"), ATCC, newFlight("CS-TVA", "2026-12-02", "08:00")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("not certified")));
        mvc.perform(get("/api/scheduled-flights/not-a-uuid").header("Authorization", ATCC)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/scheduled-flights/" + UUID.randomUUID()).header("Authorization", ATCC)).andExpect(status().isNotFound());
    }

    @Test
    void flightsOfAnAircraftArePaginatedInDepartureOrder() throws Exception {
        mvc.perform(get("/api/scheduled-flights?aircraft=cs-tva&size=2").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.scheduledFlights", hasSize(2)))
                .andExpect(jsonPath("$._embedded.scheduledFlights[0].originIata").value("LIS"))
                .andExpect(jsonPath("$._embedded.scheduledFlights[1].originIata").value("OPO"))
                .andExpect(jsonPath("$.page.totalElements").value(greaterThanOrEqualTo(3)));
        when(others.findAircraft("CS-ZZZ")).thenReturn(Optional.empty());
        mvc.perform(get("/api/scheduled-flights?aircraft=CS-ZZZ").header("Authorization", ATCC)).andExpect(status().isNotFound());
        when(others.findAircraft("CS-TVB")).thenThrow(new DependencyUnavailableException("Aircraft", "down"));
        mvc.perform(get("/api/scheduled-flights?aircraft=CS-TVB").header("Authorization", ATCC))
                .andExpect(status().isOk()) // leitura responde sem o Aircraft
                .andExpect(jsonPath("$._embedded.scheduledFlights[0].destinationIata").value("MAD"));
        mvc.perform(get("/api/scheduled-flights?aircraft=CS-TVA&size=500").header("Authorization", ATCC)).andExpect(status().isBadRequest());
    }

    @Test
    void statisticsContracts() throws Exception {
        mvc.perform(get("/api/scheduled-flights/stats/by-aircraft").header("X-Service-Key", "test-service-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.aircraftRegistration=='CS-TVB')].flights").value(hasItem(1)))
                .andExpect(jsonPath("$[?(@.aircraftRegistration=='CS-TVB')].totalMinutes").value(hasItem(80)));
        mvc.perform(get("/api/scheduled-flights/stats/by-route").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.routeId=='" + LIS_OPO + "')].flights").value(hasItem(greaterThanOrEqualTo(2))));
    }
}
