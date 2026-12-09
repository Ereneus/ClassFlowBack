package com.ohiggins.classflow.message.service;

import com.ohiggins.classflow.message.config.RabbitMqProperties;
import com.ohiggins.classflow.message.event.RabbitAnnouncementEvent;
import com.ohiggins.classflow.message.event.RabbitMessageEvent;
import com.ohiggins.classflow.message.event.RabbitMessageReadEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.net.ConnectException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RabbitMessageProducerTest {

	private static final RabbitMqProperties PROPS = new RabbitMqProperties(
			"classflow.events", "classflow.direct",
			"classflow.messages.created", "message.created",
			"classflow.announcements.published", "announcement.published", "announcement.*",
			"classflow.messages.read", "message.read",
			"classflow.dlx", "classflow.messages.dlq", "classflow.announcements.dlq", "classflow.messages.read.dlq");

	@Mock
	private RabbitTemplate rabbitTemplate;

	private RabbitMessageProducer producer;

	private final RabbitMessageEvent event = new RabbitMessageEvent(1L, 10L, 20L, "Subject", "Body");

	@BeforeEach
	void setUp() {
		producer = new RabbitMessageProducer(rabbitTemplate, PROPS);
	}

	@Test
	void publishMessageCreatedSendsToEventsExchange() {
		producer.publishMessageCreated(event);

		verify(rabbitTemplate).convertAndSend("classflow.events", "message.created", event);
	}

	@Test
	void publishMessageCreatedDoesNotPropagateBrokerErrors() {
		doThrow(new AmqpConnectException(new ConnectException("refused")))
				.when(rabbitTemplate).convertAndSend("classflow.events", "message.created", event);

		assertThatCode(() -> producer.publishMessageCreated(event)).doesNotThrowAnyException();
	}

	@Test
	void publishAnnouncementSendsToTopicExchangeWithAnnouncementKey() {
		RabbitAnnouncementEvent announcement = new RabbitAnnouncementEvent(5L, 40L, 30L, "Title", "Content");

		producer.publishAnnouncementPublished(announcement);

		verify(rabbitTemplate).convertAndSend("classflow.events", "announcement.published", announcement);
	}

	@Test
	void publishMessageReadSendsToDirectExchange() {
		RabbitMessageReadEvent read = new RabbitMessageReadEvent(1L, 10L, 20L, "Subject");

		producer.publishMessageRead(read);

		verify(rabbitTemplate).convertAndSend("classflow.direct", "message.read", read);
	}
}
