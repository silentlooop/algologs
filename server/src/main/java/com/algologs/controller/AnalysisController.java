package com.algologs.controller;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeRequest;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.service.AnalysisService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Submit an analysis and read its result. HTTP only; logic lives in {@link AnalysisService}. */
@RestController
@RequestMapping("/api/analyses")
public class AnalysisController {

    private final AnalysisService analysisService;
    private final ClientIpResolver clientIpResolver;

    public AnalysisController(AnalysisService analysisService, ClientIpResolver clientIpResolver) {
        this.analysisService = analysisService;
        this.clientIpResolver = clientIpResolver;
    }

    /** {@code 202 {jobId, status, topic}}; subscribe to {@code topic} and/or poll the result. */
    @PostMapping
    public ResponseEntity<AnalyzeResponse> submit(
            @Valid @RequestBody AnalyzeRequest request, HttpServletRequest httpRequest) {
        AnalyzeResponse response = analysisService.submit(request, clientIpResolver.resolve(httpRequest));
        return ResponseEntity.accepted()
                .location(URI.create("/api/analyses/" + response.jobId()))
                .body(response);
    }

    /** The full result in any status (polling fallback). */
    @GetMapping("/{id}")
    public AnalysisResultDto get(@PathVariable long id) {
        return analysisService.getResult(id);
    }
}
