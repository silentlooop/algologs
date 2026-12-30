package com.algologs.controller;

import com.algologs.auth.AuthException;
import com.algologs.auth.UserRepository;
import com.algologs.dto.UserDto;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user. {@code SecurityConfig} requires a valid access token for everything here. */
@RestController
@RequestMapping("/api/me")
public class MeController {

    private final UserRepository users;

    public MeController(UserRepository users) {
        this.users = users;
    }

    @GetMapping
    public UserDto me(@AuthenticationPrincipal Jwt jwt) {
        return users.findById(Long.parseLong(jwt.getSubject()))
                .map(UserDto::of)
                .orElseThrow(() -> new AuthException(401, "UNAUTHORIZED", "Please sign in again."));
    }
}
