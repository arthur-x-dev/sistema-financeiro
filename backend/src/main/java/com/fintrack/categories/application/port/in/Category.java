package com.fintrack.categories.application.port.in;

import java.util.UUID;

/** Uma categoria visível a quem pede: {@code system} é a de todos, que ninguém edita nem exclui. */
public record Category(UUID id, String name, Kind kind, UUID parentId, boolean system, long version) {

    public enum Kind { EXPENSE, INCOME, TRANSFER }

    /** Sem o nome, que é texto da pessoa. */
    @Override
    public String toString() {
        return "Category[id=" + id + ", kind=" + kind + ", parentId=" + parentId + ", system=" + system
                + ", version=" + version + "]";
    }
}
