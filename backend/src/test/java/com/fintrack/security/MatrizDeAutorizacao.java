package com.fintrack.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;

/**
 * A matriz de autorização (ADR-0002 4.2): uma linha por (método, rota) com o nível exigido. Toda rota do
 * {@code RequestMappingHandlerMapping} PRECISA ter linha, e toda linha precisa ter rota. Na Fase 0 a matriz só
 * contém as rotas de infraestrutura que o springdoc registra; cada ficha acrescenta as suas, junto com a fixture
 * do recurso de outro usuário (itens (c), (d) e (e) do ADR entram com o primeiro recurso protegido, a partir da M-0007).
 * A M-0006 trouxe a primeira rota de produto, o cadastro, que é PUBLICO.
 */
public final class MatrizDeAutorizacao {

    public enum Nivel { PUBLICO, USER, ADMIN }

    public record Linha(String metodo, String caminho, Nivel nivel) {
    }

    public record Rota(String metodo, String caminho) {
        @Override
        public String toString() {
            return metodo + " " + caminho;
        }
    }

    /** Rotas de infraestrutura do springdoc (perfis dev e test). */
    public static final List<Linha> LINHAS = List.of(
            new Linha("GET", "/v3/api-docs", Nivel.PUBLICO),
            new Linha("GET", "/v3/api-docs.yaml", Nivel.PUBLICO),
            new Linha("GET", "/v3/api-docs/swagger-config", Nivel.PUBLICO),
            new Linha("GET", "/swagger-ui.html", Nivel.PUBLICO),
            // M-0006: a primeira rota de produto e a primeira PUBLICO de /api/v1 (cadastro, ADR-0001 seção 4)
            new Linha("POST", "/api/v1/auth/register", Nivel.PUBLICO),
            // M-0007: o login (ADR-0001 seção 4)
            new Linha("POST", "/api/v1/auth/login", Nivel.PUBLICO),
            // M-0008: o refresh; público para o bearer, a credencial é o cookie fintrack_rt
            new Linha("POST", "/api/v1/auth/refresh", Nivel.PUBLICO),
            // M-0011: esqueci minha senha e redefinição, para quem não consegue entrar
            new Linha("POST", "/api/v1/auth/password/forgot", Nivel.PUBLICO),
            new Linha("POST", "/api/v1/auth/password/reset", Nivel.PUBLICO),
            // M-0029: a primeira rota USER (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/users/me", Nivel.USER),
            // M-0009: o logout não é marcado «público» no ADR-0001 seção 4: exige o bearer
            new Linha("POST", "/api/v1/auth/logout", Nivel.USER),
            // M-0012: editar o perfil e trocar a senha (ADR-0001 seção 4)
            new Linha("PATCH", "/api/v1/users/me", Nivel.USER),
            new Linha("PUT", "/api/v1/users/me/password", Nivel.USER),
            // M-0013: os consentimentos do próprio usuário (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/users/me/consents", Nivel.USER),
            new Linha("POST", "/api/v1/users/me/consents", Nivel.USER),
            new Linha("DELETE", "/api/v1/users/me/consents/{purpose}", Nivel.USER),
            // M-0014: a exportação dos próprios dados (ADR-0001 seção 4), o primeiro recurso com id
            new Linha("POST", "/api/v1/users/me/data-exports", Nivel.USER),
            new Linha("GET", "/api/v1/users/me/data-exports/{id}", Nivel.USER),
            // M-0015: a exclusão da própria conta (ADR-0001 seção 4)
            new Linha("DELETE", "/api/v1/users/me", Nivel.USER),
            // M-0016: a primeira rota de administração (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/admin/users", Nivel.ADMIN),
            // M-0047: instituições e contas (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/institutions", Nivel.USER),
            new Linha("GET", "/api/v1/accounts", Nivel.USER),
            new Linha("POST", "/api/v1/accounts", Nivel.USER),
            new Linha("GET", "/api/v1/accounts/{id}", Nivel.USER),
            new Linha("PATCH", "/api/v1/accounts/{id}", Nivel.USER),
            new Linha("DELETE", "/api/v1/accounts/{id}", Nivel.USER),
            // M-0048: as categorias (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/categories", Nivel.USER),
            new Linha("POST", "/api/v1/categories", Nivel.USER),
            new Linha("PATCH", "/api/v1/categories/{id}", Nivel.USER),
            new Linha("DELETE", "/api/v1/categories/{id}", Nivel.USER),
            // M-0049: o lançamento manual (ADR-0001 seção 4)
            new Linha("POST", "/api/v1/transactions", Nivel.USER),
            new Linha("GET", "/api/v1/transactions/{id}", Nivel.USER),
            new Linha("PATCH", "/api/v1/transactions/{id}", Nivel.USER),
            new Linha("DELETE", "/api/v1/transactions/{id}", Nivel.USER),
            // M-0051: as regras de categoria
            new Linha("GET", "/api/v1/category-rules", Nivel.USER),
            new Linha("POST", "/api/v1/category-rules", Nivel.USER),
            new Linha("PATCH", "/api/v1/category-rules/{id}", Nivel.USER),
            new Linha("DELETE", "/api/v1/category-rules/{id}", Nivel.USER),
            // M-0050: a busca (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/transactions", Nivel.USER),
            // M-0052: a correção da categoria (ADR-0001 seção 4)
            new Linha("PUT", "/api/v1/transactions/{id}/category", Nivel.USER),
            // M-0053: as tags em uso (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/tags", Nivel.USER),
            // M-0054: a transferência entre contas próprias (ADR-0001 seção 4)
            new Linha("POST", "/api/v1/transfers", Nivel.USER),
            // M-0057
            new Linha("POST", "/api/v1/transactions/{id}/attachments", Nivel.USER),
            new Linha("GET", "/api/v1/transactions/{id}/attachments", Nivel.USER),
            new Linha("GET", "/api/v1/transactions/{id}/attachments/{attachmentId}", Nivel.USER),
            new Linha("DELETE", "/api/v1/transactions/{id}/attachments/{attachmentId}", Nivel.USER),
            // M-0056: as recorrências (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/recurrences", Nivel.USER),
            new Linha("POST", "/api/v1/recurrences", Nivel.USER),
            new Linha("PATCH", "/api/v1/recurrences/{id}", Nivel.USER),
            new Linha("DELETE", "/api/v1/recurrences/{id}", Nivel.USER),
            // M-0064: provedores e conexões bancárias (ADR-0001 seção 4)
            new Linha("GET", "/api/v1/integrations/providers", Nivel.USER),
            new Linha("GET", "/api/v1/bank-connections", Nivel.USER),
            new Linha("POST", "/api/v1/bank-connections", Nivel.USER),
            new Linha("GET", "/api/v1/bank-connections/{id}", Nivel.USER),
            // M-0068: o webhook do provedor; público para o bearer, a credencial é a assinatura
            new Linha("POST", "/api/v1/webhooks/{provider}", Nivel.PUBLICO));

    /** {@code /error} é o despacho de erro do contêiner, não um endpoint do produto. */
    static final Set<String> IGNORADAS = Set.of("/error");

    private MatrizDeAutorizacao() {
    }

    public static List<String> divergencias(Collection<Rota> reais) {
        return divergencias(LINHAS, reais);
    }

    static List<String> divergencias(Collection<Linha> linhas, Collection<Rota> reais) {
        Set<Rota> daMatriz = new LinkedHashSet<>();
        linhas.forEach(l -> daMatriz.add(new Rota(l.metodo(), l.caminho())));
        Set<Rota> doMapeamento = new LinkedHashSet<>();
        reais.stream().filter(r -> !IGNORADAS.contains(r.caminho())).forEach(doMapeamento::add);

        List<String> problemas = new ArrayList<>();
        for (Rota rota : doMapeamento) {
            if (!daMatriz.contains(rota)) {
                problemas.add("rota sem linha na matriz: " + rota);
            }
        }
        for (Rota rota : daMatriz) {
            if (!doMapeamento.contains(rota)) {
                problemas.add("linha da matriz sem rota: " + rota);
            }
        }
        return problemas;
    }

    /** Expande cada mapeamento em (método, caminho); mapeamento sem método (qualquer verbo) vira "ANY". */
    public static Set<Rota> rotasDe(Collection<RequestMappingInfo> mapeamentos) {
        Set<Rota> rotas = new LinkedHashSet<>();
        for (RequestMappingInfo info : mapeamentos) {
            Set<String> caminhos = info.getPatternValues();
            Set<RequestMethod> metodos = info.getMethodsCondition().getMethods();
            for (String caminho : caminhos) {
                if (metodos.isEmpty()) {
                    rotas.add(new Rota("ANY", caminho));
                } else {
                    metodos.forEach(m -> rotas.add(new Rota(m.name(), caminho)));
                }
            }
        }
        return rotas;
    }
}
