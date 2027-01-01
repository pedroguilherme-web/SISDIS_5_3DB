package aisafe.aircrafts.infrastructure;

import aisafe.aircrafts.domain.CompatibleRouteData;
import aisafe.aircrafts.domain.RouteData;
import aisafe.aircrafts.domain.RouteServiceClient;
import aisafe.shared.infrastructure.resilience.OutboundResilience;
import aisafe.shared.infrastructure.resilience.ResilienceProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Collections;
import java.util.List;

/**
 * Calls to Airports &amp; Routes made while a user is waiting (compatible routes of an aircraft).
 * The user's token is propagated, because the answer depends on what that user may see (ADR-005).
 * Resilience4j: retry, circuit breaker, bulkhead and timeout; fallback = no routes.
 */
@Component
public class RouteServiceHttpClient implements RouteServiceClient {

    static final String DEPENDENCY = "airports-routes";
    private final RestClient restClient;
    private final OutboundResilience resilience;

    @Autowired
    public RouteServiceHttpClient(@Value("${services.routes.url}") String baseUrl,
                                  OutboundResilience resilience,
                                  ClientHttpRequestFactory outboundRequestFactory) {
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(outboundRequestFactory).build();
        this.resilience = resilience;
    }

    public RouteServiceHttpClient(String baseUrl) {
        this.restClient = RestClient.create(baseUrl);
        this.resilience = new OutboundResilience(ResilienceProperties.defaults(),
                new StaticListableBeanFactory().getBeanProvider(io.micrometer.core.instrument.MeterRegistry.class));
    }

    private String getAuthorizationHeader() {
        try {
            ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attributes != null) {
                HttpServletRequest request = attributes.getRequest();
                return request.getHeader(HttpHeaders.AUTHORIZATION);
            }
        } catch (Exception ignored) {
            // outside a web request: no user token to propagate
        }
        return null;
    }

    @Override
    public List<CompatibleRouteData> findCompatibleRoutes(double range, int seatCapacity) {
        String auth = getAuthorizationHeader();
        return resilience.call(DEPENDENCY, () -> {
            var requestSpec = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/routes/compatible")
                            .queryParam("range", range)
                            .queryParam("capacity", seatCapacity)
                            .build());
            if (auth != null && !auth.isBlank()) {
                requestSpec.header(HttpHeaders.AUTHORIZATION, auth);
            }
            return requestSpec.retrieve().body(new ParameterizedTypeReference<List<CompatibleRouteData>>() {});
        }, Collections::emptyList);
    }

    @Override
    public RouteData findRouteByOriginAndDestination(String origin, String destination) {
        String auth = getAuthorizationHeader();
        return resilience.call(DEPENDENCY, () -> {
            var requestSpec = restClient.get().uri("/api/routes/{origin}/{destination}", origin, destination);
            if (auth != null && !auth.isBlank()) {
                requestSpec.header(HttpHeaders.AUTHORIZATION, auth);
            }
            return requestSpec.retrieve().body(RouteData.class);
        }, () -> null);
    }
}
