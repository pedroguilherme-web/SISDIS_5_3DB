package aisafe.security.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import org.springframework.http.HttpStatus;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/**
 * Spring Security configuration class that sets up authentication and authorization rules for the application.
 */
@Configuration
@EnableWebSecurity
@ConditionalOnProperty(name = "aisafe.security.oauth2.enabled", havingValue = "false", matchIfMissing = true)
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final AuthenticationProvider authenticationProvider;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthFilter, AuthenticationProvider authenticationProvider) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.authenticationProvider = authenticationProvider;
    }

    @Bean
    public RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy("""
                ROLE_ADMIN > ROLE_BACKOFFICE_OPERATOR
                ROLE_ADMIN > ROLE_ATCC
                ROLE_ADMIN > ROLE_MAINTENANCE_TECHNICIAN
                ROLE_ADMIN > ROLE_MAINTENANCE_SUPERVISOR
                """);
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/register").hasRole("ADMIN")
                        .requestMatchers("/api/auth/**").denyAll()
                        .requestMatchers("/error").permitAll()
                        // Kubernetes probes and Prometheus scraping
                        .requestMatchers("/actuator/health/liveness", "/actuator/health/readiness", "/actuator/prometheus").permitAll()
                        .requestMatchers("/api/users/**").hasRole("ADMIN")
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/docs.html", "/docs/**").permitAll()
                        // WP #1A - Aircraft
                        .requestMatchers(HttpMethod.POST, "/api/aircrafts").hasRole("ATCC") // US102
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/search").hasRole("ATCC") // US104 (includes US224)
                        .requestMatchers(HttpMethod.PATCH, "/api/aircrafts/*/status").hasRole("ATCC") // US105
                        .requestMatchers(HttpMethod.PATCH, "/api/aircrafts/*").hasRole("BACKOFFICE_OPERATOR") // EXTRAS (Update Aircraft)
                        .requestMatchers(HttpMethod.DELETE, "/api/aircrafts/*").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR") // EXTRAS (Delete Aircraft)
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/compatible-routes").hasRole("ATCC") // US203
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/operational-hours").hasRole("ATCC") // US206
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/utilization").hasRole("ATCC") // US204 (supporting)
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/fuel-efficiency").hasRole("ATCC") // US227 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC") // US103, US205
                        .requestMatchers(HttpMethod.POST, "/api/aircrafts/import").hasRole("BACKOFFICE_OPERATOR") // US225 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR") // US103
                        // WP #1A/1B - Aircraft Models
                        .requestMatchers(HttpMethod.POST, "/api/aircraftModels").hasRole("BACKOFFICE_OPERATOR") // US101, US202
                        .requestMatchers(HttpMethod.PATCH, "/api/aircraftModels/*").hasRole("BACKOFFICE_OPERATOR") // US201
                        .requestMatchers(HttpMethod.DELETE, "/api/aircraftModels/*").hasRole("BACKOFFICE_OPERATOR") // EXTRAS (Delete Model)
                        .requestMatchers(HttpMethod.GET, "/api/aircraftModels/top-utilized").hasRole("BACKOFFICE_OPERATOR") // US204
                        .requestMatchers(HttpMethod.POST, "/api/aircraftModels/import").hasRole("BACKOFFICE_OPERATOR") // US225 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/aircraftModels/*/image").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC") // US202
                        .requestMatchers(HttpMethod.PATCH, "/api/aircraftModels/*/image").hasRole("BACKOFFICE_OPERATOR") // US202
                        .requestMatchers(HttpMethod.GET, "/api/aircraftModels/*").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC") // US103
                        .requestMatchers(HttpMethod.GET, "/api/aircraftModels").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC") // US103
                        // WP #2A/2B - Airports
                        .requestMatchers(HttpMethod.POST, "/api/airports").hasRole("BACKOFFICE_OPERATOR") // US106, US207
                        .requestMatchers(HttpMethod.POST, "/api/airports/import").hasRole("BACKOFFICE_OPERATOR") // US225 (BONUS)
                        .requestMatchers(HttpMethod.POST, "/api/airports/*/photos").hasRole("BACKOFFICE_OPERATOR") // US207
                        .requestMatchers(HttpMethod.POST, "/api/airports/*/certifications").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC") // US106a
                        .requestMatchers(HttpMethod.GET, "/api/airports/search").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR") // US108
                        .requestMatchers(HttpMethod.GET, "/api/airports/statistics/**").hasRole("BACKOFFICE_OPERATOR") // US210
                        .requestMatchers(HttpMethod.GET, "/api/airports/grouped").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR") // US211
                        .requestMatchers(HttpMethod.GET, "/api/airports/*/photos/*").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC") // US207
                        .requestMatchers(HttpMethod.GET, "/api/airports/*/routes").hasRole("ATCC") // US209
                        .requestMatchers(HttpMethod.GET, "/api/airports/*").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC") // US107
                        .requestMatchers(HttpMethod.PATCH, "/api/airports/*/status").hasRole("BACKOFFICE_OPERATOR") // US109
                        .requestMatchers(HttpMethod.PATCH, "/api/airports/*/details").hasRole("BACKOFFICE_OPERATOR") // US208
                        .requestMatchers(HttpMethod.DELETE, "/api/airports/*").hasRole("BACKOFFICE_OPERATOR") // EXTRAS (Delete Airport)
                        // CQRS/P2 API aliases
                        .requestMatchers(HttpMethod.POST, "/api/v1/airports").hasRole("BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.POST, "/api/v1/airports/import").hasRole("BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/airports/*/status").hasRole("BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/airports/*/details").hasRole("BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/airports/*").hasRole("BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.GET, "/api/v1/airports/search").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.GET, "/api/v1/airports/*").hasAnyRole("BACKOFFICE_OPERATOR", "ATCC")
                        .requestMatchers(HttpMethod.GET, "/api/v1/airports").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR")
                        // WP #3A/3B - Routes and Flights
                        .requestMatchers(HttpMethod.GET, "/api/routes/export").hasRole("BACKOFFICE_OPERATOR") // US228 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/export").hasRole("BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.POST, "/api/routes/import").hasRole("BACKOFFICE_OPERATOR") // US225 (BONUS)
                        .requestMatchers(HttpMethod.POST, "/api/v1/routes/import").hasRole("BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.POST, "/api/flights/import").hasRole("BACKOFFICE_OPERATOR") // US225 (BONUS)
                        .requestMatchers(HttpMethod.POST, "/api/flights").hasRole("ATCC") // US212
                        .requestMatchers(HttpMethod.GET, "/api/flights").hasRole("ATCC") // US213
                        .requestMatchers(HttpMethod.GET, "/api/flights/reports/utilization").hasRole("BACKOFFICE_OPERATOR") // US229 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/network/total-distance").hasRole("ATCC") // US215
                        .requestMatchers(HttpMethod.GET, "/api/routes/alternatives").hasRole("ATCC") // US216
                        .requestMatchers(HttpMethod.POST, "/api/routes").hasRole("ATCC") // US110
                        .requestMatchers(HttpMethod.POST, "/api/v1/routes").hasRole("ATCC")
                        .requestMatchers(HttpMethod.PUT, "/api/routes/*/*").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR") // US112
                        .requestMatchers(HttpMethod.PUT, "/api/v1/routes/*/*").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.PATCH, "/api/routes/*/*/deactivate").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR") // US112
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/routes/*/*/deactivate").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR")
                        .requestMatchers(HttpMethod.GET, "/api/routes/airport/*").hasRole("ATCC") // US113
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/airport/*").hasRole("ATCC")
                        .requestMatchers(HttpMethod.GET, "/api/routes/search").hasRole("ATCC") // US114
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/search").hasRole("ATCC")
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/alternatives").hasRole("ATCC")
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/*/*/history").hasRole("ATCC")
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/*/*").hasRole("ATCC")
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes").hasRole("ATCC")
                        .requestMatchers(HttpMethod.GET, "/api/v2/routes").hasRole("ATCC")
                        .requestMatchers(HttpMethod.GET, "/api/routes/*/*").hasRole("ATCC") // US113
                        .requestMatchers(HttpMethod.GET, "/api/routes/*/*/history").hasRole("ATCC") // US111
                        .requestMatchers(HttpMethod.GET, "/api/routes").hasRole("ATCC") // US214
                        .requestMatchers(HttpMethod.DELETE, "/api/routes/*/*").hasRole("ATCC") // EXTRAS (Delete Route)
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/routes/*/*").hasRole("ATCC")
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
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/parts/search").hasAnyRole("MAINTENANCE_TECHNICIAN", "MAINTENANCE_SUPERVISOR", "ATCC") // US226 (BONUS)
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/hours").hasRole("ATCC") // US117
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/due").hasAnyRole("MAINTENANCE_SUPERVISOR", "MAINTENANCE_TECHNICIAN", "ATCC") // US222
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/search").hasAnyRole("MAINTENANCE_TECHNICIAN", "MAINTENANCE_SUPERVISOR", "ATCC") // US218, US217
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/ongoing").hasAnyRole("MAINTENANCE_SUPERVISOR", "MAINTENANCE_TECHNICIAN", "ATCC") // US219
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/aircraft/*").hasAnyRole("MAINTENANCE_TECHNICIAN", "ATCC") // US116
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/cost/aircraft/*").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR", "MAINTENANCE_SUPERVISOR") // US220
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/cost/model/*").hasAnyRole("ATCC", "BACKOFFICE_OPERATOR", "MAINTENANCE_SUPERVISOR") // US220
                        .requestMatchers(HttpMethod.GET, "/api/maintenance/records/turnaround/model/*").hasAnyRole("MAINTENANCE_SUPERVISOR", "MAINTENANCE_TECHNICIAN", "ATCC") // US221
                        .anyRequest().authenticated()
                )
                .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authenticationProvider(authenticationProvider)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
