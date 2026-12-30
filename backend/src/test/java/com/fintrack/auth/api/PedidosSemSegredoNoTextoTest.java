package com.fintrack.auth.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0034 e M-0045: senha, token, hash e chave não saem quando o objeto que os leva vira texto. */
@Tag("seguranca")
class PedidosSemSegredoNoTextoTest {

    private static final String SENHA = "test-senha-atual-de-teste-1";
    private static final String NOVA = "test-senha-nova-de-teste-22";
    private static final String TOKEN = "test-link-de-redefinicao";

    /** O nome de componente que diz segredo; o que ele não pega (um {@code body} com o link) tem teste próprio. */
    private static final Pattern NOME_DE_SEGREDO =
            Pattern.compile("(?i).*(password|senha|secret|segredo|token|hash|carimbo|chave|key|credential|cookie).*");

    /** Casam com o padrão e não são segredo: o tipo do token ({@code Bearer}) e a chave de uma mensagem do bundle. */
    private static final Set<String> NAO_E_SEGREDO = Set.of(
            "com.fintrack.auth.api.LoginResponse.tokenType", "com.fintrack.shared.openapi.OpenApiConfig$Campo.chave");

    @Test
    void nao_deve_imprimir_a_senha_nem_o_token_no_corpo_do_pedido() {
        // prova: um log descuidado do corpo não leva o segredo · mata: o toString gerado do record; texto vazio
        assertThat(new DataExportPasswordRequest(SENHA).toString()).doesNotContain(SENHA);
        assertThat(new DeleteAccountRequest(SENHA).toString()).doesNotContain(SENHA);
        assertThat(new ChangePasswordRequest(SENHA, NOVA).toString()).doesNotContain(SENHA, NOVA);
        assertThat(new ResetPasswordRequest(TOKEN, NOVA).toString()).doesNotContain(TOKEN, NOVA);
        // um texto vazio também passaria acima
        assertThat(new DataExportPasswordRequest(SENHA).toString()).startsWith("DataExportPasswordRequest[");
    }

    @Test
    void deve_dizer_so_o_tipo_no_corpo_do_cadastro() {
        // prova: senha, e-mail e nome não vão a log · mata: o toString gerado; toString com o e-mail ou o nome
        String texto = new CadastroRequest("test-ana@exemplo.com", SENHA, "Teste Ana", Set.of()).toString();

        assertThat(texto).startsWith("CadastroRequest[").doesNotContain(SENHA, "test-ana", "Teste Ana");
    }

    @Test
    void nao_deve_imprimir_os_dados_na_resposta_da_exportacao() throws ReflectiveOperationException {
        // prova: os dados do titular não vão a log, e o nome «data» escapa da varredura · mata: o toString gerado
        Constructor<?> construtor =
                Class.forName("com.fintrack.users.api.DataExportResponse").getDeclaredConstructors()[0];
        construtor.setAccessible(true);

        assertThat(construtor.newInstance(null, null, null, null, null, "test-dados-exportados").toString())
                .startsWith("DataExportResponse[").doesNotContain("test-dados-exportados");
    }

    @Test
    void nao_deve_imprimir_segredo_em_nenhum_record_da_aplicacao() throws ReflectiveOperationException {
        // prova: o record novo com senha, token, hash ou chave não escapa da lista · mata: apagar o toString de
        // qualquer record com segredo em texto; um record novo sem o toString
        List<String> examinados = new ArrayList<>();
        List<String> vazam = new ArrayList<>();
        for (JavaClass classe : new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.fintrack")) {
            if (!classe.isRecord()) {
                continue;
            }
            Class<?> tipo = classe.reflect();
            List<RecordComponent> segredos = Arrays.stream(tipo.getRecordComponents())
                    .filter(c -> levaSegredo(tipo, c))
                    .toList();
            if (segredos.isEmpty()) {
                continue;
            }
            String texto = comMarcadores(tipo).toString();
            for (RecordComponent segredo : segredos) {
                String nome = tipo.getSimpleName() + "." + segredo.getName();
                examinados.add(nome);
                Object valor = marcador(segredo);
                String impresso = valor instanceof byte[] bytes ? Arrays.toString(bytes)
                        : valor instanceof char[] letras ? Arrays.toString(letras) : valor.toString();
                if (texto.contains(impresso) || texto.contains(marca(segredo))) {
                    vazam.add(nome);
                }
            }
        }

        // uma varredura que não acha nada também passaria
        assertThat(examinados).contains("CadastroRequest.password", "LoginRequest.password",
                "LoginResult.refreshToken", "NovoUsuario.passwordHash", "NovoTokenDeReset.hash");
        assertThat(vazam).as("segredo no toString()").isEmpty();
    }

    private static boolean levaSegredo(Class<?> tipo, RecordComponent componente) {
        Class<?> forma = componente.getType();
        return (CharSequence.class.isAssignableFrom(forma) || forma == char[].class || forma == byte[].class)
                && NOME_DE_SEGREDO.matcher(componente.getName()).matches()
                && !NAO_E_SEGREDO.contains(tipo.getName() + "." + componente.getName());
    }

    private static Object comMarcadores(Class<?> tipo) throws ReflectiveOperationException {
        RecordComponent[] componentes = tipo.getRecordComponents();
        Constructor<?> construtor = tipo.getDeclaredConstructor(
                Arrays.stream(componentes).map(RecordComponent::getType).toArray(Class<?>[]::new));
        construtor.setAccessible(true);
        return construtor.newInstance(Arrays.stream(componentes).map(c -> valorDe(tipo, c)).toArray());
    }

    private static Object valorDe(Class<?> tipo, RecordComponent componente) {
        Class<?> forma = componente.getType();
        if (levaSegredo(tipo, componente)) {
            return marcador(componente);
        }
        if (forma == List.class) {
            return List.of();
        }
        if (forma == Set.class) {
            return Set.of();
        }
        // M-0059: record que valida na construção (o handoff do conector) pede tipo, endereço e instante
        if (forma.isEnum()) {
            return forma.getEnumConstants()[0];
        }
        if (forma == java.net.URI.class) {
            return java.net.URI.create("https://exemplo.com");
        }
        if (forma == java.time.Instant.class) {
            return java.time.Instant.EPOCH;
        }
        // o zero do primitivo; referência fica nula
        return forma.isPrimitive() ? java.lang.reflect.Array.get(java.lang.reflect.Array.newInstance(forma, 1), 0)
                : null;
    }

    private static String marca(RecordComponent componente) {
        return "test-marcador-" + componente.getName();
    }

    private static Object marcador(RecordComponent componente) {
        if (componente.getType() == byte[].class) {
            return marca(componente).getBytes(StandardCharsets.UTF_8);
        }
        return componente.getType() == char[].class ? marca(componente).toCharArray() : marca(componente);
    }
}
