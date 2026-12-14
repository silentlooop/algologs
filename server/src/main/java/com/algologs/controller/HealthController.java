package com.algologs.controller;

import com.algologs.dto.HealthResponse;
import com.algologs.service.QueueService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Liveness probe plus current job queue length ({@code -1} if Redis is unreachable). */
@RestController
@RequestMapping("/api/health")
public class HealthController {

    private static final Logger log = LoggerFactory.getLogger(HealthController.class);

    private final QueueService queueService;

    public HealthController(QueueService queueService) {
        this.queueService = queueService;
    }

    @GetMapping
    public HealthResponse health() {
        long queueLength;
        try {
            queueLength = queueService.length();
        } catch (RuntimeException e) {
            log.warn("Could not read queue length: {}", e.toString());
            queueLength = -1;
        }
        return new HealthResponse("UP", queueLength);
    }
}
