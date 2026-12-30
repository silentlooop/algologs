package com.algologs.dto;

import com.algologs.auth.User;

public record UserDto(long id, String email, String name, String avatarUrl) {

    public static UserDto of(User user) {
        return new UserDto(user.getId(), user.getEmail(), user.getName(), user.getAvatarUrl());
    }
}
