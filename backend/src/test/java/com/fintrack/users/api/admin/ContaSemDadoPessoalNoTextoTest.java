package com.fintrack.users.api.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.shared.paging.PedidoDePagina;
import com.fintrack.users.application.port.in.ListUsers;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0016: o {@code toString()} é o que cai num log por descuido; das contas e da busca, só o id sai nele. */
@Tag("seguranca")
@Tag("lgpd")
class ContaSemDadoPessoalNoTextoTest {

    private static final UUID ID = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final String EMAIL = "test-ana@exemplo.com";
    private static final String NOME = "Teste Segredo";

    private static ListUsers.User conta() {
        return new ListUsers.User(ID, EMAIL, NOME, List.of("USER"), ListUsers.Status.ACTIVE,
                Instant.parse("2026-01-15T12:00:00Z"));
    }

    @Test
    void deve_mostrar_so_o_id_quando_a_resposta_vira_texto() {
        // prova: nem a linha nem a lista dela levam e-mail ou nome · mata: toString() gerado pelo record
        AdminUserResponse resposta = AdminUserResponse.de(conta());

        assertThat(List.of(resposta).toString()).contains(ID.toString()).doesNotContain(EMAIL).doesNotContain(NOME);
    }

    @Test
    void deve_mostrar_so_o_id_quando_a_conta_da_porta_vira_texto() {
        // prova: o mesmo para o que sai do banco · mata: toString() gerado pelo record em ListUsers.User
        assertThat(List.of(conta()).toString()).contains(ID.toString()).doesNotContain(EMAIL).doesNotContain(NOME);
    }

    @Test
    void deve_mostrar_so_o_ator_quando_a_consulta_vira_texto() {
        // prova: o texto buscado costuma ser nome ou e-mail de alguém · mata: toString() gerado pelo record em
        // ListUsers.Query (texto buscado e IP)
        var consulta = new ListUsers.Query(ID, new PedidoDePagina(0, 20, "createdAt", PedidoDePagina.Direcao.ASC),
                NOME, null, "203.0.113.7");

        assertThat(consulta.toString()).contains(ID.toString()).doesNotContain(NOME).doesNotContain("203.0.113.7");
    }
}
