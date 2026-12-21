package com.fintrack.users.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.users.application.port.out.PasswordHasher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * M-0006, o adaptador de hash de senha (ADR-0001 seção 1: Argon2id, m=19 MiB, t=2, p=1). O que a regra promete: o hash
 * é Argon2id de verdade, com os parâmetros do ADR no próprio texto PHC, sal novo a cada vez, e a senha não aparece nele.
 * O vetor fixo foi calculado FORA do código de produção, com o OpenSSL 3.5
 * ({@code openssl kdf -kdfopt iter:2 -kdfopt memcost:19456 -kdfopt lanes:1 ARGON2ID}), para provar que o adaptador
 * confere um Argon2id calculado por outra implementação (interoperabilidade; os parâmetros que o adaptador USA ao gerar
 * o hash são provados pelo texto PHC, já que a conferência lê os parâmetros do próprio hash).
 */
@Tag("seguranca")
class Argon2PasswordHasherTest {

    private static final Pattern PHC = Pattern.compile(
            "^\\$argon2id\\$v=19\\$m=19456,t=2,p=1\\$[A-Za-z0-9+/]{22}\\$[A-Za-z0-9+/]{43}$");

    /** OpenSSL: senha {@code test-senha-de-vetor-12345}, sal {@code 0123456789abcdef}, t=2, m=19456 KiB, p=1, 32 bytes. */
    private static final String SENHA_DO_VETOR = "test-senha-de-vetor-12345";
    private static final String HASH_DO_VETOR =
            "$argon2id$v=19$m=19456,t=2,p=1$MDEyMzQ1Njc4OWFiY2RlZg$+DEt5HfIrIEdblLUNGSJ0p/GCf0MgaceQIivebLB6cQ";

    private final PasswordHasher hasher = new Argon2PasswordHasher();

    @Test
    void deve_gerar_argon2id_com_os_parametros_do_adr_e_sal_e_hash_de_16_e_32_bytes_quando_calcula_o_hash() {
        // quando
        String hash = hasher.hash("test-senha-de-cadastro-12345");

        // então: m=19456 KiB (19 MiB), t=2, p=1, versão 19, sal de 16 bytes (22 caracteres), saída de 32 bytes (43)
        assertThat(hash).matches(PHC);
    }

    @Test
    void deve_nao_conter_a_senha_no_hash_quando_calcula_o_hash() {
        // quando
        String hash = hasher.hash("test-senha-de-cadastro-12345");

        // então
        assertThat(hash).doesNotContain("test-senha-de-cadastro-12345");
    }

    @Test
    void deve_gerar_hashes_diferentes_para_a_mesma_senha_quando_calcula_duas_vezes() {
        // quando: o sal é novo a cada chamada (senha repetida entre usuários não dá hash repetido)
        String primeiro = hasher.hash("test-senha-de-cadastro-12345");
        String segundo = hasher.hash("test-senha-de-cadastro-12345");

        // então
        assertThat(primeiro).isNotEqualTo(segundo);
        assertThat(hasher.matches("test-senha-de-cadastro-12345", primeiro)).isTrue();
        assertThat(hasher.matches("test-senha-de-cadastro-12345", segundo)).isTrue();
    }

    @Test
    void deve_aceitar_a_senha_certa_e_recusar_a_errada_quando_confere_contra_o_proprio_hash() {
        // dado
        String hash = hasher.hash("test-senha-de-cadastro-12345");

        // então
        assertThat(hasher.matches("test-senha-de-cadastro-12345", hash)).isTrue();
        assertThat(hasher.matches("test-senha-de-cadastro-12346", hash)).isFalse();
        assertThat(hasher.matches("", hash)).isFalse();
        assertThat(hasher.matches("TEST-SENHA-DE-CADASTRO-12345", hash)).isFalse();
    }

    @Test
    void deve_conferir_um_hash_calculado_por_outra_implementacao_quando_o_vetor_do_openssl_e_usado() {
        // então: parâmetros do ADR de verdade, não só no cabeçalho do texto
        assertThat(hasher.matches(SENHA_DO_VETOR, HASH_DO_VETOR)).isTrue();
        assertThat(hasher.matches(SENHA_DO_VETOR + "x", HASH_DO_VETOR)).isFalse();
    }

    @Test
    void deve_recusar_sem_lancar_quando_o_hash_guardado_nao_e_argon2() {
        // então: formato desconhecido é "não confere", nunca uma exceção que viraria 500 no login (M-0007)
        assertThat(hasher.matches("test-senha-de-cadastro-12345", "lixo")).isFalse();
        assertThat(hasher.matches("test-senha-de-cadastro-12345", "")).isFalse();
        assertThat(hasher.matches("test-senha-de-cadastro-12345",
                "$2a$12$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234")).isFalse();
    }

    @Test
    void deve_aceitar_senha_longa_com_acentos_sem_truncar_quando_calcula_o_hash() {
        // dado
        String longa = "test-" + "ação-".repeat(25) + "fim";

        // então: sem truncar (BCrypt corta em 72 bytes; o ADR escolheu Argon2id por isso)
        String hash = hasher.hash(longa);
        assertThat(hasher.matches(longa, hash)).isTrue();
        assertThat(hasher.matches(longa.substring(0, 72), hash)).isFalse();
    }
}
