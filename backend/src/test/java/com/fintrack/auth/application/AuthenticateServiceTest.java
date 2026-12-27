package com.fintrack.auth.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintrack.auth.application.port.in.AuthenticatedUser;
import com.fintrack.auth.application.port.out.AccessTokenVerifier;
import com.fintrack.auth.application.port.out.AccessTokensRevogados;
import com.fintrack.auth.application.port.out.CacheDeRevogados;
import com.fintrack.auth.application.port.out.VerifiedAccessToken;
import com.fintrack.users.application.port.in.FindActiveUser;
import com.fintrack.users.application.port.in.VerifiedUser;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** M-0029, quem é o dono do bearer: o token diz o id, o banco diz se ele vale e com quais papéis. */
@Tag("seguranca")
class AuthenticateServiceTest {

    private static final UUID ANA = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID JTI = UUID.fromString("0198a1b2-c3d4-7e5f-8a9b-ffffffffffff");
    private static final Instant EXPIRA = Instant.parse("2026-01-15T12:15:00Z");

    private final Map<UUID, VerifiedUser> ativos = new HashMap<>();
    private final List<UUID> leituras = new ArrayList<>();

    private final FindActiveUser usuarios = id -> {
        leituras.add(id);
        return Optional.ofNullable(ativos.get(id));
    };

    private final AccessTokenVerifier verificador = token -> "test-token-bom".equals(token)
            ? Optional.of(new VerifiedAccessToken(ANA, JTI, EXPIRA))
            : Optional.empty();

    private final Set<UUID> noRedis = new HashSet<>();
    private final Set<UUID> noPostgres = new HashSet<>();
    private final List<String> consultas = new ArrayList<>();

    private final CacheDeRevogados cache = new CacheDeRevogados() {
        @Override
        public void marcar(UUID jti, Instant expiraEm) {
            throw new AssertionError("autenticar não revoga");
        }

        @Override
        public boolean marcado(UUID jti) {
            consultas.add("redis");
            return noRedis.contains(jti);
        }
    };

    private final AccessTokensRevogados revogados = new AccessTokensRevogados() {
        @Override
        public boolean gravar(UUID jti, Instant expiraEm) {
            throw new AssertionError("autenticar não revoga");
        }

        @Override
        public boolean existe(UUID jti) {
            consultas.add("postgres");
            return noPostgres.contains(jti);
        }

        @Override
        public int apagarVencidos(Instant ate, int maximo) {
            throw new AssertionError("autenticar não expurga");
        }
    };

    private final AuthenticateService caso = new AuthenticateService(verificador, cache, revogados, usuarios);

    @Test
    void deve_devolver_o_id_do_token_e_os_papeis_do_banco_lendo_uma_vez_quando_o_token_vale() {
        // prova: uma leitura, papéis de agora · mata: papéis do token; duas leituras
        ativos.put(ANA, new VerifiedUser(ANA, List.of("ADMIN", "USER"), "test-carimbo"));

        Optional<AuthenticatedUser> quem = caso.authenticate("test-token-bom");

        assertThat(quem).contains(new AuthenticatedUser(ANA, List.of("ADMIN", "USER"), JTI, EXPIRA));
        assertThat(leituras).containsExactly(ANA);
    }

    @Test
    void deve_recusar_sem_ler_o_banco_quando_o_token_nao_vale() {
        // prova: token forjado não gera consulta · mata: ler o usuário antes de conferir o token
        ativos.put(ANA, new VerifiedUser(ANA, List.of("USER"), "test-carimbo"));

        assertThat(caso.authenticate("test-token-ruim")).isEmpty();
        assertThat(leituras).isEmpty();
        assertThat(consultas).isEmpty();
    }

    @Test
    void deve_recusar_quando_o_usuario_nao_esta_ativo() {
        // prova: bloqueado ou excluído não entra · mata: aceitar o token sem olhar o usuário
        assertThat(caso.authenticate("test-token-bom")).isEmpty();
        assertThat(leituras).containsExactly(ANA);
    }

    @Test
    void deve_reler_o_usuario_a_cada_pedido_quando_o_mesmo_token_volta() {
        // prova: sem cache · mata: guardar o resultado por token ou por usuário
        ativos.put(ANA, new VerifiedUser(ANA, List.of("USER"), "test-carimbo"));
        assertThat(caso.authenticate("test-token-bom")).isPresent();
        ativos.remove(ANA);

        assertThat(caso.authenticate("test-token-bom")).isEmpty();
        assertThat(leituras).containsExactly(ANA, ANA);
    }

    @Test
    void deve_recusar_sem_ir_ao_banco_quando_o_redis_diz_que_o_token_foi_revogado() {
        // prova: M3, a resposta positiva do Redis basta (vale até com o Postgres fora) · mata: consultar o Postgres
        // antes do Redis; ler o usuário antes da revogação
        ativos.put(ANA, new VerifiedUser(ANA, List.of("USER"), "test-carimbo"));
        noRedis.add(JTI);

        assertThat(caso.authenticate("test-token-bom")).isEmpty();
        assertThat(consultas).containsExactly("redis");
        assertThat(leituras).isEmpty();
    }

    @Test
    void deve_confirmar_no_postgres_quando_o_redis_diz_que_nao_esta() {
        // prova: Redis vazio, reiniciado ou que perdeu a gravação não ressuscita o token · mata: confiar no «não está»
        ativos.put(ANA, new VerifiedUser(ANA, List.of("USER"), "test-carimbo"));
        noPostgres.add(JTI);

        assertThat(caso.authenticate("test-token-bom")).isEmpty();
        assertThat(consultas).containsExactly("redis", "postgres");
        assertThat(leituras).isEmpty();
    }
}
