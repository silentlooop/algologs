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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

class ProgressPublisherTest {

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
        publisher.publishStatus(17, AnalysisStatus.RUNNING);
        assertThat(sent("/topic/analyses/17")).isEqualTo("{\"type\":\"STATUS\",\"jobId\":17,\"status\":\"RUNNING\"}");
    }

    @Test
    void measurementEventHasOnlyMeasurementFields() throws Exception {
        publisher.publishMeasurement(17, "RANDOM", 1024, 1.5, 4096);
        assertThat(sent("/topic/analyses/17")).isEqualTo(
                "{\"type\":\"MEASUREMENT\",\"jobId\":17,\"shape\":\"RANDOM\",\"n\":1024,\"timeMs\":1.5,\"memoryBytes\":4096}");
    }

    @Test
    void errorEvent() throws Exception {
        publisher.publishError(17, "COMPILE_ERROR", "boom");
        assertThat(sent("/topic/analyses/17")).isEqualTo(
                "{\"type\":\"ERROR\",\"jobId\":17,\"status\":\"FAILED\",\"errorCode\":\"COMPILE_ERROR\",\"errorMessage\":\"boom\"}");
    }

    @Test
    void publishFailureIsSwallowed() {
        doThrow(new MessageDeliveryException("down")).when(template).convertAndSend(anyString(), any(ProgressEvent.class));
        publisher.publishStatus(1, AnalysisStatus.RUNNING); // must not throw
    }
}
