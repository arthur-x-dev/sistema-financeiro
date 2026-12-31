package com.fintrack.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.security.MatrizDeAutorizacao.Linha;
import com.fintrack.security.MatrizDeAutorizacao.Nivel;
import com.fintrack.security.MatrizDeAutorizacao.Rota;
import com.fintrack.security.PreparosDaMatriz.Posse;
import com.fintrack.security.PreparosDaMatriz.Preparo;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** O verificador da matriz morde: rota nova sem linha e linha sem rota são acusadas (ADR-0002 4.2 (a)). */
@Tag("seguranca")
class MatrizDeAutorizacaoTest {

    private static final List<Linha> LINHAS = List.of(
            new Linha("GET", "/api/v1/x", Nivel.USER),
            new Linha("POST", "/api/v1/x", Nivel.ADMIN));

    @Test
    void deve_acusar_a_rota_sem_linha_quando_aparece_um_controller_novo() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"), new Rota("POST", "/api/v1/x"), new Rota("GET", "/api/v1/novo"));

        // quando
        List<String> problemas = MatrizDeAutorizacao.divergencias(LINHAS, reais);

        // então
        assertThat(problemas).containsExactly("rota sem linha na matriz: GET /api/v1/novo");
    }

    @Test
    void deve_acusar_a_linha_sem_rota_quando_a_rota_deixa_de_existir() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"));

        // quando
        List<String> problemas = MatrizDeAutorizacao.divergencias(LINHAS, reais);

        // então
        assertThat(problemas).containsExactly("linha da matriz sem rota: POST /api/v1/x");
    }

    @Test
    void deve_tratar_metodo_e_caminho_juntos_quando_so_o_verbo_difere() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"), new Rota("DELETE", "/api/v1/x"));

        // quando
        List<String> problemas = MatrizDeAutorizacao.divergencias(LINHAS, reais);

        // então
        assertThat(problemas).containsExactlyInAnyOrder(
                "rota sem linha na matriz: DELETE /api/v1/x", "linha da matriz sem rota: POST /api/v1/x");
    }

    @Test
    void deve_ficar_sem_problemas_quando_rotas_e_linhas_coincidem() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"), new Rota("POST", "/api/v1/x"));

        // então
        assertThat(MatrizDeAutorizacao.divergencias(LINHAS, reais)).isEmpty();
    }

    @Test
    void deve_ignorar_o_error_do_spring_quando_compara_com_o_mapeamento() {
        // dado
        Set<Rota> reais = Set.of(new Rota("GET", "/api/v1/x"), new Rota("POST", "/api/v1/x"), new Rota("ANY", "/error"));

        // então
        assertThat(MatrizDeAutorizacao.divergencias(LINHAS, reais)).isEmpty();
    }

    @Test
    void deve_ter_um_preparo_para_toda_linha_protegida_da_matriz() {
        // prova: M-0046, rota nova sem preparo falha no `task test` · mata: linha sem preparo, preparo órfão, rota com
        // id sem a prova do item (d)
        assertThat(PreparosDaMatriz.faltas(MatrizDeAutorizacao.LINHAS, PreparosDaMatriz.PREPAROS)).isEmpty();
    }

    @Test
    void deve_acusar_o_preparo_que_falta_sobra_ou_nao_prova_o_dono() {
        // prova: o verificador do registro morde · mata: `faltas` devolvendo vazio; id de rota tratado como enfeite
        List<Linha> linhas = List.of(
                new Linha("GET", "/api/v1/x", Nivel.USER),
                new Linha("GET", "/api/v1/x/{id}", Nivel.USER),
                new Linha("DELETE", "/api/v1/y/{contaId}", Nivel.USER),
                new Linha("GET", "/api/v1/z", Nivel.PUBLICO));
        Preparo proprio = new Preparo(Posse.PROPRIO, null, null);
        Map<String, Preparo> preparos = Map.of(
                "GET /api/v1/x/{id}", proprio,
                "DELETE /api/v1/y/{contaId}", new Preparo(Posse.LISTAGEM_DE_DONO, null, null),
                "GET /api/v1/z", proprio);

        assertThat(PreparosDaMatriz.faltas(linhas, preparos)).containsExactlyInAnyOrder(
                "preparo sem linha protegida: GET /api/v1/z",
                "linha sem preparo: GET /api/v1/x",
                "rota com id sem a prova do item (d): GET /api/v1/x/{id}",
                "rota com id sem a prova do item (d): DELETE /api/v1/y/{contaId}",
                "listagem que não é GET: DELETE /api/v1/y/{contaId}");
    }

    @Test
    void deve_ter_linhas_sem_duplicata_e_so_as_rotas_de_auth_como_publicas_de_produto_quando_e_a_m_0011() {
        // M-0006 (causa: o teste antigo, "só rotas de infraestrutura e nenhuma de /api/", era a regra da Fase 0 e passa a
        // ser falsa por decisão: a matriz ganha a primeira rota de produto). Continua provando que não há linha repetida
        // e que as únicas rotas públicas de /api/ são o cadastro, o login (M-0007), o refresh (M-0008) e a redefinição
        // de senha (M-0011).
        List<String> chaves = MatrizDeAutorizacao.LINHAS.stream().map(l -> l.metodo() + " " + l.caminho()).toList();
        assertThat(new HashSet<>(chaves)).hasSameSizeAs(chaves);
        List<String> publicasDeProduto = MatrizDeAutorizacao.LINHAS.stream()
                .filter(l -> l.caminho().startsWith("/api/") && l.nivel() == Nivel.PUBLICO)
                .map(l -> l.metodo() + " " + l.caminho()).toList();
        assertThat(publicasDeProduto).containsExactly("POST /api/v1/auth/register", "POST /api/v1/auth/login",
                "POST /api/v1/auth/refresh", "POST /api/v1/auth/password/forgot",
                "POST /api/v1/auth/password/reset",
                // M-0068: o provedor não tem token; quem autentica é a assinatura
                "POST /api/v1/webhooks/{provider}");
        // prova (M-0029): a rota do próprio usuário é USER · mata: a linha marcada como PUBLICO ou ADMIN
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("GET", "/api/v1/users/me", Nivel.USER));
        // prova (M-0009): o logout exige token · mata: a rota no permitAll
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("POST", "/api/v1/auth/logout", Nivel.USER));
        // prova (M-0012): editar o perfil e trocar a senha exigem token · mata: as rotas no permitAll
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("PATCH", "/api/v1/users/me", Nivel.USER),
                new Linha("PUT", "/api/v1/users/me/password", Nivel.USER));
        // prova (M-0013): os consentimentos exigem token · mata: as rotas no permitAll
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("GET", "/api/v1/users/me/consents", Nivel.USER),
                new Linha("POST", "/api/v1/users/me/consents", Nivel.USER),
                new Linha("DELETE", "/api/v1/users/me/consents/{purpose}", Nivel.USER));
        // prova (M-0014): a exportação exige token · mata: as rotas no permitAll
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("POST", "/api/v1/users/me/data-exports", Nivel.USER),
                new Linha("GET", "/api/v1/users/me/data-exports/{id}", Nivel.USER));
        // prova (M-0015): a exclusão exige token · mata: a rota no permitAll
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("DELETE", "/api/v1/users/me", Nivel.USER));
        // prova (M-0016): tudo sob /api/v1/admin é ADMIN · mata: a rota de administração marcada como USER ou PUBLICO
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("GET", "/api/v1/admin/users", Nivel.ADMIN));
        // prova (M-0048): as categorias exigem token · mata: as rotas no permitAll
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("GET", "/api/v1/categories", Nivel.USER),
                new Linha("POST", "/api/v1/categories", Nivel.USER),
                new Linha("PATCH", "/api/v1/categories/{id}", Nivel.USER),
                new Linha("DELETE", "/api/v1/categories/{id}", Nivel.USER));
        // prova (M-0051): as regras exigem token · mata: as rotas no permitAll
        assertThat(MatrizDeAutorizacao.LINHAS).contains(new Linha("GET", "/api/v1/category-rules", Nivel.USER),
                new Linha("POST", "/api/v1/category-rules", Nivel.USER),
                new Linha("PATCH", "/api/v1/category-rules/{id}", Nivel.USER),
                new Linha("DELETE", "/api/v1/category-rules/{id}", Nivel.USER));
        assertThat(MatrizDeAutorizacao.LINHAS).filteredOn(l -> l.caminho().startsWith("/api/v1/admin"))
                .allSatisfy(l -> assertThat(l.nivel()).isEqualTo(Nivel.ADMIN));
        assertThat(MatrizDeAutorizacao.LINHAS).filteredOn(l -> !l.caminho().startsWith("/api/"))
                .allSatisfy(l -> assertThat(l.nivel()).isEqualTo(Nivel.PUBLICO));
    }
}
