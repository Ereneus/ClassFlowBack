package com.ohiggins.classflow.message.service;

import com.ohiggins.classflow.message.config.RabbitMqProperties;
import com.ohiggins.classflow.message.event.RabbitAnnouncementEvent;
import com.ohiggins.classflow.message.event.RabbitMessageEvent;
import com.ohiggins.classflow.message.event.RabbitMessageReadEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

/**
 * Publica los eventos de mensajeria en RabbitMQ. Todas las publicaciones son best-effort:
 * si el broker no esta disponible se registra el error y el dato ya guardado no se ve afectado.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RabbitMessageProducer {

    private final RabbitTemplate rabbitTemplate;
    private final RabbitMqProperties props;

    /**
     * Publica el evento de mensaje creado en el exchange topic.
     */
    public void publishMessageCreated(RabbitMessageEvent event) {
        send(props.eventsExchange(), props.messageCreatedRoutingKey(), event, "message-created", event.messageId());
    }

    /**
     * Publica el evento de anuncio publicado en el exchange topic.
     */
    public void publishAnnouncementPublished(RabbitAnnouncementEvent event) {
        send(props.eventsExchange(), props.announcementRoutingKey(), event, "announcement-published", event.announcementId());
    }

    /**
     * Publica la confirmacion de lectura en el exchange direct.
     */
    public void publishMessageRead(RabbitMessageReadEvent event) {
        send(props.directExchange(), props.messageReadRoutingKey(), event, "message-read", event.messageId());
    }

    private void send(String exchange, String routingKey, Object event, String eventName, Long id) {
        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, event);
            log.info("Published RabbitMQ {} event for id {} to {} ({})", eventName, id, exchange, routingKey);
        } catch (AmqpException e) {
            log.error("Could not publish RabbitMQ {} event for id {}", eventName, id, e);
        }
    }
}
