package com.algologs.controller;

import com.algologs.dto.HealthResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Liveness probe plus current job queue length. */
@RestController
@RequestMapping("/api/health")
public class HealthController {

    @GetMapping
    public HealthResponse health() {
        // TODO(workstream 3): report the real Redis queue length from QueueService.
        return new HealthResponse("UP", 0);
    }
}
