package com.ohiggins.classflow.notification.event;

import com.ohiggins.classflow.notification.dto.AlertRequestDTO;
import com.ohiggins.classflow.notification.enums.NotificationType;
import com.ohiggins.classflow.notification.service.NotificationService;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Consumidor del dominio de mensajeria. Atiende las tres colas de RabbitMQ y convierte cada
 * evento en una notificacion:
 * <ul>
 *   <li>{@code classflow.messages.created} (topic): aviso al destinatario de un mensaje nuevo.</li>
 *   <li>{@code classflow.announcements.published} (topic): aviso de un anuncio del curso o general.</li>
 *   <li>{@code classflow.messages.read} (direct): aviso al remitente de que su mensaje fue leido.</li>
 * </ul>
 *
 * <p>Usa confirmacion manual (ackMode MANUAL) y decide de forma explicita el destino de
 * cada mensaje, igual en las tres colas:
 * <ul>
 *   <li>Procesado correctamente: {@code basicAck}.</li>
 *   <li>Evento invalido (faltan datos): {@code basicNack} sin reencolar, va a la DLQ de su cola.</li>
 *   <li>Error al procesar por primera vez: {@code basicNack} reencolando, se reintenta una vez.</li>
 *   <li>Error en el reintento: {@code basicNack} sin reencolar, va a la DLQ de su cola.</li>
 * </ul>
 * Un mensaje que no se puede convertir a JSON lo rechaza el contenedor y tambien va a la DLQ.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class RabbitNotificationListener {

    private final NotificationService notificationService;

    @RabbitListener(queues = "${classflow.rabbitmq.message-created-queue}", ackMode = "MANUAL")
    public void consumeMessageCreated(RabbitMessageEvent event,
                                      Channel channel,
                                      @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag,
                                      @Header(name = AmqpHeaders.REDELIVERED, required = false) Boolean redelivered)
            throws IOException {
        handle("message-created", event == null ? null : event.messageId(), event, channel, deliveryTag, redelivered,
                () -> {
                    validate(event);
                    notificationService.createNotification(toAlert(event));
                });
    }

    @RabbitListener(queues = "${classflow.rabbitmq.announcement-queue}", ackMode = "MANUAL")
    public void consumeAnnouncementPublished(RabbitAnnouncementEvent event,
                                             Channel channel,
                                             @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag,
                                             @Header(name = AmqpHeaders.REDELIVERED, required = false) Boolean redelivered)
            throws IOException {
        handle("announcement-published", event == null ? null : event.announcementId(), event, channel, deliveryTag,
                redelivered, () -> {
                    validate(event);
                    notificationService.createNotification(toAlert(event));
                });
    }

    @RabbitListener(queues = "${classflow.rabbitmq.message-read-queue}", ackMode = "MANUAL")
    public void consumeMessageRead(RabbitMessageReadEvent event,
                                   Channel channel,
                                   @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag,
                                   @Header(name = AmqpHeaders.REDELIVERED, required = false) Boolean redelivered)
            throws IOException {
        handle("message-read", event == null ? null : event.messageId(), event, channel, deliveryTag, redelivered,
                () -> {
                    validate(event);
                    notificationService.createNotification(toAlert(event));
                });
    }

    private void handle(String eventName, Long id, Object event, Channel channel, long deliveryTag,
                        Boolean redelivered, Runnable processing) throws IOException {
        try {
            processing.run();
            channel.basicAck(deliveryTag, false);
            log.info("Created notification from RabbitMQ {} event {} (ack)", eventName, id);
        } catch (InvalidMessageEventException e) {
            log.error("Invalid RabbitMQ {} event, sent to DLQ: {} - {}", eventName, e.getMessage(), event);
            channel.basicNack(deliveryTag, false, false);
        } catch (Exception e) {
            boolean requeue = !Boolean.TRUE.equals(redelivered);
            if (requeue) {
                log.warn("Error processing RabbitMQ {} event {}, requeued for one retry", eventName, id, e);
            } else {
                log.error("Error processing RabbitMQ {} event {} after retry, sent to DLQ: {}",
                        eventName, id, event, e);
            }
            channel.basicNack(deliveryTag, false, requeue);
        }
    }

    private static void validate(RabbitMessageEvent event) {
        if (event == null) {
            throw new InvalidMessageEventException("evento vacio");
        }
        if (event.messageId() == null || event.receiverId() == null) {
            throw new InvalidMessageEventException("faltan messageId o receiverId");
        }
        if (isBlank(event.subject())) {
            throw new InvalidMessageEventException("falta el asunto del mensaje");
        }
    }

    private static void validate(RabbitAnnouncementEvent event) {
        if (event == null) {
            throw new InvalidMessageEventException("evento vacio");
        }
        if (event.announcementId() == null) {
            throw new InvalidMessageEventException("falta announcementId");
        }
        if (isBlank(event.title())) {
            throw new InvalidMessageEventException("falta el titulo del anuncio");
        }
    }

    private static void validate(RabbitMessageReadEvent event) {
        if (event == null) {
            throw new InvalidMessageEventException("evento vacio");
        }
        if (event.messageId() == null || event.senderId() == null) {
            throw new InvalidMessageEventException("faltan messageId o senderId");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static AlertRequestDTO toAlert(RabbitMessageEvent event) {
        return alert(event.receiverId(), "Nuevo mensaje: " + event.subject(), event.body());
    }

    /**
     * Un anuncio no tiene un destinatario unico: la notificacion queda sin usuario
     * (user_id admite nulos desde V4) y el contenido indica a que curso aplica.
     */
    private static AlertRequestDTO toAlert(RabbitAnnouncementEvent event) {
        String scope = event.courseId() == null ? "Anuncio general" : "Anuncio del curso " + event.courseId();
        String content = event.content() == null ? scope : scope + ": " + event.content();
        return alert(null, "Nuevo anuncio: " + event.title(), content);
    }

    private static AlertRequestDTO toAlert(RabbitMessageReadEvent event) {
        String subject = isBlank(event.subject()) ? "(sin asunto)" : event.subject();
        return alert(event.senderId(), "Mensaje leido: " + subject,
                "Tu mensaje \"" + subject + "\" fue leido por el destinatario.");
    }

    private static AlertRequestDTO alert(Long userId, String subject, String content) {
        AlertRequestDTO alert = new AlertRequestDTO();
        alert.setUserId(userId);
        alert.setType(NotificationType.ALERT);
        alert.setSubject(subject);
        alert.setContent(content);
        return alert;
    }
}
