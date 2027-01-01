package aisafe.security.infrastructure;

import aisafe.security.application.JwtService;
import aisafe.security.domain.Role;
import aisafe.security.domain.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A3 WP4: part of the access-control matrix (role x endpoint), with the legacy tokens of this service.
 * With Keycloak the same rules apply to the roles of the realm.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("jpa")
@DisplayName("Access-control matrix")
class AccessControlMatrixTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JwtService jwtService;

    private String token(Role role) {
        return "Bearer " + jwtService.generateToken(new User(role.name().toLowerCase(), "x", role));
    }

    @Test
    @DisplayName("The CQRS fleet view needs a valid JWT")
    void fleetNeedsToken() throws Exception {
        int status = mvc.perform(get("/api/v2/fleet")).andReturn().getResponse().getStatus();
        assertNotEquals(200, status);
        mvc.perform(get("/api/v2/fleet").header("Authorization", token(Role.ATCC))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("AUDITOR can read everything, including the event history, but cannot change anything")
    void auditorIsReadOnly() throws Exception {
        mvc.perform(get("/api/v2/fleet").header("Authorization", token(Role.AUDITOR))).andExpect(status().isOk());
        int events = mvc.perform(get("/api/v3/aircraft/CS-TKA/events").header("Authorization", token(Role.AUDITOR)))
                .andReturn().getResponse().getStatus();
        assertNotEquals(403, events);
        mvc.perform(patch("/api/aircrafts/CS-TKA").header("Authorization", token(Role.AUDITOR))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("FLIGHT_PLANNER has the aircraft rights of ATCC; only ADMIN rebuilds projections")
    void plannerAndAdmin() throws Exception {
        mvc.perform(get("/api/aircrafts").header("Authorization", token(Role.FLIGHT_PLANNER))).andExpect(status().isOk());
        mvc.perform(post("/api/v3/admin/projections/fleet/rebuild").header("Authorization", token(Role.FLIGHT_PLANNER)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v3/admin/projections/fleet/rebuild").header("Authorization", token(Role.ADMIN)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("MAINTENANCE_ENGINEER has the maintenance rights")
    void engineer() throws Exception {
        mvc.perform(get("/api/maintenance/records/ongoing").header("Authorization", token(Role.MAINTENANCE_ENGINEER)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/aircrafts").header("Authorization", token(Role.MAINTENANCE_ENGINEER)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Kubernetes probes and Prometheus need no token")
    void probesAreOpen() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk());
    }
}
