package aisafe.security.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * A3 WP4: this service is an OAuth2 resource server. Access tokens are issued by Keycloak and validated
 * locally: signature (keys from the issuer's JWKS endpoint), issuer, audience and expiry.
 *
 * <p>Roles come from {@code realm_access.roles} (and {@code resource_access.<client>.roles}) and become
 * {@code ROLE_<NAME>} authorities. The principal name is {@code preferred_username}, so the event store
 * records the user (or {@code service-account-<client>} for client-credentials tokens) as the author.
 */
@Component
@ConditionalOnProperty(name = "aisafe.security.oauth2.enabled", havingValue = "true")
public class OAuth2ResourceServerSupport {

    private final String issuerUri;
    private final String jwkSetUri;
    private final String audience;

    public OAuth2ResourceServerSupport(@Value("${aisafe.security.oauth2.issuer-uri}") String issuerUri,
                                       @Value("${aisafe.security.oauth2.jwk-set-uri:}") String jwkSetUri,
                                       @Value("${aisafe.security.oauth2.audience:aircraft-maintenance-service}") String audience) {
        this.issuerUri = issuerUri;
        this.jwkSetUri = jwkSetUri;
        this.audience = audience;
    }

    public JwtDecoder jwtDecoder() {
        String keys = jwkSetUri == null || jwkSetUri.isBlank()
                ? issuerUri + "/protocol/openid-connect/certs" : jwkSetUri;
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(keys).build();
        decoder.setJwtValidator(validator(issuerUri, audience));
        return decoder;
    }

    /** Issuer + expiry (default validators) + audience. */
    static OAuth2TokenValidator<Jwt> validator(String issuer, String audience) {
        OAuth2TokenValidator<Jwt> audienceValidator = token -> token.getAudience() != null
                && token.getAudience().contains(audience)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                "The token is not for audience " + audience, null));
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer), audienceValidator);
    }

    public Converter<Jwt, ? extends AbstractAuthenticationToken> authenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setPrincipalClaimName("preferred_username");
        converter.setJwtGrantedAuthoritiesConverter(OAuth2ResourceServerSupport::roles);
        return converter;
    }

    static Collection<GrantedAuthority> roles(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        if (jwt.getClaims().get("realm_access") instanceof Map<?, ?> realm && realm.get("roles") instanceof List<?> roles) {
            roles.forEach(r -> authorities.add(new SimpleGrantedAuthority("ROLE_" + r.toString().toUpperCase())));
        }
        if (jwt.getClaims().get("resource_access") instanceof Map<?, ?> clients) {
            clients.values().forEach(client -> {
                if (client instanceof Map<?, ?> c && c.get("roles") instanceof List<?> roles) {
                    roles.forEach(r -> authorities.add(new SimpleGrantedAuthority("ROLE_" + r.toString().toUpperCase())));
                }
            });
        }
        return authorities;
    }
}
