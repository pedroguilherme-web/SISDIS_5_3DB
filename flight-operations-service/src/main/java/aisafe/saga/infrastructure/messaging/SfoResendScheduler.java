package aisafe.saga.infrastructure.messaging;

import aisafe.saga.application.SfoSagaOrchestrator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Resumes sagas whose command got no answer (also after a restart of this service). */
@Component
@ConditionalOnProperty(name = "aisafe.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class SfoResendScheduler {

    private final SfoSagaOrchestrator orchestrator;

    public SfoResendScheduler(SfoSagaOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Scheduled(fixedDelayString = "${aisafe.saga.sfo.resend-interval:PT10S}", initialDelayString = "PT10S")
    public void resend() {
        orchestrator.resendPending();
    }
}
