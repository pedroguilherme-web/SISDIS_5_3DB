package aisafe.aircrafts.infrastructure;

import aisafe.aircrafts.domain.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import aisafe.shared.infrastructure.resilience.OutboundResilience;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

@Component
public class FlightServiceHttpClient implements FlightServiceClient {

    private static final Logger log = LoggerFactory.getLogger(FlightServiceHttpClient.class);
    static final String DEPENDENCY = "flight-operations";
    private final RestClient restClient;
    private final OutboundResilience resilience;
    private boolean allowWhenFlightsUnknown;

    @org.springframework.beans.factory.annotation.Value("${aisafe.resilience.allow-delete-when-flights-unknown:false}")
    public void setAllowWhenFlightsUnknown(boolean allow) {
        this.allowWhenFlightsUnknown = allow;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public FlightServiceHttpClient(@Value("${services.flights.url}") String baseUrl,
                                   OutboundResilience resilience,
                                   org.springframework.http.client.ClientHttpRequestFactory outboundRequestFactory,
                                   aisafe.security.infrastructure.ServiceTokenProvider serviceTokens) {
        // Service-to-service call on this service's own behalf: client-credentials token (A3 WP4, ADR-005)
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(outboundRequestFactory)
                .requestInterceptor(serviceTokens.interceptor()).build();
        this.resilience = resilience;
    }

    public FlightServiceHttpClient(String baseUrl) {
        this.restClient = RestClient.create(baseUrl);
        this.resilience = new OutboundResilience(aisafe.shared.infrastructure.resilience.ResilienceProperties.defaults(),
                new org.springframework.beans.factory.support.StaticListableBeanFactory()
                        .getBeanProvider(io.micrometer.core.instrument.MeterRegistry.class));
    }

    @Override
    public Double calculateTotalOperationalHoursByRegistration(RegistrationNumber registrationNumber) {
        return resilience.call(DEPENDENCY, () -> restClient.get()
                    .uri("/api/flights/aircraft/{reg}/hours", registrationNumber.getNumber())
                    .retrieve()
                    .body(Double.class), () -> 0.0);
    }

    @Override
    public Double calculateOperationalHoursSince(RegistrationNumber registrationNumber, LocalDateTime since) {
        return resilience.call(DEPENDENCY, () -> restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/flights/aircraft/{reg}/hours-since")
                            .queryParam("since", since.toString())
                            .build(registrationNumber.getNumber()))
                    .retrieve()
                    .body(Double.class), () -> 0.0);
    }

    @Override
    public boolean existsByAircraftRegistration(RegistrationNumber registrationNumber) {
        return resilience.call(DEPENDENCY, () -> {
                Boolean exists = restClient.get()
                        .uri("/api/flights/aircraft/{reg}/exists", registrationNumber.getNumber())
                        .retrieve()
                        .body(Boolean.class);
                return Boolean.TRUE.equals(exists);
        }, () -> {
            // Not knowing whether the aircraft has flights is not a reason to allow deleting it (fail closed).
            // The local demo without Flight Operations (instance profiles) keeps the A2 behaviour: allow.
            if (allowWhenFlightsUnknown) {
                log.warn("Flight Operations unavailable: assuming {} has no flights (local demo mode)", registrationNumber.getNumber());
                return false;
            }
            throw new aisafe.shared.domain.DependencyUnavailableException(
                    "Flight Operations is unavailable: cannot check the flights of the aircraft. Try again later.");
        });
    }

    @Override
    public List<TopModelFlightData> findTopModelsByFlightHours(int limit) {
        return resilience.call(DEPENDENCY, () -> restClient.get()
                    .uri("/api/flights/top-models/hours?limit={limit}", limit)
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<TopModelFlightData>>() {}), () -> Collections.emptyList());
    }

    @Override
    public List<TopModelFlightData> findTopModelsByAssignments(int limit) {
        return resilience.call(DEPENDENCY, () -> restClient.get()
                    .uri("/api/flights/top-models/assignments?limit={limit}", limit)
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<TopModelFlightData>>() {}), () -> Collections.emptyList());
    }

    @Override
    public List<FlightTimelineData> findFlightTimelineByRegistration(RegistrationNumber registrationNumber) {
        return resilience.call(DEPENDENCY, () -> restClient.get()
                    .uri("/api/flights/aircraft/{reg}/timeline", registrationNumber.getNumber())
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<FlightTimelineData>>() {}), () -> Collections.emptyList());
    }
}
