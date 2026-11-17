package pt.isep.sidis.aisafe.maintenance.api;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pt.isep.sidis.aisafe.maintenance.application.DependencyUnavailableException;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftModelInfo;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.FlightStats;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplate;
import pt.isep.sidis.aisafe.maintenance.infrastructure.remote.OtherComponentsClient;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pt.isep.sidis.aisafe.maintenance.TestTokens.bearer;

/**
 * API de ponta a ponta numa réplica isolada (H2, sem pares; Aircraft e Flight Ops simulados): RBAC, validação,
 * códigos HTTP, Saga vista de fora (cabeçalho e compensação), relatórios e alertas.
 * Bootstrap seed-set 1: CS-TVA e CS-TVB (A-Check concluído) e CS-TNA (C-Check em curso).
 */
@SpringBootTest
@AutoConfigureMockMvc
class MaintenanceApiIntegrationTest {

    private static final String TECH = bearer("technician", "MAINTENANCE_TECHNICIAN");
    private static final String SUPERVISOR = bearer("supervisor", "MAINTENANCE_SUPERVISOR");
    private static final String ATCC = bearer("atcc", "ATCC");
    private static final String BO = bearer("backoffice", "BACKOFFICE_OPERATOR");
    private static final String A_CHECK = MaintenanceTemplate.idFor("A-Check");
    private static final String SEED_TVA = UUID.nameUUIDFromBytes("seed:r1-tva-a".getBytes(StandardCharsets.UTF_8)).toString();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private OtherComponentsClient others;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
        return b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String newRecord(String reg, String templateId) {
        return """
                {"aircraftRegistration":"%s","templateId":"%s","description":"Unscheduled A-Check",
                 "startDate":"2026-10-14","expectedDurationMinutes":300,"componentCategory":"EXTERIOR"}"""
                .formatted(reg, templateId);
    }

    private void aircraft(String reg, String model, String status) {
        when(others.findAircraft(reg)).thenReturn(Optional.of(new AircraftInfo(reg, model, status, 0L)));
    }

    @Test
    void authenticationAndRoles() throws Exception {
        mvc.perform(get("/api/maintenance-records/" + SEED_TVA)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/maintenance-records/" + SEED_TVA).header("Authorization", BO)).andExpect(status().isForbidden());
        mvc.perform(get("/api/maintenance-records/ongoing").header("Authorization", TECH)).andExpect(status().isForbidden());
        mvc.perform(get("/api/maintenance-records/reports/costs?type=MODEL").header("Authorization", SUPERVISOR)).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/maintenance-records"), ATCC, newRecord("CS-TVA", A_CHECK))).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/maintenance-templates"), ATCC, "{}")).andExpect(status().isForbidden());
        mvc.perform(get("/internal/maintenance-records/" + SEED_TVA).header("Authorization", TECH)).andExpect(status().isForbidden());
        mvc.perform(get("/internal/maintenance-records/" + SEED_TVA).header("X-Service-Key", "test-service-key")).andExpect(status().isOk());
    }

    @Test
    void getByIdWithEtagLinksAndReplicaHeaders() throws Exception {
        mvc.perform(get("/api/maintenance-records/" + SEED_TVA).header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(header().string("X-Served-By", "maintenance-test"))
                .andExpect(header().string("X-Partial-Result", "false"))
                .andExpect(jsonPath("$.aircraftRegistration").value("CS-TVA"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$._links.template.href").value(containsString(A_CHECK)));
        mvc.perform(get("/api/maintenance-records/" + UUID.randomUUID()).header("Authorization", ATCC))
                .andExpect(status().isNotFound());
    }

    @Test
    void openRunsTheSagaAndCompleteReleasesTheAircraft() throws Exception {
        aircraft("CS-API", "A320", "AVAILABLE");

        var created = mvc.perform(json(post("/api/maintenance-records"), TECH, newRecord("CS-API", A_CHECK)))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Aircraft-Status-Action", "SET_UNDER_MAINTENANCE"))
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("ONGOING"))
                .andExpect(jsonPath("$.modelName").value("A320"))
                .andReturn();
        String id = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        mvc.perform(json(patch("/api/maintenance-records/" + id + "/complete"), TECH, "{\"notes\":\"ok\",\"cost\":900}"))
                .andExpect(status().isBadRequest()); // sem If-Match
        mvc.perform(json(patch("/api/maintenance-records/" + id + "/complete"), TECH, "{\"notes\":\"ok\",\"cost\":900}")
                        .header("If-Match", "\"7\""))
                .andExpect(status().isConflict());

        aircraft("CS-API", "A320", "UNDER_MAINTENANCE");
        mvc.perform(json(patch("/api/maintenance-records/" + id + "/complete"), TECH, "{\"notes\":\"ok\",\"cost\":900}")
                        .header("If-Match", "\"0\""))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Aircraft-Status-Action", "SET_AVAILABLE"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.cost").value(900.0));
        mvc.perform(json(patch("/api/maintenance-records/" + id + "/component"), SUPERVISOR, "{\"componentCategory\":\"ENGINE\"}"))
                .andExpect(status().isConflict()); // já concluído
    }

    @Test
    void openValidationAndDependencyErrors() throws Exception {
        aircraft("CS-WID", "A330-900", "AVAILABLE");
        aircraft("CS-AIR", "A320", "IN_FLIGHT");
        when(others.findAircraft("CS-NONE")).thenReturn(Optional.empty());
        when(others.findAircraft("CS-DOWN")).thenThrow(new DependencyUnavailableException("Aircraft", "down"));

        mvc.perform(json(post("/api/maintenance-records"), TECH, "{\"aircraftRegistration\":\"CS-TVA\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/maintenance-records"), TECH, newRecord("CS-NONE", A_CHECK)))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(json(post("/api/maintenance-records"), TECH, newRecord("CS-WID", MaintenanceTemplate.idFor("Unknown"))))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(json(post("/api/maintenance-records"), TECH, newRecord("CS-WID", MaintenanceTemplate.idFor("Engine Overhaul"))
                        .replace("EXTERIOR", "ENGINE")))
                .andExpect(status().isCreated()); // Engine Overhaul só se aplica ao A330-900
        mvc.perform(json(post("/api/maintenance-records"), TECH, newRecord("CS-AIR", A_CHECK)))
                .andExpect(status().isConflict());
        mvc.perform(json(post("/api/maintenance-records"), TECH, newRecord("CS-DOWN", A_CHECK)))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void sagaCompensationIsVisibleInTheResponse() throws Exception {
        aircraft("CS-CMP", "A320", "AVAILABLE");
        when(others.changeAircraftStatus(eq("CS-CMP"), any(), anyLong()))
                .thenThrow(new DependencyUnavailableException("Aircraft", "all replicas failed"));

        var res = mvc.perform(json(post("/api/maintenance-records"), TECH, newRecord("CS-CMP", A_CHECK)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.compensation").value("record CANCELLED"))
                .andReturn();
        String id = JsonPath.read(res.getResponse().getContentAsString(), "$.recordId");

        mvc.perform(get("/api/maintenance-records/" + id).header("Authorization", TECH))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancellationReason").value(containsString("Saga compensated")));
    }

    @Test
    void searchAndQueries() throws Exception {
        aircraft("CS-TVA", "737-800", "AVAILABLE");
        when(others.findAircraft("CS-ZZZ")).thenReturn(Optional.empty());

        mvc.perform(get("/api/maintenance-records/aircraft/CS-TVA").header("Authorization", TECH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.maintenanceRecords[*].aircraftRegistration", everyItem(is("CS-TVA"))));
        mvc.perform(get("/api/maintenance-records/aircraft/CS-ZZZ").header("Authorization", TECH))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/maintenance-records/search?component=avionics").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.maintenanceRecords[*].aircraftRegistration", hasItem("CS-TVB")));
        mvc.perform(get("/api/maintenance-records/search?component=WINGS").header("Authorization", ATCC))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/maintenance-records/ongoing").header("Authorization", SUPERVISOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.maintenanceRecords[*].aircraftRegistration", hasItem("CS-TNA")))
                .andExpect(jsonPath("$._embedded.maintenanceRecords[*].status", everyItem(is("ONGOING"))));
    }

    @Test
    void reports() throws Exception {
        mvc.perform(get("/api/maintenance-records/fleet/maintenance-hours").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHours").value(greaterThan(0.0)));
        mvc.perform(get("/api/maintenance-records/reports/costs?type=MODEL").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reportType").value("MODEL"))
                .andExpect(jsonPath("$.items[?(@.identifier=='737-800')].totalCost").value(hasItem(6000.0)));
        mvc.perform(get("/api/maintenance-records/reports/costs?type=ROUTE").header("Authorization", ATCC))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/maintenance-records/reports/turnaround-time").header("Authorization", SUPERVISOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.modelName=='737-800')].avgTurnaroundMinutes").value(hasItem(480.0)));
    }

    @Test
    void alertsUseTheFleetAndDegradeWithoutFlightOps() throws Exception {
        when(others.fleet()).thenReturn(List.of(new AircraftInfo("CS-TVA", "737-800", "AVAILABLE", 0L),
                new AircraftInfo("CS-TVB", "737-800", "AVAILABLE", 0L), new AircraftInfo("PR-OFF", "E195-E2", "INACTIVE", 0L)));
        when(others.flightStatsByAircraft()).thenThrow(new DependencyUnavailableException("Flight Operations", "down"));

        // CS-TVA: A-Check há 44 dias (intervalo 30) → vencido; C-Check nunca feito nas duas.
        mvc.perform(get("/api/maintenance-records/alerts").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.flightHoursCheck").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.aircraftChecked").value(2)) // a inativa não conta
                .andExpect(jsonPath("$.alerts[?(@.aircraftRegistration=='CS-TVA' && @.templateName=='A-Check')].reason")
                        .value(hasItem(startsWith("CALENDAR_DAYS"))))
                .andExpect(jsonPath("$.alerts[?(@.aircraftRegistration=='CS-TVB' && @.templateName=='A-Check')]").isEmpty())
                .andExpect(jsonPath("$.alerts[?(@.templateName=='C-Check')].reason", everyItem(is("NEVER_PERFORMED"))));

        doReturn(List.of(new FlightStats("CS-TVB", 400, 31_200))).when(others).flightStatsByAircraft();
        mvc.perform(get("/api/maintenance-records/alerts").header("Authorization", SUPERVISOR))
                .andExpect(jsonPath("$.flightHoursCheck").value("OK"))
                .andExpect(jsonPath("$.alerts[?(@.aircraftRegistration=='CS-TVB' && @.templateName=='A-Check')].reason")
                        .value(hasItem(startsWith("FLIGHT_HOURS"))));

        doThrow(new DependencyUnavailableException("Aircraft", "down")).when(others).fleet();
        mvc.perform(get("/api/maintenance-records/alerts").header("Authorization", ATCC))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void templatesAreValidatedAgainstAircraftModels() throws Exception {
        when(others.findAircraftModel("A320")).thenReturn(Optional.of(new AircraftModelInfo("A320", "Airbus")));
        when(others.findAircraftModel("B747")).thenReturn(Optional.empty());
        when(others.findAircraftModel("E195-E2")).thenThrow(new DependencyUnavailableException("Aircraft", "down"));
        String body = """
                {"templateName":"%s","templateType":"INSPECTION","calendarDays":7,
                 "checklist":["Walk-around"],"applicableModels":["%s"]}""";

        mvc.perform(json(post("/api/maintenance-templates"), BO, body.formatted("Weekly Check", "A320")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(MaintenanceTemplate.idFor("Weekly Check")));
        mvc.perform(json(post("/api/maintenance-templates"), TECH, body.formatted("weekly check", "A320")))
                .andExpect(status().isConflict());
        mvc.perform(json(post("/api/maintenance-templates"), BO, body.formatted("Jumbo Check", "B747")))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(json(post("/api/maintenance-templates"), BO, body.formatted("Regional Check", "E195-E2")))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/api/maintenance-templates").header("Authorization", SUPERVISOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.templates[*].name", hasItems("A-Check", "Weekly Check")));
    }
}
