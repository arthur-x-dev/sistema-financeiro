package com.fintrack.testsupport;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * O que chegou ao Mailpit de {@link Containers}, pela API HTTP dele (M-0011). O Mailpit é um só para a JVM: cada teste usa
 * um e-mail que não se repete e procura só pelo destinatário.
 */
public final class CaixaDeEmail {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern LINK = Pattern.compile("(\\S+)/redefinir-senha#token=([A-Za-z0-9_-]+)");

    private CaixaDeEmail() {
    }

    /** Uma mensagem recebida. */
    public record Mensagem(List<String> destinatarios, String remetente, String assunto, String texto) {

        /** O token do link de redefinição. */
        public String token() {
            return link().group(2);
        }

        /** Tudo o que vem antes de {@code /redefinir-senha} no link. */
        public String base() {
            return link().group(1);
        }

        private Matcher link() {
            Matcher m = LINK.matcher(texto);
            if (!m.find()) {
                throw new AssertionError("a mensagem não traz o link de redefinição: " + assunto);
            }
            return m;
        }
    }

    /** As mensagens para o endereço, da mais nova para a mais antiga. */
    public static List<Mensagem> para(String destinatario) {
        String busca = URLEncoder.encode("to:\"" + destinatario + "\"", StandardCharsets.UTF_8);
        List<Mensagem> mensagens = new ArrayList<>();
        for (JsonNode resumo : ler("/api/v1/search?query=" + busca).get("messages")) {
            JsonNode m = ler("/api/v1/message/" + resumo.get("ID").asString());
            List<String> para = new ArrayList<>();
            m.get("To").forEach(t -> para.add(t.get("Address").asString()));
            mensagens.add(new Mensagem(List.copyOf(para), m.get("From").get("Address").asString(),
                    m.get("Subject").asString(), m.get("Text").asString()));
        }
        return mensagens;
    }

    /** Espera o endereço ter pelo menos {@code quantas} mensagens (o envio é fora da resposta HTTP). */
    public static List<Mensagem> aguardar(String destinatario, int quantas) {
        Awaits.PADRAO.until(() -> para(destinatario).size() >= quantas);
        return para(destinatario);
    }

    private static JsonNode ler(String caminho) {
        URI uri = URI.create("http://" + Containers.mailpit().getHost() + ":" + Containers.mailpit().getMappedPort(8025)
                + caminho);
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(uri).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (r.statusCode() != 200) {
                throw new IllegalStateException("Mailpit " + caminho + " = " + r.statusCode());
            }
            return JSON.readTree(r.body());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
