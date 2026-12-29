package aisafe.saga.infrastructure.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Broker topology of the orchestrator: one durable queue for the replies of T2 and T3, shared by the
 * Flight Operations replicas (competing consumers), with a dead letter queue for replies that cannot be read.
 */
@Configuration
@ConditionalOnProperty(name = "aisafe.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class SfoAmqpConfiguration {

    @Bean
    public Declarables sfoSagaTopology(@Value("${aisafe.saga.sfo.exchange:aisafe.saga}") String exchangeName,
                                       @Value("${aisafe.saga.sfo.reply-queue:aisafe.saga.sfo.replies}") String replyQueue) {
        TopicExchange exchange = new TopicExchange(exchangeName, true, false);
        Queue dlq = QueueBuilder.durable(replyQueue + ".dlq").build();
        Queue replies = QueueBuilder.durable(replyQueue)
                .withArgument("x-dead-letter-exchange", "")
                .withArgument("x-dead-letter-routing-key", replyQueue + ".dlq")
                .build();
        Binding t2 = BindingBuilder.bind(replies).to(exchange).with("saga.t2.response");
        Binding t3 = BindingBuilder.bind(replies).to(exchange).with("saga.t3.response");
        return new Declarables(exchange, dlq, replies, t2, t3);
    }
}
