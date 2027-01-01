package aisafe.saga.infrastructure.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ topology of step T3 of the SFO Saga.
 *
 * <p>Unlike the CQRS projections (one queue per replica, every replica gets every event), the saga
 * command queues are <b>shared</b> by the replicas on purpose: each command must be handled by exactly
 * one replica (competing consumers). The event store shared by the replicas keeps them consistent.</p>
 */
@Configuration
public class SagaT3AmqpConfiguration {

    @Bean
    public Declarables sagaT3Topology(
            @Value("${aisafe.messaging.saga.exchange:aisafe.saga}") String exchangeName,
            @Value("${aisafe.messaging.saga.t3-command-queue:aisafe.saga.t3.aircraft-maintenance}") String commandQueue,
            @Value("${aisafe.messaging.saga.t3-command-routing-key:saga.t3.aircraft-maintenance.command}") String commandKey,
            @Value("${aisafe.messaging.saga.t3-compensation-queue:aisafe.saga.t3.aircraft-maintenance.compensate}") String compensationQueue,
            @Value("${aisafe.messaging.saga.t3-compensation-routing-key:saga.t3.aircraft-maintenance.compensate}") String compensationKey,
            @Value("${aisafe.messaging.saga.t3-dlq:aisafe.saga.t3.aircraft-maintenance.dlq}") String dlqName) {
        TopicExchange exchange = new TopicExchange(exchangeName, true, false);
        Queue dlq = QueueBuilder.durable(dlqName).build();
        // Rejected messages go to the default exchange with the DLQ name as routing key, i.e. straight to the DLQ.
        Queue commands = QueueBuilder.durable(commandQueue)
                .withArgument("x-dead-letter-exchange", "")
                .withArgument("x-dead-letter-routing-key", dlqName)
                .build();
        Queue compensations = QueueBuilder.durable(compensationQueue)
                .withArgument("x-dead-letter-exchange", "")
                .withArgument("x-dead-letter-routing-key", dlqName)
                .build();
        Binding commandBinding = BindingBuilder.bind(commands).to(exchange).with(commandKey);
        Binding compensationBinding = BindingBuilder.bind(compensations).to(exchange).with(compensationKey);
        return new Declarables(exchange, dlq, commands, compensations, commandBinding, compensationBinding);
    }
}
