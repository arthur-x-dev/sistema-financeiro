package com.fintrack.auth.application.port.in;

import java.util.UUID;

/** A troca da própria senha; as senhas e o IP ficam fora do {@code toString()}. */
public record ChangeOwnPasswordCommand(UUID usuario, String currentPassword, String newPassword, String ip) {

    @Override
    public String toString() {
        return "ChangeOwnPasswordCommand[usuario=" + usuario + "]";
    }
}
