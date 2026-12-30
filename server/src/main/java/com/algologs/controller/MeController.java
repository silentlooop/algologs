package com.algologs.controller;

import com.algologs.auth.AuthException;
import com.algologs.auth.UserRepository;
import com.algologs.dto.HistoryItem;
import com.algologs.dto.UserDto;
import com.algologs.service.AnalysisService;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user. {@code SecurityConfig} requires a valid access token for everything here. */
@RestController
@RequestMapping("/api/me")
public class MeController {

    private static final int MAX_PAGE_SIZE = 100;

    private final UserRepository users;
    private final AnalysisService analyses;

    public MeController(UserRepository users, AnalysisService analyses) {
        this.users = users;
        this.analyses = analyses;
    }

    @GetMapping
    public UserDto me(@AuthenticationPrincipal Jwt jwt) {
        return users.findById(Long.parseLong(jwt.getSubject()))
                .map(UserDto::of)
                .orElseThrow(() -> new AuthException(401, "UNAUTHORIZED", "Please sign in again."));
    }

    @GetMapping("/analyses")
    public PagedModel<HistoryItem> history(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        PageRequest request = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, MAX_PAGE_SIZE));
        return new PagedModel<>(analyses.history(Long.parseLong(jwt.getSubject()), request));
    }

    @DeleteMapping("/analyses/{publicId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID publicId) {
        analyses.delete(Long.parseLong(jwt.getSubject()), publicId);
    }
}
