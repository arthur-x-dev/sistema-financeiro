package com.fintrack.categories.application.port.in;

import java.util.Optional;
import java.util.UUID;

/** Para os outros módulos: a categoria que as regras da pessoa dão a um texto; vazio se nenhuma casa. */
public interface Categorizer {

    Optional<Match> categorize(Text text);

    /** O texto como veio; {@code merchant} e {@code description} podem ser nulos. */
    record Text(UUID userId, String merchant, String description) {

        /** Sem os textos. */
        @Override
        public String toString() {
            return "Text[userId=" + userId + "]";
        }
    }

    /** A categoria e a regra que venceu. */
    record Match(UUID categoryId, UUID ruleId, CategoryRule.Source source) {
    }
}
