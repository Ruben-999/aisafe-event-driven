package pt.isep.sidis.aisafe.airports.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.isep.sidis.aisafe.airports.application.AircraftModelDirectory;
import pt.isep.sidis.aisafe.airports.application.RouteCountDirectory;

import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pt.isep.sidis.aisafe.airports.TestTokens.bearer;

/**
 * API de ponta a ponta numa réplica isolada (H2, sem pares; Aircraft e Routes simulados): RBAC, validação,
 * códigos HTTP, HATEOAS, regras do agregado e dependências em baixo. Bootstrap seed-set 1 (OPO, LIS, FAO).
 */
@SpringBootTest(properties = "aisafe.bootstrap.seed-set=1")
@AutoConfigureMockMvc
class AirportApiIntegrationTest {

    private static final String BO = bearer("backoffice", "BACKOFFICE_OPERATOR");
    private static final String ATCC = bearer("atcc", "ATCC");
    private static final String TECH = bearer("technician", "MAINTENANCE_TECHNICIAN");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AircraftModelDirectory models;

    @MockitoBean
    private RouteCountDirectory routeCounts;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
        return b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static final String NEW_AIRPORT = """
            {"iataCode":"%s","name":"Test Airport","city":"Braga","country":"Portugal","region":"Europe",
             "timezone":"Europe/Lisbon","latitude":41.5,"longitude":-8.4,
             "runways":[{"name":"18/36","length":2000,"orientation":"18"}],
             "facilities":[{"type":"terminal","identifier":"T1","description":"Main"}]}""";

    @Test
    void authenticationAndRoles() throws Exception {
        mvc.perform(get("/api/v1/airports/OPO")).andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/v1/airports"), ATCC, NEW_AIRPORT.formatted("BGZ"))).andExpect(status().isForbidden());
        mvc.perform(json(patch("/api/v1/airports/OPO/status"), TECH, "{\"state\":\"CLOSED\"}")).andExpect(status().isForbidden());
        mvc.perform(get("/internal/airports/OPO").header("Authorization", BO)).andExpect(status().isForbidden());
    }

    @Test
    void registerAndView() throws Exception {
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("bgz")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/airports/BGZ")))
                .andExpect(jsonPath("$.status").value("OPERATIONAL"))
                .andExpect(jsonPath("$.storedOn").value("airports-test"))
                .andExpect(jsonPath("$.facilities[0].type").value("TERMINAL"))
                .andExpect(jsonPath("$._links.update-status.href").exists());
        mvc.perform(get("/api/v1/airports/bgz").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Served-By", "airports-test"))
                .andExpect(jsonPath("$.runways[0].length").value(2000.0));
    }

    @Test
    void registrationValidationAndConflicts() throws Exception {
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("OPO"))).andExpect(status().isConflict());
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("XX"))).andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("VVV").replace("Europe/Lisbon", "Nowhere/City")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("WWW")
                        .replace("\"runways\":[{\"name\":\"18/36\",\"length\":2000,\"orientation\":\"18\"}]", "\"runways\":[]")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/airports/ZZZ").header("Authorization", ATCC)).andExpect(status().isNotFound());
    }

    @Test
    void searchIsCaseInsensitiveContains() throws Exception {
        mvc.perform(get("/api/v1/airports?country=portu").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Partial-Result", "false"))
                .andExpect(jsonPath("$._embedded.airports[*].iataCode", hasItem("LIS")));
        mvc.perform(get("/api/v1/airports?city=nowhere").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded").doesNotExist());
    }

    @Test
    void statusTransitions() throws Exception {
        mvc.perform(json(patch("/api/v1/airports/FAO/status"), BO, "{\"state\":\"under_maintenance\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNDER_MAINTENANCE"));
        mvc.perform(json(patch("/api/v1/airports/FAO/status"), BO, "{\"state\":\"UNDER_MAINTENANCE\"}"))
                .andExpect(status().isConflict());
        mvc.perform(json(patch("/api/v1/airports/FAO/status"), BO, "{\"state\":\"OPEN\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void certificationIsValidatedAgainstKnownAircraftModels() throws Exception {
        doThrow(new IllegalStateException("Aircraft model 'Concorde' does not exist."))
                .when(models).requireModel("Concorde", "Aerospatiale");

        mvc.perform(json(post("/api/v1/airports/OPO/certifications"), ATCC, "{\"manufacturer\":\"Embraer\",\"modelName\":\"E195-E2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.certifiedModels[*].modelName", hasItem("E195-E2")));
        mvc.perform(json(post("/api/v1/airports/OPO/certifications"), ATCC, "{\"manufacturer\":\"Airbus\",\"modelName\":\"A320\"}"))
                .andExpect(status().isConflict()); // já certificado pelo bootstrap
        mvc.perform(json(post("/api/v1/airports/OPO/certifications"), BO, "{\"manufacturer\":\"Aerospatiale\",\"modelName\":\"Concorde\"}"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void facilitiesPhotosAndDetails() throws Exception {
        mvc.perform(json(post("/api/v1/airports/LIS/facilities"), BO, "{\"type\":\"GATE\",\"identifier\":\"B12\"}"))
                .andExpect(status().isOk());
        mvc.perform(json(post("/api/v1/airports/LIS/facilities"), BO, "{\"type\":\"gate\",\"identifier\":\"B12\"}"))
                .andExpect(status().isConflict());
        mvc.perform(json(post("/api/v1/airports/LIS/photos"), BO, "{\"url\":\"https://img/lis.jpg\",\"caption\":\"Terminal 1\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.photos[0].caption").value("Terminal 1"));
        mvc.perform(json(patch("/api/v1/airports/LIS/details"), BO, """
                        {"operatingHours":{"operates24Hours":false,"opens":"06:00","closes":"23:30"},
                         "contacts":[{"type":"email","value":"info@lis.pt"}]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operatingHours.opens").value("06:00:00"))
                .andExpect(jsonPath("$.contacts[0].type").value("EMAIL"));
        mvc.perform(json(patch("/api/v1/airports/LIS/details"), BO, "{}")).andExpect(status().isBadRequest());
    }

    @Test
    void statistics() throws Exception {
        when(routeCounts.routeCountsByAirport()).thenReturn(Map.of("LIS", 12L, "OPO", 5L));
        mvc.perform(get("/api/v1/airports/statistics/busiest?limit=2").header("Authorization", BO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].iataCode").value("LIS"))
                .andExpect(jsonPath("$[0].routeCount").value(12))
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/api/v1/airports/grouped?by=country").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].groupKey", hasItem("Portugal")));
        mvc.perform(get("/api/v1/airports/grouped?by=planet").header("Authorization", ATCC)).andExpect(status().isBadRequest());
    }
}
