package com.fintrack.users.application.port.in;

import java.util.List;
import java.util.UUID;

/** O que o próprio usuário vê de si; e-mail e nome ficam fora do {@code toString()}. */
public record UserProfile(UUID id, String email, String displayName, List<String> roles, String locale,
        String timezone) {

    public UserProfile {
        roles = List.copyOf(roles);
    }

    @Override
    public String toString() {
        return "UserProfile[id=" + id + "]";
    }
}
