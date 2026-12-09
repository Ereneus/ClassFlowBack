package com.ohiggins.classflow.message.event;

/**
 * Evento "mensaje leido" (cola classflow.messages.read, exchange direct): el receptor abrio
 * el mensaje y se avisa al remitente.
 */
public record RabbitMessageReadEvent(
        Long messageId,
        Long senderId,
        Long readerId,
        String subject
) {
}
