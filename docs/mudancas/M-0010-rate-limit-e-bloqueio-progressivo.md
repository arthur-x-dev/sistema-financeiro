---
id: M-0010
titulo: Limitar as tentativas de login e cadastro e bloquear o e-mail de forma progressiva (429 com Retry-After)
origem: docs/fases/fase-1.md, seção «M-0010»; D6 aprovada em 2026-12-20; gate da M-0007 (entra antes da M-0008); ADR-0001 (seções 1 e 2); ADR-0002 (4.2, 4.4, M3, M12); aval geral do Arthur em 2026-12-25 para a opção recomendada nas decisões de gate
status: fechada
expectativa_commit: 4a22d72
ultimo_commit: edf580d
arquivos:
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/messages*.properties
  - backend/pom.xml
  - docker-compose.yml
  - .env.example
  - README.md
  - docs/artifacts/api.yml
fora_do_escopo:
  - "`forgot` (3/h por e-mail, 10/h por IP): é da M-0011, junto com a rota."
  - "IP do cliente por `X-Forwarded-For` e proxy interno: M-0021 (ADR-0003 item 20). Aqui o IP é só o `remoteAddr`."
  - "Refresh (M-0008), logout e revogação (M-0009), rotas autenticadas (M-0029)."
  - "`users.status = LOCKED`: continua só administrativo; o bloqueio desta ficha não toca o banco (nenhuma migration)."
  - "`shared/**`, `security/**`, `users/**`: a exceção 429, o manipulador, o `Retry-After` e a exposição dele no CORS já existem (M-0004); o HMAC é o `IpHmac` como está."
  - "`application-{dev,test,prod,openapi}.yml`, `Taskfile.yml`, `.github/**`, `docker/**`: nada muda."
  - "`docs/security.md` (M-0017); `docker-compose.e2e.yml` com tetos altos (M-0021, ADR-0002 M12)."
  - "Saúde do Actuator com o Redis fora (ver «Riscos declarados»)."
testes:
  - backend/src/test/java/com/fintrack/auth/application/LoginServiceTest.java
  - backend/src/test/java/com/fintrack/auth/api/LoginWebTest.java
  - backend/src/test/java/com/fintrack/auth/api/CadastroWebTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/AuthConfigTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/BloqueioDeLoginContrato.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/BloqueioEmMemoriaTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/BloqueioNoRedisIT.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/BloqueioComReservaTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/LimiteDeTaxaContrato.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/LimiteDeTaxaEmMemoriaTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/LimiteDeTaxaNoRedisIT.java
  - backend/src/test/java/com/fintrack/auth/LimiteDeLoginE2E.java
  - backend/src/test/java/com/fintrack/auth/LimitePorIpE2E.java
  - backend/src/test/java/com/fintrack/auth/LimiteComRedisForaIT.java
  - backend/src/test/java/com/fintrack/auth/ConfiguracaoDeLimiteInvalidaIT.java
  - backend/src/test/java/com/fintrack/build/LimiteConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/architecture/LimiteDeTaxaArquiteturaTest.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/testsupport/LimitesDeTaxaNoAmbiente.java
  - backend/src/test/java/com/fintrack/testsupport/RedisAtrasDoProxy.java
  - backend/src/test/resources/META-INF/spring.factories
  - tests/smoke/smoke.sh
artefatos:
  - docs/artifacts/api.yml
regras: [2, 4]
---

## O quê

Login e cadastro passam a ter limite. Depois de 5 senhas erradas no mesmo e-mail, o login dele responde 429
`rate-limited` com `Retry-After` por 1 minuto, inclusive para a senha certa; cada nova falha dobra o bloqueio, até 15
minutos, e o login certo zera. O e-mail que não existe se comporta igual. Cada IP tem no máximo 30 logins por minuto e
10 cadastros por hora. Com o Redis fora, os limites continuam valendo na memória da instância, contados numa métrica,
sem 500 nem espera longa.

## Por quê

Desde a M-0007 o login aceita tentativas sem fim, e desde a M-0006 o cadastro responde 409 para e-mail usado sem freio
nenhum (P8 da M-0006, `TODO.md`). ADR-0001 (risco «força bruta no login / enumeração de e-mail») e D6.

## Como

### Portas e nomes que os testes usam

`auth.application.port.out`:

- `enum Cota { LOGIN_POR_IP, CADASTRO_POR_IP }`
- `interface LimiteDeTaxa { Optional<Duration> consumir(Cota cota, String ip); }` (vazio: passou; presente: quanto esperar)
- `interface BloqueioDeLogin { Reserva reservar(String email); void liberar(String email); }`
- `record Reserva(Duration espera, boolean bloqueiaSeFalhar)` com `boolean permitida()` (`espera` zero)

`auth.application.port.in`: `interface LimiteDoCadastro { void exigir(String ip); }` (lança
`LimiteExcedidoException`). O `CadastroController` a recebe e a chama depois da validação e antes do `RegisterUser`.

`LoginService` passa a ter o construtor `(VerifyCredentials, RefreshTokenStore, AccessTokenIssuer, TrilhaDeAuditoria,
Clock, TransactionOperations, LimiteDeTaxa, BloqueioDeLogin)`, e `AuthConfig.ComBanco.login(...)` os mesmos dois
parâmetros no fim.

`auth.infrastructure.ratelimit` (a reserva em memória): `BloqueioEmMemoria(Clock, int maxChaves)` e
`LimiteDeTaxaEmMemoria(Clock, int loginPorMinuto, int cadastroPorHora, int maxChaves)`, as duas com `int chaves()`
visível no pacote. O resto (classes sobre o Redis, script, composição, fiação) é do implementador; os testes pegam os
beans `LimiteDeTaxa` e `BloqueioDeLogin` do contexto.

### Ordem no login

1. limite do IP (`LOGIN_POR_IP`); estourou: 429, sem tocar no e-mail;
2. `reservar(email)`: atômico, conta a tentativa como falha **antes** do Argon2; bloqueado: 429, sem conferir a senha;
3. `VerifyCredentials` (como hoje, hash mesmo sem usuário);
4. recusa: `LOGIN_FAILED` e, se `bloqueiaSeFalhar`, também `LOGIN_BLOCKED` (entidade `user`, ator e id nulos, IP, sem
   e-mail), fora de transação; sucesso: `liberar(email)` e a sessão de hoje.

Pedido inválido (400) não gasta limite nenhum, no login e no cadastro. No cadastro, 201, 403 e 409 gastam.

### O bloqueio progressivo

- conta por e-mail cada tentativa **permitida** desde o último sucesso; a 1ª a 4ª não bloqueiam;
- a 5ª bloqueia por 1 min (a resposta dela ainda é 401; a 6ª é que recebe 429); depois que o bloqueio vence, **uma**
  tentativa passa e, se falhar, bloqueia pelo dobro: 1, 2, 4, 8, 15, 15…;
- tentativa recusada (429) não conta, não estica nem renova nada;
- a contagem e o degrau vivem 24 h depois da última tentativa permitida e então somem; o sucesso apaga os dois na hora;
- o tempo é o do `Clock` da aplicação (R9), não o do Redis; o TTL do Redis só recolhe o lixo (24 h).

### O limite por IP

Bucket4j (`com.bucket4j:bucket4j_jdk17-core` e `bucket4j_jdk17-lettuce`, 8.23.0, versão em `<bucket4j.version>`), balde
de fichas com reposição contínua (*greedy*): 30 por minuto (uma a cada 2 s) e 10 por hora (uma a cada 6 min), pelo
relógio do `Clock`. Recusa não gasta ficha. Lettuce do Boot 4.2.1 é o 7.8.0; o Bucket4j o declara `provided` e
funcionou com ele na conferência abaixo. O bloqueio progressivo **não** usa Bucket4j: não é balde de fichas, é contador
com degrau (script Lua ou equivalente atômico).

### Chaves, `Retry-After`, Redis fora, configuração

- **Chave do e-mail:** normalizada com `Character.toLowerCase(int)` por ponto de código, que é o que o `citext` do
  Postgres faz (conferido: `İ`→`i`, Kelvin→`k`, `Σ`→`σ`). `String.toLowerCase(Locale.ROOT)` não serve (`İ` vira dois
  caracteres).
- **Nada em claro no Redis:** HMAC-SHA256 com a chave que já existe (`FINTRACK_AUDIT_IP_HMAC_KEY`, pelo `IpHmac`), com
  prefixo de domínio diferente para e-mail e para IP, de modo que a chave do IP no Redis não bate com o `ip_hash` da
  trilha. Nenhum segredo novo.
- **`Retry-After`:** o `LimiteExcedidoException` já arredonda para cima, mínimo 1.
- **Redis fora:** cada operação tenta o Redis e, falhando, usa a memória; o contador `fintrack.ratelimit.fallback`
  (registrado na partida, em 0) sobe. Timeout curto do Lettuce (cada resposta em menos de 2 s no teste; sugestão:
  `spring.data.redis.timeout` e `connect-timeout` de 500 ms). A aplicação sobe sem Redis. Quando ele volta, vale o que
  está nele; o contado em memória não é somado. Teto de 10 000 chaves em cada estrutura em memória, descartando a menos
  recentemente usada. **Armadilha achada na conferência:** o prazo de rede é o do comando do Lettuce, não o
  `requestTimeout` do Bucket4j, que é medido pelo relógio do cliente (o `Clock`): sob rajada com o `TestClock` ele estoura
  sem o Redis ter falhado, o pedido cai para a memória e passam 57 em vez de 30.
- **Trilha:** o 429 não grava linha (inundaria `audit_log`); o bloqueio armado grava uma (`LOGIN_BLOCKED`). O volume de
  429 aparece em `http_server_requests_seconds_count{status="429"}`.
- **Configuração:** `fintrack.rate-limit.login-por-minuto-por-ip: ${FINTRACK_LOGIN_LIMIT_PER_IP:30}` e
  `fintrack.rate-limit.cadastro-por-hora-por-ip: ${FINTRACK_SIGNUP_LIMIT_PER_IP:10}`, só no `application.yml`; zero ou
  negativo derruba a partida com o nome da variável. Os números do bloqueio (5, 1 min, 15 min, 24 h) são constantes. O
  compose repassa as duas variáveis com os mesmos padrões; `.env.example` lista os nomes.
- **OpenAPI:** 429 no login e no cadastro, com o cabeçalho `Retry-After` (`integer`); descrições por chave nos dois
  bundles. No perfil `openapi` (sem Redis) o controller do cadastro continua subindo.
- **README:** um parágrafo em «Configuração» com as duas variáveis.

### A suíte e o smoke

Os testes saem todos de `127.0.0.1`: `LimitesDeTaxaNoAmbiente` (no `spring.factories`) põe os tetos por IP em 1 000 000
para toda aplicação que a suíte sobe, sem tocar no padrão de produção. `LimitePorIpE2E` e `LimiteDeTaxaNoRedisIT`
sobrescrevem com 30 e 10. O `smoke.sh` roda com o padrão de produção (1 cadastro e 7 logins por execução) e ganha o
passo 8: 5 vezes 401, depois 429 com `Retry-After`, e `fintrack_ratelimit_fallback_total` = 0.0 (prova que o app do
compose fala com o Redis).

## Decisões adotadas (pelo aval geral de 2026-12-25)

| # | Decisão | Motivo | Alternativa |
|---|---|---|---|
| 1 | IP, depois bloqueio, depois Argon2; a senha certa é recusada no bloqueio | senão o bloqueio não protege e o Argon2 vira alvo de carga | conferir a senha e deixar a certa passar (rejeitada) |
| 2 | Toda tentativa é reservada como falha antes do hash | 20 pedidos juntos conferem só 5 senhas | contar depois do hash (a rajada passa) |
| 3 | Depois do 1º bloqueio, cada falha rearma com o dobro | limita a 1 palpite a cada 15 min | exigir outras 5 falhas por degrau (5 vezes mais palpites) |
| 4 | Memória do degrau: 24 h desde a última tentativa permitida | esperar o bloqueio vencer não pode zerar a escada | 15 min (igual ao teto) ou sem expiração |
| 5 | Chave só por e-mail (D6), não por (e-mail, IP) | é o que a D6 diz e o que segura ataque distribuído | por (e-mail, IP): protege a vítima de ser travada por terceiro, mas não segura botnet |
| 6 | HMAC com a chave da trilha | sem segredo novo; SHA-256 puro de e-mail e IP se reverte por dicionário | variável própria (mais um segredo no `task up`, no compose e no CI) |
| 7 | Reposição contínua no balde | é o padrão do Bucket4j; `Retry-After` curto | janela fixa (*intervally*): nunca mais de 30 no 1º minuto, `Retry-After` de até 60 s |
| 8 | Sucesso no login não devolve ficha ao IP | 30/min é sobre pedidos, não sobre falhas | contar só falhas por IP |
| 9 | 429 não é auditado; o bloqueio armado é | a trilha não pode ser inundada por quem está do lado de fora | uma linha por 429, ou nenhuma |
| 10 | Tetos por IP por propriedade; números do bloqueio constantes | M12 pede tetos altos no Playwright; o resto não tem caso de uso | tudo configurável, ou tudo constante |
| 11 | Compose com o padrão de produção, sobrescrevível por `.env` | não afrouxa nada; o smoke gasta 1 cadastro por execução | compose com 100 cadastros por hora |
| 12 | IPv6 contado por endereço inteiro | a D6 diz «por IP»; agregação entra com o proxy (M-0021) | agregar por /64 já agora |

Nenhuma delas pede ADR: Bucket4j com Redis é o do ADR-0001, a reserva em memória é a M3 do ADR-0002 e o contador do
bloqueio não é um *token bucket* próprio.

## Riscos declarados

- **Travar a conta alheia:** quem sabe o e-mail mantém o dono do lado de fora com 1 pedido a cada 15 min (decisão 5).
  Não há desbloqueio na v1; o reset de senha é a M-0011, que pode decidir se ele libera o bloqueio.
- O 429 responde mais rápido que o 401: revela que o e-mail está bloqueado, nunca se ele existe.
- Redis instável dá palpites a mais (até 5 por instância a cada queda, mais os do Redis) e, com N instâncias sem Redis,
  o limite por IP vira N vezes o configurado.
- `/actuator/health` fica `DOWN` com o Redis fora, e o compose marca o app como `unhealthy`. O `Redis não derruba o
  sistema` da M3 vale para as rotas; mudar a saúde é ficha própria.
- Atrás do proxy (M-0021) o `remoteAddr` é o do nginx: sem a regra 20 do ADR-0003, todos dividem os 30 por minuto.
- O Redis do compose não tem `maxmemory`; as chaves de e-mail são limitadas pelo teto do IP (43 200 por dia por IP).

## Tamanho e corte

A implementação de referência (descartada) usou **27 arquivos de produção** (21 Java, `pom.xml`, `application.yml`, 2
bundles, compose, `.env.example`), mais `README.md` e `api.yml`. Passa de 15.

**Recomendação (adotada): não cortar**, como na M-0007. Tirar só o cadastro (M-0010b) poupa 3 ou 4 arquivos; tirar só a
reserva em memória poupa uns 5; nenhum dos dois chega a 15, e o segundo deixaria o login em 500 com o Redis fora entre
uma ficha e outra. **Se o Arthur quiser cortar**, são três fichas: (a) bloqueio por e-mail no login, (b) limite por IP no
login e no cadastro, (c) Redis fora. Os arquivos de teste já estão separados nessas linhas.

## Varredura do raio

| Procurado | Achado | Destino |
|---|---|---|
| quem chama `LoginService(` ou `ComBanco.login(` | `LoginServiceTest`, `AuthConfig`, `AuthConfigTest` | os dois testes em `testes:` |
| `LoginController`, `CadastroController` | `LoginWebTest`, `CadastroWebTest` | em `testes:`; o do cadastro ganha `@MockitoBean LimiteDoCadastro` |
| `Login` (porta) | `LoginController`, `AuthConfig.SemBanco`, fatia web | assinatura não muda |
| testes que sobem a aplicação (`@E2ETest`, `@IntegrationTest`, `@SpringBootTest`, `SpringApplicationBuilder`) | os de `auth`, `users`, `shared`, `security`, `contract`, `migration` | tetos altos pelo `spring.factories`; nenhum editado; nenhum repete 5 falhas no mesmo e-mail |
| `MatrizDeAutorizacao` | nenhuma rota nova | não muda |
| 429, `rate-limited`, `Retry-After` existentes | `ProblemasDeDominioWebTest`, `ExemplosDeErroTest`, `CorsPorAmbienteWebTest`, `OpenApiConfig`, bundles | já prontos (M-0004); não mudam |
| textos «até a M-0010» | `CadastroController` (javadoc, está em `arquivos:`), comentário em `CadastroE2E:329`, `TODO.md`, fichas fechadas | o javadoc passa a citar a M-0021; `TODO.md` no `/session-end`; o resto é história |
| `README.md`, `docs/artifacts/README.md` | nada diz que há ou não há limite | README ganha as variáveis; o outro não muda |
| `smoke.sh` | cadastro e login em todo CI (job `smoke`) | passo 8, em `testes:` |
| `docker-compose.yml`, `.env.example` | variáveis do app | em `arquivos:`, cobrados pelo `LimiteConfiguracaoTest` |
| `tests/taskfile/alvos-infra.sh` | o `task up` não gera variável nova | não muda |
| `ImagensSincronizadasTest` | Toxiproxy já está em `Imagens` e fora do compose | não muda |
| `.gitleaks.toml`, `.trivyignore` | valores de teste com prefixos liberados | não mudam |

## Vermelho e conferência dos casos

No repositório o vermelho é de compilação (as portas não existem), como na M-0007. Cada motivo foi conferido num clone
descartável:

- **no repositório:** `task test` para na compilação dos testes (`Cota`, `LimiteDeTaxa`, `BloqueioDeLogin`, `Reserva`,
  `LimiteDoCadastro`, as duas classes em memória);
- **com stubs que deixam tudo passar:** unidade 606 testes, 27 falhas e 2 erros; os `*IT`/`*E2E` desta ficha, 42 testes,
  29 falhas e 5 erros;
- **com a implementação de referência (descartada):** `task api:export`; `task cover` verde (606 de unidade e 217 de
  `*IT`/`*E2E`, gates do JaCoCo cumpridos); `task lint`, `task db:check`, `task api:check`, `task secrets` e `task scan`
  verdes; `task confrontar -- M-0010` CONFORME (mecânico); `task mutation` com **74%** (106 de 144; 37 sem cobertura);
- **não conferido:** `task smoke` (o compose local não foi tocado; os passos 7 e 8 do `smoke.sh` rodaram contra um
  servidor de mentira).

O `task mutation` tem folga pequena (antes desta ficha, 44 de 44): o PIT só roda unidade, e os adaptadores sobre o Redis
só são provados em `*IT`. A implementação que puser lógica neles derruba o número.

Nascem verdes (guardas): o 429 do `LoginWebTest` (o manipulador é da M-0004), `LimiteDeTaxaArquiteturaTest` e os quatro
casos de perfil do `LimiteConfiguracaoTest`.

## Pronto quando

- [x] `task test`, `task test:it` e `task test:e2e` verdes, com os testes de `testes:` (vermelhos no `expectativa_commit`)
- [x] `task cover` verde (gate PACKAGE de `com.fintrack.auth*`, 95% e 85%)
- [x] `task mutation` com 70% ou mais
- [x] `task lint`, `task api:check`, `task db:check`, `task secrets` e `task scan` verdes
- [x] `docs/artifacts/api.yml` com 429 e `Retry-After` no login e no cadastro, no mesmo commit
- [x] `task smoke` verde, com «bloqueio: 5x 401 e depois 429» e «fallback_total = 0»
- [x] `README.md` com as duas variáveis em «Configuração»
- [x] `git diff <expectativa_commit> -- backend/src/test tests` vazio no diff da implementação

## Emenda 1 (2026-12-25, depois do confronto da 1ª rodada)

Entra pelo aval geral do Arthur em 2026-12-25 («aprove todos as decisoes tomadas, tem meu aval»). **Ele não examinou
esta emenda.** O DIVERGE foi aceito por quem pediu o confronto, com as causas propostas (`I` no código, `E` nos testes);
a confirmação das causas continua sendo do Arthur.

**O que muda:** só os testes. O comportamento pedido em «O quê» e «Como» é o mesmo.

**Por quê:** o bloqueio em memória recusa tentativa abaixo do limiar quando o instante lido é anterior ao da última
tentativa permitida, e o único teste que via isso dependia da ordem das threads. Dois mutantes (`r14`, `r19`)
sobreviveram.

| Caso novo | `prova:` · `mata:` | Nasce |
|---|---|---|
| `BloqueioDeLoginContrato.deve_permitir_e_contar_quando_o_instante_lido_e_anterior_ao_da_ultima_tentativa_abaixo_do_limiar` (memória e Redis) | 1ª à 4ª não bloqueiam, mesmo que quem leu o relógio antes seja atendido depois · recusar só porque «agora» é anterior à última; deixar passar sem contar | vermelho na memória, verde no Redis |
| `BloqueioComReservaTest.deve_zerar_a_contagem_em_memoria_quando_o_login_vale_com_o_redis_fora` | o login certo zera também durante a queda · liberar só no Redis (`r19`) | verde |
| `LimiteDeTaxaNoRedisIT.deve_guardar_o_balde_com_chave_que_nao_bate_com_o_ip_hash_da_auditoria` | quem lê o Redis não casa a chave com a trilha · HMAC do IP sem o prefixo de domínio (`r14`) | verde |

O contrato ganhou `bloqueioCom(Clock)`: o `TestClock` só avança, e o caso precisa de um instante anterior. No Redis ele
monta o `BloqueioNoRedis` direto, para a queda para a memória não esconder o script.

**Conferência** (`task test:filtro -- BloqueioEmMemoriaTest,BloqueioComReservaTest,BloqueioNoRedisIT,LimiteDeTaxaNoRedisIT`):
34 casos, 1 vermelho, o da memória, em «2ª tentativa, com 1 falha contada». `task lint` verde. Mutantes num clone no
scratchpad, com o `sha256` de cada arquivo restaurado:

- script Lua com o mesmo defeito da memória → morto pelo caso novo no `BloqueioNoRedisIT`;
- `r19` → morto pelo `BloqueioComReservaTest`;
- `r14` → morto pelo caso novo do `LimiteDeTaxaNoRedisIT`;
- correção candidata (recusar só com `falhas >= FALHAS_ATE_BLOQUEAR`) → `BloqueioEmMemoriaTest` com 13 de 13 verdes. Não
  foi aplicada ao repositório e não cobre a leitura do relógio dentro da atualização atômica.

**Para o próximo confronto:** os testes da emenda são commitados antes da correção, e `expectativa_commit` passa a ser
esse commit. O critério «`git diff <expectativa_commit> -- backend/src/test tests` vazio» vale a partir dele.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### 1ª rodada (2026-12-25, working tree sobre `c48a50d`): DIVERGE

Texto preservado como foi escrito, antes da Emenda 1.

**Veredito: DIVERGE** — com o Redis fora, o bloqueio em memória recusa com 429 tentativas abaixo do limiar quando elas
chegam juntas; por isso um teste da própria ficha é instável.

### Relatório mecânico
`task confrontar -- M-0010` (rodado antes de qualquer escrita na ficha): 31 arquivos, todos no escopo, nenhum teste
alterado, `api.yml` alterado → CONFORME (mecânico).

### Suíte
- `task cover`, no estado final: verde, 606 de unidade e 217 IT+E2E, gate do JaCoCo cumprido.
- `task lint`, `task api:check` (sem quebra), `task db:check` e `task secrets`: verdes.
- `task mutation`: 110 de 144 (76%), acima dos 70%; test strength 96%.
- `task scan` e `task smoke` **não** foram repetidos aqui; valem as execuções de quem pediu o confronto (o `smoke` é
  anterior à retirada da descrição do cabeçalho `Retry-After`).
- `git diff c48a50d -- backend/src/test tests` vazio: nenhum teste foi alterado.
- **Instável:** `BloqueioEmMemoriaTest...deve_permitir_exatamente_5_quando_20_tentativas_chegam_juntas` caiu numa rodada
  cujo mutante era só no `docker-compose.yml` (5 esperadas, 2 permitidas). Uma queda em cerca de 17 rodadas de unidade
  com mutantes que não tocam a regra. O verde da suíte depende de sorte.

### DIVERGE
**1. Tentativa abaixo do limiar recusada (causa proposta: `I`).** `BloqueioEmMemoria.seguinte` recusa sempre que
`agora.isBefore(anterior.ultima() + bloqueio)`. Abaixo de 5 falhas o bloqueio é zero, e a condição vira «`agora` é
anterior à última tentativa». `agora` é lido **fora** do bloco sincronizado da `MemoriaLimitada`, então em concorrência
(ou com o relógio voltando) uma tentativa mais velha entra depois de uma mais nova e leva 429, sem `LOGIN_FAILED`. O
script do `BloqueioNoRedis` só recusa `if n >= limiar`: as duas cópias da regra divergem.
- Prova determinística (sonda temporária no clone, já removida): relógio 1 ms atrás, 2ª tentativa com 1 falha contada →
  recusada.
- Com `Clock.systemUTC()` e 4 tentativas simultâneas por e-mail: 2999 de 80000 recusadas (3,7%).
- Contraria «Depois de 5 senhas erradas» (O quê) e «1ª à 4ª não bloqueiam» (Como).
- Caminho sugerido, não testado: recusar só com `falhas >= FALHAS_ATE_BLOQUEAR`, como no script, e ler o relógio dentro
  da atualização atômica.

**2. Os testes da ficha deixam passar o item 1 e dois mutantes (causa proposta: `E`).** A expectativa é do `qa-tester`.
- O item 1 só é pego por acaso: falta um caso determinístico no `BloqueioDeLoginContrato` (relógio que volta).
- `r19` sobreviveu: sem `emMemoria.liberar` no `BloqueioComReserva`, o login certo **durante a queda** não zera nada, e
  nenhum teste vê. O código está certo; a prova falta.
- `r14` sobreviveu: sem o prefixo de domínio, a chave do IP no Redis fica igual ao `ip_hash` da auditoria, o que a ficha
  proíbe, e nenhum teste vê. O código está certo; a prova falta.

### Mutantes
44, um a um, em dois clones no scratchpad, com `task test:filtro`; 42 mortos, 2 sobreviventes (`r14`, `r19`). `sha256`
de cada arquivo (12 primeiros) igual antes, depois e ao do working tree. Desvio do procedimento: a troca foi feita por
script, não pelo `Edit`. Uma rodada foi interrompida por mim no meio e deixou o `LoginService` mutado no clone; vista por
comparação com o working tree e restaurada antes de repetir.

| Arquivo | `sha256` | Mutantes mortos (quem matou) |
|---|---|---|
| `LoginService` | `1dc145937a23` | u01 senha antes do bloqueio, u02 e-mail antes do IP, u03 bloqueio ignorado, u04 sucesso não zera, u05 recusa zera, u06 sem `LOGIN_BLOCKED` (`LoginServiceTest`) |
| `CadastroController` | `3a6cb8fe8268` | u07 limite depois de cadastrar, u08 IP do `X-Forwarded-For` (`CadastroWebTest`) |
| `RegraDoBloqueio` | `57c855ddb7b0` | u09 limiar 4, u10 limiar 6, u11 teto de 64 min, u12 memória de 15 min (`BloqueioEmMemoriaTest`) |
| `BloqueioEmMemoria` | `ca5fb340d5a7` | u13 recusa renova, u14 `liberar` vazio (contrato em memória) |
| `MemoriaLimitada` | `9de9536d0d11` | u15 sem teto, u16 ordem de inserção (testes de teto) |
| `ChavesDoLimite` | `e7a5fa433c59` | u17 sem normalizar, u18 `toLowerCase(ROOT)` (contrato); r08 e-mail em claro (`BloqueioNoRedisIT`), r11 IP em claro (`LimiteDeTaxaNoRedisIT`) |
| `TetosPorIp` | `bde6d9aa1fd3` | u19 janela do login, u20 `refillIntervally` (`LimiteDeTaxaEmMemoriaTest`), r20 teto zero (`ConfiguracaoDeLimiteInvalidaIT`) |
| `LimiteDeTaxaEmMemoria` | `ff5401deb6d4` | u21 um balde para as duas cotas (contrato) |
| `application.yml` | `bd579d3202de` | u22 padrão 1000 (`LimiteConfiguracaoTest`), r18 sem timeout (`LimiteComRedisForaIT`) |
| `docker-compose.yml` | `2325898d3e4f` | u23 padrão 1000 (`LimiteConfiguracaoTest`) |
| `BloqueioNoRedis` | `1cf7b9b2dfa0` | r01 limiar, r02 sem teto, r03 sem dobrar, r04 recusa renova, r05 nunca esquece, r06 sem TTL, r07 não apaga, r10 não atômico (`BloqueioNoRedisIT`) |
| `BloqueioComReserva` | `5672720df224` | r09 só memória (`BloqueioNoRedisIT`), r17 falha aberta (`LimiteComRedisForaIT`) |
| `LimiteDeTaxaNoRedis` | `8a5093da0314` | r12 sem TTL, r13 `requestTimeout` (`LimiteDeTaxaNoRedisIT`) |
| `QuedaParaMemoria` | `e58ed50785dd` | r15 erro sobe, r16 sem métrica (`LimiteComRedisForaIT`) |
| `LoginController` | `68faeb841be5` | r21 429 sem `Retry-After` no contrato (`OpenApiCompletudeIT`) |

### Análise do diff
- **Faz o pedido**, salvo o item 1. 429 e `Retry-After` no login e no cadastro, ordem IP → reserva → senha, chaves por
  HMAC, queda para memória com métrica, timeouts de 500 ms, variáveis no `application.yml`, compose, `.env.example` e
  README, `api.yml` e 429 com descrição por chave nos dois bundles.
- Lua x `RegraDoBloqueio`: números passados como argumento e fórmula equivalente; a diferença é a do item 1.
- `MemoriaLimitada`: descartar um balde em uso só dá um balde novo ao próximo pedido; é o LRU aceito na ficha.
- Conexão compartilhada e `ProxyManager` por pedido: sem defeito achado; queda, demora e volta passam no
  `LimiteComRedisForaIT`.
- O log da `QuedaParaMemoria` leva só o nome da classe da exceção: sem e-mail, IP ou chave.
- `liberar` antes da transação da sessão: segue a ficha; se a transação falhar, a senha estava certa.
- **A mais:** o teto entra na chave do IP (mudar a configuração começa um balde novo); `liberar` limpa também a memória.
  `TODO.md` mudou (fora de `arquivos:`, permitido pelo hook) e a frase «falta o confronto» precisa ser atualizada no
  fechamento.
- **Para saber, sem ser DIVERGE:** erro do `verify` (banco fora) conta como falha do e-mail; login certo durante a queda
  não zera o que o Redis guardou de antes.

### `artefatos:` e `regras:`
`docs/artifacts/api.yml` regenerado e igual ao gerado. Regra 2: Bucket4j com Lettuce é o do ADR-0001, seção 1; nenhuma
mudança de stack. Regra 4: docs em pt-BR; nada commitado nem enviado.

### 2ª rodada (2026-12-25, working tree sobre `4a22d72`): CONFORME

**Veredito: CONFORME** — o item 1 do DIVERGE está corrigido, os casos da Emenda 1 estão verdes e nenhum teste mudou
depois de `4a22d72`.

**Relatório mecânico** (`task confrontar -- M-0010`): 31 arquivos, todos no escopo → CONFORME (mecânico).

**O que mudou no código desde a 1ª rodada:** só o `BloqueioEmMemoria` (`sha256` `ca5fb340d5a7` → `5ab7aa1c6339`). Ele
recusa apenas com `falhas >= FALHAS_ATE_BLOQUEAR`, como o script Lua, e lê o relógio dentro da atualização atômica. Os
demais arquivos mutados na 1ª rodada têm o mesmo `sha256`, e o resto é idêntico ao clone daquela rodada: os mutantes
deles não foram repetidos. `git diff 4a22d72 -- backend/src/test tests` vazio, sem teste não rastreado.

**Suíte**
- De quem pediu o confronto, no estado final: `task cover` verde (608 de unidade e 219 IT+E2E, gate do JaCoCo),
  `task lint` verde e `task mutation` 116 de 146 (79%). `task test:it` e `task test:e2e` não foram repetidos: o `cover`
  os contém.
- `BloqueioEmMemoriaTest` rodado 10 vezes aqui: 13 de 13 verdes em todas.
- Sonda temporária no clone, já removida: 4 tentativas simultâneas por e-mail com `Clock.systemUTC()`, **0 recusas em
  80000** (antes, 2999); 20 tentativas juntas, 5000 rodadas, nenhuma diferente de 5 permitidas e 1 que arma o bloqueio.
- `api:check`, `db:check` e `secrets` valem os da 1ª rodada; `scan` e `smoke`, os de quem pediu o confronto, anteriores
  à correção. A correção só muda o caminho com o Redis fora, que o `smoke` não exercita.

**Mutantes** (num clone, por script, `sha256` restaurado em todos)

| Mutante | Resultado |
|---|---|
| f1: sem a condição do limiar | morto pelo caso do instante atrasado (`BloqueioEmMemoriaTest`) |
| f2: relógio lido fora da atualização | **sobreviveu** (6 de 6 rodadas) |
| f3 (`r19`): `liberar` não limpa a memória | morto pelo `BloqueioComReservaTest` |
| f4 (`r14`): IP sem o prefixo de domínio | morto pelo `LimiteDeTaxaNoRedisIT` |

**f2 é aceitável.** Com a condição do limiar, ler o relógio fora não recusa ninguém indevidamente nem deixa passar a
mais: a contagem continua atômica. O que sobra é de milissegundos: depois de armado o bloqueio, uma tentativa com
instante um pouco anterior ouve uma espera maior que a duração dele, e o `Retry-After`, arredondado para cima, pode dizer
61 em vez de 60. Um teste determinístico teria de se prender a onde a implementação toma o bloqueio. O adaptador do Redis
já lê o relógio antes do script e tem a mesma folga. Fica como buraco declarado.

**O pedido:** com a correção, «1ª à 4ª não bloqueiam» vale em concorrência e com o relógio voltando. O restante da
análise da 1ª rodada continua valendo, inclusive os dois «para saber» e a frase do `TODO.md` a atualizar no fechamento.
`artefatos:` e `regras:` sem mudança.

### Fechamento

- Causas da 1ª rodada (I no código, E nos testes): aceitas pelo aval geral de 2026-12-25; o Arthur não as examinou uma a
  uma.
- Commits: `c48a50d` (expectativa), `4a22d72` (testes da Emenda 1), `edf580d` (implementação).
