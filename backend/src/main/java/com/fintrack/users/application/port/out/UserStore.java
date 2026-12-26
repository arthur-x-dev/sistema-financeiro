package com.fintrack.users.application.port.out;

import com.fintrack.users.application.port.in.ConsentPurpose;
import com.fintrack.users.application.port.in.UserContact;
import com.fintrack.users.application.port.in.UserProfile;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Porta de saída da persistência de usuários e consentimentos. Todas as operações participam da transação de quem chama. */
public interface UserStore {

    /** Serializa os cadastros concorrentes até o fim da transação (a corrida do primeiro administrador). */
    void travarCadastro();

    /** Existe alguma linha em {@code users}, apagada de forma lógica ou não. */
    boolean existeAlgumUsuario();

    /** @throws com.fintrack.shared.problem.ConflitoException se o e-mail já pertence a um usuário não apagado */
    void inserir(NovoUsuario usuario);

    /** A credencial do usuário não apagado com esse e-mail, sem olhar a caixa. */
    Optional<CredencialArmazenada> buscarPorEmail(String email);

    /** O usuário com esse id, se não foi apagado e está {@code ACTIVE}, com os papéis de agora. */
    Optional<VerifiedUser> buscarAtivo(UUID id);

    /** O perfil do usuário com esse id, se não foi apagado e está {@code ACTIVE}. */
    Optional<UserProfile> buscarPerfil(UUID id);

    /** O usuário não apagado e {@code ACTIVE} com esse e-mail, sem olhar a caixa. */
    Optional<UserContact> buscarContatoAtivo(String email);

    /** Troca o hash e sobe a versão do usuário {@code ACTIVE}; vazio se não há um com esse id. */
    Optional<UserContact> trocarSenha(UUID id, String passwordHash, Instant quando);

    /** Segura a linha até o fim da transação e diz se ela ainda está {@code ACTIVE} e com a senha desse carimbo. */
    boolean travarSeInalterado(UUID id, String carimbo);

    /** A credencial do usuário com esse id, se não foi apagado e está {@code ACTIVE}. */
    Optional<CredencialArmazenada> buscarCredencial(UUID id);

    /** Troca o hash e sobe a versão só se a conta está {@code ACTIVE} e com a senha desse carimbo; diz se trocou. */
    boolean trocarSenhaSeInalterada(UUID id, String carimbo, String passwordHash, Instant quando);

    /**
     * Grava os campos não nulos e sobe a versão, só se a conta está {@code ACTIVE} e na versão dada; devolve o perfil
     * gravado, ou vazio.
     */
    Optional<UserProfile> atualizarPerfil(UUID id, long versao, String displayName, String locale, String timezone,
            Instant quando);

    void inserirConsentimento(UUID usuario, ConsentPurpose finalidade, String versaoDaPolitica, Instant concedidoEm);
}
