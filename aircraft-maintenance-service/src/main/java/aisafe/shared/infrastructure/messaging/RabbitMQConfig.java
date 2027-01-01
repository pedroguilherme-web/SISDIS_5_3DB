package aisafe.shared.infrastructure.messaging;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.ArrayList;
import java.util.List;

/**
 * RabbitMQ topology of the Aircraft &amp; Maintenance service.
 *
 * <ul>
 *   <li>{@code aisafe.exchange} (topic): bus shared by the services. This service publishes aircraft.* and
 *       maintenance.* there, Flight Operations publishes flight.*.</li>
 *   <li>One durable projections queue <b>per instance</b> ({@code aisafe.aircraft.<instance>.projections}).
 *       Each replica has its own queue bound to the same keys, so every replica gets a copy of every event
 *       (publish/subscribe), also the ones sent while it was stopped.</li>
 *   <li>{@code aisafe.aircraft.dlx} and {@code aisafe.aircraft.projections.dlq}: messages that fail after the
 *       retries go to this dead letter queue instead of being lost.</li>
 * </ul>
 */
@Configuration
@EnableScheduling
public class RabbitMQConfig {

    public static final String EXCHANGE_NAME = "aisafe.exchange";
    public static final String DEAD_LETTER_EXCHANGE = "aisafe.aircraft.dlx";
    public static final String DEAD_LETTER_QUEUE = "aisafe.aircraft.projections.dlq";
    public static final String DEAD_LETTER_ROUTING_KEY = "aircraft.projections.dead";

    public static final String ROUTING_KEY_AIRCRAFT_REGISTERED = "aircraft.registered";
    public static final String ROUTING_KEY_AIRCRAFT_UPDATED = "aircraft.updated";
    public static final String ROUTING_KEY_AIRCRAFT_STATUS_CHANGED = "aircraft.status.changed";
    public static final String ROUTING_KEY_AIRCRAFT_REMOVED = "aircraft.removed";
    public static final String ROUTING_KEY_MAINTENANCE_SCHEDULED = "maintenance.scheduled";
    public static final String ROUTING_KEY_MAINTENANCE_COMPLETED = "maintenance.completed";
    public static final String ROUTING_KEY_MAINTENANCE_CANCELED = "maintenance.canceled";
    public static final String ROUTING_KEY_FLIGHT_COMPLETED = "flight.completed";

    /** Keys that change the fleet read model. flight.scheduled and the others are not needed here. */
    public static final List<String> PROJECTION_ROUTING_KEYS = List.of(
            ROUTING_KEY_AIRCRAFT_REGISTERED,
            ROUTING_KEY_AIRCRAFT_UPDATED,
            ROUTING_KEY_AIRCRAFT_STATUS_CHANGED,
            ROUTING_KEY_AIRCRAFT_REMOVED,
            ROUTING_KEY_MAINTENANCE_SCHEDULED,
            ROUTING_KEY_MAINTENANCE_COMPLETED,
            ROUTING_KEY_MAINTENANCE_CANCELED,
            ROUTING_KEY_FLIGHT_COMPLETED);

    /** Header with the instance that wrote the event. That instance already applied it, so it skips the copy. */
    public static final String HEADER_SOURCE_INSTANCE = "sourceInstance";

    @Bean
    public TopicExchange aisafeExchange(@Value("${aisafe.rabbitmq.exchange:" + EXCHANGE_NAME + "}") String exchangeName) {
        return new TopicExchange(exchangeName, true, false);
    }

    @Bean
    public Queue cqrsProjectionsQueue(@Value("${aisafe.messaging.projections-queue:aisafe.aircraft.default.projections}") String queueName) {
        return QueueBuilder.durable(queueName)
                .withArgument("x-dead-letter-exchange", DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DEAD_LETTER_ROUTING_KEY)
                .build();
    }

    @Bean
    public Declarables cqrsProjectionsBindings(Queue cqrsProjectionsQueue, TopicExchange aisafeExchange) {
        List<Binding> bindings = new ArrayList<>();
        for (String key : PROJECTION_ROUTING_KEYS) {
            bindings.add(BindingBuilder.bind(cqrsProjectionsQueue).to(aisafeExchange).with(key));
        }
        return new Declarables(bindings);
    }

    @Bean
    public Declarables deadLetterTopology() {
        DirectExchange dlx = new DirectExchange(DEAD_LETTER_EXCHANGE, true, false);
        Queue dlq = QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
        return new Declarables(dlx, dlq, BindingBuilder.bind(dlq).to(dlx).with(DEAD_LETTER_ROUTING_KEY));
    }

    /** JSON used for the outbox payloads: ISO dates, modules found on the classpath. */
    public static ObjectMapper eventObjectMapper() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules();
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        return objectMapper;
    }

    @Bean
    public MessageConverter jsonMessageConverter() {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter(eventObjectMapper());
        DefaultJackson2JavaTypeMapper typeMapper = new DefaultJackson2JavaTypeMapper();
        typeMapper.setTrustedPackages("aisafe.aircrafts.cqrs.events", "aisafe.maintenance.cqrs.events", "aisafe.shared.domain.events");
        converter.setJavaTypeMapper(typeMapper);
        return converter;
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter jsonMessageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(jsonMessageConverter);
        return template;
    }
}
