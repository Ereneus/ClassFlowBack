package com.ohiggins.classflow.notification.event;

/**
 * Evento "anuncio publicado" (cola classflow.announcements.published, exchange topic).
 * courseId nulo significa un anuncio general para todo el colegio.
 */
public record RabbitAnnouncementEvent(
        Long announcementId,
        Long senderId,
        Long courseId,
        String title,
        String content
) {
}
