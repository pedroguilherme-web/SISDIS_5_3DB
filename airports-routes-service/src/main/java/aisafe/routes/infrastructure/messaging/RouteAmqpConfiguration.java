package aisafe.routes.infrastructure.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "aisafe.messaging.enabled", havingValue = "true")
public class RouteAmqpConfiguration {

    @Bean
    TopicExchange sagaExchange(@Value("${aisafe.messaging.saga.exchange:aisafe.saga}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    @Bean
    Queue sagaT2CommandQueue(
            @Value("${aisafe.messaging.saga.t2-command-queue:aisafe.saga.t2.airports-routes}") String queue,
            @Qualifier("sagaDlqQueue") Queue dlq) {
        return new Queue(queue, true, false, false,
                java.util.Map.of("x-dead-letter-exchange", "",
                        "x-dead-letter-routing-key", dlq.getName()));
    }

    @Bean
    Queue sagaT2CompensationQueue(
            @Value("${aisafe.messaging.saga.t2-compensation-queue:aisafe.saga.t2.airports-routes.compensate}") String queue,
            @Qualifier("sagaDlqQueue") Queue dlq) {
        return new Queue(queue, true, false, false,
                java.util.Map.of("x-dead-letter-exchange", "",
                        "x-dead-letter-routing-key", dlq.getName()));
    }

    @Bean
    Queue sagaDlqQueue(
            @Value("${aisafe.messaging.saga.dlq:aisafe.saga.t2.airports-routes.dlq}") String queue) {
        return new Queue(queue, true);
    }

    @Bean
    Binding sagaT2CommandBinding(
            @Qualifier("sagaT2CommandQueue") Queue queue,
            @Qualifier("sagaExchange") TopicExchange exchange,
            @Value("${aisafe.messaging.saga.t2-command-routing-key:saga.t2.airports-routes.command}") String routingKey) {
        return BindingBuilder.bind(queue).to(exchange).with(routingKey);
    }

    @Bean
    Binding sagaT2CompensationBinding(
            @Qualifier("sagaT2CompensationQueue") Queue queue,
            @Qualifier("sagaExchange") TopicExchange exchange,
            @Value("${aisafe.messaging.saga.t2-compensation-routing-key:saga.t2.airports-routes.compensate}") String routingKey) {
        return BindingBuilder.bind(queue).to(exchange).with(routingKey);
    }

    @Bean
    TopicExchange routesEventsExchange(
            @Value("${aisafe.messaging.routes-exchange}") String exchange) {
        return new TopicExchange(exchange, true, false);
    }

    @Bean
    Queue routesReadQueue(@Value("${aisafe.messaging.routes-queue}") String queue) {
        return new Queue(queue, true);
    }

    @Bean
    Binding routesReadBinding(
            @Qualifier("routesReadQueue") Queue queue,
            @Qualifier("routesEventsExchange") TopicExchange exchange,
            @Value("${aisafe.messaging.routes-routing-key}") String routingKey) {
        return BindingBuilder.bind(queue).to(exchange).with(routingKey);
    }
}
