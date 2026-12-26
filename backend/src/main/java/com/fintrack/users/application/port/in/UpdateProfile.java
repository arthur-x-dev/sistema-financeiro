package com.fintrack.users.application.port.in;

/** Porta de entrada da edição do próprio perfil. */
public interface UpdateProfile {

    /**
     * @throws com.fintrack.shared.problem.ConflitoException se o perfil mudou depois da versão esperada
     * @throws com.fintrack.shared.problem.NaoAutenticadoException se a conta deixou de valer no meio do pedido
     */
    UserProfile update(UpdateProfileCommand comando);
}
