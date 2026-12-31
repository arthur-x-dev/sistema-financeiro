package com.fintrack.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.BancoDescartavel;
import com.fintrack.testsupport.DoisPapeis;
import com.fintrack.users.infrastructure.ColetorDeDadosJdbc;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * M-0014, ADR-0002 B16: o que o coletor leva do banco. Sem contexto Spring: o coletor roda sobre um JdbcTemplate, no
 * esquema real com o papel restrito da aplicação e, para o que ainda não existe, num banco descartável.
 */
@Tag("lgpd")
@Tag("seguranca")
class LgpdColetaIT {

    private static final Map<String, Set<String>> EXPORTADO = Map.ofEntries(
            Map.entry("users", Set.of("id", "email", "display_name", "roles", "status", "locale", "timezone",
                    "email_verified_at", "created_at", "updated_at", "created_by", "version", "deleted_at")),
            Map.entry("consents", Set.of("id", "user_id", "purpose", "policy_version", "granted_at", "revoked_at",
                    "created_at", "updated_at", "created_by", "version")),
            Map.entry("refresh_tokens", Set.of("id", "user_id", "family_id", "parent_id", "created_at", "expires_at", "used_at",
                    "revoked_at", "revoked_reason")),
            Map.entry("password_reset_tokens", Set.of("id", "user_id", "expires_at", "used_at")),
            Map.entry("data_exports", Set.of("id", "user_id", "status", "requested_at", "completed_at", "expires_at")),
            Map.entry("categories", Set.of("id", "user_id", "parent_id", "name", "kind", "created_at", "updated_at",
                    "created_by", "version", "deleted_at")),
            Map.entry("category_rules", Set.of("id", "user_id", "category_id", "match_field", "match_type", "pattern",
                    "priority", "source", "hit_count", "created_at", "updated_at", "created_by", "version",
                    "deleted_at")),
            Map.entry("audit_log", Set.of("id", "actor_user_id", "action", "entity_type", "entity_id", "occurred_at",
                    "correlation_id", "details")),
            Map.entry("accounts", Set.of("id", "user_id", "institution_id", "type", "name", "number_masked", "opening_balance",
                    "balance", "balance_currency", "balance_updated_at", "credit_limit", "closing_day", "due_day",
                    "created_at", "updated_at", "created_by", "version", "deleted_at",
                    // M-0065: de qual conexão a conta veio e como o banco a chama
                    "bank_connection_id", "external_id")),
            // M-0057: a lista dos anexos, não os bytes (D6); o sha256 é bytea e não sai
            Map.entry("attachments", Set.of("id", "user_id", "transaction_id", "storage_key", "file_name",
                    "content_type",
                    "size_bytes", "created_at", "updated_at", "created_by", "version", "deleted_at")),
            Map.entry("transactions", Set.of("id", "user_id", "account_id", "amount", "currency", "direction", "status",
                    "booked_at", "description", "merchant_name", "category_id", "category_source", "origin",
                    "transfer_group_id", "installment_group_id", "installment_number", "installment_total",
                    "international", "duplicate_of_id", "notes", "created_at", "updated_at", "created_by", "version",
                    "deleted_at", "recurrence_id", "occurrence_date",
                    // M-0066: de onde veio, o id externo e as duas marcas
                    "bank_connection_id", "external_id", "withdrawn_at", "duplicate_dismissed_at")),
            Map.entry("recurrences", Set.of("id", "user_id", "account_id", "amount", "currency", "direction",
                    "description", "merchant_name", "category_id", "rrule", "next_occurrence", "end_date",
                    "created_at", "updated_at", "created_by", "version", "deleted_at")),
            Map.entry("tags", Set.of("id", "user_id", "name", "created_at", "updated_at", "created_by", "version",
                    "deleted_at")),
            Map.entry("transaction_tags", Set.of("transaction_id", "tag_id", "user_id")),
            // M-0064: a referência do provedor e o nome da chave saem; a credencial (bytea) e o sync_token, não
            Map.entry("bank_connections", Set.of("id", "user_id", "institution_id", "provider",
                    "provider_connection_ref", "status", "status_reason", "credentials_key_id", "consent_expires_at",
                    "last_synced_at", "next_sync_at", "sync_locked_until", "sync_again", "sync_requested_at",
                    "sync_failures", "sync_skipped_items", "created_at", "updated_at", "created_by", "version",
                    "deleted_at")),
            // M-0068: os avisos já ligados a uma conexão da pessoa; o payload só tem id, tipo, referência e instante
            Map.entry("webhook_events", Set.of("id", "provider", "external_event_id", "bank_connection_id", "user_id",
                    "signed_at", "received_at", "payload", "status", "attempts", "last_error")));

    @BeforeAll
    static void migrar() {
        DoisPapeis.migrar();
    }

    /** O que foi semeado para um usuário: o que tem de sair e o que nunca pode sair. */
    private record Semeado(UUID usuario, String email, List<String> ids, List<String> segredos) {
    }

    private static String hex(UUID semente) {
        return HexFormat.of().formatHex(semente.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private static UUID usuario(JdbcTemplate jdbc, String email, String hashDaSenha) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, ?, 'Teste \"Aspas\"', array['USER','ADMIN'], "
                + "'ACTIVE', 'pt-BR', 'America/Sao_Paulo', '2026-01-15T12:00:00Z', '2026-01-15T12:00:00Z', 0)",
                id, email, hashDaSenha);
        return id;
    }

    /** Uma linha do usuário em cada tabela que o export cobre hoje. */
    private static Semeado semear(JdbcTemplate jdbc) {
        String email = "test-" + UUID.randomUUID() + "@exemplo.com";
        String hashDaSenha = "test-hash-da-senha-" + UUID.randomUUID();
        UUID dono = usuario(jdbc, email, hashDaSenha);
        UUID consentimento = UUID.randomUUID();
        UUID refresh = UUID.randomUUID();
        UUID reset = UUID.randomUUID();
        UUID export = UUID.randomUUID();
        UUID entidade = UUID.randomUUID();
        UUID semente1 = UUID.randomUUID();
        UUID semente2 = UUID.randomUUID();
        String conteudo = "test-export-anterior-" + UUID.randomUUID();
        UUID categoria = UUID.randomUUID();
        UUID regra = UUID.randomUUID();
        UUID tag = UUID.randomUUID();
        String ip = "test-ip-" + UUID.randomUUID();
        jdbc.update("insert into consents (id, user_id, purpose, policy_version, granted_at, created_at, updated_at, "
                + "version) values (?, ?, 'TERMS', 'v1', '2026-01-15T12:00:00.123456Z', now(), now(), 0)",
                consentimento, dono);
        jdbc.update("insert into refresh_tokens (id, user_id, family_id, token_hash, created_at, expires_at) "
                + "values (?, ?, ?, decode(?, 'hex'), now(), now())", refresh, dono, UUID.randomUUID(), hex(semente1));
        jdbc.update("insert into password_reset_tokens (id, user_id, token_hash, expires_at) "
                + "values (?, ?, decode(?, 'hex'), now())", reset, dono, hex(semente2));
        jdbc.update("insert into data_exports (id, user_id, status, content, requested_at, completed_at, expires_at) "
                + "values (?, ?, 'READY', ?::jsonb, now(), now(), now())", export, dono,
                "{\"x\":\"" + conteudo + "\"}");
        // excluída: continua sendo dado da pessoa e sai na exportação
        UUID conta = UUID.randomUUID();
        jdbc.update("insert into accounts (id, user_id, type, name, opening_balance, balance, balance_currency, "
                + "balance_updated_at, created_at, updated_at, version, deleted_at) values (?, ?, 'CASH', 'Teste', 1, "
                + "1, 'BRL', now(), now(), now(), 1, now())", conta, dono);
        jdbc.update("insert into categories (id, user_id, name, kind, created_at, updated_at, version) "
                + "values (?, ?, 'Teste Categoria', 'EXPENSE', now(), now(), 0)", categoria, dono);
        UUID recorrencia = UUID.randomUUID();
        jdbc.update("insert into recurrences (id, user_id, account_id, amount, currency, direction, description, "
                + "rrule, next_occurrence, created_at, updated_at, version) values (?, ?, ?, 1, 'BRL', 'DEBIT', "
                + "'Teste', 'FREQ=WEEKLY', '2026-01-15', now(), now(), 0)", recorrencia, dono, conta);
        UUID transacao = UUID.randomUUID();
        jdbc.update("insert into transactions (id, user_id, account_id, amount, currency, direction, status, "
                + "booked_at, description, category_source, origin, international, created_at, updated_at, version) "
                + "values (?, ?, ?, 1, 'BRL', 'DEBIT', 'POSTED', now(), 'Teste', 'NONE', 'MANUAL', false, now(), "
                + "now(), 0)", transacao, dono, conta);
        jdbc.update("insert into tags (id, user_id, name, created_at, updated_at, version) "
                + "values (?, ?, 'Teste Tag', now(), now(), 0)", tag, dono);
        jdbc.update("insert into transaction_tags (transaction_id, tag_id, user_id) values (?, ?, ?)", transacao, tag,
                dono);
        UUID conexao = UUID.randomUUID();
        String cifrado = "test-credencial-cifrada-" + conexao;
        jdbc.update("insert into bank_connections (id, user_id, provider, provider_connection_ref, status, "
                + "credentials_enc, credentials_key_id, sync_token, sync_locked_until, created_at, updated_at, version) "
                + "values (?, ?, 'simulado', ?, 'ACTIVE', convert_to(?, 'UTF8'), 'test-kid', ?, now(), now(), now(), 0)",
                conexao, dono, "test-ref-" + conexao, cifrado, semente2);
        UUID aviso = UUID.randomUUID();
        jdbc.update("insert into webhook_events (id, provider, external_event_id, bank_connection_id, user_id, "
                + "signed_at, received_at, payload, status) values (?, 'simulado', ?, ?, ?, now(), now(), "
                + "'{}'::jsonb, 'PROCESSED')", aviso, "test-evento-" + aviso, conexao, dono);
        UUID anexo = UUID.randomUUID();
        jdbc.update("insert into attachments (id, user_id, transaction_id, storage_key, file_name, content_type, "
                + "size_bytes, sha256, created_at, updated_at, version) values (?, ?, ?, ?, 'teste.pdf', "
                + "'application/pdf', 1, sha256(''), now(), now(), 0)", anexo, dono, transacao, "test-" + anexo);
        jdbc.update("insert into category_rules (id, user_id, category_id, match_field, match_type, pattern, "
                + "priority, source, hit_count, created_at, updated_at, version) values (?, ?, ?, 'MERCHANT', "
                + "'EQUALS', 'teste padaria', 100, 'LEARNED', 0, now(), now(), 0)", regra, dono, categoria);
        jdbc.update("insert into audit_log (actor_user_id, action, entity_type, entity_id, occurred_at, "
                + "correlation_id, ip_hash, details) values (?, 'TESTE_ACAO', 'teste', ?, now(), 'test-correlacao', "
                + "convert_to(?, 'UTF8'), '{\"purpose\":\"TERMS\"}')", dono, entidade, ip);
        return new Semeado(dono, email,
                List.of(dono.toString(), consentimento.toString(), refresh.toString(), reset.toString(),
                        export.toString(), entidade.toString(), conta.toString(), categoria.toString(),
                        transacao.toString(), regra.toString(), tag.toString(), anexo.toString(),
                        recorrencia.toString(), conexao.toString(), aviso.toString()),
                List.of(cifrado, HexFormat.of().formatHex(cifrado.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                        hashDaSenha, hex(semente1), hex(semente2), semente1.toString(), semente2.toString(), conteudo,
                        ip, HexFormat.of().formatHex(ip.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
    }

    private static Map<String, List<Map<String, Object>>> ler(String json) {
        return JsonMapper.builder().build().readValue(json, new TypeReference<>() {
        });
    }

    private static Set<String> tabelasQueTemDono(JdbcTemplate jdbc) {
        Set<String> tabelas = new TreeSet<>(jdbc.queryForList("select c.table_name from information_schema.columns c "
                + "join information_schema.tables t using (table_schema, table_name) where c.table_schema = 'public' "
                + "and c.column_name = 'user_id' and t.table_type = 'BASE TABLE'", String.class));
        tabelas.add("users");
        tabelas.add("audit_log");
        return tabelas;
    }

    @Test
    void deve_levar_toda_tabela_do_usuario_com_as_colunas_classificadas_como_o_papel_restrito() {
        // prova: B16, toda tabela com user_id mais a conta e a trilha, sem hash · mata: lista fixa que esquece uma;
        // users procurado por user_id; trilha de fora; select * com hash; GRANT faltando para fintrack_app.
        // Tabela ou coluna nova quebra este caso até alguém a classificar em EXPORTADO.
        JdbcTemplate dono = new JdbcTemplate(DoisPapeis.comoDono());
        Semeado ana = semear(dono);

        String json = new ColetorDeDadosJdbc(new JdbcTemplate(DoisPapeis.comoAplicacao())).coletar(ana.usuario());

        Map<String, List<Map<String, Object>>> export = ler(json);
        assertThat(tabelasQueTemDono(dono)).as("tabela sem classificação neste teste")
                .containsExactlyInAnyOrderElementsOf(EXPORTADO.keySet());
        assertThat(export.keySet()).containsExactlyInAnyOrderElementsOf(EXPORTADO.keySet());
        EXPORTADO.forEach((tabela, colunas) -> assertThat(export.get(tabela)).as(tabela).singleElement()
                .satisfies(linha -> assertThat(linha.keySet()).containsExactlyInAnyOrderElementsOf(colunas)));
        assertThat(json).doesNotContain(ana.segredos().toArray(String[]::new));
        // M-0048: as categorias do sistema não são dado de ninguém · mata: «where user_id = ? or user_id is null»
        assertThat(json).doesNotContain("Alimentação", "Transferência");
    }

    @Test
    void deve_levar_os_valores_como_estao_no_banco_em_json_legivel() {
        // prova: uuid, texto com aspas, array, instante e jsonb saem utilizáveis · mata: toString do driver
        // (java.sql.Array), jsonb como texto escapado, instante sem fuso, microssegundo perdido
        JdbcTemplate dono = new JdbcTemplate(DoisPapeis.comoDono());
        Semeado ana = semear(dono);

        Map<String, List<Map<String, Object>>> export =
                ler(new ColetorDeDadosJdbc(new JdbcTemplate(DoisPapeis.comoAplicacao())).coletar(ana.usuario()));

        Map<String, Object> conta = export.get("users").get(0);
        assertThat(conta).containsEntry("id", ana.usuario().toString()).containsEntry("email", ana.email())
                .containsEntry("display_name", "Teste \"Aspas\"").containsEntry("roles", List.of("USER", "ADMIN"))
                .containsEntry("deleted_at", null);
        assertThat(OffsetDateTime.parse((String) export.get("consents").get(0).get("granted_at")).toInstant())
                .isEqualTo("2026-01-15T12:00:00.123456Z");
        assertThat(export.get("audit_log").get(0)).containsEntry("details", Map.of("purpose", "TERMS"));
    }

    @Test
    void nao_deve_levar_nenhuma_linha_de_outro_usuario() {
        // prova: cada tabela é filtrada pelo dono · mata: uma consulta sem o where (users, audit_log ou enumerada)
        JdbcTemplate dono = new JdbcTemplate(DoisPapeis.comoDono());
        Semeado ana = semear(dono);
        Semeado bia = semear(dono);

        String json = new ColetorDeDadosJdbc(new JdbcTemplate(DoisPapeis.comoAplicacao())).coletar(ana.usuario());

        assertThat(json).contains(ana.ids().toArray(String[]::new)).doesNotContain(bia.ids().toArray(String[]::new))
                .doesNotContain(bia.email());
    }

    @Test
    void deve_levar_da_trilha_o_que_o_usuario_fez_e_o_que_foi_registrado_sobre_a_conta_dele() {
        // prova: pedido de redefinição e reuso de refresh ficam na trilha sem ator, com a conta como entidade · mata:
        // filtrar só por actor_user_id; filtrar por entity_id sem conferir o tipo
        JdbcTemplate jdbc = new JdbcTemplate(DoisPapeis.comoDono());
        UUID dono = usuario(jdbc, "test-" + UUID.randomUUID() + "@exemplo.com", "test-hash-qualquer");
        String inserir = "insert into audit_log (actor_user_id, action, entity_type, entity_id, occurred_at, details) "
                + "values (?, ?, ?, ?, now(), '{}')";
        jdbc.update(inserir, null, "TESTE_SOBRE_A_CONTA", "user", dono);
        jdbc.update(inserir, dono, "TESTE_FEITO_PELO_USUARIO", "teste", UUID.randomUUID());
        jdbc.update(inserir, null, "TESTE_DE_OUTRA_ENTIDADE", "teste", dono);

        Map<String, List<Map<String, Object>>> export =
                ler(new ColetorDeDadosJdbc(new JdbcTemplate(DoisPapeis.comoAplicacao())).coletar(dono));

        assertThat(export.get("audit_log")).extracting(l -> l.get("action"))
                .containsExactlyInAnyOrder("TESTE_SOBRE_A_CONTA", "TESTE_FEITO_PELO_USUARIO");
    }

    @Test
    void deve_trazer_a_tabela_criada_depois_e_calar_toda_coluna_de_segredo_dela() {
        // prova: a enumeração é do information_schema e coluna sensível futura fica de fora sem ninguém lembrar · mata:
        // lista fixa de tabelas ou de colunas a omitir; só omitir bytea; só omitir por nome; identificador sem aspas
        // (tabela «order»); visão enumerada como tabela
        DataSource banco = BancoDescartavel.migradoAte("latest");
        JdbcTemplate jdbc = new JdbcTemplate(banco);
        jdbc.execute("create table \"order\" (id uuid primary key, user_id uuid not null, apelido text, "
                + "\"Nota Livre\" text, payload jsonb, anexo bytea, resumo_hash text, api_token text, "
                + "client_secret text, senha_antiga text, password_antiga text, numero_cifrado text)");
        jdbc.execute("alter table users add column totp_secret text");
        UUID dono = usuario(jdbc, "test-" + UUID.randomUUID() + "@exemplo.com", "test-hash-qualquer");
        jdbc.update("update users set totp_secret = 'segredo-totp-futuro' where id = ?", dono);
        jdbc.update("insert into \"order\" values (?, ?, 'test-apelido', 'test-nota', '{\"a\":1}', "
                + "convert_to('segredo-anexo', 'UTF8'), 'segredo-resumo', 'segredo-api', 'segredo-client', "
                + "'segredo-senha', 'segredo-password', 'segredo-cifrado')", UUID.randomUUID(), dono);
        jdbc.execute("create view vw_de_conveniencia as select id as user_id, password_hash as material from users");

        String json = new ColetorDeDadosJdbc(jdbc).coletar(dono);

        Map<String, List<Map<String, Object>>> export = ler(json);
        assertThat(export).containsKey("order").doesNotContainKey("vw_de_conveniencia");
        assertThat(export.get("order")).singleElement().satisfies(linha -> assertThat(linha.keySet())
                .containsExactlyInAnyOrder("id", "user_id", "apelido", "Nota Livre", "payload"));
        assertThat(export.get("users").get(0)).doesNotContainKeys("totp_secret", "password_hash");
        assertThat(json).doesNotContain("segredo-", "test-hash-qualquer",
                HexFormat.of().formatHex("segredo-anexo".getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
    }

    @Test
    void deve_trazer_vazia_a_tabela_em_que_o_usuario_nao_tem_linha() {
        // prova: a ausência é dita, não omitida · mata: tabela sem linha sumir ou virar null
        JdbcTemplate jdbc = new JdbcTemplate(DoisPapeis.comoDono());
        UUID dono = usuario(jdbc, "test-" + UUID.randomUUID() + "@exemplo.com", "test-hash-qualquer");

        Map<String, List<Map<String, Object>>> export =
                ler(new ColetorDeDadosJdbc(new JdbcTemplate(DoisPapeis.comoAplicacao())).coletar(dono));

        assertThat(export.get("users")).hasSize(1);
        assertThat(export.get("consents")).isEmpty();
        assertThat(export.get("audit_log")).isEmpty();
    }
}
