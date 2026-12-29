package com.fintrack.users.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Porta de saída da exclusão de contas. Participa da transação de quem chama. */
public interface AccountDeletionStore {

    /** A conta vencida e o e-mail dela, nulo quando outra conta não excluída já o usa. */
    record ContaVencida(UUID id, String emailLivre) {

        /** Sem o e-mail. */
        @Override
        public String toString() {
            return "ContaVencida[id=" + id + "]";
        }
    }

    /** Serializa, até o fim da transação, quem muda a existência de usuários e de administradores (a do cadastro). */
    void travarAdministracao();

    /** A conta é o único {@code ADMIN} ativo e há outro usuário não excluído. Exige a trava da administração. */
    boolean deixariaSemAdministrador(UUID usuario);

    /** Marca a conta ativa como pendente de exclusão; {@code false} se ela não estava ativa. */
    boolean marcar(UUID usuario, Instant quando);

    /**
     * A senha ainda é a do carimbo, qualquer que seja o estado da conta. Só depois de {@link #marcar}: a linha já está
     * travada, e a senha não muda até o fim da transação.
     */
    boolean senhaInalterada(UUID usuario, String carimbo);

    void apagarExportacoes(UUID usuario);

    /** As contas marcadas até {@code ate}, inclusive. */
    List<UUID> vencidas(Instant ate);

    /** Relê a conta e a trava até o fim da transação; vazio se ela não está mais vencida. */
    Optional<ContaVencida> travarVencida(UUID usuario, Instant ate);

    /** Apaga o que o módulo guarda da conta e a própria conta. */
    void apagar(UUID usuario);
}
