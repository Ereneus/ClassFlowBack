package com.ohiggins.classflow.message.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Set;

/**
 * Nombres de la topologia RabbitMQ de ClassFlow, definidos de forma centralizada en
 * application.properties bajo el prefijo {@code classflow.rabbitmq}.
 *
 * <p>Tres colas, cada una con su DLQ:
 * <ul>
 *   <li>{@code classflow.messages.created}: exchange topic, mensaje privado nuevo.</li>
 *   <li>{@code classflow.announcements.published}: exchange topic, anuncio publicado.</li>
 *   <li>{@code classflow.messages.read}: exchange direct, confirmacion de lectura.</li>
 * </ul>
 *
 * @param eventsExchange              exchange topic donde se publican los eventos de dominio.
 * @param directExchange              exchange direct para eventos punto a punto.
 * @param messageCreatedQueue         cola que recibe los eventos de mensaje creado.
 * @param messageCreatedRoutingKey    routing key del evento de mensaje creado.
 * @param announcementQueue           cola que recibe los anuncios publicados.
 * @param announcementRoutingKey      routing key con la que se publica un anuncio.
 * @param announcementBindingKey      patron topic con el que se enlaza la cola de anuncios.
 * @param messageReadQueue            cola que recibe las confirmaciones de lectura.
 * @param messageReadRoutingKey       routing key exacta (direct) de la confirmacion de lectura.
 * @param deadLetterExchange          exchange al que se envian los mensajes rechazados.
 * @param deadLetterQueue             DLQ de la cola de mensajes creados.
 * @param announcementDeadLetterQueue DLQ de la cola de anuncios.
 * @param messageReadDeadLetterQueue  DLQ de la cola de confirmaciones de lectura.
 */
@Validated
@ConfigurationProperties(prefix = "classflow.rabbitmq")
public record RabbitMqProperties(
        @NotBlank String eventsExchange,
        @NotBlank String directExchange,
        @NotBlank String messageCreatedQueue,
        @NotBlank String messageCreatedRoutingKey,
        @NotBlank String announcementQueue,
        @NotBlank String announcementRoutingKey,
        @NotBlank String announcementBindingKey,
        @NotBlank String messageReadQueue,
        @NotBlank String messageReadRoutingKey,
        @NotBlank String deadLetterExchange,
        @NotBlank String deadLetterQueue,
        @NotBlank String announcementDeadLetterQueue,
        @NotBlank String messageReadDeadLetterQueue
) {

    /**
     * Recursos de los que dependen los flujos de mensajeria; la API de administracion no los modifica.
     *
     * @return nombres de exchanges y colas reservados.
     */
    public Set<String> reservedNames() {
        return Set.of(eventsExchange, directExchange, deadLetterExchange,
                messageCreatedQueue, announcementQueue, messageReadQueue,
                deadLetterQueue, announcementDeadLetterQueue, messageReadDeadLetterQueue);
    }
}
