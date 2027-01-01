package aisafe.saga.domain;

/**
 * States of the SFO Saga (orchestrated by Flight Operations).
 * <pre>
 *  STARTED --T1 ok--> AWAITING_T2 --T2 COMPLETED--> AWAITING_T3 --T3 COMPLETED--> COMPLETED (T4 done)
 *                         | T2 REJECTED                  | T3 REJECTED
 *                         v                              v
 *                      REJECTED (T1 compensated)     COMPENSATING_T2 --T2 COMPENSATED--> REJECTED (T1 compensated)
 * </pre>
 */
public enum SfoSagaState {
    STARTED,
    AWAITING_T2,
    AWAITING_T3,
    COMPENSATING_T2,
    COMPLETED,
    REJECTED;

    public boolean isFinal() {
        return this == COMPLETED || this == REJECTED;
    }
}
