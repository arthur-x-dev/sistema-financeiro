package com.fintrack.users.application.port.in;

import java.util.UUID;

/** A edição do perfil: campo nulo fica como está. O nome e o IP ficam fora do {@code toString()}. */
public record UpdateProfileCommand(UUID usuario, long versaoEsperada, String displayName, String locale, String timezone,
        String ip) {

    @Override
    public String toString() {
        return "UpdateProfileCommand[usuario=" + usuario + "]";
    }
}
