package aisafe.security.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Spring Security configuration class that sets up authentication and authorization rules for the application.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** Read-only role of Assignment 3: every GET of the API, including the event history. */
    static final String AUDITOR = "AUDITOR";

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final AuthenticationProvider authenticationProvider;
    private final boolean oauth2Enabled;
    private final org.springframework.beans.factory.ObjectProvider<OAuth2ResourceServerSupport> oauth2;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthFilter, AuthenticationProvider authenticationProvider,
                          @org.springframework.beans.factory.annotation.Value("${aisafe.security.oauth2.enabled:false}") boolean oauth2Enabled,
                          org.springframework.beans.factory.ObjectProvider<OAuth2ResourceServerSupport> oauth2) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.authenticationProvider = authenticationProvider;
        this.oauth2Enabled = oauth2Enabled;
        this.oauth2 = oauth2;
    }

    @Bean
    public RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy("""
                ROLE_ADMIN > ROLE_BACKOFFICE_OPERATOR
                ROLE_ADMIN > ROLE_ATCC
                ROLE_ADMIN > ROLE_MAINTENANCE_TECHNICIAN
                ROLE_ADMIN > ROLE_MAINTENANCE_SUPERVISOR
                ROLE_ADMIN > ROLE_FLIGHT_PLANNER
                ROLE_ADMIN > ROLE_MAINTENANCE_ENGINEER
                ROLE_ADMIN > ROLE_AUDITOR
                ROLE_FLIGHT_PLANNER > ROLE_ATCC
                ROLE_FLIGHT_PLANNER > ROLE_BACKOFFICE_OPERATOR
                ROLE_MAINTENANCE_ENGINEER > ROLE_MAINTENANCE_TECHNICIAN
                ROLE_MAINTENANCE_ENGINEER > ROLE_MAINTENANCE_SUPERVISOR
                """);
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/auth/**").access((authentication, ctx) ->
                                new org.springframework.security.authorization.AuthorizationDecision(!oauth2Enabled))
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/users/**").hasRole("ADMIN")
                        .requestMatchers("/h2-console/**").permitAll()
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/docs.html", "/docs/**").permitAll()
                        // A3 WP2/WP4: probes and metrics stay open for Kubernetes and Prometheus; the rest needs a token
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus", "/actuator/info").permitAll()
                        .requestMatchers("/actuator/**").hasAnyRole("ADMIN", AUDITOR)
                        // A2 CQRS read model: valid JWT required (zero trust)
                        .requestMatchers(HttpMethod.GET, "/api/v2/fleet/**").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR",
                                "MAINTENANCE_TECHNICIAN", "MAINTENANCE_SUPERVISOR", "SERVICE", AUDITOR)
                        // A3 WP1: temporal query and audit trail of the aircraft event store
                        .requestMatchers(HttpMethod.GET, "/api/v3/aircraft/**").hasAnyRole("FLIGHT_PLANNER",
                                "MAINTENANCE_ENGINEER", "ATCC", "SERVICE", AUDITOR)
                        .requestMatchers("/api/admin/**").hasRole("ADMIN") // A3 WP3 - dead letter queues
                        .requestMatchers("/api/v3/admin/**").hasRole("ADMIN") // A3 WP1 - projection rebuild
                        // WP #1A/1B - Aircraft
                        .requestMatchers(HttpMethod.POST, "/api/aircrafts").hasRole("ATCC") // US102
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/search").hasAnyRole("ATCC", AUDITOR) // US104 (includes US224)
                        .requestMatchers(HttpMethod.PATCH, "/api/aircrafts/*/status").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR") // US105
                        .requestMatchers(HttpMethod.PATCH, "/api/aircrafts/*").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC") // EXTRAS (Update Aircraft)
                        .requestMatchers(HttpMethod.DELETE, "/api/aircrafts/*").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR") // EXTRAS (Delete Aircraft)
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/compatible-routes").hasAnyRole("ATCC", AUDITOR) // US203
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/operational-hours").hasAnyRole("ATCC", AUDITOR) // US206
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/utilization").hasAnyRole("ATCC", AUDITOR) // US204 (supporting)
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/fuel-efficiency").hasAnyRole("ATCC", AUDITOR) // US227 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC", AUDITOR) // US103, US205
                        .requestMatchers(HttpMethod.POST, "/api/aircrafts/import").hasRole("BACKOFFICE_OPERATOR") // US225 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR", AUDITOR) // US103
                        // WP #1A/1B - Aircraft Models
                        .requestMatchers(HttpMethod.POST, "/api/aircraftModels").hasRole("BACKOFFICE_OPERATOR") // US101, US202
                        .requestMatchers(HttpMethod.PATCH, "/api/aircraftModels/*").hasRole("BACKOFFICE_OPERATOR") // US201
                        .requestMatchers(HttpMethod.DELETE, "/api/aircraftModels/*").hasRole("BACKOFFICE_OPERATOR") // EXTRAS (Delete Model)
                        .requestMatchers(HttpMethod.GET, "/api/aircraftModels/top-utilized").hasAnyRole("BACKOFFICE_OPERATOR", AUDITOR) // US204
                        .requestMatchers(HttpMethod.POST, "/api/aircraftModels/import").hasRole("BACKOFFICE_OPERATOR") // US225 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/aircraftModels/*/image").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC", AUDITOR) // US202
                        .requestMatchers(HttpMethod.PATCH, "/api/aircraftModels/*/image").hasRole("BACKOFFICE_OPERATOR") // US202
                        // Inter-service lookup (used by airports-routes-service). With OAuth2 it needs a token, e.g. a
                        // client-credentials token of the calling service (zero trust); the legacy mode keeps A2 behaviour.
                        .requestMatchers(HttpMethod.GET, "/api/aircraftModels/*").access((authentication, ctx) ->
                                new org.springframework.security.authorization.AuthorizationDecision(!oauth2Enabled
                                        || (authentication.get() != null && authentication.get().isAuthenticated()
                                        && !(authentication.get() instanceof org.springframework.security.authentication.AnonymousAuthenticationToken))))
                        .requestMatchers(HttpMethod.GET, "/api/aircraftModels").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC", AUDITOR) // US103
                        // WP #4A/4B - Maintenance
                        .requestMatchers(HttpMethod.POST, "/api/maintenance/templates/import").hasRole("MAINTENANCE_TECHNICIAN") // US225 (BONUS)
                        .requestMatchers(HttpMethod.POST, "/api/maintenance/records/import").hasRole("MAINTENANCE_TECHNICIAN") // US225 (BONUS)
                        .requestMatchers(HttpMethod.POST, "/api/maintenance/templates").hasRole("MAINTENANCE_TECHNICIAN") // US115b
                        .requestMatchers(HttpMethod.POST, "/api/maintenance/records").hasRole("MAINTENANCE_TECHNICIAN") // US115a
                        .requestMatchers(HttpMethod.POST, "/api/maintenance/parts").hasAnyRole("MAINTENANCE_TECHNICIAN", "MAINTENANCE_SUPERVISOR") // US226 (BONUS)
                        .requestMatchers(HttpMethod.PATCH, "/api/maintenance/records/*").hasRole("MAINTENANCE_TECHNICIAN") // US119
                        .requestMatchers(HttpMethod.PATCH, "/api/maintenance/templates/*").hasRole("MAINTENANCE_TECHNICIAN") // EXTRAS (Update Template)
                        .requestMatchers(HttpMethod.PATCH, "/api/maintenance/parts/*").hasAnyRole("MAINTENANCE_TECHNICIAN", "MAINTENANCE_SUPERVISOR") // US226 (BONUS)
                        .requestMatchers(HttpMethod.DELETE, "/api/maintenance/records/*").hasRole("MAINTENANCE_TECHNICIAN") // EXTRAS (Delete Record)
                        .requestMatchers(HttpMethod.DELETE, "/api/maintenance/templates/*").hasRole("MAINTENANCE_TECHNICIAN") // EXTRAS (Delete Template)
                        .requestMatchers(HttpMethod.DELETE, "/api/maintenance/parts/*").hasAnyRole("MAINTENANCE_TECHNICIAN", "MAINTENANCE_SUPERVISOR") // US226 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/parts/search").hasAnyRole("MAINTENANCE_TECHNICIAN", "MAINTENANCE_SUPERVISOR", "ATCC", AUDITOR) // US226 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/hours").hasAnyRole("ATCC", AUDITOR) // US117
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/due").hasAnyRole("MAINTENANCE_SUPERVISOR", "MAINTENANCE_TECHNICIAN", "ATCC", AUDITOR) // US222
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/search").hasAnyRole("MAINTENANCE_TECHNICIAN", "MAINTENANCE_SUPERVISOR", "ATCC", AUDITOR) // US218, US217
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/ongoing").hasAnyRole("MAINTENANCE_SUPERVISOR", "MAINTENANCE_TECHNICIAN", "ATCC", AUDITOR) // US219
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/aircraft/*").hasAnyRole("MAINTENANCE_TECHNICIAN", "ATCC", AUDITOR) // US116
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/cost/aircraft/*").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR", "MAINTENANCE_SUPERVISOR", AUDITOR) // US220
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/cost/model/*").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR", "MAINTENANCE_SUPERVISOR", AUDITOR) // US220
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/turnaround/model/*").hasAnyRole("MAINTENANCE_SUPERVISOR", "MAINTENANCE_TECHNICIAN", "ATCC", AUDITOR) // US221
                        .anyRequest().authenticated()
                )
                .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authenticationProvider(authenticationProvider)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::disable));

        if (oauth2Enabled) {
            // A3 WP4: tokens issued by Keycloak, validated locally (signature, issuer, audience, expiry)
            OAuth2ResourceServerSupport support = oauth2.getObject();
            http.oauth2ResourceServer(o -> o.jwt(jwt -> jwt
                    .decoder(support.jwtDecoder())
                    .jwtAuthenticationConverter(support.authenticationConverter())));
        }

        return http.build();
    }
}
