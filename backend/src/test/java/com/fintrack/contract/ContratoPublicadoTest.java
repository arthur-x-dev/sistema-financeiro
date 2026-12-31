package com.fintrack.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Mensagens;
import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * M-0035: regras que valem para TODA operação do {@code docs/artifacts/api.yml}, presente e futura. Lê o arquivo
 * versionado (o {@code OpenApiSnapshotIT} garante que ele é o que a aplicação gera), sem subir contexto. Que o exemplo
 * é o que a rota devolve de verdade, quem prova é o {@code ExemplosDeErroReaisE2E}.
 */
@Tag("contrato")
class ContratoPublicadoTest {

    private static final Set<String> METODOS = Set.of("get", "post", "put", "patch", "delete");
    private static final Pattern CHAVE_CRUA = Pattern.compile("[a-z][A-Za-z]*(\\.[A-Za-z0-9_-]+)+|.*\\{.*\\}.*");

    /**
     * Os campos de resposta que a API pode OMITIR, cada um porque o código os omite: {@code NON_NULL} no
     * {@code ConsentResponse} e no {@code DataExportResponse}; {@code errors[]} só existe no código {@code validation}.
     * Campo novo fora desta lista sai em {@code required}; entrar nela é afirmar que há resposta sem ele.
     */
    private static final Set<String> OMITIVEIS = Set.of(
            "ConsentResponse.policyVersion", "ConsentResponse.grantedAt", "ConsentResponse.revokedAt",
            "DataExportResponse.completedAt", "DataExportResponse.expiresAt", "DataExportResponse.data",
            "CategoryResponse.parentId",
            "Problema.errors",
            // M-0064: a conexão omite o que ainda não tem; o handoff traz url ou token, conforme o tipo
            "BankConnectionResponse.institutionId", "BankConnectionResponse.statusReason",
            "BankConnectionResponse.consentExpiresAt", "BankConnectionResponse.lastSyncedAt",
            "StartedBankConnectionResponse.institutionId", "StartedBankConnectionResponse.statusReason",
            "StartedBankConnectionResponse.consentExpiresAt", "StartedBankConnectionResponse.lastSyncedAt",
            "HandoffResponse.url", "HandoffResponse.token",
            // M-0054: só a perna de uma transferência o traz
            "TransactionResponse.transferGroupId",
            // M-0055: só a parcela os traz
            "TransactionResponse.installmentGroupId", "TransactionResponse.installmentNumber",
            "TransactionResponse.installmentTotal",
            // M-0056: só a ocorrência diz de qual recorrência veio
            "TransactionResponse.recurrenceId",
            "RecurrenceResponse.merchantName", "RecurrenceResponse.categoryId", "RecurrenceResponse.nextDate",
            "RecurrenceResponse.endDate",
            // M-0047: a conta sem instituição, sem os 4 dígitos ou que não é cartão
            "AccountResponse.institutionId", "AccountResponse.numberLast4", "AccountResponse.creditLimit",
            "AccountResponse.closingDay", "AccountResponse.dueDay",
            // M-0065: só a conta conectada diz de qual conexão veio
            "AccountResponse.bankConnectionId",
            // M-0049: o lançamento sem estabelecimento, sem categoria ou sem nota
            "TransactionResponse.merchantName", "TransactionResponse.categoryId", "TransactionResponse.notes");

    private record Exemplo(String operacao, String caminho, Map<String, Object> op, String status,
            Map<String, Object> corpo) {
    }

    private record Erro(String operacao, String field, String message) {
    }

    private final Map<String, Object> doc = mapa(new Yaml().load(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml"))));

    @Test
    void deve_publicar_no_cadastro_de_recorrencia_uma_primeira_data_que_a_rota_aceita() {
        // prova (M-0056): o exemplo do POST é aceito pela própria rota · mata: startDate no passado. O piso é o dia da
        // entrega, e o teto, cinco anos depois do relógio dos testes, com que o exemplo é enviado nos E2E.
        Object no = OpenApiSnapshotIT.lerYaml(Repo.ler(Repo.doRepositorio("docs/artifacts/api.yml")));
        for (String chave : List.of("paths", "/api/v1/recurrences", "post", "requestBody", "content",
                "application/json", "examples", "criacao", "value", "startDate")) {
            no = mapa(no).get(chave);
        }

        assertThat(LocalDate.parse(String.valueOf(no))).isBetween(LocalDate.parse("2026-12-30"),
                LocalDate.parse("2031-01-15"));
    }

    @Test
    void deve_dar_a_cada_operacao_um_nome_proprio_sem_o_sufixo_de_colisao() {
        // prova: o operationId é o nome do método no cliente gerado · mata: dois métodos com o mesmo nome, que o
        // springdoc publica como «nome_1», e que mudam de dono quando a ordem das rotas muda
        List<String> nomes = new ArrayList<>();
        for (Object caminho : mapa(doc.get("paths")).values()) {
            for (Map.Entry<String, Object> op : mapa(caminho).entrySet()) {
                if (METODOS.contains(op.getKey())) {
                    nomes.add(String.valueOf(mapa(op.getValue()).get("operationId")));
                }
            }
        }

        assertThat(nomes).as("operationId no api.yml").isNotEmpty().doesNotHaveDuplicates()
                .noneMatch(nome -> nome.matches(".*_\\d+"));
    }

    @Test
    void deve_dizer_em_todo_429_da_senha_atual_que_a_contagem_e_das_tres_operacoes() throws IOException {
        // prova: quem lê o contrato sabe que o bloqueio vale nas três rotas · mata: «só a troca de senha fica
        // bloqueada»; corrigir só o api.yml, ou só um dos bundles
        List<String> descricoes = new ArrayList<>();
        for (Object caminho : mapa(doc.get("paths")).values()) {
            for (Map.Entry<String, Object> op : mapa(caminho).entrySet()) {
                if (METODOS.contains(op.getKey())) {
                    Object recusa = mapa(mapa(op.getValue()).get("responses")).get("429");
                    if (recusa != null && String.valueOf(mapa(recusa).get("description")).contains("senha atual")) {
                        descricoes.add(String.valueOf(mapa(recusa).get("description")));
                    }
                }
            }
        }
        assertThat(descricoes).as("429 da senha atual no api.yml").hasSize(3);
        for (String arquivo : List.of("messages.properties", "messages_pt_BR.properties")) {
            Properties bundle = new Properties();
            bundle.load(new StringReader(Repo.ler(Repo.doRepositorio("backend/src/main/resources/" + arquivo))));
            for (String rota : List.of("troca", "exclusao", "exportacao.pedir")) {
                descricoes.add(bundle.getProperty("openapi." + rota + ".429"));
            }
        }

        assertThat(descricoes).allSatisfy(d -> assertThat(d)
                .contains("troca de senha", "exclusão da conta", "pedido de exportação", "login não")
                .doesNotContain("só a troca"));
    }

    @Test
    void deve_apontar_no_instance_o_caminho_da_propria_rota_em_todo_exemplo_de_erro() {
        // prova: instance é o caminho pedido, com os parâmetros preenchidos · mata: «/» (template com chaves recusado
        // pela fábrica); o template com {id}; o caminho de outra rota
        List<String> errados = new ArrayList<>();
        List<Exemplo> exemplos = exemplosDeErro();
        assertThat(exemplos).as("exemplos de erro no contrato").isNotEmpty();
        for (Exemplo e : exemplos) {
            String forma = "^\\Q" + e.caminho().replaceAll("\\{[^}]+}", "\\\\E[^/{}]+\\\\Q") + "\\E$";
            String instance = String.valueOf(e.corpo().get("instance"));
            if (!instance.matches(forma)) {
                errados.add(e.operacao() + " " + e.status() + ": instance=" + instance);
            }
        }
        assertThat(errados).isEmpty();
    }

    @Test
    void deve_apontar_em_errors_so_campo_do_corpo_ou_parametro_da_propria_operacao() {
        // prova: o exemplo de 400 fala da entrada DESTA rota · mata: «email» como campo padrão; lista de exceções por
        // rota que a rota nova esquece
        List<String> errados = new ArrayList<>();
        for (Exemplo e : exemplosDeErro()) {
            for (Erro erro : errosDe(e)) {
                Set<String> entradas = entradasDe(e.op());
                if (!entradas.contains(erro.field())) {
                    errados.add(erro.operacao() + ": field=" + erro.field() + ", a operação recebe " + entradas);
                }
            }
        }
        assertThat(errados).isEmpty();
    }

    @Test
    void deve_trazer_em_errors_texto_pronto_e_nunca_chave_ou_marcador_cru() {
        // prova: a mensagem derivada passou pelo bundle e pela interpolação · mata: a chave no lugar do texto;
        // «o tamanho deve estar entre {min} e {max}»
        List<Erro> erros = exemplosDeErro().stream().flatMap(e -> errosDe(e).stream()).toList();
        assertThat(erros).isNotEmpty();
        assertThat(erros).allSatisfy(e -> assertThat(e.message()).isNotBlank().doesNotMatch(CHAVE_CRUA));
    }

    @Test
    void deve_manter_os_exemplos_que_ja_estavam_certos() {
        // prova: a regra geral não troca o que já era verdade e informativo · mata: derivar tudo de «campo ausente» e
        // perder o e-mail inválido, o link que não vale e o parâmetro de paginação
        Map<String, List<String>> visto = new LinkedHashMap<>();
        for (Exemplo e : exemplosDeErro()) {
            errosDe(e).forEach(erro -> visto.computeIfAbsent(erro.operacao(), k -> new ArrayList<>())
                    .add(erro.field() + ": " + erro.message()));
        }
        String email = "email: " + Mensagens.ptBr("jakarta.validation.constraints.Email.message");
        assertThat(visto).containsEntry("POST /api/v1/auth/register", List.of(email))
                .containsEntry("POST /api/v1/auth/login", List.of(email))
                .containsEntry("POST /api/v1/auth/password/forgot", List.of(email))
                .containsEntry("POST /api/v1/auth/password/reset",
                        List.of("token: " + Mensagens.ptBr("validation.reset-token")))
                .containsEntry("GET /api/v1/admin/users",
                        List.of("size: " + Mensagens.ptBr("validation.paginacao")));
    }

    @Test
    void deve_mostrar_o_cabecalho_ou_o_campo_que_nao_pode_faltar_quando_a_entrada_o_tem() {
        // prova: sem @Email, o exemplo de 400 aponta a entrada obrigatória da rota, não o corpo genérico · mata: sem a
        // regra do cabeçalho obrigatório ou sem a do @NotNull, a rota cai em «body», que ela também devolve e por isso
        // passa nos outros casos
        Map<String, List<String>> visto = new LinkedHashMap<>();
        for (Exemplo e : exemplosDeErro()) {
            errosDe(e).forEach(erro -> visto.computeIfAbsent(erro.operacao(), k -> new ArrayList<>())
                    .add(erro.field() + ": " + erro.message()));
        }
        String naoNulo = Mensagens.ptBr("jakarta.validation.constraints.NotNull.message");
        assertThat(visto)
                .containsEntry("PATCH /api/v1/users/me",
                        List.of("If-Match: " + Mensagens.ptBr("validation.obrigatorio")))
                .containsEntry("PUT /api/v1/users/me/password", List.of("currentPassword: " + naoNulo))
                .containsEntry("POST /api/v1/users/me/consents", List.of("purpose: " + naoNulo))
                .containsEntry("DELETE /api/v1/users/me", List.of("currentPassword: " + naoNulo));
    }

    @Test
    void deve_marcar_como_required_todo_campo_de_resposta_que_a_api_nunca_omite() {
        // prova: o cliente gerado não trata como opcional o que sempre vem · mata: Pagina e Metadados sem required;
        // correlationId opcional; registro de resposta novo sem requiredMode
        Set<String> semRequired = new TreeSet<>();
        Set<String> omitiveisVistos = new HashSet<>();
        Set<String> esquemas = esquemasDeResposta();
        assertThat(esquemas).contains("Problema", "ErroDeCampo", "Metadados", "PaginaAdminUserResponse",
                "PaginaTransactionResponse", "PaginaTagResponse", "TagResponse", "TransferResponse");
        for (String nome : esquemas) {
            Map<String, Object> esquema = esquema(nome);
            List<?> required = (List<?>) esquema.getOrDefault("required", List.of());
            Object propriedades = esquema.get("properties");
            if (propriedades == null) {
                continue;
            }
            for (String campo : mapa(propriedades).keySet()) {
                String completo = nome + "." + campo;
                if (OMITIVEIS.contains(completo)) {
                    omitiveisVistos.add(completo);
                    assertThat(required.contains(campo)).as("%s pode ser omitido", completo).isFalse();
                } else if (!required.contains(campo)) {
                    semRequired.add(completo);
                }
            }
        }
        assertThat(semRequired).as("campos sempre presentes sem required").isEmpty();
        assertThat(omitiveisVistos).as("entrada de OMITIVEIS que não existe mais no contrato")
                .containsExactlyInAnyOrderElementsOf(OMITIVEIS);
    }

    @Test
    void deve_publicar_os_filtros_da_busca_de_transacoes() {
        // prova (M-0050): o cliente gerado conhece cada filtro e o formato dele · mata: filtro fora do contrato ou
        // obrigatório; valor publicado como número; dia como data e hora; enum solto; filtro tag (M-0053) fora do contrato
        Map<String, Object> busca = operacoes().get("GET /api/v1/transactions");
        assertThat(busca).as("GET /api/v1/transactions no contrato").isNotNull()
                .containsEntry("operationId", "listarTransacoes");
        Map<String, Map<String, Object>> parametros = new java.util.LinkedHashMap<>();
        for (Object item : (List<?>) busca.get("parameters")) {
            Map<String, Object> parametro = mapa(item);
            assertThat(parametro).containsEntry("in", "query").doesNotContainEntry("required", true);
            parametros.put((String) parametro.get("name"), mapa(parametro.get("schema")));
        }
        assertThat(parametros.keySet()).containsExactlyInAnyOrder("page", "size", "sort", "from", "to", "accountId",
                "categoryId", "minAmount", "maxAmount", "q", "status", "direction", "tag");
        for (String dia : List.of("from", "to")) {
            assertThat(parametros.get(dia)).containsEntry("type", "string").containsEntry("format", "date");
        }
        for (String id : List.of("accountId", "categoryId")) {
            assertThat(parametros.get(id)).containsEntry("type", "string").containsEntry("format", "uuid");
        }
        for (String valor : List.of("minAmount", "maxAmount", "q", "sort", "tag")) {
            assertThat(parametros.get(valor)).containsEntry("type", "string");
        }
        assertThat((List<?>) parametros.get("status").get("enum")).map(String::valueOf)
                .containsExactlyInAnyOrder("PENDING", "POSTED");
        assertThat((List<?>) parametros.get("direction").get("enum")).map(String::valueOf)
                .containsExactlyInAnyOrder("CREDIT", "DEBIT");
        assertThat(mapa(busca.get("responses")).keySet()).containsExactlyInAnyOrder("200", "400", "401");
    }

    @Test
    void deve_publicar_as_parcelas_com_os_limites_e_dizer_que_a_data_pode_ser_futura() {
        // prova (M-0055): o cliente gerado conhece o campo, os limites e a regra da data · mata: installments sem
        // limites ou obrigatório; campos de parcela sem tipo; descrição antiga da data ou do estado; a descrição nova
        // herdada pela transferência, que segue recusando o futuro
        Map<String, Object> criacao = esquema("CreateTransactionRequest");
        Map<String, Object> parcelas = mapa(mapa(criacao.get("properties")).get("installments"));
        assertThat(parcelas).as("CreateTransactionRequest.installments").isNotNull()
                .containsEntry("type", "integer").containsEntry("minimum", 2).containsEntry("maximum", 48);
        assertThat((List<?>) criacao.get("required")).map(String::valueOf).doesNotContain("installments");

        Map<String, Object> resposta = mapa(esquema("TransactionResponse").get("properties"));
        assertThat(mapa(resposta.get("installmentGroupId"))).containsEntry("format", "uuid");
        for (String campo : List.of("installmentNumber", "installmentTotal")) {
            assertThat(mapa(resposta.get(campo))).as(campo).containsEntry("type", "integer");
        }

        assertThat(String.valueOf(mapa(mapa(criacao.get("properties")).get("bookedAt")).get("description")))
                .contains("5 anos");
        assertThat(String.valueOf(mapa(resposta.get("status")).get("description"))).contains("PENDING")
                .doesNotContain("nasce efetivado");
        assertThat(String.valueOf(mapa(mapa(esquema("CreateTransferRequest").get("properties")).get("bookedAt"))
                .get("description"))).contains("fim de hoje").doesNotContain("5 anos");
    }

    @Test
    void deve_publicar_as_tags_com_os_limites_e_a_listagem_delas() {
        // prova (M-0053): o cliente gerado sabe o que mandar e o que sempre vem · mata: sem maxItems ou maxLength;
        // PATCH sem aceitar null; tags fora do required da resposta; operationId trocado; resposta a menos
        for (String pedido : List.of("CreateTransactionRequest", "UpdateTransactionRequest")) {
            Map<String, Object> tags = mapa(mapa(esquema(pedido).get("properties")).get("tags"));
            assertThat(tags).as(pedido).containsEntry("maxItems", 10);
            assertThat(String.valueOf(tags.get("type"))).contains("array");
            assertThat(mapa(tags.get("items"))).containsEntry("type", "string").containsEntry("minLength", 1)
                    .containsEntry("maxLength", 40);
        }
        assertThat(String.valueOf(mapa(mapa(esquema("UpdateTransactionRequest").get("properties")).get("tags"))
                .get("type"))).contains("null");
        assertThat((List<?>) esquema("TransactionResponse").get("required")).map(String::valueOf).contains("tags");
        Map<String, Object> lista = operacoes().get("GET /api/v1/tags");
        assertThat(lista).as("GET /api/v1/tags no contrato").isNotNull().containsEntry("operationId", "listarTags");
        assertThat((List<?>) lista.get("parameters")).map(p -> String.valueOf(mapa(p).get("name")))
                .containsExactlyInAnyOrder("page", "size", "sort");
        assertThat(mapa(lista.get("responses")).keySet()).containsExactlyInAnyOrder("200", "400", "401");
    }

    @Test
    void deve_publicar_a_transferencia_e_o_que_muda_para_a_perna_dela() {
        // prova (M-0054): o cliente gerado sabe o que mandar, o que vem e o que a perna recusa · mata: operationId
        // trocado; campo opcional ou a mais no pedido; perna opcional na resposta; 409 sem documentar; a descrição da
        // edição, da correção e da exclusão calada sobre a transferência
        Map<String, Object> operacao = operacoes().get("POST /api/v1/transfers");
        assertThat(operacao).as("POST /api/v1/transfers no contrato").isNotNull()
                .containsEntry("operationId", "criarTransferencia");
        assertThat(mapa(operacao.get("responses")).keySet()).containsExactlyInAnyOrder("201", "400", "401", "409");
        List<String> campos = List.of("fromAccountId", "toAccountId", "amount", "bookedAt", "description");
        Map<String, Object> pedido = esquema("CreateTransferRequest");
        assertThat((List<?>) pedido.get("required")).map(String::valueOf).containsExactlyInAnyOrderElementsOf(campos);
        assertThat(mapa(pedido.get("properties")).keySet()).containsExactlyInAnyOrderElementsOf(campos);
        assertThat(mapa(mapa(pedido.get("properties")).get("description"))).containsEntry("minLength", 1)
                .containsEntry("maxLength", 100);
        assertThat((List<?>) esquema("TransferResponse").get("required")).map(String::valueOf)
                .containsExactlyInAnyOrder("transferGroupId", "debit", "credit");
        assertThat(mapa(mapa(esquema("TransactionResponse").get("properties")).get("transferGroupId")))
                .containsEntry("format", "uuid");
        for (List<String> onde : List.of(List.of("PATCH /api/v1/transactions/{id}", "409"),
                List.of("PUT /api/v1/transactions/{id}/category", "409"),
                List.of("DELETE /api/v1/transactions/{id}", "204"))) {
            assertThat(String.valueOf(mapa(mapa(operacoes().get(onde.get(0)).get("responses")).get(onde.get(1)))
                    .get("description"))).as(onde.toString()).containsIgnoringCase("transferência");
        }
    }

    @Test
    void deve_dizer_no_par_que_o_grupo_liga_as_pernas_sem_falar_em_ausencia() {
        // prova (M-0058): no TransferResponse o campo é obrigatório, e o texto dele não o chama de ausente · mata: a
        // chave da transação reaproveitada no par; a descrição apagada; o «ausente» tirado também da transação, onde vale
        String noPar = descricaoDoCampo("TransferResponse", "transferGroupId");

        assertThat(noPar).containsIgnoringCase("perna").doesNotContainIgnoringCase("ausente");
        assertThat(descricaoDoCampo("TransactionResponse", "transferGroupId")).containsIgnoringCase("ausente");
    }

    @Test
    void deve_dizer_o_que_a_importada_recusa_e_aceita() {
        // prova (M-0066): o contrato conta a regra da importada · mata: api.yml sem a mudança de comportamento
        Map<String, Object> editar = operacoes().get("PATCH /api/v1/transactions/{id}");
        assertThat(String.valueOf(editar.get("description"))).containsIgnoringCase("importada");
        assertThat(String.valueOf(mapa(mapa(editar.get("responses")).get("409")).get("description")))
                .containsIgnoringCase("importada");
        String correcao = String.valueOf(operacoes().get("PUT /api/v1/transactions/{id}/category").get("description"));
        assertThat(correcao).containsIgnoringCase("importada").containsIgnoringCase("transferência");
    }

    @Test
    void deve_dizer_na_correcao_quando_a_proxima_nao_nasce_com_a_categoria_escolhida() {
        // prova (M-0058): a promessa «as próximas nascem com a escolhida» sai com as três exceções do código · mata:
        // o texto sem a exceção, sem a regra da pessoa que também casa, sem o mínimo de 3 ou sem o sentido oposto
        String texto = String.valueOf(operacoes().get("PUT /api/v1/transactions/{id}/category").get("description"))
                .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);

        assertThat(texto).containsPattern("não nasce|não nascem|não (a )?recebe|exceto|salvo|a não ser");
        assertThat(texto).containsPattern("regra[^.;]{0,60}(casa|casar|vale|vence|combina)");
        assertThat(texto).containsPattern("(menos de (3|três)|(3|três) caracteres)");
        assertThat(texto).containsPattern("(sentido|direção)[^.;]{0,40}(opost|contrári)|(opost|contrári)[^.;]{0,40}(sentido|direção)");
        // mata: o texto sem a exceção da correção anterior pelo outro campo
        assertThat(texto).containsPattern("outra correção[^.;]{0,120}(mais longo|vence|prevalece)");
        // o que o texto já prometia continua
        assertThat(texto).contains("if-match").contains("saldo").containsPattern("anteriores não mudam");
    }

    private String descricaoDoCampo(String esquema, String campo) {
        return String.valueOf(mapa(mapa(esquema(esquema).get("properties")).get(campo)).get("description"));
    }

    @Test
    void deve_publicar_o_tipo_que_a_pessoa_cria_o_limite_do_nome_e_o_if_match_das_categorias() {
        // prova (M-0048): o cliente gerado sabe o que pode mandar · mata: TRANSFER no pedido; nome sem limite; kind da
        // resposta sem TRANSFER; If-Match fora do contrato
        Map<String, Object> pedido = esquema("CreateCategoryRequest");
        Map<String, Object> campos = mapa(pedido.get("properties"));
        assertThat((List<?>) pedido.get("required")).map(String::valueOf).containsExactlyInAnyOrder("name", "kind");
        assertThat(mapa(campos.get("name"))).containsEntry("minLength", 1).containsEntry("maxLength", 60);
        assertThat((List<?>) mapa(campos.get("kind")).get("enum")).map(String::valueOf)
                .containsExactly("EXPENSE", "INCOME");
        assertThat((List<?>) mapa(mapa(esquema("CategoryResponse").get("properties")).get("kind")).get("enum"))
                .map(String::valueOf).containsExactly("EXPENSE", "INCOME", "TRANSFER");
        assertThat((List<?>) operacoes().get("PATCH /api/v1/categories/{id}").get("parameters"))
                .anySatisfy(p -> assertThat(mapa(p)).containsEntry("name", "If-Match").containsEntry("required", true));
    }

    @Test
    void deve_publicar_as_regras_de_categoria_com_operacao_propria_limites_e_if_match() {
        // prova (M-0051): o cliente gerado sabe o que pode mandar · mata: operationId repetido, que o springdoc renomeia
        // para «..._1»; campo do pedido sem required; source no pedido; limites fora do contrato
        Map.of("GET /api/v1/category-rules", "listarRegrasDeCategoria",
                "POST /api/v1/category-rules", "criarRegraDeCategoria",
                "PATCH /api/v1/category-rules/{id}", "editarRegraDeCategoria",
                "DELETE /api/v1/category-rules/{id}", "excluirRegraDeCategoria").forEach((rota, id) ->
                        assertThat(operacoes().get(rota)).as(rota).isNotNull().containsEntry("operationId", id));

        Map<String, Object> pedido = esquema("CreateCategoryRuleRequest");
        Map<String, Object> campos = mapa(pedido.get("properties"));
        assertThat((List<?>) pedido.get("required")).map(String::valueOf)
                .containsExactlyInAnyOrder("matchField", "matchType", "pattern", "categoryId");
        assertThat(campos).containsOnlyKeys("matchField", "matchType", "pattern", "categoryId", "priority");
        assertThat(mapa(campos.get("pattern"))).containsEntry("minLength", 3).containsEntry("maxLength", 100);
        assertThat(mapa(campos.get("priority"))).containsEntry("minimum", 0).containsEntry("maximum", 1000);
        assertThat((List<?>) mapa(campos.get("matchField")).get("enum")).map(String::valueOf)
                .containsExactly("MERCHANT", "DESCRIPTION");
        assertThat((List<?>) mapa(campos.get("matchType")).get("enum")).map(String::valueOf)
                .containsExactly("EQUALS", "CONTAINS", "STARTS_WITH");
        assertThat((List<?>) mapa(mapa(esquema("CategoryRuleResponse").get("properties")).get("source")).get("enum"))
                .map(String::valueOf).containsExactly("USER", "LEARNED");
        assertThat((List<?>) operacoes().get("PATCH /api/v1/category-rules/{id}").get("parameters"))
                .anySatisfy(p -> assertThat(mapa(p)).containsEntry("name", "If-Match").containsEntry("required", true));
    }

    @Test
    void deve_publicar_a_correcao_da_categoria_com_operacao_propria_corpo_obrigatorio_e_if_match() {
        // prova (M-0052): o cliente gerado sabe o que mandar · mata: operationId repetido; categoryId opcional ou
        // anulável; campo a mais no pedido; If-Match fora do contrato; 409 ou 404 sem documentar
        Map<String, Object> operacao = operacoes().get("PUT /api/v1/transactions/{id}/category");
        assertThat(operacao).as("PUT /api/v1/transactions/{id}/category no contrato").isNotNull()
                .containsEntry("operationId", "categorizarTransacao");
        Map<String, Object> pedido = esquema("CategorizeTransactionRequest");
        Map<String, Object> campos = mapa(pedido.get("properties"));
        assertThat((List<?>) pedido.get("required")).map(String::valueOf).containsExactly("categoryId");
        assertThat(campos).containsOnlyKeys("categoryId");
        assertThat(mapa(campos.get("categoryId"))).containsEntry("type", "string").containsEntry("format", "uuid");
        assertThat((List<?>) operacao.get("parameters"))
                .anySatisfy(p -> assertThat(mapa(p)).containsEntry("name", "If-Match").containsEntry("required", true));
        assertThat(mapa(operacao.get("responses")).keySet())
                .containsExactlyInAnyOrder("200", "400", "401", "404", "409");
        assertThat(mapa(mapa(mapa(operacao.get("responses")).get("200")).get("headers"))).containsKey("ETag");
    }

    @Test
    void deve_publicar_as_recorrencias_com_os_campos_e_as_respostas_de_cada_rota() {
        // prova (M-0056): o cliente gerado sabe o que mandar e o que vem · mata: operationId repetido ou trocado;
        // data sem formato; obrigatório como opcional; If-Match fora; 404 ou 409 sem documentar; campo da transação
        // sem tipo
        Map.of("GET /api/v1/recurrences", "listarRecorrencias", "POST /api/v1/recurrences", "criarRecorrencia",
                "PATCH /api/v1/recurrences/{id}", "editarRecorrencia", "DELETE /api/v1/recurrences/{id}",
                "excluirRecorrencia").forEach((rota, nome) -> assertThat(operacoes().get(rota)).as(rota).isNotNull()
                        .containsEntry("operationId", nome));
        Map<String, Object> criacao = esquema("CreateRecurrenceRequest");
        assertThat((List<?>) criacao.get("required")).map(String::valueOf).containsExactlyInAnyOrder("accountId",
                "amount", "direction", "description", "frequency", "startDate");
        Map<String, Object> campos = mapa(criacao.get("properties"));
        assertThat(campos).containsOnlyKeys("accountId", "amount", "direction", "description", "merchantName",
                "categoryId", "frequency", "startDate", "endDate");
        assertThat(mapa(campos.get("startDate"))).containsEntry("format", "date");
        assertThat((List<?>) mapa(campos.get("frequency")).get("enum")).map(String::valueOf)
                .containsExactlyInAnyOrder("WEEKLY", "MONTHLY", "YEARLY");
        assertThat((List<?>) esquema("RecurrenceResponse").get("required")).map(String::valueOf)
                .containsExactlyInAnyOrder("id", "accountId", "amount", "direction", "description", "frequency",
                        "version", "createdAt");
        assertThat(mapa(esquema("UpdateRecurrenceRequest").get("properties"))).containsOnlyKeys("accountId",
                "amount", "direction", "description", "merchantName", "categoryId", "frequency", "endDate");
        assertThat(mapa(mapa(esquema("TransactionResponse").get("properties")).get("recurrenceId")))
                .containsEntry("format", "uuid");

        Map<String, Object> editar = operacoes().get("PATCH /api/v1/recurrences/{id}");
        assertThat((List<?>) editar.get("parameters"))
                .anySatisfy(p -> assertThat(mapa(p)).containsEntry("name", "If-Match").containsEntry("required", true));
        assertThat(mapa(editar.get("responses")).keySet())
                .containsExactlyInAnyOrder("200", "400", "401", "404", "409");
        assertThat(mapa(operacoes().get("POST /api/v1/recurrences").get("responses")).keySet())
                .containsExactlyInAnyOrder("201", "400", "401");
        assertThat(mapa(operacoes().get("DELETE /api/v1/recurrences/{id}").get("responses")).keySet())
                .containsExactlyInAnyOrder("204", "400", "401", "404");
    }

    // ---- leitura do contrato ----------------------------------------------------------------------------------

    private List<Exemplo> exemplosDeErro() {
        List<Exemplo> todos = new ArrayList<>();
        operacoes().forEach((nome, op) -> mapa(op.get("responses")).forEach((status, resposta) -> {
            if (status.matches("[45]\\d\\d")) {
                Map<String, Object> midia = mapa(mapa(mapa(resposta).get("content")).get("application/problem+json"));
                List<Object> valores = new ArrayList<>();
                if (midia.containsKey("example")) {
                    valores.add(midia.get("example"));
                }
                if (midia.get("examples") instanceof Map<?, ?> nomeados) {
                    nomeados.values().forEach(x -> valores.add(mapa(x).get("value")));
                }
                valores.forEach(v -> todos.add(
                        new Exemplo(nome, nome.substring(nome.indexOf(' ') + 1), op, status, mapa(v))));
            }
        }));
        return todos;
    }

    private static List<Erro> errosDe(Exemplo e) {
        if (!(e.corpo().get("errors") instanceof List<?> lista)) {
            return List.of();
        }
        return lista.stream().map(ContratoPublicadoTest::mapa).map(m -> new Erro(e.operacao(),
                String.valueOf(m.get("field")), String.valueOf(m.get("message")))).toList();
    }

    /** Nomes que um {@code errors[].field} pode ter nesta operação: parâmetros, campos do corpo e {@code body}. */
    private Set<String> entradasDe(Map<String, Object> op) {
        Set<String> entradas = new LinkedHashSet<>();
        if (op.get("parameters") instanceof List<?> parametros) {
            parametros.forEach(p -> entradas.add(String.valueOf(mapa(p).get("name"))));
        }
        if (op.get("requestBody") != null) {
            Map<String, Object> conteudo = mapa(mapa(op.get("requestBody")).get("content"));
            // M-0057: o envio de arquivo é multipart; os campos dele são as partes, e não há «body» JSON
            boolean envio = conteudo.containsKey("multipart/form-data");
            Map<String, Object> midia = mapa(conteudo.get(envio ? "multipart/form-data" : "application/json"));
            String ref = String.valueOf(mapa(midia.get("schema")).get("$ref"));
            entradas.addAll(mapa(esquema(ref.substring(ref.lastIndexOf('/') + 1)).get("properties")).keySet());
            if (!envio) {
                entradas.add("body");
            }
        }
        return entradas;
    }

    private Map<String, Map<String, Object>> operacoes() {
        Map<String, Map<String, Object>> todas = new LinkedHashMap<>();
        mapa(doc.get("paths")).forEach((caminho, item) -> mapa(item).forEach((metodo, op) -> {
            if (METODOS.contains(metodo)) {
                todas.put(metodo.toUpperCase(java.util.Locale.ROOT) + " " + caminho, mapa(op));
            }
        }));
        return todas;
    }

    /** Todo esquema alcançado por alguma resposta, de sucesso ou de erro, direta ou indiretamente. */
    private Set<String> esquemasDeResposta() {
        Set<String> vistos = new TreeSet<>();
        operacoes().values().forEach(op -> seguir(op.get("responses"), vistos));
        return vistos;
    }

    private void seguir(Object no, Set<String> vistos) {
        if (no instanceof Map<?, ?> m) {
            if (m.get("$ref") instanceof String ref && ref.startsWith("#/components/schemas/")) {
                String nome = ref.substring("#/components/schemas/".length());
                if (vistos.add(nome)) {
                    seguir(esquema(nome), vistos);
                }
            }
            m.forEach((chave, valor) -> {
                // exemplo é dado, não esquema
                if (!"example".equals(chave) && !"examples".equals(chave)) {
                    seguir(valor, vistos);
                }
            });
        } else if (no instanceof List<?> lista) {
            lista.forEach(item -> seguir(item, vistos));
        }
    }

    private Map<String, Object> esquema(String nome) {
        return mapa(mapa(mapa(doc.get("components")).get("schemas")).get(nome));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapa(Object o) {
        assertThat(o).isInstanceOf(Map.class);
        return (Map<String, Object>) o;
    }
}
