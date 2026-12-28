package aisafe.security.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Instant;

/**
 * A3 WP4: service-to-service authentication with the OAuth2 Client Credentials grant. Calls this service
 * makes on its own behalf (not for a user) get a token of the client {@code aircraft-maintenance-service}
 * from Keycloak. The token is kept until 30 s before it expires.
 *
 * <p>Calls made for a user (compatible routes) propagate the user's token instead (ADR-005).
 * Without OAuth2 (legacy mode) no header is added.
 */
@Component
public class ServiceTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);

    private final boolean enabled;
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;
    private final RestClient http = RestClient.create();
    private String token;
    private Instant expiresAt = Instant.EPOCH;

    public ServiceTokenProvider(@Value("${aisafe.security.oauth2.enabled:false}") boolean enabled,
                                @Value("${aisafe.security.oauth2.token-uri:}") String tokenUri,
                                @Value("${aisafe.security.oauth2.client-id:aircraft-maintenance-service}") String clientId,
                                @Value("${aisafe.security.oauth2.client-secret:}") String clientSecret) {
        this.enabled = enabled;
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    public synchronized String token() {
        if (token != null && Instant.now().isBefore(expiresAt.minusSeconds(30))) {
            return token;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        JsonNode answer = http.post().uri(tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form).retrieve().body(JsonNode.class);
        token = answer.get("access_token").asText();
        expiresAt = Instant.now().plusSeconds(answer.path("expires_in").asLong(60));
        log.info("Service token obtained for {} (expires in {} s)", clientId, answer.path("expires_in").asLong());
        return token;
    }

    /** Adds {@code Authorization: Bearer <service token>} when OAuth2 is enabled. */
    public ClientHttpRequestInterceptor interceptor() {
        return (request, body, execution) -> {
            if (enabled && !request.getHeaders().containsHeader(HttpHeaders.AUTHORIZATION)) {
                request.getHeaders().setBearerAuth(token());
            }
            return execution.execute(request, body);
        };
    }
}
