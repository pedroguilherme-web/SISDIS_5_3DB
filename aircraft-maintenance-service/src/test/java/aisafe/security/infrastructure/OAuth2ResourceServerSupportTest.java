package aisafe.security.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OAuth2ResourceServerSupportTest {

    private static final String ISSUER = "http://keycloak:8080/realms/aisafe";

    private Jwt jwt(String issuer, List<String> audience, Instant expires) {
        return Jwt.withTokenValue("t").header("alg", "RS256")
                .issuer(issuer).audience(audience).subject("u1").claim("preferred_username", "planner1")
                .claim("realm_access", Map.of("roles", List.of("flight_planner", "offline_access")))
                .claim("resource_access", Map.of("aircraft-maintenance-service", Map.of("roles", List.of("auditor"))))
                .issuedAt(expires.minusSeconds(300)).expiresAt(expires).build();
    }

    @Test
    void mapsRealmAndClientRolesToAuthorities() {
        List<String> roles = OAuth2ResourceServerSupport.roles(jwt(ISSUER, List.of("aircraft-maintenance-service"),
                Instant.now().plusSeconds(300))).stream().map(GrantedAuthority::getAuthority).toList();

        assertTrue(roles.containsAll(List.of("ROLE_FLIGHT_PLANNER", "ROLE_AUDITOR")));
    }

    @Test
    void acceptsOnlyTheRightIssuerAudienceAndExpiry() {
        var validator = OAuth2ResourceServerSupport.validator(ISSUER, "aircraft-maintenance-service");
        Instant later = Instant.now().plusSeconds(300);

        assertFalse(validator.validate(jwt(ISSUER, List.of("aircraft-maintenance-service"), later)).hasErrors());
        assertTrue(validator.validate(jwt(ISSUER, List.of("airports-routes-service"), later)).hasErrors(), "audience");
        assertTrue(validator.validate(jwt("http://evil/realms/x", List.of("aircraft-maintenance-service"), later)).hasErrors(), "issuer");
        assertTrue(validator.validate(jwt(ISSUER, List.of("aircraft-maintenance-service"), Instant.now().minusSeconds(120))).hasErrors(), "expired");
    }
}
