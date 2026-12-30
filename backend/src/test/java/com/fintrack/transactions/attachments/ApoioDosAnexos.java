package com.fintrack.transactions.attachments;

import static com.fintrack.testsupport.BytesDeAnexo.juntar;
import static com.fintrack.testsupport.BytesDeAnexo.texto;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Cadastros;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * M-0057: HTTP sobre socket cru, para mentir o tamanho, cortar o corpo e mandar o nome do arquivo byte a byte.
 */
final class ApoioDosAnexos {

    static final String TRANSACOES = "/api/v1/transactions";
    static final String FRONTEIRA = "fronteira-exemplo-m0057";
    static final String MULTIPART = "multipart/form-data; boundary=" + FRONTEIRA;

    record Resposta(int status, Map<String, String> cabecalhos, byte[] bytes) {
        String cabecalho(String nome) {
            return cabecalhos.getOrDefault(nome, "");
        }

        String corpo() {
            return new String(bytes, StandardCharsets.UTF_8);
        }

        String texto(String caminho) {
            return String.valueOf((Object) JsonPath.read(corpo(), caminho));
        }
    }

    record Pessoa(UUID id, String token) {
        String autorizacao() {
            return "Authorization: Bearer " + token;
        }
    }

    private final int porta;

    ApoioDosAnexos(int porta) {
        this.porta = porta;
    }

    static String anexos(Object transacao) {
        return TRANSACOES + "/" + transacao + "/attachments";
    }

    /** Uma parte com o cabeçalho de disposição dado (o que vem depois de {@code form-data; }). */
    static byte[] parte(String disposicao, byte[] conteudo) {
        return juntar(("--" + FRONTEIRA + "\r\nContent-Disposition: form-data; " + disposicao
                        + "\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8),
                conteudo, texto("\r\n"));
    }

    static byte[] fim() {
        return texto("--" + FRONTEIRA + "--\r\n");
    }

    static byte[] formulario(String nome, byte[] conteudo) {
        return juntar(parte("name=\"file\"; filename=\"" + nome + "\"", conteudo), fim());
    }

    Pessoa pessoa() throws IOException {
        String email = Cadastros.emailUnico();
        Resposta cadastro = json("POST", Cadastros.ROTA, null, Cadastros.corpo(email));
        assertThat(cadastro.status()).as(cadastro.corpo()).isEqualTo(201);
        Resposta login = json("POST", "/api/v1/auth/login", null,
                Map.of("email", email, "password", Cadastros.SENHA));
        return new Pessoa(UUID.fromString(cadastro.texto("$.id")), login.texto("$.accessToken"));
    }

    UUID conta(Pessoa quem) throws IOException {
        Resposta r = json("POST", "/api/v1/accounts", quem, Map.of("type", "CASH", "name", "Teste",
                "openingBalance", Map.of("amount", "100.00", "currency", "BRL")));
        assertThat(r.status()).as(r.corpo()).isEqualTo(201);
        return UUID.fromString(r.texto("$.id"));
    }

    UUID transacao(Pessoa quem) throws IOException {
        Map<String, Object> corpo = new LinkedHashMap<>(Map.of("accountId", conta(quem).toString(),
                "amount", Map.of("amount", "1.00", "currency", "BRL"), "direction", "DEBIT",
                "bookedAt", "2026-01-10T12:00:00Z", "description", "Teste Anexo"));
        Resposta r = json("POST", TRANSACOES, quem, corpo);
        assertThat(r.status()).as(r.corpo()).isEqualTo(201);
        return UUID.fromString(r.texto("$.id"));
    }

    Resposta json(String metodo, String alvo, Pessoa quem, Map<String, Object> corpo) throws IOException {
        byte[] bytes = corpo == null ? new byte[0] : Cadastros.json(corpo).getBytes(StandardCharsets.UTF_8);
        List<String> cabecalhos = new ArrayList<>(List.of("Content-Type: application/json"));
        if (quem != null) {
            cabecalhos.add(quem.autorizacao());
        }
        return cru(metodo, alvo, bytes, bytes.length, cabecalhos.toArray(String[]::new));
    }

    Resposta pedir(String metodo, String alvo, Pessoa quem, String... maisCabecalhos) throws IOException {
        List<String> cabecalhos = new ArrayList<>(List.of(maisCabecalhos));
        if (quem != null) {
            cabecalhos.add(quem.autorizacao());
        }
        return cru(metodo, alvo, new byte[0], 0, cabecalhos.toArray(String[]::new));
    }

    Resposta enviar(Pessoa quem, Object transacao, String tipo, byte[] corpo) throws IOException {
        List<String> cabecalhos = new ArrayList<>(List.of("Content-Type: " + tipo));
        if (quem != null) {
            cabecalhos.add(quem.autorizacao());
        }
        return cru("POST", anexos(transacao), corpo, corpo.length, cabecalhos.toArray(String[]::new));
    }

    Resposta anexar(Pessoa quem, Object transacao, String nome, byte[] conteudo) throws IOException {
        return enviar(quem, transacao, MULTIPART, formulario(nome, conteudo));
    }

    String anexado(Pessoa quem, Object transacao, String nome, byte[] conteudo) throws IOException {
        Resposta r = anexar(quem, transacao, nome, conteudo);
        assertThat(r.status()).as(r.corpo()).isEqualTo(201);
        return r.texto("$.id");
    }

    /** {@code anunciado} é o Content-Length: maior que o corpo, a escrita é fechada no meio. */
    Resposta cru(String metodo, String alvo, byte[] corpo, long anunciado, String... cabecalhos) throws IOException {
        StringBuilder pedido = new StringBuilder(metodo + " " + alvo + " HTTP/1.1\r\nHost: localhost\r\n"
                + "Connection: close\r\nX-Correlation-Id: " + UUID.randomUUID()
                + "\r\nContent-Length: " + anunciado + "\r\n");
        for (String cabecalho : cabecalhos) {
            pedido.append(cabecalho).append("\r\n");
        }
        pedido.append("\r\n");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Socket socket = new Socket("localhost", porta)) {
            socket.setSoTimeout(20_000);
            try {
                socket.getOutputStream().write(pedido.toString().getBytes(StandardCharsets.ISO_8859_1));
                socket.getOutputStream().write(corpo);
                socket.getOutputStream().flush();
                if (anunciado > corpo.length) {
                    socket.shutdownOutput();
                }
            } catch (IOException e) {
                // o servidor pode responder e fechar antes de ler tudo
            }
            try {
                socket.getInputStream().transferTo(bytes);
            } catch (IOException e) {
                // reset depois da resposta: o que chegou basta
            }
        }
        return ler(bytes.toByteArray());
    }

    private static Resposta ler(byte[] bytes) {
        String latin = new String(bytes, StandardCharsets.ISO_8859_1);
        int fim = latin.indexOf("\r\n\r\n");
        assertThat(fim).as("resposta HTTP (veio: %s)", latin).isPositive();
        String[] linhas = latin.substring(0, fim).split("\r\n");
        Map<String, String> cabecalhos = new LinkedHashMap<>();
        for (int i = 1; i < linhas.length; i++) {
            int dois = linhas[i].indexOf(':');
            cabecalhos.put(linhas[i].substring(0, dois).toLowerCase(Locale.ROOT),
                    linhas[i].substring(dois + 1).strip());
        }
        String corpo = latin.substring(fim + 4);
        if ("chunked".equalsIgnoreCase(cabecalhos.get("transfer-encoding"))) {
            StringBuilder inteiro = new StringBuilder();
            int p = 0;
            while (true) {
                int quebra = corpo.indexOf("\r\n", p);
                int tamanho = Integer.parseInt(corpo.substring(p, quebra).strip(), 16);
                if (tamanho == 0) {
                    break;
                }
                inteiro.append(corpo, quebra + 2, quebra + 2 + tamanho);
                p = quebra + 2 + tamanho + 2;
            }
            corpo = inteiro.toString();
        }
        return new Resposta(Integer.parseInt(linhas[0].substring(9, 12)), cabecalhos,
                corpo.getBytes(StandardCharsets.ISO_8859_1));
    }
}
