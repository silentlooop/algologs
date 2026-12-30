package com.algologs.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.algologs.dto.ProgressEvent;
import com.algologs.entity.AnalysisStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

class ProgressPublisherTest {

    static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000017");

    SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
    ProgressPublisher publisher = new ProgressPublisher(template);
    ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());

    private String sent(String topic) throws Exception {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(template).convertAndSend(eq(topic), payload.capture());
        return json.writeValueAsString(payload.getValue());
    }

    @Test
    void statusEvent() throws Exception {
        publisher.publishStatus(ID, AnalysisStatus.RUNNING);
        assertThat(sent("/topic/analyses/" + ID)).isEqualTo("{\"type\":\"STATUS\",\"publicId\":\"00000000-0000-0000-0000-000000000017\",\"status\":\"RUNNING\"}");
    }

    @Test
    void measurementEventHasOnlyMeasurementFields() throws Exception {
        publisher.publishMeasurement(ID, "RANDOM", 1024, 1.5, 4096);
        assertThat(sent("/topic/analyses/" + ID)).isEqualTo(
                "{\"type\":\"MEASUREMENT\",\"publicId\":\"00000000-0000-0000-0000-000000000017\",\"shape\":\"RANDOM\",\"n\":1024,\"timeMs\":1.5,\"memoryBytes\":4096}");
    }

    @Test
    void errorEvent() throws Exception {
        publisher.publishError(ID, "COMPILE_ERROR", "boom");
        assertThat(sent("/topic/analyses/" + ID)).isEqualTo(
                "{\"type\":\"ERROR\",\"publicId\":\"00000000-0000-0000-0000-000000000017\",\"status\":\"FAILED\",\"errorCode\":\"COMPILE_ERROR\",\"errorMessage\":\"boom\"}");
    }

    @Test
    void publishFailureIsSwallowed() {
        doThrow(new MessageDeliveryException("down")).when(template).convertAndSend(anyString(), any(ProgressEvent.class));
        publisher.publishStatus(ID, AnalysisStatus.RUNNING); // must not throw
    }
}
