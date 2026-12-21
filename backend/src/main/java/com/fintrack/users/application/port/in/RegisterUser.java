package com.fintrack.users.application.port.in;

/** Caso de uso: cadastrar um usuário com o consentimento de termos e de tratamento de dados. */
public interface RegisterUser {

    /**
     * @throws com.fintrack.shared.problem.AcessoProibidoException se o cadastro está fechado (modo FIRST_USER_ONLY)
     * @throws com.fintrack.shared.problem.ConflitoException se o e-mail já está em uso
     */
    RegisteredUser register(RegisterUserCommand command);
}
