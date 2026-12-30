package com.fintrack.users.application.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.shared.audit.EventoDeAuditoria;
import com.fintrack.shared.audit.TrilhaDeAuditoria;
import com.fintrack.shared.paging.Pagina;
import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.users.application.port.in.ListUsers;
import com.fintrack.users.application.port.out.UserDirectory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0037: a listagem administrativa no caso de uso, para o gate de mutação ver a classe (M-0016). */
@Tag("seguranca")
@Tag("lgpd")
class ListUsersServiceTest {

    private static final UUID ADMIN = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final String BUSCADO = "test-marcador-buscado@exemplo.com";
    private static final PedidoDePagina PEDIDO =
            new PedidoDePagina(2, 10, "email", PedidoDePagina.Direcao.DESC);
    private static final ListUsers.User CONTA = new ListUsers.User(UUID.randomUUID(), "test-ana@exemplo.com",
            "Teste Ana", List.of("USER"), ListUsers.Status.LOCKED, Instant.EPOCH);

    private final List<String> passos = new ArrayList<>();
    private final List<EventoDeAuditoria> auditados = new ArrayList<>();
    private RuntimeException falhaDaTrilha;

    private final UserDirectory contas = new UserDirectory() {
        @Override
        public List<ListUsers.User> find(String search, ListUsers.Status status, PedidoDePagina page) {
            passos.add("buscar " + search + " " + status + " " + page);
            return List.of(CONTA);
        }

        @Override
        public long count(String search, ListUsers.Status status) {
            passos.add("contar " + search + " " + status);
            return 21;
        }
    };

    private final TrilhaDeAuditoria trilha = evento -> {
        passos.add("auditar");
        if (falhaDaTrilha != null) {
            throw falhaDaTrilha;
        }
        auditados.add(evento);
    };

    private Pagina<ListUsers.User> listar(String busca, ListUsers.Status situacao) {
        return new ListUsersService(contas, trilha)
                .list(new ListUsers.Query(ADMIN, PEDIDO, busca, situacao, "203.0.113.7"));
    }

    @Test
    void deve_repassar_os_filtros_e_devolver_a_pagina_com_o_total() {
        // prova: os mesmos filtros na leitura e na contagem, o pedido intacto, e a trilha depois de ler · mata: filtro
        // trocado ou perdido; total igual ao tamanho da página; retorno nulo
        Pagina<ListUsers.User> pagina = listar(BUSCADO, ListUsers.Status.LOCKED);

        assertThat(passos).containsExactly("buscar " + BUSCADO + " LOCKED " + PEDIDO, "contar " + BUSCADO + " LOCKED",
                "auditar");
        assertThat(pagina).isEqualTo(Pagina.de(List.of(CONTA), PEDIDO, 21));
    }

    @Test
    void deve_auditar_sem_o_texto_buscado_nem_quem_apareceu() {
        // prova: a trilha diz que houve busca, não o quê · mata: o texto nos detalhes; `search` invertido; `results`
        // com o total; status ou ordem de fora; detalhes vazios
        listar(BUSCADO, ListUsers.Status.LOCKED);

        assertThat(auditados).singleElement().satisfies(a -> {
            assertThat(a.ator()).isEqualTo(ADMIN);
            assertThat(a.acao()).isEqualTo("ADMIN_USERS_LISTED");
            assertThat(a.tipoDaEntidade()).isEqualTo("user");
            assertThat(a.idDaEntidade()).isNull();
            assertThat(a.ip()).isEqualTo("203.0.113.7");
            assertThat(a.detalhes()).isEqualTo(Map.of("page", 2, "size", 10, "sort", "email,desc", "status", "LOCKED",
                    "search", true, "results", 1));
        });
    }

    @Test
    void deve_omitir_o_status_e_marcar_sem_busca_quando_nao_ha_filtro() {
        // prova: sem filtro, sem chave de status · mata: condição do status invertida; `search` sempre verdadeiro
        listar(null, null);

        assertThat(auditados.get(0).detalhes())
                .isEqualTo(Map.of("page", 2, "size", 10, "sort", "email,desc", "search", false, "results", 1));
    }

    @Test
    void deve_nao_entregar_a_lista_quando_a_trilha_falha() {
        // prova: sem registro não há leitura de dado pessoal · mata: engolir a falha da trilha
        falhaDaTrilha = new IllegalStateException("test-trilha fora");

        assertThatThrownBy(() -> listar(null, null)).isSameAs(falhaDaTrilha);
    }
}
