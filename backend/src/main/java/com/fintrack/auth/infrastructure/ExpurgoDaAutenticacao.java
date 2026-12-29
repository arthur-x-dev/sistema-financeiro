package com.fintrack.auth.infrastructure;

import com.fintrack.auth.application.port.out.DadosDeAutenticacao;
import com.fintrack.auth.application.port.out.RastrosDeTentativas;
import com.fintrack.users.domain.event.AccountPurging;
import org.springframework.context.event.EventListener;

/**
 * O que {@code auth} apaga de uma conta expurgada, na thread e na transação de quem publica. O banco vem antes do Redis: se
 * o Redis falhar, a transação desfaz o banco e a conta é tentada de novo.
 */
public class ExpurgoDaAutenticacao {

    private final DadosDeAutenticacao dados;
    private final RastrosDeTentativas rastros;

    ExpurgoDaAutenticacao(DadosDeAutenticacao dados, RastrosDeTentativas rastros) {
        this.dados = dados;
        this.rastros = rastros;
    }

    @EventListener
    public void aoExpurgar(AccountPurging evento) {
        dados.apagar(evento.userId());
        if (evento.email() != null) {
            rastros.esquecer(evento.email());
        }
    }
}
