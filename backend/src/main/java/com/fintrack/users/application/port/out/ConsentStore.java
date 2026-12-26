package com.fintrack.users.application.port.out;

import com.fintrack.users.application.port.in.Consent;
import com.fintrack.users.application.port.in.ConsentPurpose;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Porta de saída dos consentimentos, na transação de quem chama. Nenhuma linha é apagada nem reescrita. */
public interface ConsentStore {

    /** Serializa as mudanças dessa finalidade desse usuário até o fim da transação. */
    void travar(UUID usuario, ConsentPurpose finalidade);

    Optional<Consent> buscarVigente(UUID usuario, ConsentPurpose finalidade);

    void inserir(UUID usuario, Consent consentimento);

    /** Marca o fim da validade; não faz nada se a linha já estava encerrada. */
    void encerrar(UUID id, Instant quando);

    /** Um por finalidade já concedida: o vigente ou, sem ele, o encerrado por último. */
    List<Consent> ultimos(UUID usuario);
}
