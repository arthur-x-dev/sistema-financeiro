package com.fintrack.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Repo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * {@code docs/artifacts/schema.yml} acompanha as migrations no mesmo commit (docs/artifacts/README.md). Hoje só o
 * {@code artifact-reminder} avisa e não bloqueia; este teste faz o par ficar honesto: a lista de migrations e a versão do
 * esquema batem com os arquivos {@code V*.sql}, e a M-0005 documenta {@code audit_log} (colunas, índices e a restrição de
 * privilégio do papel da aplicação).
 */
class EsquemaDocumentadoTest {

    private static Map<String, Object> esquema;

    @BeforeAll
    static void ler() {
        esquema = new Yaml().load(Repo.ler(Repo.doRepositorio("docs/artifacts/schema.yml")));
    }

    private static List<String> migrations() throws IOException {
        Path pasta = Repo.backend().resolve("src/main/resources/db/migration");
        try (Stream<Path> arquivos = Files.list(pasta)) {
            return arquivos.map(p -> p.getFileName().toString()).filter(n -> n.matches("V\\d+__.+\\.sql"))
                    // pela versão: como texto, V10 e V11 viriam antes de V1
                    .sorted(java.util.Comparator.comparingInt(n -> Integer.parseInt(n.substring(1, n.indexOf('_')))))
                    .toList();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_listar_todas_as_migrations_e_a_ultima_versao_quando_o_schema_yml_e_lido() throws IOException {
        List<String> arquivos = migrations();
        List<Map<String, Object>> listadas = (List<Map<String, Object>>) esquema.get("migrations");
        assertThat(listadas).extracting(m -> String.valueOf(m.get("arquivo"))).containsExactlyElementsOf(arquivos);
        int ultima = Integer.parseInt(arquivos.get(arquivos.size() - 1).replaceAll("^V(\\d+)__.*$", "$1"));
        assertThat(esquema.get("versao_do_esquema")).isEqualTo(ultima);
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_o_audit_log_com_colunas_indices_e_privilegios_quando_a_v2_existe() {
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("audit_log");
        Map<String, Object> audit = (Map<String, Object>) tabelas.get("audit_log");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>) audit.get("colunas");
        assertThat(colunas.keySet()).containsExactly("id", "actor_user_id", "action", "entity_type", "entity_id",
                "occurred_at", "correlation_id", "ip_hash", "details");
        assertThat(colunas.get("id")).containsEntry("tipo", "bigint").containsEntry("nulo", false);
        assertThat(colunas.get("actor_user_id")).containsEntry("tipo", "uuid").containsEntry("nulo", true);
        assertThat(colunas.get("ip_hash")).containsEntry("tipo", "bytea").containsEntry("nulo", true);
        assertThat(colunas.get("details")).containsEntry("tipo", "jsonb").containsEntry("nulo", false);
        assertThat(colunas.get("occurred_at")).containsEntry("tipo", "timestamptz").containsEntry("nulo", false);
        assertThat((List<String>) audit.get("chave_primaria")).containsExactly("id");
        List<Map<String, Object>> indices = (List<Map<String, Object>>) audit.get("indices");
        assertThat(indices).extracting(i -> String.valueOf(i.get("colunas")))
                .containsExactlyInAnyOrder("[entity_type, entity_id]", "[actor_user_id, occurred_at]");
        // a restrição de privilégio é parte do contrato da tabela: quem lê o artefato precisa vê-la
        assertThat(String.valueOf(audit.get("descricao"))).contains("UPDATE").contains("DELETE");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_users_e_consents_com_colunas_indice_unico_parcial_e_referencia_quando_a_v3_existe() {
        // M-0006: o artefato mostra o que o ADR-0001 seção 3 exige de users e consents
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKeys("users", "consents");

        Map<String, Object> users = (Map<String, Object>) tabelas.get("users");
        Map<String, Map<String, Object>> uc = (Map<String, Map<String, Object>>) users.get("colunas");
        assertThat(uc.keySet()).containsExactlyInAnyOrder("id", "email", "password_hash", "display_name", "roles", "status",
                "locale", "timezone", "email_verified_at", "created_at", "updated_at", "created_by", "version",
                "deleted_at");
        assertThat(uc.get("id")).containsEntry("tipo", "uuid").containsEntry("nulo", false);
        assertThat(uc.get("email")).containsEntry("tipo", "citext").containsEntry("nulo", false);
        assertThat(uc.get("password_hash")).containsEntry("tipo", "text").containsEntry("nulo", false);
        assertThat(uc.get("roles")).containsEntry("tipo", "text[]").containsEntry("nulo", false);
        assertThat(uc.get("email_verified_at")).containsEntry("nulo", true);
        assertThat(uc.get("deleted_at")).containsEntry("nulo", true);
        assertThat((List<String>) users.get("chave_primaria")).containsExactly("id");
        List<Map<String, Object>> indices = (List<Map<String, Object>>) users.get("indices");
        assertThat(indices).anySatisfy(i -> {
            assertThat(String.valueOf(i.get("colunas"))).isEqualTo("[email]");
            assertThat(i).containsEntry("unico", true);
            assertThat(String.valueOf(i.get("parcial"))).isEqualToIgnoringCase("deleted_at IS NULL");
        });

        Map<String, Object> consents = (Map<String, Object>) tabelas.get("consents");
        Map<String, Map<String, Object>> cc = (Map<String, Map<String, Object>>) consents.get("colunas");
        assertThat(cc.keySet()).containsExactlyInAnyOrder("id", "user_id", "purpose", "policy_version", "granted_at",
                "revoked_at", "created_at", "updated_at", "created_by", "version");
        assertThat(cc.get("user_id")).containsEntry("tipo", "uuid").containsEntry("nulo", false)
                .containsEntry("referencia", "users.id");
        assertThat(cc.get("purpose")).containsEntry("tipo", "text").containsEntry("nulo", false);
        assertThat(cc.get("policy_version")).containsEntry("nulo", false);
        assertThat(cc.get("revoked_at")).containsEntry("nulo", true);
        assertThat((List<String>) consents.get("chave_primaria")).containsExactly("id");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_o_vigente_unico_de_consents_quando_a_v8_existe() {
        // M-0013 · mata: migration sem o artefato
        Map<String, Object> consents = (Map<String, Object>) ((Map<String, Object>) esquema.get("tabelas"))
                .get("consents");
        assertThat((List<Map<String, Object>>) consents.get("indices")).anySatisfy(i -> {
            assertThat(String.valueOf(i.get("colunas"))).isEqualTo("[user_id, purpose]");
            assertThat(i).containsEntry("unico", true);
            assertThat(String.valueOf(i.get("parcial"))).isEqualToIgnoringCase("revoked_at IS NULL");
        });
        assertThat((List<Map<String, Object>>) esquema.get("migrations"))
                .anySatisfy(m -> assertThat(String.valueOf(m.get("arquivo"))).startsWith("V8__"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_data_exports_quando_a_v9_existe() {
        // M-0014 · mata: migration sem o artefato
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("data_exports");
        Map<String, Object> tabela = (Map<String, Object>) tabelas.get("data_exports");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>) tabela.get("colunas");

        assertThat(colunas.keySet()).containsExactlyInAnyOrder("id", "user_id", "status", "content", "requested_at",
                "completed_at", "expires_at");
        assertThat(colunas.get("user_id")).containsEntry("referencia", "users.id");
        assertThat(colunas.get("content")).containsEntry("tipo", "jsonb").containsEntry("nulo", true);
        List<Map<String, Object>> indices = (List<Map<String, Object>>) tabela.get("indices");
        assertThat(indices).anySatisfy(i -> {
            assertThat(String.valueOf(i.get("colunas"))).isEqualTo("[user_id]");
            assertThat(i).containsEntry("unico", true);
            assertThat(String.valueOf(i.get("parcial"))).containsIgnoringCase("PENDING");
        });
        assertThat((List<Map<String, Object>>) esquema.get("migrations"))
                .anySatisfy(m -> assertThat(String.valueOf(m.get("arquivo"))).startsWith("V9__"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_refresh_tokens_com_colunas_indices_e_referencias_quando_a_v4_existe() {
        // M-0007 · mata: migration sem o artefato
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("refresh_tokens");
        Map<String, Object> tabela = (Map<String, Object>) tabelas.get("refresh_tokens");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>) tabela.get("colunas");
        assertThat(colunas.keySet()).containsExactlyInAnyOrder("id", "user_id", "family_id", "token_hash", "parent_id",
                "created_at", "expires_at", "used_at", "revoked_at", "revoked_reason");
        assertThat(colunas.get("token_hash")).containsEntry("tipo", "bytea").containsEntry("nulo", false);
        assertThat(colunas.get("user_id")).containsEntry("referencia", "users.id");
        assertThat(colunas.get("parent_id")).containsEntry("referencia", "refresh_tokens.id").containsEntry("nulo", true);
        assertThat(colunas.get("created_at")).containsEntry("tipo", "timestamptz").containsEntry("nulo", false);
        assertThat((List<String>) tabela.get("chave_primaria")).containsExactly("id");
        List<Map<String, Object>> indices = (List<Map<String, Object>>) tabela.get("indices");
        assertThat(indices).extracting(i -> String.valueOf(i.get("colunas")))
                // o de parent_id é da V7 (M-0009): a FK confere cada linha que o expurgo apaga
                .containsExactlyInAnyOrder("[token_hash]", "[family_id]", "[user_id, expires_at]", "[parent_id]");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_password_reset_tokens_quando_a_v5_existe() {
        // prova: M-0011, o artefato mostra a tabela nova · mata: migration sem o schema.yml
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("password_reset_tokens");
        Map<String, Object> tabela = (Map<String, Object>) tabelas.get("password_reset_tokens");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>) tabela.get("colunas");

        assertThat(colunas.keySet()).containsExactly("id", "user_id", "token_hash", "expires_at", "used_at");
        assertThat(colunas.get("user_id")).containsEntry("referencia", "users.id");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_revoked_access_tokens_quando_a_v6_existe() {
        // prova: M-0009, o artefato mostra a tabela nova · mata: migration sem o schema.yml
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("revoked_access_tokens");
        Map<String, Object> tabela = (Map<String, Object>) tabelas.get("revoked_access_tokens");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>) tabela.get("colunas");

        assertThat(colunas.keySet()).containsExactly("jti", "expires_at");
        assertThat((List<String>) tabela.get("chave_primaria")).containsExactly("jti");
        List<Map<String, Object>> indices = (List<Map<String, Object>>) tabela.get("indices");
        assertThat(indices).extracting(i -> String.valueOf(i.get("colunas"))).containsExactly("[expires_at]");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_institutions_e_accounts_quando_a_v10_existe() {
        // prova: M-0047, o artefato mostra as tabelas novas · mata: migration sem o schema.yml
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKeys("institutions", "accounts");
        Map<String, Object> contas = (Map<String, Object>) tabelas.get("accounts");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>) contas.get("colunas");
        assertThat(colunas.keySet()).containsExactlyInAnyOrder("id", "user_id", "institution_id", "type", "name",
                "number_masked", "opening_balance", "balance", "balance_currency", "balance_updated_at",
                "credit_limit", "closing_day", "due_day", "created_at", "updated_at", "created_by", "version",
                "deleted_at", "bank_connection_id", "external_id");
        assertThat(colunas.get("user_id")).containsEntry("referencia", "users.id");
        assertThat(colunas.get("institution_id")).containsEntry("referencia", "institutions.id");
        // M-0065 (V18): a conta conectada aponta a conexão de onde veio
        assertThat(colunas.get("bank_connection_id")).containsEntry("referencia", "bank_connections.id");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_categories_quando_a_v11_existe() {
        // prova (M-0048): o artefato acompanha a migration · mata: schema.yml sem a tabela ou sem o índice de nomes
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("categories");
        Map<String, Object> categorias = (Map<String, Object>) tabelas.get("categories");
        assertThat(((Map<String, Object>) categorias.get("colunas")).keySet()).containsExactlyInAnyOrder("id",
                "user_id", "parent_id", "name", "kind", "created_at", "updated_at", "created_by", "version",
                "deleted_at");
        assertThat(String.valueOf(categorias.get("indices"))).contains("lower(name)", "parent_id", "deleted_at IS NULL");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_transactions_quando_a_v12_existe() {
        // prova: M-0049, o artefato mostra a tabela nova · mata: migration sem o schema.yml
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("transactions");
        Map<String, Object> transacoes = (Map<String, Object>) tabelas.get("transactions");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>) transacoes.get("colunas");
        assertThat(colunas.keySet()).containsExactlyInAnyOrder("id", "user_id", "account_id", "amount", "currency",
                "direction", "status", "booked_at", "description", "merchant_name", "category_id", "category_source",
                "origin", "transfer_group_id", "installment_group_id", "installment_number", "installment_total",
                "international", "duplicate_of_id", "notes", "created_at", "updated_at", "created_by", "version",
                "deleted_at", "recurrence_id", "occurrence_date",
                // M-0066 (V19): de onde a transação veio e as duas marcas
                "bank_connection_id", "external_id", "withdrawn_at", "duplicate_dismissed_at");
        assertThat(colunas.get("bank_connection_id")).containsEntry("referencia", "bank_connections.id")
                .containsEntry("nulo", true);
        assertThat((List<Map<String, Object>>) transacoes.get("indices"))
                .anySatisfy(i -> {
                    assertThat(String.valueOf(i.get("colunas"))).isEqualTo("[bank_connection_id, external_id]");
                    assertThat(i).containsEntry("unico", true).containsKey("parcial");
                })
                .anySatisfy(i -> {
                    assertThat(String.valueOf(i.get("colunas"))).isEqualTo("[account_id, external_id]");
                    assertThat(i).containsEntry("unico", true).containsKey("parcial");
                });
        assertThat(colunas.get("user_id")).containsEntry("referencia", "users.id");
        assertThat(colunas.get("account_id")).containsEntry("referencia", "accounts.id");
        assertThat(colunas.get("category_id")).containsEntry("referencia", "categories.id");
        assertThat(colunas.get("duplicate_of_id")).containsEntry("referencia", "transactions.id");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_recurrences_e_o_unico_da_ocorrencia_quando_a_v16_existe() {
        // prova (M-0056): o artefato acompanha a migration · mata: schema.yml sem a tabela, sem a referência ou com o
        // único da ocorrência parcial
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("recurrences");
        Map<String, Object> recorrencias = (Map<String, Object>) tabelas.get("recurrences");
        assertThat(((Map<String, Object>) recorrencias.get("colunas")).keySet()).containsExactlyInAnyOrder("id",
                "user_id", "account_id", "amount", "currency", "direction", "description", "merchant_name",
                "category_id", "rrule", "next_occurrence", "end_date", "created_at", "updated_at", "created_by",
                "version", "deleted_at");
        Map<String, Object> transacoes = (Map<String, Object>) tabelas.get("transactions");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>) transacoes.get("colunas");
        assertThat(colunas.get("recurrence_id")).containsEntry("referencia", "recurrences.id")
                .containsEntry("nulo", true);
        assertThat(colunas.get("occurrence_date")).containsEntry("tipo", "date").containsEntry("nulo", true);
        assertThat((List<Map<String, Object>>) transacoes.get("indices")).anySatisfy(i -> {
            assertThat(String.valueOf(i.get("colunas"))).isEqualTo("[recurrence_id, occurrence_date]");
            assertThat(i).containsEntry("unico", true).doesNotContainKey("parcial");
        });
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_category_rules_quando_a_v13_existe() {
        // prova (M-0051): o artefato acompanha a migration · mata: schema.yml sem a tabela ou sem os índices
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("category_rules");
        Map<String, Object> regras = (Map<String, Object>) tabelas.get("category_rules");
        assertThat(((Map<String, Object>) regras.get("colunas")).keySet()).containsExactlyInAnyOrder("id", "user_id",
                "category_id", "match_field", "match_type", "pattern", "priority", "source", "hit_count", "created_at",
                "updated_at", "created_by", "version", "deleted_at");
        assertThat(String.valueOf(regras.get("indices"))).contains("priority", "category_id", "deleted_at IS NULL");
    }

    @SuppressWarnings("unchecked")
    @Test
    void deve_documentar_attachments_quando_a_v15_existe() {
        // prova (M-0057): o artefato acompanha a migration · mata: schema.yml sem a tabela
        Map<String, Object> tabelas = (Map<String, Object>) esquema.get("tabelas");
        assertThat(tabelas).containsKey("attachments");
        Map<String, Map<String, Object>> colunas = (Map<String, Map<String, Object>>)
                ((Map<String, Object>) tabelas.get("attachments")).get("colunas");
        assertThat(colunas.keySet()).containsExactlyInAnyOrder("id", "user_id", "transaction_id", "storage_key",
                "file_name", "content_type", "size_bytes", "sha256", "created_at", "updated_at", "created_by",
                "version", "deleted_at");
        assertThat(colunas.get("user_id")).containsEntry("referencia", "users.id");
        assertThat(colunas.get("transaction_id")).containsEntry("referencia", "transactions.id");
    }
}
