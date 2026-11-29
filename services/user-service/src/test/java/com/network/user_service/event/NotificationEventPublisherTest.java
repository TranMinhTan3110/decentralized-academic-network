package com.network.user_service.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationEventPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private ObjectMapper objectMapper;
    private NotificationEventPublisher publisher;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        publisher = new NotificationEventPublisher(kafkaTemplate, objectMapper);
        ReflectionTestUtils.setField(publisher, "notificationEventsTopic", "user-notification-events");
    }

    @Test
    @DisplayName("Bỏ qua khi recipientUserId hoặc notificationType null/rỗng")
    void publishNotification_ShouldSkip_WhenInvalidInput() {
        publisher.publishNotification(null, UUID.randomUUID(), UUID.randomUUID(), "USER_FOLLOWED", "Title", "Content");
        publisher.publishNotification(UUID.randomUUID(), null, null, null, "Title", "Content");
        publisher.publishNotification(UUID.randomUUID(), null, null, "   ", "Title", "Content");

        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    @DisplayName("Gửi sự kiện Kafka thành công với đầy đủ actorUserId và documentId")
    void publishNotification_ShouldSendToConfiguredTopic_WithAllFields() {
        UUID recipientId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();

        publisher.publishNotification(recipientId, actorId, documentId, "USER_FOLLOWED", "New Follower", "Followed you");

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("user-notification-events"), eq(recipientId.toString()), payloadCaptor.capture());

        String json = payloadCaptor.getValue();
        assertThat(json).contains(recipientId.toString());
        assertThat(json).contains(actorId.toString());
        assertThat(json).contains(documentId.toString());
        assertThat(json).contains("USER_FOLLOWED");
        assertThat(json).contains("New Follower");
        assertThat(json).contains("Followed you");
    }

    @Test
    @DisplayName("Sử dụng topic mặc định khi notificationEventsTopic rỗng và bỏ qua actor/document null")
    void publishNotification_ShouldUseDefaultTopic_WhenTopicBlankAndOptionalFieldsNull() {
        ReflectionTestUtils.setField(publisher, "notificationEventsTopic", "  ");
        UUID recipientId = UUID.randomUUID();

        publisher.publishNotification(recipientId, null, null, "BADGE_EARNED", "Badge", "Earned");

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("user-notification-events"), eq(recipientId.toString()), payloadCaptor.capture());

        String json = payloadCaptor.getValue();
        assertThat(json).contains("BADGE_EARNED");
        assertThat(json).doesNotContain("actorUserId");
        assertThat(json).doesNotContain("documentId");
    }

    @Test
    @DisplayName("Không ném ngoại lệ khi ObjectMapper hoặc KafkaTemplate gặp lỗi")
    void publishNotification_ShouldSwallowException_WhenSerializationOrSendFails() throws Exception {
        ObjectMapper failingMapper = mock(ObjectMapper.class);
        when(failingMapper.writeValueAsString(any())).thenThrow(new JsonProcessingException("Serialization error") {});
        NotificationEventPublisher failingPublisher = new NotificationEventPublisher(kafkaTemplate, failingMapper);

        assertThatCode(() -> failingPublisher.publishNotification(
                UUID.randomUUID(), null, null, "TIER_UP", "Title", "Content"
        )).doesNotThrowAnyException();

        verifyNoInteractions(kafkaTemplate);
    }

    @Test
    @DisplayName("Không ném ngoại lệ khi kafkaTemplate.send ném RuntimeException")
    void publishNotification_ShouldSwallowException_WhenKafkaSendThrows() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString())).thenThrow(new RuntimeException("Kafka down"));

        assertThatCode(() -> publisher.publishNotification(
                UUID.randomUUID(), null, null, "TIER_UP", "Title", "Content"
        )).doesNotThrowAnyException();
    }
}
