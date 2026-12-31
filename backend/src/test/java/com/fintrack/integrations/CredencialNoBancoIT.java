package com.fintrack.integrations;

import static com.fintrack.integrations.Conexoes.consentida;
import static com.fintrack.integrations.Conexoes.iniciar;
import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.integrations.Conexoes.Sessao;
import com.fintrack.integrations.domain.port.ConnectionCredential;
import com.fintrack.integrations.domain.port.CredentialCipher;
import com.fintrack.integrations.domain.port.EncryptedCredential;
import com.fintrack.testsupport.ApiClient;
import com.fintrack.testsupport.E2ETest;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0064: nem a credencial nem o handoff aparecem em coluna nenhuma do banco. */
@E2ETest
@Tag("seguranca")
class CredencialNoBancoIT extends ComAgregador {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    CredentialCipher cofre;

    @Test
    void deve_guardar_a_credencial_so_cifrada_e_o_handoff_em_lugar_nenhum(ApiClient api) {
        // prova: varre todas as tabelas, em texto e em hexadecimal · mata: credencial em claro em qualquer coluna;
        // handoff no banco, na trilha ou no outbox; cifrar com outro id (não abriria com o da conexão)
        Sessao s = consentida(api);
        String id = iniciar(api, s, NUBANK).jsonPath().getString("id");
        String credencial = "test-credencial-" + id;
        List<String> proibidos = List.of(credencial, hex(credencial), "test-handoff-" + id, hex("test-handoff-" + id));

        List<String> tabelas = jdbc.queryForList("select table_name from information_schema.tables "
                + "where table_schema = 'public' and table_type = 'BASE TABLE'", String.class);
        assertThat(tabelas).contains("bank_connections", "audit_log", "outbox_events");
        for (String tabela : tabelas) {
            List<String> linhas = jdbc.queryForList(
                    "select row_to_json(t)::text from \"" + tabela + "\" t", String.class);
            assertThat(String.join("\n", linhas)).as(tabela).doesNotContain(proibidos.toArray(String[]::new));
        }

        EncryptedCredential gravada = jdbc.queryForObject(
                "select credentials_key_id, credentials_enc from bank_connections where id = cast(? as uuid)",
                (rs, n) -> new EncryptedCredential(rs.getString(1), rs.getBytes(2)), id);
        assertThat(cofre.decrypt(UUID.fromString(id), gravada)).isEqualTo(new ConnectionCredential(credencial));
    }

    private static String hex(String texto) {
        return HexFormat.of().formatHex(texto.getBytes(StandardCharsets.UTF_8));
    }
}
