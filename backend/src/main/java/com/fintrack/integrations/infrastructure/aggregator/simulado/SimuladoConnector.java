package com.fintrack.integrations.infrastructure.aggregator.simulado;

import com.fintrack.integrations.domain.ProviderId;
import com.fintrack.integrations.domain.port.BankConnector;
import com.fintrack.integrations.domain.port.ConnectionAccess;
import com.fintrack.integrations.domain.port.ConnectionRequest;
import com.fintrack.integrations.domain.port.ConnectionStart;
import com.fintrack.integrations.domain.port.ConnectionState;
import com.fintrack.integrations.domain.port.Cursor;
import com.fintrack.integrations.domain.port.ExternalAccount;
import com.fintrack.integrations.domain.port.ExternalTransaction;
import com.fintrack.integrations.domain.port.InvalidPayloadException;
import com.fintrack.integrations.domain.port.ProviderUnavailableException;
import com.fintrack.integrations.domain.port.TransactionPage;
import com.fintrack.integrations.infrastructure.aggregator.http.Canal;
import com.fintrack.integrations.infrastructure.aggregator.http.ClienteHttp;
import com.fintrack.integrations.infrastructure.aggregator.http.Resposta;
import com.fintrack.integrations.infrastructure.aggregator.simulado.SimuladoErros.Rota;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** O {@link BankConnector} do contrato inventado de docs/integrations.md. */
final class SimuladoConnector implements BankConnector, AutoCloseable {

    private static final String CONEXOES = "/sim/v1/connections";
    /** O {@code Cursor} da porta: o número da página e o cursor do provedor. */
    private static final Pattern CURSOR = Pattern.compile("([0-9]{1,3}):(.+)", Pattern.DOTALL);
    private static final int MAXIMO_DE_PAGINAS = 200;
    private static final int MAXIMO_DO_CURSOR = 512;

    private final ClienteHttp cliente;
    private final SimuladoTokens tokens;
    private final JsonMapper json;

    SimuladoConnector(ClienteHttp cliente, SimuladoTokens tokens, JsonMapper json) {
        this.cliente = cliente;
        this.tokens = tokens;
        this.json = json;
    }

    @Override
    public ProviderId provider() {
        return Simulado.ID;
    }

    @Override
    public ConnectionStart startConnection(ConnectionRequest request) {
        return cliente.executar(canal -> {
            Map<String, String> pedido = new LinkedHashMap<>();
            pedido.put("clientReference", request.connectionId().toString());
            pedido.put("returnUrl", request.returnUrl().toString());
            if (request.institutionId() != null) {
                pedido.put("institutionId", request.institutionId().toString());
            }
            Resposta resposta = autenticado(canal, "POST", CONEXOES, Map.of(), json.writeValueAsBytes(pedido));
            return SimuladoTraducao.inicio(sucesso(Rota.INICIO, resposta, 201));
        });
    }

    @Override
    public ConnectionState fetchStatus(ConnectionAccess connection) {
        String caminho = caminho(connection);
        Map<String, String> segredo = segredo(connection);
        return cliente.executar(canal -> SimuladoTraducao.estado(
                sucesso(Rota.ESTADO, autenticado(canal, "GET", caminho, segredo, null), 200)));
    }

    @Override
    public List<ExternalAccount> fetchAccounts(ConnectionAccess connection) {
        String caminho = caminho(connection) + "/accounts";
        Map<String, String> segredo = segredo(connection);
        return cliente.executar(canal -> SimuladoTraducao.contas(
                sucesso(Rota.CONTAS, autenticado(canal, "GET", caminho, segredo, null), 200)));
    }

    @Override
    public TransactionPage fetchTransactions(ConnectionAccess connection, Instant since, Cursor cursor) {
        int pagina = 1;
        String enviado = null;
        if (cursor != null) {
            Matcher partes = CURSOR.matcher(cursor.value() == null ? "" : cursor.value());
            if (!partes.matches()) {
                throw new InvalidPayloadException();
            }
            pagina = Integer.parseInt(partes.group(1));
            enviado = partes.group(2);
        }
        if (pagina > MAXIMO_DE_PAGINAS || since == null) {
            throw new InvalidPayloadException();
        }
        String caminho = caminho(connection) + "/transactions?since=" + codificar(since.toString())
                + (enviado == null ? "" : "&cursor=" + codificar(enviado));
        Map<String, String> segredo = segredo(connection);
        int proxima = pagina + 1;
        String anterior = enviado;
        return cliente.executar(canal -> pagina(
                sucesso(Rota.TRANSACOES, autenticado(canal, "GET", caminho, segredo, null), 200), proxima, anterior));
    }

    @Override
    public void revoke(ConnectionAccess connection) {
        String caminho = caminho(connection);
        Map<String, String> segredo = segredo(connection);
        cliente.executar(canal -> {
            Resposta resposta = autenticado(canal, "DELETE", caminho, segredo, null);
            if (resposta.status() != 204 && !SimuladoErros.conexaoDesconhecida(resposta, json)) {
                throw SimuladoErros.de(Rota.REVOGACAO, resposta, json);
            }
            return null;
        });
    }

    /** Item inválido é pulado e contado; a página só é inválida quando ela mesma não se lê. */
    private TransactionPage pagina(JsonNode corpo, int proxima, String enviado) {
        List<ExternalTransaction> itens = new ArrayList<>();
        int pulados = 0;
        for (JsonNode item : Campos.lista(corpo, "items").values()) {
            try {
                itens.add(SimuladoTraducao.transacao(item));
            } catch (InvalidPayloadException e) {
                pulados++;
            }
        }
        String seguinte = Campos.opcional(corpo, "nextCursor");
        if (seguinte == null) {
            return new TransactionPage(itens, null, pulados);
        }
        if (Campos.limitado(seguinte, MAXIMO_DO_CURSOR).equals(enviado)) {
            throw new InvalidPayloadException();
        }
        return new TransactionPage(itens, new Cursor(proxima + ":" + seguinte), pulados);
    }

    /** Com o token de cliente; recusado, pede outro e repete uma vez só. */
    private Resposta autenticado(Canal canal, String metodo, String caminho, Map<String, String> cabecalhos,
            byte[] corpo) {
        SimuladoTokens.Token token = tokens.obter(canal, null);
        Resposta resposta = canal.enviar(metodo, caminho, comToken(cabecalhos, token), corpo);
        if (!SimuladoErros.tokenVencido(resposta, json)) {
            return resposta;
        }
        Resposta repetida = canal.enviar(metodo, caminho, comToken(cabecalhos, tokens.obter(canal, token)), corpo);
        if (SimuladoErros.tokenVencido(repetida, json)) {
            throw new ProviderUnavailableException();
        }
        return repetida;
    }

    private static Map<String, String> comToken(Map<String, String> cabecalhos, SimuladoTokens.Token token) {
        Map<String, String> todos = new LinkedHashMap<>(cabecalhos);
        todos.put("Authorization", token.cabecalho());
        return todos;
    }

    private JsonNode sucesso(Rota rota, Resposta resposta, int esperado) {
        if (resposta.status() != esperado) {
            throw SimuladoErros.de(rota, resposta, json);
        }
        return Campos.objeto(json, resposta.corpo());
    }

    /** A referência vem do banco: conferida para não escapar do recurso. */
    private static String caminho(ConnectionAccess connection) {
        return CONEXOES + "/" + Campos.id(connection.providerRef());
    }

    private static Map<String, String> segredo(ConnectionAccess connection) {
        String valor = connection.credential() == null ? null : connection.credential().value();
        return Map.of("X-Connection-Secret", SimuladoTraducao.credencial(valor).value());
    }

    private static String codificar(String valor) {
        return URLEncoder.encode(valor, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Override
    public void close() {
        cliente.close();
    }
}
