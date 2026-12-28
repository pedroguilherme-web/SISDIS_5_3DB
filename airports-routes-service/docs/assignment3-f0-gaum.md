# Assignment 3 - Airports & Routes: SFO step T2, GAUM and experiment F0

## SFO Saga (orquestrada) - passo T2

A SFO ("Schedule Flight Operation") é uma Saga **orquestrada**: o orquestrador fica no Flight Operations e
envia os comandos pelo RabbitMQ (exchange `aisafe.saga`). Airports & Routes participa no passo **T2**:

1. recebe o comando AMQP (`saga.t2.airports-routes.command`), correlacionado por `sagaId` e `messageId`;
2. valida rota ativa, aeroportos operacionais e certificados para o modelo, a regra **R2** (a pista mais longa
   de cada aeroporto >= `minimumRunwayLengthMeters` do modelo, valor que vem do Aircraft & Maintenance) e a
   capacidade horária de partidas;
3. reserva o departure slot numa transação (PostgreSQL em Kubernetes, migração Flyway `V1__init_airports_routes_and_saga_t2.sql`);
4. responde `COMPLETED` ou `REJECTED` (`saga.t2.response`) com o `reasonCode`
   (`ROUTE_NOT_ACTIVE`, `AIRPORT_NOT_FOUND`, `AIRPORT_NOT_OPERATIONAL`, `AIRCRAFT_NOT_CERTIFIED`, `RUNWAY_TOO_SHORT`, `DEPARTURE_SLOT_FULL`, ...);
5. recebe a compensação T2 (`saga.t2.airports-routes.compensate`) e liberta o slot uma única vez.

Idempotência: inbox por `messageId` (comando repetido devolve a resposta guardada) e inbox de compensações
(`ALREADY_COMPENSATED`, `SAGA_ALREADY_COMPENSATED` para um comando que chega depois da compensação).
Mensagens inválidas vão para `aisafe.saga.t2.airports-routes.dlq` (`GET /api/admin/dlq`, `POST /api/admin/dlq/reprocess`).
Contrato da variante D1 (respostas T2 ao orquestrador): `src/test/resources/pacts/sfo-orchestrator-airports-routes-t2.json`.

## GAUM Saga (coreografada) - desenhada, não implementada

A GAUM ("Ground Aircraft for Unscheduled Maintenance") é uma **coreografia**: não há coordenador. A parte de
Airports & Routes é consumir `FlightOperationCancelled` (publicado pelo Flight Operations depois de
`AircraftGrounded` do Aircraft & Maintenance), libertar o departure slot da operação (transação local, retriable,
idempotente por `gaumId` + slot) e publicar `DepartureSlotReleased`. Desenho completo, diagrama de sequência e
comparação com a SFO em `design/ASSIGNMENT3_GAUM_SAGA.md`.

## Experiência de falha F0

**Hipótese:** com o serviço F0 ativo, uma chamada de Flight Operations para Airports & Routes demora cerca de 2000 ms, mas o consumidor continua disponível e não perde dados.

**Steady state:** T2 concluído em menos de 850 ms para pelo menos 99% das chamadas, readiness verde, consumo sem crescimento da DLQ e slots sem reservas órfãs.

**Falha injetada:**

```bash
export AISAFE_FAULT_LATENCY_MS=2000
./mvnw -pl airports-routes-service spring-boot:run
```

**Comportamento esperado:** o timeout de 850 ms do cliente (Flight Operations) dispara as tentativas definidas na Tabela 1 (4 tentativas, circuit breaker 40 % em 15 chamadas). O volume de erros, p95/p99 e o estado do circuit breaker aumentam; quando o circuito abre, o lado de consulta do Flight Operations responde com dados antigos marcados como stale e o lado de comando recusa novas SFO Sagas, sem reserva T2 indevida.

**Métricas e traces a recolher:** `/actuator/prometheus`, `http_server_requests_seconds` p50/p95/p99, taxa de erros 5xx/timeout, estado do Circuit Breaker do cliente, mensagens DLQ e um único trace OTel com `sagaId`.
