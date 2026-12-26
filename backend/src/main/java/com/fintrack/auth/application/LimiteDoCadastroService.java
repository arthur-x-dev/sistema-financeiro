package com.fintrack.auth.application;

import com.fintrack.auth.application.port.in.LimiteDoCadastro;
import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.auth.application.port.out.LimiteDeTaxa;
import com.fintrack.shared.problem.LimiteExcedidoException;
import java.util.Objects;

/** Freia a criação de contas em massa e a enumeração pelo 409 do cadastro. */
public final class LimiteDoCadastroService implements LimiteDoCadastro {

    private final LimiteDeTaxa limite;

    public LimiteDoCadastroService(LimiteDeTaxa limite) {
        this.limite = Objects.requireNonNull(limite);
    }

    @Override
    public void exigir(String ip) {
        limite.consumir(Cota.CADASTRO_POR_IP, ip).ifPresent(espera -> {
            throw new LimiteExcedidoException(espera);
        });
    }
}
