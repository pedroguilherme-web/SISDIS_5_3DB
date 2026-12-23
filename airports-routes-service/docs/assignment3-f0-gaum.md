# GAUM Saga - Airports & Routes

No **GAUM/SFO Saga** com coreografia, Airports & Routes participa no passo **T2**:

1. recebe o comando AMQP correlacionado por `sagaId` e `messageId`;
2. valida rota ativa, certificação dos aeroportos, regra R2 e capacidade horária;
3. reserva o departure slot numa transação PostgreSQL;
4. publica `COMPLETED` ou `REJECTED` para o orquestrador;
5. recebe compensação T2 e liberta o slot uma única vez.

Os participantes continuam independentes e a comunicação é orientada a eventos; não existe um orchestrator central neste serviço.

## Experiência de falha F0

**Hipótese:** com o serviço F0 ativo, uma chamada de Flight Operations para Airports & Routes demora cerca de 2000 ms, mas o consumidor continua disponível e não perde dados.

**Steady state:** T2 concluído em menos de 850 ms para pelo menos 99% das chamadas, readiness verde, consumo sem crescimento da DLQ e slots sem reservas órfãs.

**Falha injetada:**

```bash
export AISAFE_FAULT_LATENCY_MS=2000
./mvnw -pl airports-routes-service spring-boot:run
```

**Comportamento esperado:** o timeout de 850 ms do cliente deve ativar as tentativas definidas pelo serviço de chamada. O volume de erros, p95/p99 e timeout/CB devem aumentar; o fallback/rejeição do orquestrador deve acontecer sem reserva T2 indevida.

**Métricas e traces a recolher:** `/actuator/prometheus`, `http_server_requests_seconds` p50/p95/p99, taxa de erros 5xx/timeout, estado do Circuit Breaker do cliente, mensagens DLQ e um único trace OTel com `sagaId`.
