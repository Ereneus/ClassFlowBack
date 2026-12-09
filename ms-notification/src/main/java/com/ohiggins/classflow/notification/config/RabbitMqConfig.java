package com.ohiggins.classflow.notification.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declara la topologia RabbitMQ de ClassFlow. Los nombres vienen de {@link RabbitMqProperties}.
 *
 * <pre>
 * classflow.events (topic)  --message.created--&gt;  classflow.messages.created
 *                           --announcement.*---&gt;  classflow.announcements.published
 * classflow.direct (direct) --message.read-----&gt;  classflow.messages.read
 *
 * classflow.dlx (topic)     --&lt;nombre DLQ&gt;-----&gt;  classflow.messages.dlq
 *                                                classflow.announcements.dlq
 *                                                classflow.messages.read.dlq
 * </pre>
 *
 * Cada cola de trabajo envia sus mensajes rechazados a {@code classflow.dlx} con el nombre de
 * su DLQ como routing key, asi cada flujo tiene su propia carta muerta.
 * Es la misma topologia que declara ms-message (mismos argumentos), asi los listeners
 * encuentran sus colas aunque ms-message aun no se haya conectado.
 */
@Configuration
@EnableConfigurationProperties(RabbitMqProperties.class)
public class RabbitMqConfig {

    @Bean
    public Declarables classflowTopology(RabbitMqProperties props) {
        TopicExchange events = new TopicExchange(props.eventsExchange(), true, false);
        DirectExchange direct = new DirectExchange(props.directExchange(), true, false);
        TopicExchange deadLetter = new TopicExchange(props.deadLetterExchange(), true, false);

        Queue messageCreated = workQueue(props.messageCreatedQueue(), props.deadLetterExchange(), props.deadLetterQueue());
        Queue announcement = workQueue(props.announcementQueue(), props.deadLetterExchange(), props.announcementDeadLetterQueue());
        Queue messageRead = workQueue(props.messageReadQueue(), props.deadLetterExchange(), props.messageReadDeadLetterQueue());

        Queue messageCreatedDlq = QueueBuilder.durable(props.deadLetterQueue()).build();
        Queue announcementDlq = QueueBuilder.durable(props.announcementDeadLetterQueue()).build();
        Queue messageReadDlq = QueueBuilder.durable(props.messageReadDeadLetterQueue()).build();

        return new Declarables(
                events, direct, deadLetter,
                messageCreated, announcement, messageRead,
                messageCreatedDlq, announcementDlq, messageReadDlq,
                BindingBuilder.bind(messageCreated).to(events).with(props.messageCreatedRoutingKey()),
                BindingBuilder.bind(announcement).to(events).with(props.announcementBindingKey()),
                BindingBuilder.bind(messageRead).to(direct).with(props.messageReadRoutingKey()),
                BindingBuilder.bind(messageCreatedDlq).to(deadLetter).with(props.deadLetterQueue()),
                BindingBuilder.bind(announcementDlq).to(deadLetter).with(props.announcementDeadLetterQueue()),
                BindingBuilder.bind(messageReadDlq).to(deadLetter).with(props.messageReadDeadLetterQueue()));
    }

    private static Queue workQueue(String name, String deadLetterExchange, String deadLetterQueue) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", deadLetterExchange)
                .withArgument("x-dead-letter-routing-key", deadLetterQueue)
                .build();
    }

    @Bean
    public MessageConverter jsonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }
}
