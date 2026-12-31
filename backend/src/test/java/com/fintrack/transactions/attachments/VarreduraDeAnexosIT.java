package com.fintrack.transactions.attachments;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.IntegrationTest;
import com.fintrack.transactions.infrastructure.attachments.VarreduraDeAnexos;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

/** M-0075: quem a consulta real considera expurgado. */
@IntegrationTest
@Tag("lgpd")
class VarreduraDeAnexosIT {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    VarreduraDeAnexos varredura;

    @Value("${fintrack.attachments.dir:target/anexos}")
    String raiz;

    private Path arquivo(UUID dono) throws IOException {
        Path pasta = Files.createDirectories(Path.of(raiz, dono.toString()));
        return Files.writeString(pasta.resolve(UUID.randomUUID().toString()), "test-comprovante");
    }

    private void usuario(UUID id, String status) {
        jdbc.update("insert into users (id, email, password_hash, display_name, roles, status, locale, timezone, "
                + "created_at, updated_at, version, deleted_at) values (?, ?, 'test-hash', 'Teste', array['USER'], ?, "
                + "'pt-BR', 'America/Sao_Paulo', now(), now(), 0, case when ? = 'ACTIVE' then null else now() end)",
                id, "test-" + id + "@exemplo.com", status, status);
    }

    private void trilha(UUID id, String acao, String entidade) {
        jdbc.update("insert into audit_log (actor_user_id, action, entity_type, entity_id, occurred_at, details) "
                + "values (null, ?, ?, ?, now(), '{}')", acao, entidade, id);
    }

    // prova: apaga só com a prova do expurgo na trilha e sem a linha em users · mata: «não está em users» sozinho (banco
    // vazio ou trocado apagaria tudo); esquecer o action ou o entity_type; confiar só na trilha; carência como expurgada
    @Test
    void deve_apagar_so_a_pasta_de_conta_com_expurgo_registrado_e_sem_usuario() throws IOException {
        UUID expurgada = UUID.randomUUID();
        UUID ativa = UUID.randomUUID();
        UUID emCarencia = UUID.randomUUID();
        UUID comTrilhaMasViva = UUID.randomUUID();
        UUID desconhecida = UUID.randomUUID();
        UUID soPedida = UUID.randomUUID();
        UUID outraEntidade = UUID.randomUUID();
        trilha(expurgada, "ACCOUNT_PURGED", "user");
        usuario(ativa, "ACTIVE");
        usuario(emCarencia, "PENDING_DELETION");
        trilha(emCarencia, "ACCOUNT_DELETION_REQUESTED", "user");
        usuario(comTrilhaMasViva, "ACTIVE");
        trilha(comTrilhaMasViva, "ACCOUNT_PURGED", "user");
        trilha(soPedida, "ACCOUNT_DELETION_REQUESTED", "user");
        trilha(outraEntidade, "ACCOUNT_PURGED", "account");
        Path apagado = arquivo(expurgada);
        Path[] mantidos = {arquivo(ativa), arquivo(emCarencia), arquivo(comTrilhaMasViva), arquivo(desconhecida),
            arquivo(soPedida), arquivo(outraEntidade)};

        varredura.varrer();

        assertThat(apagado.getParent()).doesNotExist();
        for (Path mantido : mantidos) {
            assertThat(mantido).exists();
        }
        // repetir não falha, e o lock foi solto
        arquivo(expurgada);
        varredura.varrer();
        assertThat(apagado.getParent()).doesNotExist();
    }
}
