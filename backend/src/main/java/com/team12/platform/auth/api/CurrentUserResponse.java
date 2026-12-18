package com.team12.platform.auth.api;

public record CurrentUserResponse(long id, String nickname, String provider) {
}
