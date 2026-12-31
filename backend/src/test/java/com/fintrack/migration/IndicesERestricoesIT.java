package com.fintrack.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fintrack.testsupport.BancoDescartavel;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * ADR-0001 seção 3 e ADR-0002 4.5 item 2: uma asserção por linha da tabela de índices e restrições. Na Fase 0 as
 * únicas tabelas eram {@code shedlock} e {@code outbox_events}; cada ficha da Fase 1 acrescenta as suas linhas aqui
 * (a M-0005 trouxe {@code audit_log}).
 */
@Tag("migracao")
class IndicesERestricoesIT {

    private static DataSource banco;

    @BeforeAll
    static void migrarDoZero() {
        banco = BancoDescartavel.migradoAte("latest");
    }

    private static List<Map<String, String>> consulta(String sql) throws SQLException {
        List<Map<String, String>> linhas = new ArrayList<>();
        try (Connection c = banco.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                Map<String, String> linha = new LinkedHashMap<>();
                for (int i = 1; i <= n; i++) {
                    linha.put(rs.getMetaData().getColumnLabel(i), rs.getString(i));
                }
                linhas.add(linha);
            }
        }
        return linhas;
    }

    private static Map<String, String> colunas(String tabela, String sufixo) throws SQLException {
        Map<String, String> r = new LinkedHashMap<>();
        for (Map<String, String> l : consulta("select column_name, data_type, is_nullable from information_schema.columns "
                + "where table_schema = 'public' and table_name = '" + tabela + "' order by ordinal_position")) {
            r.put(l.get("column_name"), l.get("data_type") + sufixo + (l.get("is_nullable").equals("NO") ? " NOT NULL" : " NULL"));
        }
        return r;
    }

    private static List<String> colunasDaChavePrimaria(String tabela) throws SQLException {
        List<String> nomes = new ArrayList<>();
        for (Map<String, String> l : consulta("select a.attname from pg_constraint c "
                + "join pg_attribute a on a.attrelid = c.conrelid and a.attnum = any(c.conkey) "
                + "where c.contype = 'p' and c.conrelid = 'public." + tabela + "'::regclass order by a.attnum")) {
            nomes.add(l.get("attname"));
        }
        return nomes;
    }

    @Test
    void deve_ter_as_colunas_do_der_quando_outbox_events_e_criada() throws SQLException {
        assertThat(colunas("outbox_events", "")).containsExactly(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("aggregate_type", "text NOT NULL"),
                Map.entry("aggregate_id", "uuid NOT NULL"),
                Map.entry("event_type", "text NOT NULL"),
                Map.entry("payload", "jsonb NOT NULL"),
                Map.entry("occurred_at", "timestamp with time zone NOT NULL"),
                Map.entry("published_at", "timestamp with time zone NULL"));
    }

    @Test
    void deve_ter_id_como_chave_primaria_quando_outbox_events_e_criada() throws SQLException {
        assertThat(colunasDaChavePrimaria("outbox_events")).containsExactly("id");
    }

    @Test
    void deve_ter_indice_parcial_dos_nao_publicados_quando_outbox_events_e_criada() throws SQLException {
        // ADR-0001 seção 3: outbox_events.published_at "índice parcial IS NULL" (o relay lê só o que falta publicar)
        List<Map<String, String>> indices = consulta("select indexdef from pg_indexes "
                + "where schemaname = 'public' and tablename = 'outbox_events'");
        assertThat(indices).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).containsPattern("(?i)WHERE \\(*published_at IS NULL\\)*"));
    }

    @Test
    void deve_seguir_o_esquema_da_biblioteca_quando_shedlock_e_criada() throws SQLException {
        // esquema padrão do ShedLock para JDBC (a tabela não entra no DER do ADR-0001: "segue a biblioteca")
        Map<String, String> colunas = colunas("shedlock", "");
        assertThat(colunas.keySet()).containsExactly("name", "lock_until", "locked_at", "locked_by");
        assertThat(colunas.values()).allSatisfy(tipo -> assertThat(tipo).endsWith("NOT NULL"));
        assertThat(colunasDaChavePrimaria("shedlock")).containsExactly("name");
    }

    @Test
    void deve_ter_as_colunas_do_der_quando_audit_log_e_criada() throws SQLException {
        // ADR-0001 seção 3: id bigint PK; actor_user_id uuid "sem FK: sobrevive à exclusão"; ip_hash bytea; details jsonb
        // "mascarado". Anuláveis: ator (ação do sistema ou anônima), entidade (ex.: login que falha), correlação
        // (job sem requisição) e ip_hash (job); o resto é obrigatório.
        assertThat(colunas("audit_log", "")).containsExactly(
                Map.entry("id", "bigint NOT NULL"),
                Map.entry("actor_user_id", "uuid NULL"),
                Map.entry("action", "text NOT NULL"),
                Map.entry("entity_type", "text NOT NULL"),
                Map.entry("entity_id", "uuid NULL"),
                Map.entry("occurred_at", "timestamp with time zone NOT NULL"),
                Map.entry("correlation_id", "text NULL"),
                Map.entry("ip_hash", "bytea NULL"),
                Map.entry("details", "jsonb NOT NULL"));
        assertThat(colunasDaChavePrimaria("audit_log")).containsExactly("id");
    }

    @Test
    void deve_gerar_o_id_sozinho_quando_a_linha_do_audit_log_nao_informa_o_id() throws SQLException {
        try (Connection c = banco.getConnection(); Statement s = c.createStatement()) {
            s.execute("insert into audit_log (action, entity_type, occurred_at, details) "
                    + "values ('TESTE_A', 'teste', now(), '{}'::jsonb), ('TESTE_B', 'teste', now(), '{}'::jsonb)");
        }
        assertThat(consulta("select count(distinct id) as n from audit_log where entity_type = 'teste'").get(0).get("n"))
                .isEqualTo("2");
    }

    @Test
    void deve_ter_os_dois_indices_do_adr_quando_audit_log_e_criada() throws SQLException {
        // ADR-0001 seção 3: (entity_type, entity_id) e (actor_user_id, occurred_at)
        List<Map<String, String>> indices = consulta("select indexdef from pg_indexes "
                + "where schemaname = 'public' and tablename = 'audit_log'");
        assertThat(indices).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).contains("(entity_type, entity_id)"))
                .anySatisfy(def -> assertThat(def).contains("(actor_user_id, occurred_at)"));
    }

    @Test
    void deve_ficar_sem_chave_estrangeira_quando_audit_log_e_criada() throws SQLException {
        // a trilha sobrevive à exclusão do usuário (B16): nada em audit_log referencia users, nem o contrário
        assertThat(consulta("select conname from pg_constraint where contype = 'f' "
                + "and 'public.audit_log'::regclass in (conrelid, confrelid)")).isEmpty();
    }

    // ---- M-0006: users e consents (V3) -------------------------------------------------------------------------

    private static void executar(String sql) throws SQLException {
        try (Connection c = banco.getConnection(); Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static void recusado(String sql, String sqlState) {
        assertThatThrownBy(() -> executar(sql)).as(sql).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getSQLState()).as("SQLSTATE de: %s", sql).isEqualTo(sqlState));
    }

    private static String usuario(UUID id, String email, String deletedAt) {
        // todas as colunas obrigatórias explícitas: o teste não depende de DEFAULT que a migration escolheu
        return "insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, created_at, "
                + "updated_at, version, deleted_at) values ('" + id + "', '" + email + "', 'test-hash', 'Teste', "
                + "array['USER'], 'ACTIVE', 'pt-BR', 'America/Sao_Paulo', now(), now(), 0, " + deletedAt + ")";
    }

    private static String consentimento(UUID usuario, String finalidade) {
        return "insert into consents (id, user_id, purpose, policy_version, granted_at, created_at, updated_at, version) "
                + "values ('" + UUID.randomUUID() + "', '" + usuario + "', '" + finalidade + "', 'test-v1', now(), now(), "
                + "now(), 0)";
    }

    @Test
    void deve_ter_as_colunas_do_der_quando_users_e_criada() throws SQLException {
        // ADR-0001 seção 3: o diagrama (sem totp_secret_enc, que é da v1.1) e as colunas comuns de «aud»+«sd»
        assertThat(colunas("users", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("email", "USER-DEFINED NOT NULL"),
                Map.entry("password_hash", "text NOT NULL"),
                Map.entry("display_name", "text NOT NULL"),
                Map.entry("roles", "ARRAY NOT NULL"),
                Map.entry("status", "text NOT NULL"),
                Map.entry("locale", "text NOT NULL"),
                Map.entry("timezone", "text NOT NULL"),
                Map.entry("email_verified_at", "timestamp with time zone NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("updated_at", "timestamp with time zone NOT NULL"),
                Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL"),
                Map.entry("deleted_at", "timestamp with time zone NULL")));
        assertThat(colunasDaChavePrimaria("users")).containsExactly("id");
        assertThat(consulta("select udt_name from information_schema.columns where table_schema = 'public' "
                + "and table_name = 'users' and column_name in ('email', 'roles') order by column_name"))
                .extracting(l -> l.get("udt_name")).containsExactly("citext", "_text");
    }

    @Test
    void deve_ter_as_colunas_do_der_quando_consents_e_criada() throws SQLException {
        // «aud» sem «sd»: tem created_at, updated_at, created_by e version, e não tem deleted_at
        assertThat(colunas("consents", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"),
                Map.entry("purpose", "text NOT NULL"),
                Map.entry("policy_version", "text NOT NULL"),
                Map.entry("granted_at", "timestamp with time zone NOT NULL"),
                Map.entry("revoked_at", "timestamp with time zone NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("updated_at", "timestamp with time zone NOT NULL"),
                Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL")));
        assertThat(colunasDaChavePrimaria("consents")).containsExactly("id");
    }

    @Test
    void deve_ter_o_indice_unico_parcial_do_email_quando_users_e_criada() throws SQLException {
        // ADR-0001 seção 3: UNIQUE (email) WHERE deleted_at IS NULL
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' and tablename = 'users'"))
                .extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).containsPattern("(?i)CREATE UNIQUE INDEX .* \\(email\\)")
                        .containsPattern("(?i)WHERE \\(*deleted_at IS NULL\\)*"));
    }

    @Test
    void deve_recusar_o_email_repetido_sem_olhar_a_caixa_e_aceitar_de_novo_depois_do_soft_delete() throws SQLException {
        // dado
        String email = "test-" + UUID.randomUUID() + "@exemplo.com";
        UUID primeiro = UUID.randomUUID();
        executar(usuario(primeiro, email, "null"));

        // então: citext + índice único: outra caixa é o mesmo e-mail (23505)
        recusado(usuario(UUID.randomUUID(), email.toUpperCase(java.util.Locale.ROOT), "null"), "23505");

        // quando o dono do e-mail é apagado de forma logica, o e-mail volta a ser cadastrável, mais de uma vez
        executar("update users set deleted_at = now() where id = '" + primeiro + "'");
        executar(usuario(UUID.randomUUID(), email, "null"));
        executar(usuario(UUID.randomUUID(), email, "now()"));
        assertThat(consulta("select count(*) as n from users where email::text = '" + email + "'").get(0).get("n"))
                .isEqualTo("3");
    }

    @Test
    void deve_recusar_status_e_papeis_fora_do_adr_quando_users_recebe_a_linha() throws SQLException {
        // ADR-0001 seção 3: status ACTIVE|LOCKED|PENDING_DELETION; roles só USER e ADMIN e pelo menos um
        String base = usuario(UUID.randomUUID(), "test-" + UUID.randomUUID() + "@exemplo.com", "null");
        recusado(base.replace("'ACTIVE'", "'ATIVO'"), "23514");
        recusado(base.replace("array['USER']", "array['ROOT']"), "23514");
        recusado(base.replace("array['USER']", "array['USER','ROOT']"), "23514");
        recusado(base.replace("array['USER']", "'{}'::text[]"), "23514");
        for (String status : List.of("ACTIVE", "LOCKED", "PENDING_DELETION")) {
            executar(usuario(UUID.randomUUID(), "test-" + UUID.randomUUID() + "@exemplo.com", "null")
                    .replace("'ACTIVE'", "'" + status + "'"));
        }
        executar(usuario(UUID.randomUUID(), "test-" + UUID.randomUUID() + "@exemplo.com", "null")
                .replace("array['USER']", "array['USER','ADMIN']"));
    }

    @Test
    void deve_recusar_finalidade_fora_do_adr_e_dono_inexistente_quando_consents_recebe_a_linha() throws SQLException {
        // dado
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + UUID.randomUUID() + "@exemplo.com", "null"));

        // então: purpose TERMS|DATA_PROCESSING|BANK_SHARING (23514); user_id existente (23503)
        recusado(consentimento(dono, "MARKETING"), "23514");
        recusado(consentimento(UUID.randomUUID(), "TERMS"), "23503");
        for (String finalidade : List.of("TERMS", "DATA_PROCESSING", "BANK_SHARING")) {
            executar(consentimento(dono, finalidade));
        }
    }

    @Test
    void deve_ter_on_delete_restrict_e_nao_apagar_o_usuario_que_tem_consentimento_quando_consents_e_criada()
            throws SQLException {
        // ADR-0001 seção 3: todas as FKs são ON DELETE RESTRICT (a exclusão é soft delete)
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.consents'::regclass and confrelid = 'public.users'::regclass"))
                .extracting(l -> l.get("confdeltype")).containsExactly("r");
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + UUID.randomUUID() + "@exemplo.com", "null"));
        executar(consentimento(dono, "TERMS"));
        recusado("delete from users where id = '" + dono + "'", "23503");
    }

    // ---- M-0013: um consentimento vigente por usuário e finalidade (V8) ----------------------------------------

    @Test
    void deve_aceitar_um_so_vigente_por_usuario_e_finalidade_e_quantos_revogados_houver() throws SQLException {
        // prova: o banco garante, mesmo sem a trava da aplicação · mata: sem o índice; índice não parcial; índice só em
        // user_id; policy_version dentro da chave
        UUID dono = UUID.randomUUID();
        UUID outro = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        executar(usuario(outro, "test-" + outro + "@exemplo.com", "null"));

        executar(consentimento(dono, "BANK_SHARING"));
        recusado(consentimento(dono, "BANK_SHARING"), "23505");
        recusado(consentimento(dono, "BANK_SHARING").replace("'test-v1'", "'test-v2'"), "23505");
        executar(consentimento(dono, "TERMS"));
        executar(consentimento(outro, "BANK_SHARING"));
        for (int i = 0; i < 2; i++) {
            executar("update consents set revoked_at = now() where user_id = '" + dono
                    + "' and purpose = 'BANK_SHARING' and revoked_at is null");
            executar(consentimento(dono, "BANK_SHARING"));
        }
    }

    private static DataSource ateAV7ComVigentes(int vigentes) throws SQLException {
        DataSource antigo = BancoDescartavel.migradoAte("7");
        UUID dono = UUID.randomUUID();
        try (Connection c = antigo.getConnection(); Statement s = c.createStatement()) {
            s.execute(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
            s.execute(consentimento(dono, "BANK_SHARING"));
            s.execute("update consents set revoked_at = now()");
            for (int i = 0; i < vigentes; i++) {
                s.execute(consentimento(dono, "BANK_SHARING"));
            }
            s.execute(consentimento(dono, "TERMS"));
        }
        return antigo;
    }

    private static List<String> linhasDeConsents(DataSource fonte) throws SQLException {
        List<String> linhas = new ArrayList<>();
        try (Connection c = fonte.getConnection(); Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("select c::text from consents c order by id")) {
            while (rs.next()) {
                linhas.add(rs.getString(1));
            }
        }
        return linhas;
    }

    @Test
    void deve_migrar_o_banco_que_ja_tem_historico_sem_mexer_em_linha() throws SQLException {
        // prova: a V8 vale sobre dado existente · mata: migration que apaga ou reescreve o histórico
        DataSource antigo = ateAV7ComVigentes(1);
        List<String> antes = linhasDeConsents(antigo);

        Flyway.configure().dataSource(antigo).locations("classpath:db/migration").load().migrate();

        assertThat(linhasDeConsents(antigo)).isEqualTo(antes);
    }

    @Test
    void deve_recusar_a_migracao_sem_mexer_em_nada_quando_ja_ha_dois_vigentes() throws SQLException {
        // prova: a migration não escolhe qual consentimento vale; quem decide é uma pessoa · mata: «corrigir» o dado na
        // migration
        DataSource antigo = ateAV7ComVigentes(2);
        List<String> antes = linhasDeConsents(antigo);

        assertThatThrownBy(() -> Flyway.configure().dataSource(antigo).locations("classpath:db/migration").load()
                .migrate()).isInstanceOf(FlywayException.class);

        assertThat(linhasDeConsents(antigo)).isEqualTo(antes);
    }

    // ---- M-0014: data_exports (V9) -----------------------------------------------------------------------------

    private static String export(UUID dono, String status, String conteudo) {
        return "insert into data_exports (id, user_id, status, content, requested_at) values ('" + UUID.randomUUID()
                + "', '" + dono + "', '" + status + "', " + conteudo + ", now())";
    }

    @Test
    void deve_ter_as_colunas_de_data_exports_e_o_indice_por_usuario() throws SQLException {
        // prova: D9, o JSON em jsonb · mata: conteúdo em texto; sem índice para o expurgo por usuário (M-0015)
        assertThat(colunas("data_exports", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"),
                Map.entry("status", "text NOT NULL"),
                Map.entry("content", "jsonb NULL"),
                Map.entry("requested_at", "timestamp with time zone NOT NULL"),
                Map.entry("completed_at", "timestamp with time zone NULL"),
                Map.entry("expires_at", "timestamp with time zone NULL")));
        assertThat(colunasDaChavePrimaria("data_exports")).containsExactly("id");
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'data_exports'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).endsWith("(user_id)"));
    }

    @Test
    void deve_aceitar_um_so_export_pendente_por_usuario_com_dono_status_e_conteudo_coerentes() throws SQLException {
        // prova: o banco segura a corrida e o estado impossível · mata: sem o índice; índice não parcial; status livre;
        // READY sem conteúdo ou conteúdo fora do READY; FK sem restrict
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));

        executar(export(dono, "PENDING", "null"));
        recusado(export(dono, "PENDING", "null"), "23505");
        executar(export(dono, "READY", "'{}'"));
        executar(export(dono, "FAILED", "null"));
        recusado(export(dono, "DONE", "null"), "23514");
        recusado(export(dono, "READY", "null"), "23514");
        recusado(export(dono, "FAILED", "'{}'"), "23514");
        recusado(export(UUID.randomUUID(), "FAILED", "null"), "23503");
        recusado("delete from users where id = '" + dono + "'", "23503");
    }

    // ---- M-0007: refresh_tokens (V4) ---------------------------------------------------------------------------

    private static String refresh(UUID id, UUID dono, String hashHex, String pai, String motivo) {
        return "insert into refresh_tokens (id, user_id, family_id, token_hash, parent_id, created_at, expires_at, "
                + "used_at, revoked_at, revoked_reason) values ('" + id + "', '" + dono + "', '" + UUID.randomUUID()
                + "', decode('" + hashHex + "', 'hex'), " + pai + ", now(), now() + interval '14 days', null, null, "
                + motivo + ")";
    }

    private static String hashNovo() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    @Test
    void deve_ter_as_colunas_do_der_mais_a_criacao_quando_refresh_tokens_e_criada() throws SQLException {
        // prova: o DER do ADR-0001 e o created_at do teto de 30 dias (D7); sem «aud» (registro técnico) · mata: coluna a
        // mais ou a menos, hash em texto
        assertThat(colunas("refresh_tokens", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"),
                Map.entry("family_id", "uuid NOT NULL"),
                Map.entry("token_hash", "bytea NOT NULL"),
                Map.entry("parent_id", "uuid NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("expires_at", "timestamp with time zone NOT NULL"),
                Map.entry("used_at", "timestamp with time zone NULL"),
                Map.entry("revoked_at", "timestamp with time zone NULL"),
                Map.entry("revoked_reason", "text NULL")));
        assertThat(colunasDaChavePrimaria("refresh_tokens")).containsExactly("id");
    }

    @Test
    void deve_ter_o_hash_unico_e_os_indices_de_familia_e_de_usuario_quando_refresh_tokens_e_criada()
            throws SQLException {
        // prova: ADR-0001 seção 3 · mata: índice faltando ou hash sem UNIQUE
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'refresh_tokens'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).containsPattern("(?i)CREATE UNIQUE INDEX .* \\(token_hash\\)"))
                .anySatisfy(def -> assertThat(def).contains("(family_id)"))
                .anySatisfy(def -> assertThat(def).contains("(user_id, expires_at)"));
    }

    @Test
    void deve_recusar_hash_repetido_dono_ou_pai_inexistente_e_motivo_desconhecido_quando_refresh_tokens_recebe()
            throws SQLException {
        // prova: UK, as duas FKs e o CHECK do motivo · mata: restrição ausente
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + UUID.randomUUID() + "@exemplo.com", "null"));
        String hash = hashNovo();
        UUID raiz = UUID.randomUUID();
        executar(refresh(raiz, dono, hash, "null", "null"));

        recusado(refresh(UUID.randomUUID(), dono, hash, "null", "null"), "23505");
        recusado(refresh(UUID.randomUUID(), UUID.randomUUID(), hashNovo(), "null", "null"), "23503");
        recusado(refresh(UUID.randomUUID(), dono, hashNovo(), "'" + UUID.randomUUID() + "'", "null"), "23503");
        recusado(refresh(UUID.randomUUID(), dono, hashNovo(), "null", "'EXPIRED'"), "23514");
        for (String motivo : List.of("'LOGOUT'", "'ROTATED'", "'REUSE_DETECTED'")) {
            executar(refresh(UUID.randomUUID(), dono, hashNovo(), "'" + raiz + "'", motivo));
        }
    }

    @Test
    void deve_aceitar_dois_tokens_na_mesma_familia_e_com_a_mesma_validade_quando_refresh_tokens_recebe()
            throws SQLException {
        // prova: a rotação (M-0008) grava vários por família e por usuário; só o hash é único, em toda linha, revogada ou
        // não · mata: UNIQUE em family_id ou em (user_id, expires_at); índice de família ou de usuário parcial; UNIQUE do
        // hash só entre as não revogadas
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + UUID.randomUUID() + "@exemplo.com", "null"));
        String inserir = "insert into refresh_tokens (id, user_id, family_id, token_hash, created_at, expires_at, "
                + "revoked_at) values ('%s', '" + dono + "', '" + UUID.randomUUID() + "', decode('%s', 'hex'), "
                + "timestamptz '2026-01-01Z', timestamptz '2026-01-15Z', %s)";
        String revogado = hashNovo();

        executar(inserir.formatted(UUID.randomUUID(), revogado, "now()"));
        executar(inserir.formatted(UUID.randomUUID(), hashNovo(), "null"));

        recusado(inserir.formatted(UUID.randomUUID(), revogado, "now()"), "23505");
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'refresh_tokens'")).extracting(l -> l.get("indexdef"))
                .allSatisfy(def -> assertThat(def).doesNotContainIgnoringCase(" WHERE "));
    }

    @Test
    void deve_ter_on_delete_restrict_nas_duas_referencias_quando_refresh_tokens_e_criada() throws SQLException {
        // prova: ADR-0001 seção 3, toda FK é RESTRICT · mata: ON DELETE CASCADE
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.refresh_tokens'::regclass"))
                .extracting(l -> l.get("confdeltype")).containsExactly("r", "r");
    }

    // ---- M-0011: password_reset_tokens (V5) --------------------------------------------------------------------

    private static String reset(UUID dono, String hashHex, String usadoEm) {
        return "insert into password_reset_tokens (id, user_id, token_hash, expires_at, used_at) values ('"
                + UUID.randomUUID() + "', '" + dono + "', decode('" + hashHex + "', 'hex'), "
                + "now() + interval '30 minutes', " + usadoEm + ")";
    }

    @Test
    void deve_ter_as_colunas_do_der_quando_password_reset_tokens_e_criada() throws SQLException {
        // prova: o DER do ADR-0001, só o hash · mata: coluna do token em texto; e-mail na tabela
        assertThat(colunas("password_reset_tokens", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"),
                Map.entry("token_hash", "bytea NOT NULL"),
                Map.entry("expires_at", "timestamp with time zone NOT NULL"),
                Map.entry("used_at", "timestamp with time zone NULL")));
        assertThat(colunasDaChavePrimaria("password_reset_tokens")).containsExactly("id");
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.password_reset_tokens'::regclass"))
                .extracting(l -> l.get("confdeltype")).containsExactly("r");
    }

    @Test
    void deve_aceitar_um_so_token_vivo_por_usuario_e_hash_unico_quando_password_reset_tokens_recebe()
            throws SQLException {
        // prova: «o pedido novo invalida o anterior» é do banco, e usados podem se acumular · mata: sem o índice
        // parcial; UNIQUE (user_id) sem filtro; hash sem UNIQUE
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + UUID.randomUUID() + "@exemplo.com", "null"));
        String hash = hashNovo();
        executar(reset(dono, hash, "now()"));
        executar(reset(dono, hashNovo(), "now()"));
        executar(reset(dono, hashNovo(), "null"));

        recusado(reset(dono, hashNovo(), "null"), "23505");
        recusado(reset(dono, hash, "now()"), "23505");
        recusado(reset(UUID.randomUUID(), hashNovo(), "null"), "23503");
    }

    // ---- M-0009: revoked_access_tokens (V6) ----------------------------------------------------------------------

    @Test
    void deve_ter_so_o_jti_e_a_validade_quando_revoked_access_tokens_e_criada() throws SQLException {
        // prova: M3 do ADR-0002: `jti` PK e `expires_at`, sem usuário, IP nem token · mata: coluna a mais; jti em texto;
        // validade opcional; sem PK (o logout repetido duplicaria)
        assertThat(colunas("revoked_access_tokens", "")).containsExactly(
                Map.entry("jti", "uuid NOT NULL"),
                Map.entry("expires_at", "timestamp with time zone NOT NULL"));
        assertThat(colunasDaChavePrimaria("revoked_access_tokens")).containsExactly("jti");
    }

    @Test
    void deve_ter_o_indice_da_validade_quando_revoked_access_tokens_e_criada() throws SQLException {
        // prova: o expurgo não varre a tabela · mata: índice faltando
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'revoked_access_tokens'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).contains("(expires_at)"));
    }

    // ---- M-0009, emenda 1: o índice do pai em refresh_tokens (V7) ------------------------------------------------

    @Test
    void deve_ter_o_indice_do_pai_quando_o_expurgo_apaga_familias_de_refresh_tokens() throws SQLException {
        // prova: a FK parent_id tem índice · mata: migration sem o índice; índice que não começa por parent_id
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'refresh_tokens'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).contains("USING btree (parent_id)"));
    }

    @Test
    void deve_procurar_o_filho_pelo_indice_quando_a_fk_confere_uma_linha_apagada() throws SQLException {
        // prova: a consulta que a FK RESTRICT faz a cada linha apagada não lê a tabela inteira · mata: sem índice em
        // parent_id o plano percorre outro índice (ou a tabela) com parent_id só como filtro. Plano genérico e sem
        // seqscan: não depende de volume, de estatística nem de relógio
        StringBuilder plano = new StringBuilder();
        try (Connection c = banco.getConnection(); Statement st = c.createStatement()) {
            st.execute("set enable_seqscan = off");
            st.execute("set plan_cache_mode = force_generic_plan");
            st.execute("prepare conferencia_da_fk (uuid) as "
                    + "select 1 from only refresh_tokens x where x.parent_id = $1 for key share of x");
            try (ResultSet rs = st.executeQuery("explain (costs off) execute conferencia_da_fk ('"
                    + UUID.randomUUID() + "')")) {
                while (rs.next()) {
                    plano.append(rs.getString(1)).append('\n');
                }
            } finally {
                // a conexão pode voltar para um pool: não deixa ajuste nem comando preparado para trás
                st.execute("deallocate conferencia_da_fk");
                st.execute("reset enable_seqscan");
                st.execute("reset plan_cache_mode");
            }
        }
        assertThat(plano.toString()).contains("Index Cond: (parent_id = $1)");
    }

    // ---- M-0047: institutions e accounts (V10) -----------------------------------------------------------------

    private static String conta(UUID dono, String colunas, String valores) {
        return "insert into accounts (id, user_id, type, name, opening_balance, balance, balance_currency, "
                + "balance_updated_at, created_at, updated_at, version" + colunas + ") values ('" + UUID.randomUUID()
                + "', '" + dono + "', 'CHECKING', 'Teste', 0, -1, 'BRL', now(), now(), now(), 0" + valores + ")";
    }

    @Test
    void deve_ter_as_colunas_das_duas_tabelas_quando_a_v10_roda() throws SQLException {
        // prova: o DER com as diferenças da D2 · mata: coluna a mais (as de conexão são da Fase 3), a menos ou anulável
        // onde não pode; dinheiro fora de NUMERIC(19,4)
        String instante = "timestamp with time zone NOT NULL";
        assertThat(colunas("institutions", "")).isEqualTo(Map.ofEntries(Map.entry("id", "uuid NOT NULL"),
                Map.entry("name", "text NOT NULL"), Map.entry("ispb", "character NULL"),
                Map.entry("logo_url", "text NULL"), Map.entry("created_at", instante),
                Map.entry("updated_at", instante), Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL")));
        assertThat(colunas("accounts", "")).isEqualTo(Map.ofEntries(Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"), Map.entry("institution_id", "uuid NULL"),
                Map.entry("type", "text NOT NULL"), Map.entry("name", "text NOT NULL"),
                Map.entry("number_masked", "text NULL"), Map.entry("opening_balance", "numeric NOT NULL"),
                Map.entry("balance", "numeric NOT NULL"), Map.entry("balance_currency", "character NOT NULL"),
                Map.entry("balance_updated_at", instante), Map.entry("credit_limit", "numeric NULL"),
                Map.entry("closing_day", "smallint NULL"), Map.entry("due_day", "smallint NULL"),
                Map.entry("created_at", instante), Map.entry("updated_at", instante),
                Map.entry("created_by", "uuid NULL"), Map.entry("version", "bigint NOT NULL"),
                Map.entry("deleted_at", "timestamp with time zone NULL"),
                // M-0065 (V18): as duas da conta conectada
                Map.entry("bank_connection_id", "uuid NULL"), Map.entry("external_id", "text NULL")));
        assertThat(consulta("select distinct numeric_precision || ',' || numeric_scale as forma from "
                + "information_schema.columns where table_name = 'accounts' and data_type = 'numeric'"))
                .extracting(l -> l.get("forma")).containsExactly("19,4");
        assertThat(colunasDaChavePrimaria("institutions")).containsExactly("id");
        assertThat(colunasDaChavePrimaria("accounts")).containsExactly("id");
    }

    @Test
    void deve_carregar_as_instituicoes_da_d11_sem_ispb() throws SQLException {
        // prova: a lista aprovada; o ispb só entra conferido na fonte oficial · mata: ispb inventado; nome a mais
        assertThat(consulta("select name, ispb from institutions")).allSatisfy(l -> assertThat(l.get("ispb")).isNull())
                .extracting(l -> l.get("name")).containsExactlyInAnyOrder("Nubank", "C6 Bank", "Banco do Brasil",
                        "Itaú", "Bradesco", "Santander", "Caixa", "Inter");
    }

    @Test
    void deve_recusar_no_banco_o_que_a_conta_nao_pode_ter() throws SQLException {
        // prova: CHECKs e FKs seguram o que escapar do caso de uso · mata: sem um dos CHECKs; FK ausente
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        String cartao = conta(dono, ", credit_limit, closing_day, due_day, number_masked", ", 1, 1, 31, '0042'")
                .replace("'CHECKING'", "'CREDIT_CARD'");
        executar(cartao);
        executar(conta(dono, "", ""));

        recusado(conta(dono, "", "").replace("'CHECKING'", "'BANK'"), "23514");
        recusado(conta(dono, "", "").replace("'BRL'", "'brl'"), "23514");
        recusado(conta(dono, ", number_masked", ", '12345'"), "23514");
        recusado(conta(dono, ", credit_limit", ", 1"), "23514");
        recusado(conta(dono, ", closing_day", ", 5"), "23514");
        recusado(conta(dono, ", due_day", ", 5"), "23514");
        recusado(cartao.replace(", 1, 1, 31,", ", 0, 1, 31,"), "23514");
        recusado(cartao.replace(", 1, 1, 31,", ", 1, 0, 31,"), "23514");
        recusado(cartao.replace(", 1, 1, 31,", ", 1, 1, 32,"), "23514");
        recusado(conta(UUID.randomUUID(), "", ""), "23503");
        recusado(conta(dono, ", institution_id", ", '" + UUID.randomUUID() + "'"), "23503");
        recusado("delete from users where id = '" + dono + "'", "23503");
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.accounts'::regclass"))
                // a terceira é a da conexão (V18)
                .extracting(l -> l.get("confdeltype")).containsExactly("r", "r", "r");
    }

    // ---- M-0065: conta conectada (V18) --------------------------------------------------------------------------

    @Test
    void deve_recusar_no_banco_meia_ligacao_conexao_inexistente_e_a_mesma_conta_do_banco_duas_vezes()
            throws SQLException {
        // prova: os dois campos juntos, a FK e a chave que impede duplicar, também com a excluída. O predicado (em
        // bank_connection_id, que o CHECK faz andar junto de external_id e serve à busca por conexão) existe porque, sem ele, o Postgres o trata como coluna de chave e a adoção entra em deadlock com a
        // transferência, que trava a conta pela FK · mata: sem o CHECK, a FK ou o índice único; índice sem o predicado;
        // «deleted_at is null» no predicado (a excluída renasceria)
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        UUID conexao = UUID.randomUUID();
        UUID outra = UUID.randomUUID();
        for (UUID id : List.of(conexao, outra)) {
            executar("insert into bank_connections (id, user_id, provider, status, created_at, updated_at, version) "
                    + "values ('" + id + "', '" + dono + "', 'simulado', 'ACTIVE', now(), now(), 0)");
        }
        String ligada = ", bank_connection_id, external_id";
        executar(conta(dono, ligada + ", deleted_at", ", '" + conexao + "', 'test-ext-1', now()"));
        executar(conta(dono, ligada, ", '" + conexao + "', 'test-ext-2'"));
        executar(conta(dono, ligada, ", '" + outra + "', 'test-ext-1'"));

        recusado(conta(dono, ligada, ", '" + conexao + "', 'test-ext-1'"), "23505");
        recusado(conta(dono, ", bank_connection_id", ", '" + conexao + "'"), "23514");
        recusado(conta(dono, ", external_id", ", 'test-ext-3'"), "23514");
        recusado(conta(dono, ligada, ", '" + UUID.randomUUID() + "', 'test-ext-3'"), "23503");
        recusado("delete from bank_connections where id = '" + conexao + "'", "23503");
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' and tablename = 'accounts' "
                + "and indexname = 'ux_accounts_external'")).extracting(l -> l.get("indexdef")).singleElement()
                .asString().contains("UNIQUE", "(bank_connection_id, external_id)")
                .endsWith("WHERE (bank_connection_id IS NOT NULL)");
    }

    @Test
    void deve_ter_o_indice_parcial_do_dono_e_indice_que_serve_as_duas_fks_de_accounts() throws SQLException {
        // prova: o índice do ADR-0001 e um índice por FK, inclusive para a linha excluída que o expurgo apaga · mata:
        // só o índice parcial em user_id; institution_id sem índice
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' and tablename = 'accounts'"))
                .extracting(l -> l.get("indexdef")).anySatisfy(def -> assertThat(def)
                        .contains("(user_id)").containsPattern("(?i)WHERE \\(*deleted_at IS NULL\\)*"));
        for (String coluna : List.of("user_id", "institution_id")) {
            StringBuilder plano = new StringBuilder();
            try (Connection c = banco.getConnection(); Statement st = c.createStatement()) {
                st.execute("set enable_seqscan = off");
                st.execute("set plan_cache_mode = force_generic_plan");
                st.execute("prepare fk_de_accounts (uuid) as select 1 from only accounts x where x." + coluna
                        + " = $1 for key share of x");
                try (ResultSet rs = st.executeQuery("explain (costs off) execute fk_de_accounts ('"
                        + UUID.randomUUID() + "')")) {
                    while (rs.next()) {
                        plano.append(rs.getString(1)).append('\n');
                    }
                } finally {
                    st.execute("deallocate fk_de_accounts");
                    st.execute("reset enable_seqscan");
                    st.execute("reset plan_cache_mode");
                }
            }
            assertThat(plano.toString()).as(coluna).contains("Index Cond: (" + coluna + " = $1)");
        }
    }

    // ---- M-0048: categories (V11) -------------------------------------------------------------------------------

    private static String categoria(UUID id, UUID dono, UUID pai, String nome, String kind) {
        return "insert into categories (id, user_id, parent_id, name, kind, created_at, updated_at, version) values ('"
                + id + "', " + (dono == null ? "null" : "'" + dono + "'") + ", "
                + (pai == null ? "null" : "'" + pai + "'") + ", '" + nome + "', '" + kind + "', now(), now(), 0)";
    }

    @Test
    void deve_ter_as_colunas_do_der_quando_categories_e_criada() throws SQLException {
        // prova: DER mais «aud» e «sd»; user_id nulo é a do sistema · mata: coluna a mais, a menos ou de outro tipo
        assertThat(colunas("categories", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NULL"),
                Map.entry("parent_id", "uuid NULL"),
                Map.entry("name", "text NOT NULL"),
                Map.entry("kind", "text NOT NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("updated_at", "timestamp with time zone NOT NULL"),
                Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL"),
                Map.entry("deleted_at", "timestamp with time zone NULL")));
        assertThat(colunasDaChavePrimaria("categories")).containsExactly("id");
    }

    @Test
    void deve_ter_indice_nao_parcial_em_cada_chave_estrangeira_de_categories() throws SQLException {
        // prova: o expurgo apaga o dono e o pai, inclusive linhas já excluídas · mata: parent_id sem índice; contar com
        // o índice parcial dos nomes para a FK de user_id
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.categories'::regclass"))
                .extracting(l -> l.get("confdeltype")).containsExactly("r", "r");
        assertThat(consulta("select a.attname from pg_index i join pg_attribute a on a.attrelid = i.indrelid "
                + "and a.attnum = i.indkey[0] where i.indrelid = 'public.categories'::regclass and i.indpred is null"))
                .extracting(l -> l.get("attname")).contains("user_id", "parent_id");
    }

    @Test
    void deve_recusar_nome_repetido_entre_irmaos_vivos_sem_olhar_a_caixa() throws SQLException {
        // prova: índice único parcial com NULLS NOT DISTINCT · mata: sem lower; raízes e linhas do sistema fora (nulos
        // distintos); kind na chave; índice sem «where deleted_at is null»
        UUID dono = UUID.randomUUID();
        UUID outro = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        executar(usuario(outro, "test-" + outro + "@exemplo.com", "null"));
        UUID pai = UUID.randomUUID();
        executar(categoria(pai, dono, null, "Teste Pai", "EXPENSE"));

        recusado(categoria(UUID.randomUUID(), dono, null, "TESTE PAI", "INCOME"), "23505");
        recusado(categoria(UUID.randomUUID(), null, null, "mercado", "EXPENSE"), "23505");
        executar(categoria(UUID.randomUUID(), outro, null, "Teste Pai", "EXPENSE"));
        executar(categoria(UUID.randomUUID(), dono, pai, "Teste Pai", "EXPENSE"));
        recusado(categoria(UUID.randomUUID(), dono, pai, "teste pai", "EXPENSE"), "23505");
        executar("update categories set deleted_at = now() where id = '" + pai + "'");
        executar(categoria(UUID.randomUUID(), dono, null, "Teste Pai", "EXPENSE"));
    }

    @Test
    void deve_recusar_tipo_dono_e_pai_inexistentes_em_categories() throws SQLException {
        // prova: CHECK e as duas FKs · mata: restrição ausente
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));

        recusado(categoria(UUID.randomUUID(), dono, null, "A", "OUTRO"), "23514");
        recusado(categoria(UUID.randomUUID(), UUID.randomUUID(), null, "B", "EXPENSE"), "23503");
        recusado(categoria(UUID.randomUUID(), dono, UUID.randomUUID(), "C", "EXPENSE"), "23503");
    }

    @Test
    void deve_nascer_com_as_dezessete_categorias_do_sistema_de_id_fixo() throws SQLException {
        // prova: a lista da D11, igual em todo banco · mata: item a mais ou a menos; kind trocado; id sorteado na
        // migration (o exemplo de 409 do contrato precisa apontar uma delas)
        String sql = "select id::text as id, name || ':' || kind as item from categories where user_id is null "
                + "and parent_id is null and deleted_at is null and version = 0";
        banco = BancoDescartavel.migradoAte("latest");
        List<Map<String, String>> primeiro = consulta(sql);
        banco = BancoDescartavel.migradoAte("latest");

        assertThat(primeiro).extracting(l -> l.get("item")).containsExactlyInAnyOrder("Alimentação:EXPENSE",
                "Mercado:EXPENSE", "Moradia:EXPENSE", "Transporte:EXPENSE", "Saúde:EXPENSE", "Educação:EXPENSE",
                "Lazer:EXPENSE", "Compras:EXPENSE", "Assinaturas:EXPENSE", "Impostos e taxas:EXPENSE",
                "Viagem:EXPENSE", "Outros gastos:EXPENSE", "Salário:INCOME", "Rendimentos:INCOME",
                "Reembolsos:INCOME", "Outras receitas:INCOME", "Transferência:TRANSFER");
        assertThat(consulta(sql)).containsExactlyInAnyOrderElementsOf(primeiro);
    }

    // ---- M-0049: transactions (V12) -----------------------------------------------------------------------------

    /** Uma linha válida do dono na conta, com as colunas e os valores trocados pelo caso. */
    private static String transacao(UUID dono, UUID conta, String colunas, String valores) {
        return "insert into transactions (id, user_id, account_id, amount, currency, direction, status, booked_at, "
                + "description, category_source, origin, international, created_at, updated_at, version" + colunas
                + ") values ('" + UUID.randomUUID() + "', '" + dono + "', '" + conta + "', 1, 'BRL', 'DEBIT', "
                + "'POSTED', now(), 'Teste', 'NONE', 'MANUAL', false, now(), now(), 0" + valores + ")";
    }

    @Test
    void deve_ter_as_colunas_da_transacao_quando_a_v12_roda() throws SQLException {
        // prova: o DER menos o que a D2 adiou · mata: coluna da Fase 3 ou da V16 antes da hora; anulável onde não pode;
        // dinheiro fora de NUMERIC(19,4)
        String instante = "timestamp with time zone NOT NULL";
        assertThat(colunas("transactions", "")).isEqualTo(Map.ofEntries(Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"), Map.entry("account_id", "uuid NOT NULL"),
                Map.entry("amount", "numeric NOT NULL"), Map.entry("currency", "character NOT NULL"),
                Map.entry("direction", "text NOT NULL"), Map.entry("status", "text NOT NULL"),
                Map.entry("booked_at", instante), Map.entry("description", "text NOT NULL"),
                Map.entry("merchant_name", "text NULL"), Map.entry("category_id", "uuid NULL"),
                Map.entry("category_source", "text NOT NULL"), Map.entry("origin", "text NOT NULL"),
                Map.entry("transfer_group_id", "uuid NULL"), Map.entry("installment_group_id", "uuid NULL"),
                Map.entry("installment_number", "smallint NULL"), Map.entry("installment_total", "smallint NULL"),
                Map.entry("international", "boolean NOT NULL"), Map.entry("duplicate_of_id", "uuid NULL"),
                Map.entry("notes", "text NULL"), Map.entry("created_at", instante),
                Map.entry("updated_at", instante), Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL"),
                Map.entry("deleted_at", "timestamp with time zone NULL"),
                // M-0056 (V16)
                Map.entry("recurrence_id", "uuid NULL"), Map.entry("occurrence_date", "date NULL"),
                // M-0066 (V19)
                Map.entry("bank_connection_id", "uuid NULL"), Map.entry("external_id", "text NULL"),
                Map.entry("withdrawn_at", "timestamp with time zone NULL"),
                Map.entry("duplicate_dismissed_at", "timestamp with time zone NULL")));
        assertThat(consulta("select numeric_precision || ',' || numeric_scale as forma from "
                + "information_schema.columns where table_name = 'transactions' and column_name = 'amount'"))
                .extracting(l -> l.get("forma")).containsExactly("19,4");
        assertThat(colunasDaChavePrimaria("transactions")).containsExactly("id");
    }

    @Test
    void deve_recusar_no_banco_o_que_a_transacao_nao_pode_ter() throws SQLException {
        // prova: CHECKs do ADR-0001 e dos domínios, e as FKs com RESTRICT · mata: sem um dos CHECKs; FK ausente
        UUID dono = UUID.randomUUID();
        UUID conta = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        executar(conta(dono, "", "").replaceFirst("values \\('[^']+'", "values ('" + conta + "'"));
        String boa = transacao(dono, conta, "", "");
        executar(boa);
        executar(transacao(dono, conta, ", installment_number, installment_total", ", 1, 2"));

        recusado(transacao(dono, conta, "", "").replace(", 1, 'BRL'", ", 0, 'BRL'"), "23514");
        recusado(transacao(dono, conta, "", "").replace(", 1, 'BRL'", ", -1, 'BRL'"), "23514");
        recusado(transacao(dono, conta, "", "").replace("'BRL'", "'brl'"), "23514");
        recusado(transacao(dono, conta, "", "").replace("'DEBIT'", "'OUT'"), "23514");
        recusado(transacao(dono, conta, "", "").replace("'POSTED'", "'DONE'"), "23514");
        recusado(transacao(dono, conta, "", "").replace("'NONE'", "'AUTO'"), "23514");
        recusado(transacao(dono, conta, "", "").replace("'MANUAL'", "'API'"), "23514");
        recusado(transacao(dono, conta, ", installment_number", ", 1"), "23514");
        recusado(transacao(dono, conta, ", installment_total", ", 2"), "23514");
        recusado(transacao(UUID.randomUUID(), conta, "", ""), "23503");
        recusado(transacao(dono, UUID.randomUUID(), "", ""), "23503");
        recusado(transacao(dono, conta, ", category_id", ", '" + UUID.randomUUID() + "'"), "23503");
        recusado(transacao(dono, conta, ", duplicate_of_id", ", '" + UUID.randomUUID() + "'"), "23503");
        recusado("delete from accounts where id = '" + conta + "'", "23503");
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.transactions'::regclass"))
                .extracting(l -> l.get("confdeltype")).containsExactly("r", "r", "r", "r", "r", "r");
    }

    @Test
    void deve_ter_os_indices_do_adr_e_um_que_sirva_a_cada_fk_da_transacao() throws SQLException {
        // prova: as três linhas do ADR-0001 e o expurgo sem varredura · mata: índice do ADR ausente; só o composto
        // (user_id, category_id, …) para category_id; duplicate_of_id sem índice; índice parcial no lugar do de FK
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'transactions'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(d -> assertThat(d).contains("(user_id, booked_at DESC)"))
                .anySatisfy(d -> assertThat(d).contains("(account_id, booked_at DESC)"))
                .anySatisfy(d -> assertThat(d).contains("(user_id, category_id, booked_at)"));
        // pelo catálogo, e não pelo plano: o Postgres varre o composto inteiro por uma coluna que não é a primeira e
        // ainda mostra «Index Cond»
        for (String coluna : List.of("user_id", "account_id", "category_id", "duplicate_of_id", "recurrence_id")) {
            assertThat(consulta("select 1 as ok from pg_index i join pg_attribute a on a.attrelid = i.indrelid "
                    + "and a.attnum = i.indkey[0] where i.indrelid = 'public.transactions'::regclass "
                    + "and i.indpred is null and a.attname = '" + coluna + "'"))
                    .as("índice não parcial que comece por %s", coluna).isNotEmpty();
        }
    }

    // ---- M-0066: origem da transação (V19) ----------------------------------------------------------------------

    @Test
    void deve_guardar_no_banco_a_origem_e_as_chaves_da_importada() throws SQLException {
        // prova: CHECKs e os dois únicos · mata: sem um CHECK; único parcial pelas vivas (a apagada voltaria); chave do
        // arquivo sem a conta ou valendo também para a da conexão; único sem predicado (as colunas viram chave, e mudar
        // o id externo passa a esperar quem insere filha, até o deadlock)
        assertThat(consulta("select c.relname as nome from pg_index i join pg_class c on c.oid = i.indexrelid "
                + "where i.indrelid = 'public.transactions'::regclass and i.indisunique and i.indpred is not null"))
                .extracting(l -> l.get("nome"))
                .contains("ux_transactions_external", "ux_transactions_file_external");
        UUID[] d = donoComConta();
        UUID[] e = donoComConta();
        UUID conexao = UUID.randomUUID();
        executar("insert into bank_connections (id, user_id, provider, status, created_at, updated_at, version) "
                + "values ('" + conexao + "', '" + d[0] + "', 'simulado', 'ACTIVE', now(), now(), 0)");
        String doBanco = ", bank_connection_id, external_id";
        String chave = ", '" + conexao + "', 'test-1'";
        executar(comOrigem(d, "AGGREGATOR", doBanco + ", deleted_at", chave + ", now()"));

        recusado(comOrigem(d, "AGGREGATOR", doBanco, chave), "23505");
        recusado(comOrigem(e, "AGGREGATOR", doBanco, chave), "23505");
        executar(comOrigem(d, "OFX", ", external_id, deleted_at", ", 'test-1', now()"));
        recusado(comOrigem(d, "CSV", ", external_id", ", 'test-1'"), "23505");
        executar(comOrigem(e, "OFX", ", external_id", ", 'test-1'"));

        recusado(comOrigem(d, "MANUAL", ", external_id", ", 'test-2'"), "23514");
        recusado(comOrigem(d, "OFX", "", ""), "23514");
        recusado(comOrigem(d, "OFX", doBanco, ", '" + conexao + "', 'test-3'"), "23514");
        recusado(comOrigem(d, "AGGREGATOR", ", external_id", ", 'test-4'"), "23514");
        recusado(comOrigem(d, "AGGREGATOR", doBanco, ", '" + UUID.randomUUID() + "', 'test-5'"), "23503");

        // retirada: só a pendente do provedor, e já fora das listas
        String marcas = doBanco + ", deleted_at, withdrawn_at";
        String pendente = comOrigem(d, "AGGREGATOR", marcas, ", '" + conexao + "', 'test-6', now(), now()")
                .replace("'POSTED'", "'PENDING'");
        executar(pendente);
        recusado(comOrigem(d, "AGGREGATOR", marcas, ", '" + conexao + "', 'test-7', now(), now()"), "23514");
        recusado(comOrigem(d, "AGGREGATOR", doBanco + ", withdrawn_at", ", '" + conexao + "', 'test-8', now()")
                .replace("'POSTED'", "'PENDING'"), "23514");
        recusado(comOrigem(d, "MANUAL", ", deleted_at, withdrawn_at", ", now(), now()")
                .replace("'POSTED'", "'PENDING'"), "23514");

        // suspeita: nunca de si mesma, e dispensada não aponta
        UUID alvo = UUID.randomUUID();
        executar(transacao(d[0], d[1], "", "").replaceFirst("values \\('[^']+'", "values ('" + alvo + "'"));
        executar(transacao(d[0], d[1], ", duplicate_of_id", ", '" + alvo + "'"));
        recusado(transacao(d[0], d[1], ", duplicate_of_id, duplicate_dismissed_at", ", '" + alvo + "', now()"), "23514");
        recusado("update transactions set duplicate_of_id = id where id = '" + alvo + "'", "23514");
    }

    private static String comOrigem(UUID[] d, String origem, String colunas, String valores) {
        return transacao(d[0], d[1], colunas, valores).replace("'MANUAL'", "'" + origem + "'");
    }

    // ---- M-0051: category_rules (V13) ---------------------------------------------------------------------------

    private static String regra(UUID dono, String categoria, String campo, String tipo, String padrao, String origem) {
        return "insert into category_rules (id, user_id, category_id, match_field, match_type, pattern, priority, "
                + "source, hit_count, created_at, updated_at, version) values ('" + UUID.randomUUID() + "', '" + dono
                + "', '" + categoria + "', '" + campo + "', '" + tipo + "', '" + padrao + "', 100, '" + origem
                + "', 0, now(), now(), 0)";
    }

    private static final String CATEGORIA_DO_SISTEMA = "01940000-0000-7000-8000-000000000002";

    @Test
    void deve_ter_as_colunas_do_der_quando_category_rules_e_criada() throws SQLException {
        // prova: DER mais «aud» e «sd»; a regra é sempre de alguém · mata: coluna a mais, a menos, de outro tipo ou nula
        assertThat(colunas("category_rules", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"),
                Map.entry("category_id", "uuid NOT NULL"),
                Map.entry("match_field", "text NOT NULL"),
                Map.entry("match_type", "text NOT NULL"),
                Map.entry("pattern", "text NOT NULL"),
                Map.entry("priority", "integer NOT NULL"),
                Map.entry("source", "text NOT NULL"),
                Map.entry("hit_count", "integer NOT NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("updated_at", "timestamp with time zone NOT NULL"),
                Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL"),
                Map.entry("deleted_at", "timestamp with time zone NULL")));
        assertThat(colunasDaChavePrimaria("category_rules")).containsExactly("id");
    }

    @Test
    void deve_ter_o_indice_do_adr_e_um_nao_parcial_em_cada_fk_de_category_rules() throws SQLException {
        // prova: (user_id, priority) do ADR-0001; o expurgo apaga o dono e a categoria, inclusive linhas excluídas ·
        // mata: category_id sem índice; índice parcial no lugar
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.category_rules'::regclass"))
                .extracting(l -> l.get("confdeltype")).containsExactly("r", "r");
        assertThat(consulta("select a.attname from pg_index i join pg_attribute a on a.attrelid = i.indrelid "
                + "and a.attnum = i.indkey[0] where i.indrelid = 'public.category_rules'::regclass "
                + "and i.indpred is null")).extracting(l -> l.get("attname")).contains("user_id", "category_id");
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'category_rules'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).contains("(user_id, priority)"));
    }

    @Test
    void deve_recusar_a_condicao_repetida_entre_as_regras_vivas_da_pessoa() throws SQLException {
        // prova: G1 · mata: sem o índice; com a origem na chave; sem o campo ou o tipo na chave; único sem dono; sem
        // «where deleted_at is null»
        UUID dono = UUID.randomUUID();
        UUID outro = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        executar(usuario(outro, "test-" + outro + "@exemplo.com", "null"));
        String c = CATEGORIA_DO_SISTEMA;
        executar(regra(dono, c, "MERCHANT", "EQUALS", "padaria", "USER"));

        recusado(regra(dono, c, "MERCHANT", "EQUALS", "padaria", "LEARNED"), "23505");
        executar(regra(dono, c, "DESCRIPTION", "EQUALS", "padaria", "USER"));
        executar(regra(dono, c, "MERCHANT", "CONTAINS", "padaria", "USER"));
        executar(regra(outro, c, "MERCHANT", "EQUALS", "padaria", "USER"));
        executar("update category_rules set deleted_at = now() where user_id = '" + dono + "'");
        executar(regra(dono, c, "MERCHANT", "EQUALS", "padaria", "LEARNED"));
    }

    @Test
    void deve_recusar_enum_dono_e_categoria_inexistentes_em_category_rules() throws SQLException {
        // prova: os CHECKs e as duas FKs; sem regex nem na coluna · mata: restrição ausente
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        String c = CATEGORIA_DO_SISTEMA;

        recusado(regra(dono, c, "NOTES", "EQUALS", "abc", "USER"), "23514");
        recusado(regra(dono, c, "MERCHANT", "REGEX", "abc", "USER"), "23514");
        recusado(regra(dono, c, "MERCHANT", "EQUALS", "abc", "OUTRA"), "23514");
        recusado(regra(UUID.randomUUID(), c, "MERCHANT", "EQUALS", "abc", "USER"), "23503");
        recusado(regra(dono, UUID.randomUUID().toString(), "MERCHANT", "EQUALS", "abc", "USER"), "23503");
    }

    // ---- M-0053: tags e transaction_tags (V14) ------------------------------------------------------------------

    private static String tag(UUID id, UUID dono, String nome) {
        return "insert into tags (id, user_id, name, created_at, updated_at, version) values ('" + id + "', '" + dono
                + "', '" + nome + "', now(), now(), 0)";
    }

    private static String vinculo(UUID transacao, UUID tag, UUID dono) {
        return "insert into transaction_tags (transaction_id, tag_id, user_id) values ('" + transacao + "', '" + tag
                + "', '" + dono + "')";
    }

    @Test
    void deve_ter_as_colunas_de_tags_e_de_transaction_tags_com_o_dono_nas_duas() throws SQLException {
        // prova: DER, «aud»+«sd» em tags e a D2 · mata: transaction_tags sem user_id (some da LGPD); coluna nula
        assertThat(colunas("tags", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"),
                Map.entry("name", "text NOT NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("updated_at", "timestamp with time zone NOT NULL"),
                Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL"),
                Map.entry("deleted_at", "timestamp with time zone NULL")));
        assertThat(colunas("transaction_tags", "")).isEqualTo(Map.of("transaction_id", "uuid NOT NULL",
                "tag_id", "uuid NOT NULL", "user_id", "uuid NOT NULL"));
        assertThat(colunasDaChavePrimaria("tags")).containsExactly("id");
        assertThat(colunasDaChavePrimaria("transaction_tags")).containsExactly("transaction_id", "tag_id");
    }

    @Test
    void deve_ter_restrict_e_indice_nao_parcial_em_cada_fk_das_tags() throws SQLException {
        // prova: o expurgo apaga o pai · mata: cascade; tag_id ou user_id sem índice; índice só parcial
        for (var tabela : Map.of("tags", List.of("user_id"),
                "transaction_tags", List.of("transaction_id", "tag_id", "user_id")).entrySet()) {
            assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                    + "and conrelid = 'public." + tabela.getKey() + "'::regclass"))
                    .extracting(l -> l.get("confdeltype")).hasSize(tabela.getValue().size()).containsOnly("r");
            assertThat(consulta("select a.attname from pg_index i join pg_attribute a on a.attrelid = i.indrelid "
                    + "and a.attnum = i.indkey[0] where i.indrelid = 'public." + tabela.getKey() + "'::regclass "
                    + "and i.indpred is null")).as(tabela.getKey()).extracting(l -> l.get("attname"))
                    .containsAll(tabela.getValue());
        }
    }

    @Test
    void deve_recusar_no_banco_a_tag_repetida_sem_olhar_a_caixa_e_o_vinculo_repetido() throws SQLException {
        // prova: a unicidade é do banco · mata: único por nome com caixa; único sem dono; sem chave no vínculo
        UUID dono = UUID.randomUUID();
        UUID outro = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        executar(usuario(outro, "test-" + outro + "@exemplo.com", "null"));
        UUID uma = UUID.randomUUID();
        executar(tag(uma, dono, "Viagem"));

        recusado(tag(UUID.randomUUID(), dono, "VIAGEM"), "23505");
        executar(tag(UUID.randomUUID(), outro, "viagem"));
        executar(tag(UUID.randomUUID(), dono, "viagens"));
        recusado(tag(UUID.randomUUID(), UUID.randomUUID(), "x"), "23503");
        recusado(vinculo(UUID.randomUUID(), uma, dono), "23503");
        // o único é parcial: o nome de uma tag excluída fica livre
        executar("update tags set deleted_at = now() where id = '" + uma + "'");
        executar(tag(UUID.randomUUID(), dono, "VIAGEM"));
    }

    // ---- M-0057: attachments (V15) -------------------------------------------------------------------------------

    @Test
    void deve_ter_as_colunas_e_um_indice_por_fk_em_attachments() throws SQLException {
        // prova: D2 (user_id) e FK com índice que começa por ela · mata: sem user_id; índice parcial ou só composto
        assertThat(colunas("attachments", "")).isEqualTo(Map.ofEntries(Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"), Map.entry("transaction_id", "uuid NOT NULL"),
                Map.entry("storage_key", "text NOT NULL"), Map.entry("file_name", "text NOT NULL"),
                Map.entry("content_type", "text NOT NULL"), Map.entry("size_bytes", "bigint NOT NULL"),
                Map.entry("sha256", "bytea NOT NULL"), Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("updated_at", "timestamp with time zone NOT NULL"), Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL"), Map.entry("deleted_at", "timestamp with time zone NULL")));
        assertThat(colunasDaChavePrimaria("attachments")).containsExactly("id");
        assertThat(consulta("select a.attname from pg_index i join pg_attribute a on a.attrelid = i.indrelid "
                + "and a.attnum = i.indkey[0] where i.indrelid = 'public.attachments'::regclass "
                + "and i.indpred is null")).extracting(l -> l.get("attname")).contains("user_id", "transaction_id");
    }

    @Test
    void deve_recusar_tipo_tamanho_e_dono_invalidos_em_attachments() throws SQLException {
        // prova: lista branca e FKs no banco · mata: CHECK ou FK ausente
        UUID dono = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        UUID conta = UUID.randomUUID();
        executar("insert into accounts (id, user_id, type, name, opening_balance, balance, balance_currency, "
                + "balance_updated_at, created_at, updated_at, version) values ('" + conta + "', '" + dono
                + "', 'CASH', 'Teste', 0, 0, 'BRL', now(), now(), now(), 0)");
        UUID transacao = UUID.randomUUID();
        executar("insert into transactions (id, user_id, account_id, amount, currency, direction, status, booked_at, "
                + "description, category_source, origin, international, created_at, updated_at, version) values ('"
                + transacao + "', '" + dono + "', '" + conta + "', 1, 'BRL', 'DEBIT', 'POSTED', now(), 'Teste', "
                + "'NONE', 'MANUAL', false, now(), now(), 0)");

        executar(anexo(dono, transacao, "image/png", 1));
        recusado(anexo(dono, transacao, "image/svg+xml", 1), "23514");
        recusado(anexo(dono, transacao, "image/png", 0), "23514");
        recusado(anexo(UUID.randomUUID(), transacao, "image/png", 1), "23503");
        recusado(anexo(dono, UUID.randomUUID(), "image/png", 1), "23503");
    }

    private static String anexo(UUID dono, UUID transacao, String tipo, int tamanho) {
        UUID id = UUID.randomUUID();
        return "insert into attachments (id, user_id, transaction_id, storage_key, file_name, content_type, "
                + "size_bytes, sha256, created_at, updated_at, version) values ('" + id + "', '" + dono + "', '"
                + transacao + "', 'test-" + id + "', 'teste', '" + tipo + "', " + tamanho
                + ", sha256(''), now(), now(), 0)";
    }

    // ---- M-0056: recurrences e as ocorrências (V16) --------------------------------------------------------------

    private static String recorrencia(UUID id, UUID dono, UUID conta, String colunas, String valores) {
        return "insert into recurrences (id, user_id, account_id, amount, currency, direction, description, rrule, "
                + "next_occurrence, created_at, updated_at, version" + colunas + ") values ('" + id + "', '" + dono
                + "', '" + conta + "', 1, 'BRL', 'DEBIT', 'Teste', 'FREQ=MONTHLY;BYMONTHDAY=31', '2026-01-31', now(), "
                + "now(), 0" + valores + ")";
    }

    /** Dono e conta novos, para os casos de recorrência. */
    private static UUID[] donoComConta() throws SQLException {
        UUID dono = UUID.randomUUID();
        UUID conta = UUID.randomUUID();
        executar(usuario(dono, "test-" + dono + "@exemplo.com", "null"));
        executar(conta(dono, "", "").replaceFirst("values \\('[^']+'", "values ('" + conta + "'"));
        return new UUID[] {dono, conta};
    }

    @Test
    void deve_ter_as_colunas_de_recurrences_do_der_e_da_d2() throws SQLException {
        // prova: DER mais a D2, «aud» e «sd», sem coluna nova · mata: coluna a mais (primeira data, notas) ou a menos;
        // fim ou categoria obrigatórios
        String instante = "timestamp with time zone NOT NULL";
        assertThat(colunas("recurrences", "")).isEqualTo(Map.ofEntries(Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"), Map.entry("account_id", "uuid NOT NULL"),
                Map.entry("amount", "numeric NOT NULL"), Map.entry("currency", "character NOT NULL"),
                Map.entry("direction", "text NOT NULL"), Map.entry("description", "text NOT NULL"),
                Map.entry("merchant_name", "text NULL"), Map.entry("category_id", "uuid NULL"),
                Map.entry("rrule", "text NOT NULL"), Map.entry("next_occurrence", "date NOT NULL"),
                Map.entry("end_date", "date NULL"), Map.entry("created_at", instante),
                Map.entry("updated_at", instante), Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL"),
                Map.entry("deleted_at", "timestamp with time zone NULL")));
        assertThat(colunasDaChavePrimaria("recurrences")).containsExactly("id");
    }

    @Test
    void deve_recusar_no_banco_o_que_a_recorrencia_nao_pode_ter() throws SQLException {
        // prova: CHECKs e FKs com RESTRICT · mata: sem um dos CHECKs; regra livre; FK ausente
        UUID[] d = donoComConta();
        String boa = recorrencia(UUID.randomUUID(), d[0], d[1], "", "");
        executar(boa);
        for (String regra : List.of("FREQ=WEEKLY", "FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29")) {
            executar(recorrencia(UUID.randomUUID(), d[0], d[1], "", "").replace("FREQ=MONTHLY;BYMONTHDAY=31", regra));
        }
        for (String ruim : List.of("FREQ=DAILY", "FREQ=MONTHLY", "FREQ=MONTHLY;BYMONTHDAY=32",
                "FREQ=YEARLY;BYMONTH=13;BYMONTHDAY=1", "FREQ=WEEKLY;BYMONTHDAY=1")) {
            recusado(recorrencia(UUID.randomUUID(), d[0], d[1], "", "").replace("FREQ=MONTHLY;BYMONTHDAY=31", ruim),
                    "23514");
        }
        recusado(recorrencia(UUID.randomUUID(), d[0], d[1], "", "").replace(", 1, 'BRL'", ", 0, 'BRL'"), "23514");
        recusado(recorrencia(UUID.randomUUID(), d[0], d[1], "", "").replace("'BRL'", "'brl'"), "23514");
        recusado(recorrencia(UUID.randomUUID(), d[0], d[1], "", "").replace("'DEBIT'", "'OUT'"), "23514");
        recusado(recorrencia(UUID.randomUUID(), UUID.randomUUID(), d[1], "", ""), "23503");
        recusado(recorrencia(UUID.randomUUID(), d[0], UUID.randomUUID(), "", ""), "23503");
        recusado(recorrencia(UUID.randomUUID(), d[0], d[1], ", category_id", ", '" + UUID.randomUUID() + "'"),
                "23503");
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.recurrences'::regclass"))
                .extracting(l -> l.get("confdeltype")).containsExactly("r", "r", "r");
        for (String coluna : List.of("user_id", "account_id", "category_id")) {
            assertThat(consulta("select 1 as ok from pg_index i join pg_attribute a on a.attrelid = i.indrelid "
                    + "and a.attnum = i.indkey[0] where i.indrelid = 'public.recurrences'::regclass "
                    + "and i.indpred is null and a.attname = '" + coluna + "'"))
                    .as("índice não parcial que comece por %s", coluna).isNotEmpty();
        }
    }

    @Test
    void deve_impedir_no_banco_a_mesma_ocorrencia_duas_vezes_mesmo_apagada() throws SQLException {
        // prova: o único da D2 · mata: sem índice único; único parcial pelas vivas (a apagada voltaria); ocorrência sem
        // data ou data sem recorrência
        UUID[] d = donoComConta();
        UUID id = UUID.randomUUID();
        executar(recorrencia(id, d[0], d[1], "", ""));
        String colunas = ", recurrence_id, occurrence_date";
        executar(transacao(d[0], d[1], colunas + ", deleted_at", ", '" + id + "', '2026-01-31', now()"));

        recusado(transacao(d[0], d[1], colunas, ", '" + id + "', '2026-01-31'"), "23505");
        executar(transacao(d[0], d[1], colunas, ", '" + id + "', '2026-02-28'"));
        recusado(transacao(d[0], d[1], ", recurrence_id", ", '" + id + "'"), "23514");
        recusado(transacao(d[0], d[1], ", occurrence_date", ", '2026-03-31'"), "23514");
        recusado(transacao(d[0], d[1], colunas, ", '" + UUID.randomUUID() + "', '2026-01-31'"), "23503");
    }

    @Test
    void deve_ter_o_indice_das_pendentes_e_o_do_grupo_de_transferencia() throws SQLException {
        // prova: G10 da M-0055 e o item do TODO · mata: sem o índice; índice das pendentes sem o filtro ou em outra
        // ordem
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'transactions'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(d -> assertThat(d).contains("(booked_at, id) WHERE", "'PENDING'", "deleted_at IS NULL"))
                .anySatisfy(d -> assertThat(d).contains("(transfer_group_id)"));
    }

    // ---- M-0064: bank_connections (V17) ------------------------------------------------------------------------

    private static final String CONEXAO = "insert into bank_connections (id, user_id, institution_id, provider, "
            + "provider_connection_ref, status, status_reason, created_at, updated_at, version) values "
            + "('%s', '%s', %s, '%s', %s, '%s', %s, now(), now(), 0)";

    private static String conexao(UUID dono, String instituicao, String provedor, String referencia, String estado,
            String motivo) {
        return CONEXAO.formatted(UUID.randomUUID(), dono, instituicao, provedor, referencia, estado, motivo);
    }

    private static UUID donoDeConexao() throws SQLException {
        UUID id = UUID.randomUUID();
        executar(usuario(id, "test-" + id + "@exemplo.com", "null"));
        return id;
    }

    @Test
    void deve_ter_as_colunas_da_ficha_quando_bank_connections_e_criada() throws SQLException {
        // prova: as colunas do DER e as da sincronização (Fase 3, 5.1) · mata: deixar as da sincronização para depois
        assertThat(colunas("bank_connections", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("user_id", "uuid NOT NULL"),
                Map.entry("institution_id", "uuid NULL"),
                Map.entry("provider", "text NOT NULL"),
                Map.entry("provider_connection_ref", "text NULL"),
                Map.entry("status", "text NOT NULL"),
                Map.entry("status_reason", "text NULL"),
                Map.entry("credentials_enc", "bytea NULL"),
                Map.entry("credentials_key_id", "text NULL"),
                Map.entry("consent_expires_at", "timestamp with time zone NULL"),
                Map.entry("last_synced_at", "timestamp with time zone NULL"),
                Map.entry("next_sync_at", "timestamp with time zone NULL"),
                Map.entry("sync_token", "uuid NULL"),
                Map.entry("sync_locked_until", "timestamp with time zone NULL"),
                Map.entry("sync_again", "boolean NOT NULL"),
                Map.entry("sync_requested_at", "timestamp with time zone NULL"),
                Map.entry("sync_failures", "integer NOT NULL"),
                Map.entry("sync_skipped_items", "integer NOT NULL"),
                Map.entry("created_at", "timestamp with time zone NOT NULL"),
                Map.entry("updated_at", "timestamp with time zone NOT NULL"),
                Map.entry("created_by", "uuid NULL"),
                Map.entry("version", "bigint NOT NULL"),
                Map.entry("deleted_at", "timestamp with time zone NULL")));
        assertThat(colunasDaChavePrimaria("bank_connections")).containsExactly("id");
    }

    @Test
    void deve_recusar_estado_provedor_motivo_e_pares_fora_da_forma() throws SQLException {
        // prova: os CHECK da conexão e as chaves estrangeiras · mata: estado livre; ERROR sem motivo; credencial sem
        // kid; vez sem prazo; contador negativo; conexão de usuário ou instituição que não existe
        UUID dono = donoDeConexao();
        for (String estado : List.of("PENDING", "ACTIVE", "EXPIRED", "REVOKED")) {
            executar(conexao(dono, "null", "test-outro", "null", estado, "null"));
        }
        executar(conexao(dono, "null", "simulado", "null", "ERROR", "'PROVIDER_UNAVAILABLE'"));

        recusado(conexao(dono, "null", "simulado", "null", "MANUAL", "null"), "23514");
        recusado(conexao(dono, "null", "AGGREGATOR", "null", "ACTIVE", "null"), "23514");
        recusado(conexao(dono, "null", "simulado", "null", "ERROR", "null"), "23514");
        recusado(conexao(dono, "null", "simulado", "null", "ACTIVE", "'texto livre do provedor'"), "23514");
        executar(conexao(dono, "null", "simulado", "'test-ref-checks'", "ACTIVE", "null"));
        String alterar = "update bank_connections set %s where provider_connection_ref = 'test-ref-checks'";
        recusado(alterar.formatted("credentials_enc = convert_to('test', 'UTF8')"), "23514");
        recusado(alterar.formatted("credentials_key_id = 'test-kid'"), "23514");
        recusado(alterar.formatted("sync_token = gen_random_uuid()"), "23514");
        recusado(alterar.formatted("sync_locked_until = now()"), "23514");
        recusado(alterar.formatted("sync_failures = -1"), "23514");
        recusado(alterar.formatted("sync_skipped_items = -1"), "23514");
        recusado(conexao(UUID.randomUUID(), "null", "simulado", "null", "ACTIVE", "null"), "23503");
        recusado(conexao(dono, "'" + UUID.randomUUID() + "'", "simulado", "null", "ACTIVE", "null"), "23503");
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.bank_connections'::regclass")).hasSize(2)
                .allSatisfy(l -> assertThat(l.get("confdeltype")).isEqualTo("r"));
    }

    @Test
    void deve_ter_uma_pendente_por_pessoa_provedor_e_instituicao_e_referencia_unica_por_provedor()
            throws SQLException {
        // prova: os dois únicos · mata: NULL tratado como diferente; índice sem o provedor, sem o WHERE do estado ou
        // que conta a excluída; referência única sem o provedor
        UUID dono = donoDeConexao();
        String nubank = "'019b76da-a800-7000-8000-000000000001'";
        for (String instituicao : List.of("null", nubank)) {
            executar(conexao(dono, instituicao, "simulado", "null", "PENDING", "null"));
            recusado(conexao(dono, instituicao, "simulado", "null", "PENDING", "null"), "23505");
            executar(conexao(dono, instituicao, "test-outro", "null", "PENDING", "null"));
            executar(conexao(donoDeConexao(), instituicao, "simulado", "null", "PENDING", "null"));
            executar(conexao(dono, instituicao, "simulado", "null", "ACTIVE", "null"));
            executar(conexao(dono, instituicao, "simulado", "null", "ACTIVE", "null"));
        }
        executar("update bank_connections set deleted_at = now() where user_id = '" + dono + "'");
        executar(conexao(dono, "null", "simulado", "null", "PENDING", "null"));

        executar(conexao(dono, "null", "simulado", "'test-ref-unica'", "ACTIVE", "null"));
        recusado(conexao(donoDeConexao(), "null", "simulado", "'test-ref-unica'", "ACTIVE", "null"), "23505");
        executar(conexao(dono, "null", "test-outro", "'test-ref-unica'", "ACTIVE", "null"));
    }

    @Test
    void deve_ter_os_indices_da_lista_das_chaves_e_do_polling() throws SQLException {
        // prova: lista por dono, FK da instituição e o polling · mata: lista sem índice; FK sem índice; índice do
        // next_sync_at sem o filtro de ACTIVE
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'bank_connections'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).contains("(user_id, created_at, id)"))
                .anySatisfy(def -> assertThat(def).contains("(institution_id)"))
                .anySatisfy(def -> assertThat(def).contains("(next_sync_at)").containsPattern("WHERE .*ACTIVE"))
                .anySatisfy(def -> assertThat(def).contains("(user_id, provider, institution_id) NULLS NOT DISTINCT"));
    }

    // ---- M-0068: webhook_events (V20) --------------------------------------------------------------------------

    private static final String AVISO = "insert into webhook_events (id, provider, external_event_id, "
            + "bank_connection_id, user_id, signed_at, received_at, payload, status, attempts, last_error) values "
            + "('%s', '%s', '%s', %s, %s, now(), now(), '{}'::jsonb, '%s', %d, %s)";

    private static String aviso(String provedor, String evento, String conexao, String dono, String estado,
            int tentativas, String erro) {
        return AVISO.formatted(UUID.randomUUID(), provedor, evento, conexao, dono, estado, tentativas, erro);
    }

    @Test
    void deve_ter_as_colunas_da_ficha_quando_webhook_events_e_criada() throws SQLException {
        // prova: o DER com a nota da D2 · mata: coluna de auditoria de linha; corpo cru guardado; user_id obrigatório
        assertThat(colunas("webhook_events", "")).isEqualTo(Map.ofEntries(
                Map.entry("id", "uuid NOT NULL"),
                Map.entry("provider", "text NOT NULL"),
                Map.entry("external_event_id", "text NOT NULL"),
                Map.entry("bank_connection_id", "uuid NULL"),
                Map.entry("user_id", "uuid NULL"),
                Map.entry("signed_at", "timestamp with time zone NOT NULL"),
                Map.entry("received_at", "timestamp with time zone NOT NULL"),
                Map.entry("payload", "jsonb NOT NULL"),
                Map.entry("status", "text NOT NULL"),
                Map.entry("attempts", "integer NOT NULL"),
                Map.entry("last_error", "text NULL")));
        assertThat(colunasDaChavePrimaria("webhook_events")).containsExactly("id");
    }

    @Test
    void deve_recusar_estado_contador_forma_e_vinculo_pela_metade_no_aviso() throws SQLException {
        // prova: os CHECK, o único por provedor e as FKs restrict · mata: estado livre; dono sem conexão (fora da
        // LGPD) ou o inverso; texto de exceção em last_error; único só pelo id do evento
        UUID dono = donoDeConexao();
        UUID conexao = UUID.randomUUID();
        executar(CONEXAO.formatted(conexao, dono, "null", "simulado", "null", "ACTIVE", "null"));
        String c = "'" + conexao + "'";
        String d = "'" + dono + "'";
        for (String estado : List.of("RECEIVED", "PUBLISHED", "PROCESSED", "FAILED", "IGNORED")) {
            executar(aviso("simulado", "test-evento-" + estado + conexao.toString().substring(0, 8), c, d, estado, 0,
                    "null"));
        }
        String evento = "test-unico-" + conexao;
        executar(aviso("simulado", evento, "null", "null", "RECEIVED", 0, "'java.lang.IllegalStateException'"));

        recusado(aviso("simulado", evento, "null", "null", "RECEIVED", 0, "null"), "23505");
        executar(aviso("test-outro", evento, "null", "null", "RECEIVED", 0, "null"));
        recusado(aviso("simulado", "test-a-" + conexao, "null", "null", "DEAD", 0, "null"), "23514");
        recusado(aviso("AGGREGATOR", "test-b-" + conexao, "null", "null", "RECEIVED", 0, "null"), "23514");
        recusado(aviso("simulado", "test com espaco", "null", "null", "RECEIVED", 0, "null"), "23514");
        recusado(aviso("simulado", "test-c-" + conexao, "null", "null", "RECEIVED", -1, "null"), "23514");
        recusado(aviso("simulado", "test-d-" + conexao, c, "null", "RECEIVED", 0, "null"), "23514");
        recusado(aviso("simulado", "test-e-" + conexao, "null", d, "RECEIVED", 0, "null"), "23514");
        recusado(aviso("simulado", "test-f-" + conexao, "null", "null", "FAILED", 5, "'falhou: corpo tal'"), "23514");
        recusado(aviso("simulado", "test-g-" + conexao, "'" + UUID.randomUUID() + "'", d, "RECEIVED", 0, "null"),
                "23503");
        assertThat(consulta("select confdeltype from pg_constraint where contype = 'f' "
                + "and conrelid = 'public.webhook_events'::regclass")).hasSize(2)
                .allSatisfy(l -> assertThat(l.get("confdeltype")).isEqualTo("r"));
    }

    @Test
    void deve_ter_os_indices_do_aviso() throws SQLException {
        // prova: os do ADR, o do expurgo e os das FKs · mata: expurgo ou exclusão de conexão varrendo a tabela
        assertThat(consulta("select indexdef from pg_indexes where schemaname = 'public' "
                + "and tablename = 'webhook_events'")).extracting(l -> l.get("indexdef"))
                .anySatisfy(def -> assertThat(def).contains("UNIQUE", "(provider, external_event_id)"))
                .anySatisfy(def -> assertThat(def).contains("(status, received_at)"))
                .anySatisfy(def -> assertThat(def).contains("(received_at)"))
                .anySatisfy(def -> assertThat(def).contains("(bank_connection_id)"))
                .anySatisfy(def -> assertThat(def).contains("(user_id)"));
    }
}
