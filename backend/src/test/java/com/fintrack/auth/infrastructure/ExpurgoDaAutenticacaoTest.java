package com.fintrack.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fintrack.auth.application.port.out.DadosDeAutenticacao;
import com.fintrack.auth.application.port.out.RastrosDeTentativas;
import com.fintrack.users.domain.event.AccountPurging;
import java.lang.reflect.Method;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;

/** M-0015, o que {@code auth} apaga quando {@code users} avisa que vai expurgar uma conta. */
@Tag("lgpd")
class ExpurgoDaAutenticacaoTest {

    private final DadosDeAutenticacao dados = mock(DadosDeAutenticacao.class);
    private final RastrosDeTentativas rastros = mock(RastrosDeTentativas.class);
    private final ExpurgoDaAutenticacao ouvinte = new ExpurgoDaAutenticacao(dados, rastros);

    @Test
    void deve_apagar_os_tokens_e_as_chaves_do_email() {
        // prova: B16, banco e Redis · mata: um dos dois esquecido
        UUID id = UUID.randomUUID();

        ouvinte.aoExpurgar(new AccountPurging(id, "test-expurgo@exemplo.com"));

        verify(dados).apagar(id);
        verify(rastros).esquecer("test-expurgo@exemplo.com");
    }

    @Test
    void nao_deve_tocar_nas_chaves_do_email_quando_o_endereco_ja_e_de_outra_conta() {
        // prova: o expurgo da conta antiga não afeta a nova · mata: esquecer sempre
        UUID id = UUID.randomUUID();

        ouvinte.aoExpurgar(new AccountPurging(id, null));

        verify(dados).apagar(id);
        verifyNoInteractions(rastros);
    }

    @Test
    void deve_ouvir_na_mesma_thread_e_transacao_de_quem_publica() throws NoSuchMethodException {
        // prova: os tokens saem antes de users, tudo ou nada · mata: @Async; @TransactionalEventListener (roda depois)
        Method metodo = ExpurgoDaAutenticacao.class.getDeclaredMethod("aoExpurgar", AccountPurging.class);

        assertThat(metodo.getAnnotation(EventListener.class)).isNotNull();
        assertThat(metodo.getAnnotation(Async.class)).isNull();
        assertThat(ExpurgoDaAutenticacao.class.getAnnotation(Async.class)).isNull();
    }
}
