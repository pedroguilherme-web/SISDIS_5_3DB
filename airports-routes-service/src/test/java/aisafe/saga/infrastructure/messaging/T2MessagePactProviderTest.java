package aisafe.saga.infrastructure.messaging;

import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.BeforeEach;

@Provider("airports-routes-t2")
@PactFolder("pacts")
class T2MessagePactProviderTest {

    private final ObjectMapper objectMapper =
            new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @BeforeEach
    void configure(PactVerificationContext context) {
        context.setTarget(new MessageTestTarget());
    }

    @PactVerifyProvider("T2 success response")
    String verifyT2Success() throws Exception {
        return objectMapper.writeValueAsString(new SagaT2Messages.T2Response(
                "msg-1", "msg-1", "saga-1", "TP1234-20261229",
                "4bf92f3577b34da6a3ce929d0e0e4736", "T2", "COMPLETED",
                null, null, java.time.OffsetDateTime.parse("2026-12-29T10:15:00Z"),
                "OPO", "LIS"));
    }

    @PactVerifyProvider("T2 R2 runway rejection")
    String verifyT2RunwayRejection() throws Exception {
        return objectMapper.writeValueAsString(new SagaT2Messages.T2Response(
                "msg-2", "msg-2", "saga-2", "TP1234-20261229",
                "4bf92f3577b34da6a3ce929d0e0e4736", "T2", "REJECTED",
                "RUNWAY_TOO_SHORT",
                "Required runway length is 3200m; origin longest runway is 3500m and destination longest runway is 2800m",
                java.time.OffsetDateTime.parse("2026-12-29T10:15:00Z"),
                "OPO", "LIS"));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verifyT2Messages(PactVerificationContext context) {
        context.verifyInteraction();
    }

}
