package aisafe.routes.infrastructure;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import au.com.dius.pact.provider.junitsupport.State;
import aisafe.routes.application.ViewRouteDetailsUseCase;
import aisafe.routes.application.dtos.RouteResponse;
import aisafe.routes.domain.Route;
import aisafe.routes.domain.RouteStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
        properties = {"server.port=8092", "aisafe.messaging.enabled=false",
                "aisafe.security.oauth2.enabled=false", "spring.profiles.active=jpa"})
@Provider("airports-routes-http")
@PactFolder("pacts")
@Import(PactTestSecurityConfig.class)
class HttpProviderPactTest {

    @MockitoBean
    private RabbitAdmin rabbitAdmin;

    @MockitoBean
    private RabbitTemplate rabbitTemplate;

    @MockitoBean
    private ViewRouteDetailsUseCase viewRouteDetails;

    @State("route OPO-LIS exists")
    void routeExists() {
        Route route = new Route("OPO", "LIS", 60, 500.0, 100);
        when(viewRouteDetails.execute(anyString(), anyString()))
                .thenReturn(RouteResponse.from(route));
    }

    @BeforeEach
    void configure(PactVerificationContext context) {
        context.setTarget(new au.com.dius.pact.provider.junit5.HttpTestTarget(
                "localhost", 8092, "/"));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verifyHttpContract(PactVerificationContext context) {
        context.verifyInteraction();
    }

}
