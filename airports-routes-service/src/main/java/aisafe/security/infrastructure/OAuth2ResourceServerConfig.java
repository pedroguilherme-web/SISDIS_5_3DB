package aisafe.security.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

@Configuration
@EnableMethodSecurity
@ConditionalOnProperty(name = "aisafe.security.oauth2.enabled", havingValue = "true")
public class OAuth2ResourceServerConfig {

    @Bean
    public SecurityFilterChain oauth2FilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health/liveness", "/actuator/health/readiness",
                        "/actuator/prometheus", "/v3/api-docs/**", "/swagger-ui/**").permitAll()
                .requestMatchers("/actuator/**").hasAnyRole("ADMIN", "AUDITOR")
                .requestMatchers("/api/admin/dlq/**").hasRole("ADMIN")
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/**")
                    .hasAnyRole("ADMIN", "FLIGHT_PLANNER", "MAINTENANCE_ENGINEER", "AUDITOR")
                .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/**")
                    .hasAnyRole("ADMIN", "FLIGHT_PLANNER", "MAINTENANCE_ENGINEER")
                .requestMatchers(org.springframework.http.HttpMethod.PUT, "/api/**").hasAnyRole("ADMIN", "FLIGHT_PLANNER", "MAINTENANCE_ENGINEER")
                .requestMatchers(org.springframework.http.HttpMethod.PATCH, "/api/**").hasAnyRole("ADMIN", "FLIGHT_PLANNER", "MAINTENANCE_ENGINEER")
                .requestMatchers(org.springframework.http.HttpMethod.DELETE, "/api/**")
                    .hasAnyRole("ADMIN", "FLIGHT_PLANNER", "MAINTENANCE_ENGINEER")
                .anyRequest().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter())));
        return http.build();
    }

    @Bean
    public Converter<Jwt, ? extends AbstractAuthenticationToken> jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Collection<GrantedAuthority> authorities = new ArrayList<>();
            JwtGrantedAuthoritiesConverter scopeConverter = new JwtGrantedAuthoritiesConverter();
            authorities.addAll(scopeConverter.convert(jwt));

            Object rolesClaim = jwt.getClaims().get("roles");
            if (rolesClaim instanceof List<?> roles) {
                roles.forEach(role -> authorities.add(new SimpleGrantedAuthority(
                        "ROLE_" + role.toString().toUpperCase())));
            }
            Object realmAccess = jwt.getClaims().get("realm_access");
            if (realmAccess instanceof Map<?, ?> realm
                    && realm.get("roles") instanceof List<?> roles) {
                roles.forEach(role -> authorities.add(new SimpleGrantedAuthority(
                        "ROLE_" + role.toString().toUpperCase())));
            }
            return authorities;
        });
        return converter;
    }

    @Bean
    public org.springframework.security.oauth2.jwt.JwtDecoder jwtDecoder(
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
            @Value("${spring.security.oauth2.resourceserver.jwt.audience}") String audience) {
        org.springframework.security.oauth2.jwt.NimbusJwtDecoder decoder =
                org.springframework.security.oauth2.jwt.JwtDecoders.fromIssuerLocation(issuer);
        org.springframework.security.oauth2.core.OAuth2TokenValidator<Jwt> audienceValidator =
                new org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator<>(
                        new org.springframework.security.oauth2.core.OAuth2TokenValidator<Jwt>() {
                            @Override
                            public org.springframework.security.oauth2.core.OAuth2TokenValidatorResult validate(Jwt token) {
                                if (token.getAudience() != null && token.getAudience().contains(audience)) {
                                    return org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.success();
                                }
                                return org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.failure(
                                        new org.springframework.security.oauth2.core.OAuth2Error(
                                                "invalid_audience", "JWT audience is not accepted", null));
                            }
                        },
                        new org.springframework.security.oauth2.jwt.JwtTimestampValidator());
        decoder.setJwtValidator(audienceValidator);
        return decoder;
    }
}
