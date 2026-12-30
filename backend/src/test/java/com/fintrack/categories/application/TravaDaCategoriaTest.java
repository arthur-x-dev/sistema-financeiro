package com.fintrack.categories.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fintrack.categories.application.port.in.Category;
import com.fintrack.categories.application.port.in.LockCategory;
import com.fintrack.categories.application.port.out.CategoryStore;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionOperations;

/** M-0049: a categoria que o lançamento segura até o commit. O SQL é do {@code SaldoConcorrenteIT}. */
class TravaDaCategoriaTest {

    @Test
    void deve_pedir_a_leitura_com_trava_compartilhada() {
        // prova: não é a leitura solta nem a trava exclusiva · mata: find() no lugar; lock() (serializa os
        // lançamentos da mesma categoria)
        CategoryStore categorias = mock(CategoryStore.class);
        LockCategory trava = new CategoryService(categorias, mock(TrilhaDeAuditoria.class), Clock.systemUTC(),
                TransactionOperations.withoutTransaction(), mock(ApplicationEventPublisher.class));
        UUID dono = UUID.randomUUID();
        Category categoria = new Category(UUID.randomUUID(), "Teste", Category.Kind.EXPENSE, null, false, 0);
        when(categorias.share(dono, categoria.id())).thenReturn(Optional.of(categoria));

        assertThat(trava.lock(dono, categoria.id())).contains(categoria);
        verify(categorias).share(dono, categoria.id());
    }
}
