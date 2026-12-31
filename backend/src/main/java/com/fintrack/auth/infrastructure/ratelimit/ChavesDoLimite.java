package com.fintrack.auth.infrastructure.ratelimit;

import com.fintrack.auth.application.port.out.Cota;
import com.fintrack.shared.audit.IpHmac;
import java.util.HexFormat;

/**
 * As chaves do Redis, sem e-mail nem IP em claro (LGPD): HMAC com a chave da trilha. O prefixo dentro do HMAC faz a
 * chave do IP não bater com o {@code ip_hash} da auditoria.
 */
final class ChavesDoLimite {

    private final IpHmac hmac;

    ChavesDoLimite(IpHmac hmac) {
        this.hmac = hmac;
    }

    String doEmail(String email) {
        return "fintrack:bloqueio:" + hex("bloqueio-email:" + normalizar(email));
    }

    /** O teto entra na chave: mudar a configuração começa um balde novo, em vez de herdar o antigo. */
    String daCota(Cota cota, int teto, String chave) {
        String dominio = cota == Cota.ESQUECI_POR_EMAIL ? "limite-email:" : "limite-ip:";
        return "fintrack:limite:" + cota + ":" + teto + ":" + hex(dominio + canonica(cota, chave));
    }

    String dasRecusas(int teto, String ip) {
        return "fintrack:limite:RECUSAS_DO_WEBHOOK:" + teto + ":" + hex("limite-ip:" + ip);
    }

    /** O e-mail conta igual em qualquer caixa; o IP fica como veio. */
    static String canonica(Cota cota, String chave) {
        return cota == Cota.ESQUECI_POR_EMAIL ? normalizar(chave) : chave;
    }

    /**
     * A caixa como o {@code citext} do Postgres a vê, ponto de código a ponto de código. {@code String.toLowerCase}
     * não serve: leva {@code İ} a dois caracteres, e a mesma conta ganharia tentativas novas por outra grafia.
     */
    static String normalizar(String email) {
        return email.codePoints().map(Character::toLowerCase)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    private String hex(String texto) {
        return HexFormat.of().formatHex(hmac.de(texto));
    }
}
