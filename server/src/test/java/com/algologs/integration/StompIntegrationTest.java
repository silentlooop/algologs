package com.algologs.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.entity.AnalysisStatus;
import com.algologs.service.ProgressPublisher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Type;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.springframework.web.socket.sockjs.client.SockJsClient;
import org.springframework.web.socket.sockjs.client.WebSocketTransport;

/** A real STOMP-over-SockJS client subscribes to /topic/analyses/{id} and receives what ProgressPublisher sends. */
@IntegrationTest
class StompIntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    ProgressPublisher publisher;

    @Autowired
    ObjectMapper objectMapper;

    WebSocketStompClient client;
    StompSession session;
    final BlockingQueue<JsonNode> received = new LinkedBlockingQueue<>();

    @BeforeEach
    void connect() throws Exception {
        client = new WebSocketStompClient(new SockJsClient(List.of(new WebSocketTransport(new StandardWebSocketClient()))));
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        converter.setObjectMapper(objectMapper);
        client.setMessageConverter(converter);

        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        handshake.setOrigin("http://localhost:5173");
        session = client.connectAsync("http://localhost:" + port + "/ws", handshake, new StompSessionHandlerAdapter() {})
                .get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void disconnect() {
        if (session != null && session.isConnected()) {
            session.disconnect();
        }
        client.stop();
    }

    private void subscribe(UUID jobId) {
        session.subscribe("/topic/analyses/" + jobId, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return JsonNode.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((JsonNode) payload);
            }
        });
    }

    /** SUBSCRIBE is asynchronous, so re-publish until the first event arrives. */
    private JsonNode awaitFirst(Runnable publish) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            publish.run();
            JsonNode event = received.poll(200, TimeUnit.MILLISECONDS);
            if (event != null) {
                return event;
            }
        }
        throw new AssertionError("No STOMP event received within 10 s");
    }

    @Test
    void receivesPublishedMeasurementStatusResultAndErrorEvents() throws Exception {
        UUID jobId = UUID.randomUUID();
        subscribe(jobId);

        JsonNode measurement = awaitFirst(() -> publisher.publishMeasurement(jobId, "RANDOM", 1024, 1.25, 8192));
        assertThat(measurement.get("type").asText()).isEqualTo("MEASUREMENT");
        assertThat(measurement.get("publicId").asText()).isEqualTo(jobId.toString());
        assertThat(measurement.get("shape").asText()).isEqualTo("RANDOM");
        assertThat(measurement.get("n").asInt()).isEqualTo(1024);
        assertThat(measurement.get("timeMs").asDouble()).isEqualTo(1.25);
        assertThat(measurement.get("memoryBytes").asLong()).isEqualTo(8192);
        received.clear(); // drop duplicates from the retry loop

        publisher.publishStatus(jobId, AnalysisStatus.RUNNING);
        JsonNode status = received.poll(5, TimeUnit.SECONDS);
        assertThat(status.get("type").asText()).isEqualTo("STATUS");
        assertThat(status.get("status").asText()).isEqualTo("RUNNING");

        AnalysisResultDto dto = new AnalysisResultDto(jobId, AnalysisStatus.DONE, null, null, "Bubble Sort", "SORTING",
                null, null, null, 0.9, false, true, true, List.of(), "hint", null, List.of(), List.of(),
                Instant.parse("2026-12-14T10:00:00Z"), Instant.parse("2026-12-14T10:00:30Z"));
        publisher.publishResult(dto);
        JsonNode result = received.poll(5, TimeUnit.SECONDS);
        assertThat(result.get("type").asText()).isEqualTo("RESULT");
        assertThat(result.get("status").asText()).isEqualTo("DONE");
        assertThat(result.get("result").get("publicId").asText()).isEqualTo(jobId.toString());
        assertThat(result.get("result").get("algorithmName").asText()).isEqualTo("Bubble Sort");
        assertThat(result.get("result").get("finishedAt").asText()).isEqualTo("2026-12-14T10:00:30Z");

        publisher.publishError(jobId, "TIMEOUT", "Job exceeded 90 s");
        JsonNode error = received.poll(5, TimeUnit.SECONDS);
        assertThat(error.get("type").asText()).isEqualTo("ERROR");
        assertThat(error.get("errorCode").asText()).isEqualTo("TIMEOUT");
        assertThat(error.get("errorMessage").asText()).isEqualTo("Job exceeded 90 s");
    }

    @Test
    void eventsAreScopedToTheirJobTopic() throws Exception {
        UUID mine = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        subscribe(mine);
        awaitFirst(() -> publisher.publishStatus(mine, AnalysisStatus.RUNNING));
        received.clear();

        publisher.publishStatus(other, AnalysisStatus.RUNNING);
        publisher.publishStatus(mine, AnalysisStatus.QUEUED);
        JsonNode next = received.poll(5, TimeUnit.SECONDS);
        assertThat(next.get("publicId").asText()).isEqualTo(mine.toString());
        assertThat(received.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void clientsCannotPublishToTopics() throws Exception {
        UUID jobId = UUID.randomUUID();
        subscribe(jobId);
        awaitFirst(() -> publisher.publishStatus(jobId, AnalysisStatus.RUNNING));
        received.clear();

        session.send("/topic/analyses/" + jobId, objectMapper.readTree("{\"type\":\"RESULT\",\"fake\":true}"));
        publisher.publishStatus(jobId, AnalysisStatus.QUEUED); // marker sent after the forged frame

        JsonNode next = received.poll(5, TimeUnit.SECONDS);
        assertThat(next.has("fake")).isFalse();
        assertThat(next.get("type").asText()).isEqualTo("STATUS");
        assertThat(received.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void wildcardSubscriptionsGetNothing() throws Exception {
        UUID jobId = UUID.randomUUID();
        BlockingQueue<Object> leaked = new LinkedBlockingQueue<>();
        session.subscribe("/topic/**", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                leaked.add(payload);
            }
        });
        subscribe(jobId);
        awaitFirst(() -> publisher.publishStatus(jobId, AnalysisStatus.RUNNING));

        assertThat(leaked.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }
}
