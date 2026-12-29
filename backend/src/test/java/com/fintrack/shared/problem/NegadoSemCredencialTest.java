package com.fintrack.shared.problem;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * M-0037 (mutante 20 da M-0004): o 403 é só de quem tem credencial; sem ela, a recusa volta ao filtro de segurança,
 * que responde 401. O mock chama o método real sem depender do construtor do advice.
 */
@Tag("seguranca")
class NegadoSemCredencialTest {

    private final ManipuladorDeProblemas advice = mock(ManipuladorDeProblemas.class, CALLS_REAL_METHODS);
    private final AccessDeniedException negado = new AccessDeniedException("test-negado");

    @AfterEach
    void limpar() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void deve_devolver_a_recusa_ao_filtro_quando_nao_ha_autenticacao() {
        // prova: sem credencial não é 403 · mata: sem o relançamento
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> advice.negado(negado, new MockHttpServletRequest())).isSameAs(negado);
    }

    @Test
    void deve_devolver_a_recusa_ao_filtro_quando_a_autenticacao_e_anonima() {
        // prova: anônimo é sem credencial · mata: conferir só o nulo
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken("test-chave",
                "test-anonimo", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        assertThatThrownBy(() -> advice.negado(negado, new MockHttpServletRequest())).isSameAs(negado);
    }
}
