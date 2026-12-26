package com.fintrack.users.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.users.application.port.in.UserProfile;
import com.fintrack.users.application.port.in.VerifiedUser;
import com.fintrack.users.application.port.in.VerifyCredentials;
import com.fintrack.users.application.port.out.PasswordHasher;
import com.fintrack.users.application.port.out.UserStore;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0012, o SQL de {@code users} direto na porta: os filtros, o lock otimista e o carimbo da credencial. */
@IntegrationTest
@Tag("seguranca")
class PerfilNaPortaIT {

    private static final Instant QUANDO = Instant.parse("2026-03-04T05:06:07Z");
    private static final String SENHA = "test-senha-de-porta-12345";

    @Autowired
    UserStore usuarios;

    @Autowired
    VerifyCredentials credenciais;

    @Autowired
    PasswordHasher hasher;

    @Autowired
    JdbcTemplate jdbc;

    private record Conta(UUID id, String email) {
    }

    private Conta nova() {
        UUID id = UUID.randomUUID();
        String email = "test-" + id + "@exemplo.com";
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version) values (?, ?, ?, 'Teste Ana', array['USER'], 'ACTIVE', 'pt-BR', "
                + "'America/Sao_Paulo', now(), now(), 3)", id, email, hasher.hash(SENHA));
        return new Conta(id, email);
    }

    private Map<String, Object> linha(UUID id) {
        Map<String, Object> linha = jdbc.queryForMap("select * from users where id = ?", id);
        // java.sql.Array só é igual a si mesmo, e o toString() dele muda quando o driver passa a ler em binário:
        // o texto tem de vir do servidor
        linha.put("roles", jdbc.queryForObject("select roles::text from users where id = ?", String.class, id));
        return linha;
    }

    @Test
    void deve_gravar_so_o_que_veio_subindo_a_versao_em_um_quando_ela_confere() {
        // prova: nulo mantém, versão +1, updated_at da chamada · mata: gravar null; sem version+1; now() do banco; sem
        // where id (a outra conta muda)
        Conta a = nova();
        Conta outra = nova();
        Map<String, Object> intacta = linha(outra.id());

        UserProfile r = usuarios.atualizarPerfil(a.id(), 3, "Teste Nova", null, "America/Recife", QUANDO)
                .orElseThrow();

        assertThat(r).isEqualTo(new UserProfile(a.id(), a.email(), "Teste Nova", r.roles(), "pt-BR",
                "America/Recife", 4));
        Map<String, Object> l = linha(a.id());
        assertThat(l.get("display_name")).isEqualTo("Teste Nova");
        assertThat(l.get("locale")).isEqualTo("pt-BR");
        assertThat(l.get("timezone")).isEqualTo("America/Recife");
        assertThat(l.get("version")).isEqualTo(4L);
        assertThat(((Timestamp) l.get("updated_at")).toInstant()).isEqualTo(QUANDO);
        assertThat(usuarios.buscarPerfil(a.id())).contains(r);
        assertThat(linha(outra.id())).isEqualTo(intacta);
    }

    @Test
    void deve_manter_nome_e_idioma_quando_so_o_fuso_vem() {
        // prova (emenda): o nome ausente não é sobrescrito · mata: coalesce do nome ou do idioma com outro valor no
        // lugar da coluna
        Conta a = nova();
        jdbc.update("update users set locale = 'en-US' where id = ?", a.id());

        UserProfile r = usuarios.atualizarPerfil(a.id(), 3, null, null, "America/Recife", QUANDO).orElseThrow();

        assertThat(r).isEqualTo(
                new UserProfile(a.id(), a.email(), "Teste Ana", r.roles(), "en-US", "America/Recife", 4));
        assertThat(linha(a.id())).containsEntry("display_name", "Teste Ana").containsEntry("locale", "en-US")
                .containsEntry("timezone", "America/Recife");
    }

    @ParameterizedTest
    @ValueSource(longs = {2, 4})
    void deve_nao_gravar_quando_a_versao_e_outra(long versao) {
        // prova: fronteira do lock, para baixo e para cima · mata: version >= ou <=
        Conta a = nova();
        Map<String, Object> antes = linha(a.id());

        assertThat(usuarios.atualizarPerfil(a.id(), versao, "Teste Nova", null, null, QUANDO)).isEmpty();
        assertThat(linha(a.id())).isEqualTo(antes);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status = 'LOCKED'", "status = 'PENDING_DELETION'", "deleted_at = now()"})
    void deve_nao_gravar_nada_de_conta_que_nao_vale(String mudanca) {
        // prova: os três UPDATE/SELECT filtram por si · mata: sem status ou sem deleted_at em qualquer um
        Conta a = nova();
        String carimbo = credenciais.verify(a.email(), SENHA).orElseThrow().carimbo();
        jdbc.update("update users set " + mudanca + " where id = ?", a.id());
        Map<String, Object> antes = linha(a.id());

        assertThat(usuarios.atualizarPerfil(a.id(), 3, "Teste Nova", null, null, QUANDO)).isEmpty();
        assertThat(usuarios.buscarCredencial(a.id())).isEmpty();
        assertThat(usuarios.trocarSenhaSeInalterada(a.id(), carimbo, "test-hash-novo", QUANDO)).isFalse();
        assertThat(linha(a.id())).isEqualTo(antes);
    }

    @Test
    void deve_trocar_a_senha_so_com_o_carimbo_atual_e_so_daquele_usuario() {
        // prova: troca condicional · mata: sem a condição do carimbo; sem o where id
        Conta a = nova();
        Conta outra = nova();
        String carimbo = usuarios.buscarCredencial(a.id()).orElseThrow().carimbo();
        Object hashDaOutra = linha(outra.id()).get("password_hash");

        assertThat(usuarios.trocarSenhaSeInalterada(a.id(), "test-carimbo-velho", "test-hash-novo", QUANDO)).isFalse();
        assertThat(usuarios.trocarSenhaSeInalterada(outra.id(), carimbo, "test-hash-novo", QUANDO)).isFalse();
        assertThat(usuarios.trocarSenhaSeInalterada(a.id(), carimbo, "test-hash-novo", QUANDO)).isTrue();

        assertThat(linha(a.id()).get("password_hash")).isEqualTo("test-hash-novo");
        assertThat(linha(a.id()).get("version")).isEqualTo(4L);
        assertThat(((Timestamp) linha(a.id()).get("updated_at")).toInstant()).isEqualTo(QUANDO);
        assertThat(linha(outra.id()).get("password_hash")).isEqualTo(hashDaOutra);
        assertThat(usuarios.trocarSenhaSeInalterada(a.id(), carimbo, "test-hash-3", QUANDO)).isFalse();
    }

    @Test
    void deve_manter_a_credencial_valida_quando_o_perfil_muda_no_meio_do_login() {
        // prova: editar o perfil não dá 401 a quem está entrando · mata: stillValid comparando users.version
        Conta a = nova();
        VerifiedUser conferido = credenciais.verify(a.email(), SENHA).orElseThrow();

        usuarios.atualizarPerfil(a.id(), 3, "Teste Nova", null, null, QUANDO).orElseThrow();
        jdbc.update("update users set version = version + 1 where id = ?", a.id());

        assertThat(credenciais.stillValid(conferido)).isTrue();
    }

    @Test
    void deve_invalidar_a_credencial_quando_a_senha_muda_no_meio_do_login() {
        // prova: a proteção da M-0011 fica, mesmo trocando pela mesma senha e sem subir a versão · mata: stillValid fixo
        // em true; carimbo que não muda com o hash
        Conta a = nova();
        VerifiedUser conferido = credenciais.verify(a.email(), SENHA).orElseThrow();
        assertThat(conferido.carimbo()).isNotBlank().doesNotContain("argon2")
                .isNotEqualTo(linha(a.id()).get("password_hash"));
        assertThat(usuarios.buscarCredencial(a.id()).orElseThrow().carimbo()).isEqualTo(conferido.carimbo());

        jdbc.update("update users set password_hash = ? where id = ?", hasher.hash(SENHA), a.id());

        assertThat(credenciais.stillValid(conferido)).isFalse();
    }
}
