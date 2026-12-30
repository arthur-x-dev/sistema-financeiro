package com.fintrack.categories.application.port.in;

import java.util.UUID;

/**
 * Para os outros módulos: guarda como regra aprendida a categoria que a pessoa escolheu para um texto. Roda na
 * transação de quem chama, que já segura a categoria.
 *
 * <p>Não recusa: o texto curto demais não ensina, e a regra que a pessoa escreveu não muda.
 */
public interface LearnCategory {

    void learn(Command command);

    /** O texto como veio; {@code merchant} pode ser nulo. */
    record Command(UUID userId, String merchant, String description, UUID categoryId, String ip) {

        /** Sem os textos e sem o IP. */
        @Override
        public String toString() {
            return "Command[userId=" + userId + ", categoryId=" + categoryId + "]";
        }
    }
}
