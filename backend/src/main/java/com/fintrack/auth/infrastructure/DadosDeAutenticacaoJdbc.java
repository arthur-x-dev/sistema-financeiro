package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.DadosDeAutenticacao;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Apaga por JDBC os tokens de uma conta, na transação de quem chama. */
class DadosDeAutenticacaoJdbc implements DadosDeAutenticacao {

    // num comando só, por causa da FK parent_id
    private static final String APAGA_SESSOES = "delete from refresh_tokens where user_id = ?";

    private static final String APAGA_LINKS = "delete from password_reset_tokens where user_id = ?";

    private final JdbcTemplate jdbc;

    DadosDeAutenticacaoJdbc(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void apagar(UUID usuario) {
        jdbc.update(APAGA_SESSOES, usuario);
        jdbc.update(APAGA_LINKS, usuario);
    }
}
