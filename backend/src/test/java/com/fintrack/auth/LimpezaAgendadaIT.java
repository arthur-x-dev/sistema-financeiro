package com.fintrack.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.testsupport.Awaits;
import com.fintrack.testsupport.BancoProprio;
import com.fintrack.testsupport.ChavesDeTeste;
import com.fintrack.testsupport.RelogioDeTeste;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * M-0009: o agendamento está ligado. Na suíte o cron é {@code -} (desligado); só aqui ele roda, num banco próprio, para
 * não apagar nada de outro teste.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", ChavesDeTeste.PROPRIEDADE_AUDITORIA_IP_HMAC,
            "fintrack.limpeza.cron=*/1 * * * * *"})
@ActiveProfiles("test")
@Import(RelogioDeTeste.class)
@DirtiesContext
class LimpezaAgendadaIT {

    private static PGSimpleDataSource banco;

    @DynamicPropertySource
    static void bancoProprio(DynamicPropertyRegistry registro) {
        banco = BancoProprio.registrar(registro);
    }

    @Test
    void deve_expurgar_sozinho_quando_o_cron_da_configuracao_dispara() {
        // prova: @EnableScheduling ligado e o cron vem da propriedade · mata: job que ninguém chama; cron fixo no código
        JdbcTemplate jdbc = new JdbcTemplate(banco);
        jdbc.update("insert into revoked_access_tokens (jti, expires_at) values (gen_random_uuid(), '1990-01-01Z')");

        Awaits.PADRAO.until(() -> {
            // o disparo da partida pode ter passado antes do insert e segura o lock por um minuto: solta a cada olhada
            jdbc.update("update shedlock set lock_until = '1990-01-01Z' where name = 'limpeza-de-tokens'");
            return jdbc.queryForObject("select count(*) from revoked_access_tokens", Integer.class) == 0;
        });
        assertThat(jdbc.queryForObject("select count(*) from shedlock where name = 'limpeza-de-tokens'",
                Integer.class)).isEqualTo(1);
    }
}
