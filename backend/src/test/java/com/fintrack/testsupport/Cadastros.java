package com.fintrack.testsupport;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * Corpos e valores de teste do cadastro (M-0006). Tudo começa com {@code test}: nenhum é segredo de ninguém. O corpo é
 * montado como {@link Map} para o teste poder tirar, trocar ou acrescentar um campo sem classe de produção, e vira texto
 * pelo {@link JsonMapper} (o RestAssured do projeto não traz um serializador próprio).
 */
public final class Cadastros {

    /** Rota do cadastro. */
    public static final String ROTA = "/api/v1/auth/register";

    /** Senha válida (12 a 128 caracteres). */
    public static final String SENHA = "test-senha-de-cadastro-12345";

    /** Versão da política que o {@code CadastroE2E} injeta por propriedade (nunca é o padrão do {@code application.yml}). */
    public static final String VERSAO_DA_POLITICA = "test-politica-v7";

    /** Propriedade que carrega a versão acima. */
    public static final String PROPRIEDADE_VERSAO_DA_POLITICA = "fintrack.consent.policy-version=" + VERSAO_DA_POLITICA;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Cadastros() {
    }

    /** Um e-mail que nunca se repete (a mesma JVM e o mesmo banco servem a várias classes). */
    public static String emailUnico() {
        return "test-" + UUID.randomUUID() + "@exemplo.com";
    }

    /** O corpo válido de um cadastro com o e-mail dado. */
    public static Map<String, Object> corpo(String email) {
        Map<String, Object> corpo = new LinkedHashMap<>();
        corpo.put("email", email);
        corpo.put("password", SENHA);
        corpo.put("displayName", "Teste Ana");
        corpo.put("consents", List.of("TERMS", "DATA_PROCESSING"));
        return corpo;
    }

    /** O corpo válido com um campo trocado (ou acrescentado). */
    public static Map<String, Object> corpoCom(String email, String campo, Object valor) {
        Map<String, Object> corpo = corpo(email);
        corpo.put(campo, valor);
        return corpo;
    }

    /** O corpo válido sem um campo. */
    public static Map<String, Object> corpoSem(String email, String campo) {
        Map<String, Object> corpo = corpo(email);
        corpo.remove(campo);
        return corpo;
    }

    /** O JSON do corpo. */
    public static String json(Map<String, Object> corpo) {
        return JSON.writeValueAsString(corpo);
    }
}
