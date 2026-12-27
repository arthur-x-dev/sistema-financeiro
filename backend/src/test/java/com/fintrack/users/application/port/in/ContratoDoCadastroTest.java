package com.fintrack.users.application.port.in;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.users.domain.event.UserRegistered;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M-0006, as fronteiras do módulo {@code users} que o {@code auth} enxerga (R4 do ArchUnit): o comando, o resultado, o
 * evento. O que a regra promete: senha nunca no texto do comando (vai a log por engano), e o evento não leva dado
 * pessoal (e-mail, nome, senha), só o id do usuário e o instante.
 */
@Tag("seguranca")
@Tag("lgpd")
class ContratoDoCadastroTest {

    @Test
    void deve_ter_as_tres_finalidades_do_adr_em_ordem_quando_o_enum_e_lido() {
        // M-0013 (o teste antigo exigia só as duas do cadastro e dizia que BANK_SHARING entraria aqui): o cadastro segue
        // aceitando só TERMS e DATA_PROCESSING, e quem prova é o ConsentimentosObrigatoriosValidatorTest. A ordem é a do GET
        assertThat(Arrays.stream(ConsentPurpose.values()).map(Enum::name))
                .containsExactly("TERMS", "DATA_PROCESSING", "BANK_SHARING");
    }

    @Test
    void deve_manter_a_senha_fora_do_texto_do_comando_quando_ele_vira_string() {
        // dado
        RegisterUserCommand comando = new RegisterUserCommand("test-ana@exemplo.com", "test-senha-de-cadastro-12345",
                "Teste Ana", Set.of(ConsentPurpose.TERMS, ConsentPurpose.DATA_PROCESSING), "203.0.113.9");

        // então: log, mensagem de exceção e depurador usam toString
        assertThat(comando.toString()).doesNotContain("test-senha-de-cadastro-12345");
        assertThat(comando.password()).isEqualTo("test-senha-de-cadastro-12345");
    }

    @Test
    void deve_levar_so_o_id_e_o_instante_quando_o_evento_user_registered_e_lido() {
        // quando
        List<String> componentes = Arrays.stream(UserRegistered.class.getRecordComponents())
                .map(RecordComponent::getName).toList();

        // então: nenhum dado pessoal viaja num evento (ele pode ir ao outbox e a log)
        assertThat(componentes).containsExactly("userId", "occurredAt");
        UserRegistered evento = new UserRegistered(UUID.randomUUID(), Instant.parse("2026-01-15T12:00:00Z"));
        assertThat(evento.occurredAt()).isEqualTo(Instant.parse("2026-01-15T12:00:00Z"));
    }

    @Test
    void deve_levar_so_id_email_nome_e_papeis_quando_o_resultado_e_lido() {
        // então
        assertThat(Arrays.stream(RegisteredUser.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("id", "email", "displayName", "roles");
    }
}
