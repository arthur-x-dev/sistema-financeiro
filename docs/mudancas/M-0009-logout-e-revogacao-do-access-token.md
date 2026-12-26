---
id: M-0009
titulo: Sair da sessão, revogando o access token com reserva no Postgres, e expurgar o que venceu
origem: docs/fases/fase-1.md, seção «M-0009»; ADR-0001 (seções 3 e 4); ADR-0002 (M3, B10, 4.2, 4.4, R9, R11); ADR-0004; TODO.md (expurgo de `refresh_tokens` e `password_reset_tokens`)
status: fechada
expectativa_commit: 553af64
ultimo_commit: fd1dfdc
arquivos:
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/java/com/fintrack/security/**
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/java/com/fintrack/shared/scheduling/**
  - backend/src/main/resources/db/migration/V6__*.sql
  - backend/src/main/resources/db/migration/V7__*.sql   # emenda: índice em refresh_tokens.parent_id (1º confronto)
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - backend/src/main/resources/messages*.properties
  - docs/fases/fase-1.md   # emenda: SÓ a renumeração das migrations (V7 aqui, V8 na M-0014)
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md   # SÓ o parágrafo «Estado»
fora_do_escopo:
  - "Sair de todos os aparelhos, lista de sessões e revogar o access token na redefinição de senha (D8 da fase: segue vivendo até expirar)."
  - "Claim nova no JWT (`fam`, `sid`) e coluna em tabela existente: nenhuma."
  - "503 para banco fora nas demais rotas (login, refresh, cadastro, redefinição): seguem em 500."
  - "Timeout do pool do banco (`hikari.connection-timeout`), limite de taxa no logout, disjuntor para o Redis."
  - "`users/**`, `shared/openapi/**`, `shared/audit/**`, `backend/pom.xml` (ShedLock e Redis já estão lá), `Taskfile.yml`, compose, `.env.example` (nenhuma variável nova), CI."
  - "`TODO.md`: quem registra a dívida paga é a sessão principal."
testes:
  - backend/src/test/java/com/fintrack/auth/application/LogoutServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/PurgeExpiredTokensServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/AuthenticateServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/LoginServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/RefreshServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/ResetPasswordServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/ForgotPasswordServiceTest.java
  - backend/src/test/java/com/fintrack/auth/api/LogoutWebTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/AuthConfigTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/Es256AccessTokenVerifierTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/CacheDeRevogadosNoRedisTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/LimpezaDeTokensTest.java
  - backend/src/test/java/com/fintrack/auth/LogoutE2E.java
  - backend/src/test/java/com/fintrack/auth/LogoutConcorrenteIT.java
  - backend/src/test/java/com/fintrack/auth/RevogacaoComDependenciaForaIT.java
  - backend/src/test/java/com/fintrack/auth/LimpezaDeTokensIT.java
  - backend/src/test/java/com/fintrack/auth/LimpezaAgendadaIT.java
  - backend/src/test/java/com/fintrack/auth/LoginComPapelRestritoIT.java
  - backend/src/test/java/com/fintrack/auth/LoginNoPerfilOpenApiIT.java
  - backend/src/test/java/com/fintrack/build/LimpezaConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/security/BearerWebTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/users/MeE2E.java
  - backend/src/test/java/com/fintrack/users/api/MeWebTest.java
  - backend/src/test/java/com/fintrack/testsupport/PostgresAtrasDoProxy.java
  - backend/src/test/java/com/fintrack/testsupport/RedisAtrasDoProxy.java
  - tests/smoke/smoke.sh
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
regras: [2, 4]
---

## O quê

`POST /api/v1/auth/logout`, com o access token no `Authorization`, responde 204, encerra a sessão do cookie
`fintrack_rt`, apaga o cookie e faz aquele access token passar a dar 401, mesmo com o Redis fora, reiniciado ou vazio. Sem
conseguir gravar a revogação no Postgres, responde 503 e nada muda. Um job de hora em hora, sob o ShedLock, apaga as
revogações e os tokens vencidos.

## Por quê

Hoje não há como sair: o refresh vale 14 dias e o access token 15 minutos, sem revogação (`AuthenticateService.java`
só confere o token e lê o usuário). É o fluxo E2E 1 e o «access token após logout» da lista 4.2. `refresh_tokens` e
`password_reset_tokens` só crescem (`TODO.md`), e a tabela `shedlock` existe desde a V1 sem uso.

## Como

### Nomes que os testes usam

- `auth.application.port.in`: `interface Logout { void logout(LogoutCommand comando); }`,
  `record LogoutCommand(UUID usuario, UUID jti, Instant expiraEm, String refreshToken, String ip)` (`refreshToken` nulo
  quando não há cookie ou ele vem vazio; `toString` sem token e sem IP);
  `interface PurgeExpiredTokens { Expurgo purge(); record Expurgo(int acessosRevogados, int refreshTokens, int tokensDeSenha) {} }`.
- `AuthenticatedUser(id, roles, jti, expiraEm)` e `VerifiedAccessToken(sub, jti, expiraEm)` (o `exp` do token).
- `auth.application.port.out`:
  - `AccessTokensRevogados { boolean gravar(UUID jti, Instant expiraEm); boolean existe(UUID jti); int apagarVencidos(Instant ate, int maximo); }`
    (`gravar` falso se o `jti` já estava; `apagarVencidos` apaga `expires_at <= ate`);
  - `CacheDeRevogados { void marcar(UUID jti, Instant expiraEm); boolean marcado(UUID jti); }`, que **nunca lança**;
  - `RefreshTokenStore` ganha `int encerrarFamilia(UUID familia, Instant quando)` (motivo `LOGOUT`, só linhas com
    `revoked_at` nulo) e `int apagarFamiliasVencidas(Instant ate, int maximoDeFamilias)` (devolve linhas);
  - `PasswordResetTokenStore` ganha `int apagarVencidos(Instant ate, int maximo)`.
- `auth.application`: `LogoutService(RefreshTokenStore, AccessTokensRevogados, CacheDeRevogados, TrilhaDeAuditoria, Clock,
  TransactionOperations)`; `PurgeExpiredTokensService(AccessTokensRevogados, RefreshTokenStore, PasswordResetTokenStore,
  Clock)`; `AuthenticateService(AccessTokenVerifier, CacheDeRevogados, AccessTokensRevogados, FindActiveUser)`.
- `auth.api.LogoutController`; `auth.infrastructure.LimpezaDeTokens` com `public void limpar()`.
- `shared.problem.ServicoIndisponivelException(Throwable causa)` → 503 `provider-unavailable` no `ManipuladorDeProblemas`.
- `AuthConfig.SemBanco` ganha `logout()`, que lança. Job e agendamento só em `!openapi`.

### A rota

- Protegida (fora do `PUBLICAS`): o `SecurityConfig` não muda. Sem corpo nem parâmetro; o que vier no corpo é ignorado.
- 204 sem corpo, com `Set-Cookie: fintrack_rt=; Max-Age=0; Path=/api/v1/auth; Secure; HttpOnly; SameSite=Strict` (os
  atributos da criação, sem `Domain`), **venha ou não o cookie**. 401 e 503 não mandam `Set-Cookie`.
- Numa transação: trava a família pelo hash do cookie (a linha raiz, como no refresh), encerra só se ela for do usuário
  do bearer, grava o `jti`, audita. Depois do commit, marca no Redis.
- Auditoria: `LOGOUT`, ator e entidade o usuário (`user`), IP como HMAC, sem detalhes; uma linha só quando algo foi
  revogado (`jti` novo ou linhas encerradas).
- Contrato: respostas 204, 401 e 503, `security: bearer`, chaves `openapi.logout.*`.

### A leitura, em todo pedido autenticado

`verify` → Redis diz «revogado»? 401, sem tocar no banco → senão `existe(jti)` no Postgres → senão `findActive(sub)`.
São duas leituras no banco (três em `/users/me`), com o Redis no ar ou fora.

No filtro, `DataAccessResourceFailureException`, `TransientDataAccessException` e `TransactionException` viram 503
`provider-unavailable`; qualquer outra `RuntimeException` segue 500 `internal`. O logout faz o mesmo recorte. O
`problem.provider-unavailable.detail` deixa de falar em «serviço de terceiros».

### Redis

Chave `fintrack:revogado:<jti>`, valor `1`, TTL = `expiraEm - clock.instant()` (nada se já venceu). O `jti` não é o
token. Falha do Redis: log sem o `jti` e segue.

### Migration V6

`revoked_access_tokens (jti uuid PK, expires_at timestamptz not null)` e índice em `expires_at`. Sem `user_id`, sem FK,
sem `GRANT` nem `REVOKE`: `fintrack_app` recebe o DML pelo privilégio padrão (e nunca `TRUNCATE`); na `shedlock` já tem.

### O job

- `shared.scheduling`: `@EnableScheduling`, `@EnableSchedulerLock` e `LockProvider` JDBC sobre a `shedlock`.
  **Cuidado medido:** `usingDbTime()` sobre as colunas `timestamptz` da V1 grava o `lock_until` deslocado pelo fuso da
  sessão (na suíte, +05:45), e o `LimpezaDeTokensIT` acusa. Use o provider com `withTimeZone(UTC)`.
- `@Scheduled(cron = "${fintrack.limpeza.cron}", zone = "UTC")` com
  `@SchedulerLock(name = "limpeza-de-tokens", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")`.
- `application.yml`: `fintrack.limpeza.cron: "0 7 * * * *"`; `application-test.yml`: `"-"` (desligado).
- Limite `ate = agora (Clock) - 1 min`; lotes de 500, um comando por lote, até devolver 0.
- Apaga: revogações vencidas; **famílias inteiras** de refresh em que todas as linhas venceram (num `DELETE` só, por
  causa da FK `parent_id`); tokens de redefinição vencidos, usados ou não.
- Registra uma linha `INFO` com as três contagens, sem id nem hash.

## Decisões

**Adotadas pela recomendação, sob o aval geral do Arthur de 2026-12-26; ele não as examinou uma a uma.**

| # | Pergunta | Adotada | Alternativa | Consequência |
|---|---|---|---|---|
| D1 | O que o logout exige | O bearer (o ADR-0001 seção 4 não marca a rota como «público»); o cookie é opcional | Só o cookie, ou qualquer um dos dois | Com o access vencido (volta horas depois), o front renova e sai; o interceptor da M-0019 já faz isso no 401. Se o refresh também morreu, não há o que revogar. Sem CSRF: o cabeçalho não viaja sozinho. As alternativas pedem rota pública (mudança no ADR, do `tech-lead`) e deixam um formulário de outro site apagar o cookie |
| D2 | O que se revoga | A sessão do cookie e o `jti` apresentado | Todas as sessões do usuário | Sair no celular não sai no computador. Sem cookie, o refresh daquela sessão segue vivo até vencer |
| D3 | Access tokens anteriores da mesma família | Seguem até expirar (15 min no máximo) | Claim de sessão no JWT, ou guardar o `jti` por linha de refresh | Quem roubou um access token anterior a um refresh o usa até o fim dele, mesmo depois do logout. A alternativa mexe nas claims do ADR ou numa tabela existente |
| D4 | Cookie de outro usuário, desconhecido, já trocado ou revogado | 204 e apaga o cookie; só encerra família do próprio usuário, ainda que o token dela já não renove | 403/404 no alheio | Nada revela de quem é o cookie; o refresh alheio continua valendo para quem o tiver |
| D5 | O Redis diz «não está»: basta? | Não: confirma no Postgres pela PK | Confiar no Redis, ou marcador de «Redis sincronizado» com reidratação | Uma consulta a mais por pedido autenticado, e o Redis vira só o atalho do «revogado». Confiar nele ressuscita token depois de reinício vazio ou de logout com o Redis fora, contra a 4.4 do ADR-0002; o marcador é complexo e ainda falha se a instância que perdeu a gravação cair |
| D6 | Banco fora | 503 `provider-unavailable` na autenticação e no logout | Manter o 500 do D8 da M-0029 | Substitui o D8 da M-0029. Revogado continua 401 com o Redis no ar. As outras rotas seguem em 500 |
| D7 | Ordem e falha na gravação | Postgres primeiro, numa transação; Redis depois do commit; Redis falhou, 204 | Redis primeiro; ou 503 quando só o Redis falha | O 204 só sai com gravação durável |
| D8 | Repetição do logout | 401 (o token já está revogado) | 204 sempre | A alternativa exige aceitar token revogado nesta rota. Duas chamadas juntas podem dar 204 nas duas: uma linha, uma auditoria |
| D9 | Tabela da revogação | Só `jti` e `expires_at` (M3) | Com `user_id` | Nada de pessoal; não serve para «encerrar todos os access tokens de alguém» |
| D10 | Retenção do histórico de sessão | Apagar a família assim que toda ela venceu | Guardar mais 30 dias | Menos dado (LGPD). Reapresentar um token de família apagada dá `unauthenticated`, não `token-reused`; o reuso já visto fica na trilha |
| D11 | O expurgo de `refresh_tokens` e `password_reset_tokens` entra | Sim, no mesmo job | Outra ficha | O job já nasce aqui; são duas consultas |
| D12 | Agenda | De hora em hora, lock mínimo de 1 min, folga de 1 min no limite | Diária; sem folga | Uma revogação vive até cerca de 1 h 15 min. A folga cobre relógios tortos entre instâncias |
| D13 | Cortar a ficha | Não | (a) logout e revogação; (b) job e ShedLock | O corte pede mais uma ficha e um gate por cerca de 6 arquivos, e a M-0014 depende do ShedLock ligado |
| D14 | Onde entra o índice de `refresh_tokens.parent_id` (emenda do 1º confronto) | Migration nova, V7; a M-0014 passa a V8 | Editar a V6 | Migration já aplicada não se edita: o Flyway recusaria o banco local. O índice custa uma escrita a mais por renovação |

## Corridas

- **Logout × refresh em curso:** os dois travam a raiz da família; o `UPDATE` do logout é um comando separado, depois
  da trava, e enxerga o sucessor (`LogoutConcorrenteIT`).
- **Logout × pedido autenticado:** um pedido já autenticado termina; depois do 204 nenhum passa (a leitura confirma no
  Postgres, sem janela até o Redis ser marcado).
- **Dois logouts:** `on conflict do nothing` no `jti` e a trava da família.
- **Logout × redefinição de senha:** o logout trava **uma** raiz e não toca em `users`; a redefinição trava `users` e
  depois as raízes em ordem de id. Sem ciclo possível. **Sem teste próprio** (buraco declarado).

## O que as fichas seguintes precisam saber

- **M-0011 (redefinição) e um futuro «sair de todos»:** esta tabela **não** facilita. Ela só revoga `jti` conhecido.
  Encerrar os access tokens de alguém pede um corte por usuário (por exemplo «válido desde», comparado ao `iat`): decisão
  própria.
- **M-0014 (exportação):** `revoked_access_tokens` não tem `user_id`, não entra na enumeração e não leva dado pessoal. As
  famílias e os tokens de redefinição expurgados deixam de aparecer no export. `shedlock` não é dado de ninguém.
- **M-0015 (exclusão):** nada a apagar na tabela nova nem nas chaves `fintrack:revogado:*` (somem em 15 min). O expurgo não
  substitui a exclusão: linhas vivas de `refresh_tokens` e `password_reset_tokens` ainda têm de sair antes de `users`. A
  linha `LOGOUT` fica na trilha.

## Tamanho

**Acima de M.** Na implementação de referência: **31 arquivos de produção** (15 novos, 16 alterados) e cerca de 550
linhas, mais três artefatos; 30 arquivos de teste. A maior parte é porta, adaptador pequeno e fiação. **Recomendo não
cortar** (D13).

## Riscos declarados

- Com o banco fora, cada pedido espera o timeout do pool (padrão de 30 s) antes do 503. O ADR-0002 4.4 pede «sem thread
  presa» na Fase 3; reduzir é configuração própria.
- Com o Redis pendurado, cada pedido autenticado paga 500 ms.
- O provider do lock usa o relógio da JVM de cada instância.
- Com dois cookies `fintrack_rt` no pedido vale o primeiro, como no refresh.
- Usuário bloqueado não consegue sair (401); o refresh também o recusa, e a família vence sozinha.
- O expurgo que falhar numa tabela não tenta as seguintes; roda de novo na hora seguinte.
- `RevogacaoComDependenciaForaIT` sobe um Postgres e um Toxiproxy a mais.

## Varredura do raio

Comandos, na raiz (`G='grep -rnI --exclude-dir=target --exclude-dir=.git --exclude-dir=node_modules'`):

| Comando | Achado | Destino |
|---|---|---|
| `$G 'implements RefreshTokenStore\|implements PasswordResetTokenStore\|new RefreshTokenStore\|new PasswordResetTokenStore' backend/src` (e as classes anônimas e mocks das portas) | os dublês de `LoginServiceTest`, `RefreshServiceTest`, `ResetPasswordServiceTest`, `ForgotPasswordServiceTest`; o mock do `ResetPasswordServiceTest` não muda | em `testes:` (métodos novos que lançam) |
| `$G 'new AuthenticatedUser\|new VerifiedAccessToken\|new AuthenticateService' backend/src` | `AuthenticateServiceTest`, `Es256AccessTokenVerifierTest`, `BearerWebTest`, `MeWebTest`; `AuthConfig`, `AuthenticateService`, o verificador | em `testes:` e `arquivos:` |
| quantas leituras o bearer custa (`MeE2E`) | contava 1 e 2 | `MeE2E` passa a 2 e 3 |
| quem lista rotas (`LINHAS`, `permitAll`, `LoginNoPerfilOpenApiIT`) | `MatrizDeAutorizacao*`, `LoginNoPerfilOpenApiIT`, `OpenApiCompletudeIT` | em `testes:`; a E2E da matriz passa a pedir um token por linha |
| `$G 'provider-unavailable\|terceiros' backend/src docs/artifacts` | só os bundles trazem o texto antigo; nenhum teste compara o `detail` | bundles em `arquivos:` |
| `$G -i 'logout' backend/src/main docs/artifacts README.md tests/smoke` | `schema.yml` («ainda não escritos») | em `arquivos:` |
| `$G 'M-0009' backend/src/main docs/artifacts README.md` | nada | — |

## Vermelho e conferência dos casos

No repositório o vermelho é de compilação (2026-12-26): `task test:filtro -- LogoutServiceTest` sai com
`COMPILATION ERROR`, com os símbolos que esta ficha cria.

O motivo de cada caso foi conferido num clone descartável **com um esqueleto** (só os tipos, corpos vazios, sem rota,
sem V6):

```
unidade e web: Tests run: 821, Failures: 32, Errors: 0
  LogoutServiceTest 12, LogoutWebTest 11, BearerWebTest 3 (500 em vez de 503), AuthenticateServiceTest 2,
  AuthConfigTest 1, PurgeExpiredTokensServiceTest 1, EsquemaDocumentadoTest 1, LimpezaConfiguracaoTest 1

classes da ficha com contêiner: Tests run: 92, Failures: 33, Errors: 8
  LogoutE2E 18 (404 na rota; 7 pelo validador do contrato), LimpezaDeTokensIT 8, RevogacaoComDependenciaForaIT 5,
  IndicesERestricoesIT 2, MatrizDeAutorizacaoE2E 2, LimpezaAgendadaIT 1 (tabela inexistente), LogoutConcorrenteIT 1,
  LoginComPapelRestritoIT 1, LoginNoPerfilOpenApiIT 1, MeE2E 1, OpenApiCompletudeIT 1
```

Um único caso novo já passa no esqueleto, porque a cadeia de segurança o garante:
`LogoutWebTest.deve_responder_401_sem_tocar_no_cookie_quando_so_o_cookie_vem` (guarda contra tornar a rota pública).

Com uma **implementação de referência** (só no clone):

| Alvo (no clone) | Resultado |
|---|---|
| `task cover` | 822 de unidade e 333 de integração e E2E, 0 falhas; gates do JaCoCo cumpridos |
| `task mutation` | 251 de 336 mutantes mortos (75%); força dos testes 96% |
| `task lint` | verde (Checkstyle 0, SpotBugs 0) |
| `task api:check`, `task db:check`, `task secrets` | verdes |

O passo novo do `smoke.sh` rodou contra um servidor de mentira (3 `ok`); **`task smoke` de verdade e `task scan` não
rodaram**. O caso do `toString` do `LogoutCommand` entrou depois do vermelho acima, quando o gate acusou a linha sem
teste.

## Emenda 1

Do 1º confronto (DIVERGE, causa proposta `E`), com a D14: a migration `V7__*.sql` cria o índice em
`refresh_tokens (parent_id)`, e o `schema.yml` passa à versão 7 com ele. O índice é **simples, não parcial**: o caso da
rotação em `IndicesERestricoesIT` já recusa índice parcial nessa tabela.

### Casos

| Caso | Prova | Mata |
|---|---|---|
| `IndicesERestricoesIT.deve_ter_o_indice_do_pai_quando_o_expurgo_apaga_familias_de_refresh_tokens` | a FK `parent_id` tem índice btree | sem o índice; índice que não começa por `parent_id` |
| `IndicesERestricoesIT.deve_procurar_o_filho_pelo_indice_quando_a_fk_confere_uma_linha_apagada` | o efeito: a consulta que a FK faz a cada linha apagada tem `Index Cond` em `parent_id` | o plano que percorre a tabela ou outro índice com `parent_id` só como filtro |
| `EsquemaDocumentadoTest.deve_documentar_refresh_tokens_com_colunas_indices_e_referencias_quando_a_v4_existe` | o `schema.yml` lista o quarto índice, `[parent_id]` | artefato sem o índice |

O segundo caso usa plano genérico com `enable_seqscan = off`: não depende de volume nem de relógio. Acrescenta pouco à
existência do índice; vale por dizer para que ele existe. Os três estão em arquivos que já eram de `testes:`.

### Vermelho, no repositório sobre `f3fef21`

`task test:filtro -- 'IndicesERestricoesIT,EsquemaDocumentadoTest'`: `Tests run: 32, Failures: 3, Errors: 0`

```
EsquemaDocumentadoTest.deve_documentar_refresh_tokens_..._quando_a_v4_existe:126   could not find [parent_id]
IndicesERestricoesIT.deve_procurar_o_filho_pelo_indice_...:471
    ->  Seq Scan on refresh_tokens x
          Filter: (parent_id = $1)
    não contém "Index Cond: (parent_id = $1)"
IndicesERestricoesIT.deve_ter_o_indice_do_pai_...:445   nenhum indexdef com "USING btree (parent_id)"
```

Num clone descartável com uma V7 de uma linha e o `schema.yml` atualizado: `Tests run: 32, Failures: 0`, e `task lint`
verde. A suíte inteira não rodou de novo para esta emenda.

### Fora

- **`= any(array(...))` virando `in (...)` (m10 a m12): não coberto.** Não achei caso determinístico. Sem `for update`, o
  subselect reavaliado dentro do mesmo comando enxerga o mesmo conjunto e devolve as mesmas linhas, então o lote não cresce
  (raciocínio, não medido). A forma fica como está no código.
- O tempo do lote não tem teste: seria por relógio. As medições ficam no `## Confronto`.
- A numeração das migrations na `fase-1.md` (M-0014 passa a V8) é de quem coordena.

## Pronto quando

Marcado no 2º confronto, sobre `fd1dfdc`.

- [x] `task test`, `task test:it` e `task test:e2e` verdes, com os testes de `testes:` (vermelhos no `expectativa_commit`)
- [x] `task cover` verde (gate PACKAGE de `com.fintrack.auth*`, 95% e 85%)
- [x] `task mutation` com 70% ou mais
- [x] `task lint`, `task api:check`, `task db:check` e `task secrets` verdes
- [x] `task smoke` verde, com o passo de logout (204; depois 401 no `/users/me` e no refresh)
- [x] `api.yml`, `schema.yml` (V6) e o «Estado» do `docs/artifacts/README.md` no mesmo commit
- [x] A correção do 1º confronto traz a V7 (índice em `refresh_tokens (parent_id)`) e o `schema.yml` (V7 e o índice) no mesmo commit
- [x] Os commits de implementação não tocam `backend/src/test` nem `tests`

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### 1º confronto, 2026-12-26, commit `f3fef21`

**DIVERGE**, por um item: o expurgo das famílias de refresh não escala. O resto está conforme.

#### Mecânico e escopo

`task confrontar -- M-0009` (desde `553af64` até `f3fef21`): 34 arquivos, todos dentro de `arquivos:`, CONFORME.
O commit de implementação não toca `backend/src/test`, `tests` nem `frontend` (diff vazio). `api.yml`, `schema.yml` e o
«Estado» do `README.md` estão no mesmo commit. O diff faz o pedido e não traz função a mais; três ajustes miúdos além da
letra: a leitura do cookie saiu do `RefreshController` para a `RespostaDeSessao`, o `CacheDeRevogadosNoRedis` só loga na
mudança de estado, e o texto do 503 ficou «O serviço está indisponível no momento».

#### Suíte e alvos

| Alvo | Onde | Resultado |
|---|---|---|
| `task cover` em `f3fef21` | clone do `qa-tester` | 822 de unidade, 333 de IT e E2E, 0 falhas; gates cumpridos |
| `task secrets` | clone do `qa-tester` | sem vazamento |
| `task lint` | log da sessão principal (`m09-lint2.log`) | Checkstyle 0, SpotBugs 0 |
| `task mutation` | idem (`m09-mut.log`) | 251 de 342 (73%), força 97% |
| `task api:check`, `task db:check` | idem (`m09-apic.log`, `m09-db.log`) | sem quebra; só migration nova |
| `task smoke` | idem (`m09-smoke.log`) | tudo respondeu, com logout 204 e 401 depois |
| `task scan` | idem (`m09-scan.log`) | 0 vulnerabilidades HIGH/CRITICAL |

#### O que diverge: falta índice em `refresh_tokens.parent_id`

O `DELETE` das famílias dispara, para **cada linha apagada**, a conferência da FK `fk_refresh_tokens_parent`, que sem
índice em `parent_id` varre a tabela inteira. Medido em `postgres:16.16-alpine` com as migrations V1 a V6, famílias de 10
linhas, um lote (até 500 famílias), em transação desfeita:

| Linhas na tabela | Apagadas no lote | Como está | Com índice em `parent_id` |
|---|---|---|---|
| 10 000 | 2 000 | 2,0 s (2,0 s no gatilho da FK) | 55 ms |
| 50 000 | 5 000 | 26,3 s (26,3 s no gatilho) | 189 ms |
| 500 000 | 5 000 | cancelado depois de 5 min | não medido |

O custo é o produto das linhas apagadas pelo tamanho da tabela. Com poucas centenas de milhares de linhas um lote passa do
`lockAtMostFor` de 10 min, numa transação longa, e o job deixa de dar conta. O `group by` em si não é o problema: cerca de
40 ms nas 50 000 linhas, parando nas 500 famílias pelo índice de `family_id`.

**Causa proposta: `E`** (minha, como autor da expectativa). A seção «Migration V6» pede só a PK e o índice de
`expires_at`; «O job» manda apagar a família num `DELETE` só por causa da FK `parent_id`, sem pedir índice nela; não há
risco declarado nem teste. O implementador seguiu a ficha, e a minha implementação de referência tinha o mesmo defeito.

**O que precisa mudar**

1. Ficha: pedir o índice em `refresh_tokens (parent_id)` e pôr o arquivo da migration em `arquivos:`.
2. Teste (`qa-tester`): o índice em `IndicesERestricoesIT`, vermelho antes do código.
3. Código: o índice e o `schema.yml`.

**Onde pôr o índice (decisão de quem coordena).** Recomendo uma migration nova, `V7`, passando a reserva da M-0014 para
V8 na `fase-1.md` (como a M-0011 fez). Editar a V6, ainda fora da `main`, evita renumerar, mas o volume local
`fintrack_postgres-data` já aplicou a V6 no smoke, e o Flyway recusaria o checksum: exigiria consertar ou recriar o banco
de desenvolvimento.

#### Mutantes

No clone, um por vez, com o `sha256sum` conferido antes e depois da restauração (todos voltaram). A ficha não declara
lista fechada; são os dos `mata:` mais os do pedido do confronto.

| # | Mutante | Resultado, quem matou |
|---|---|---|
| m01 | Redis marcado antes do commit | morto, `LogoutServiceTest` |
| m02 | sem o filtro do dono da família | morto, `LogoutServiceTest` |
| m03 | sem `on conflict` | morto, `LimpezaDeTokensIT` |
| m04, m05, m06 | `<=` vira `<` nos três expurgos | mortos, `LimpezaDeTokensIT` |
| m07 | `max(expires_at)` vira `min` | morto, `LimpezaDeTokensIT` |
| m08 | sem a folga de 1 min | morto, `PurgeExpiredTokensServiceTest`, `LimpezaDeTokensIT` |
| m09 | um lote só | morto, `PurgeExpiredTokensServiceTest` |
| m10, m11, m12 | `= any(array(...))` vira `in (...)` | **sobreviveram** (ver abaixo) |
| m13 | `encerrarFamilia` sem `revoked_at is null` | morto, `LimpezaDeTokensIT` |
| m14, m15 | TTL fixo; TTL pelo relógio do sistema | mortos, `LogoutE2E` |
| m16, m17 | só o Redis decide; só o Postgres decide | mortos, `AuthenticateServiceTest` |
| m18, m19, m20 | filtro: tudo vira 503; sem `TransactionException`; sem `Transient` | mortos, `BearerWebTest` |
| m21, m22 | serviço: `DataAccessException` inteira; sem `TransactionException` | mortos, `LogoutServiceTest` |
| m23 | audita sempre | morto, `LogoutServiceTest` |
| m24, m25, m26 | cookie apagado sem `Path`; sem `SameSite=Strict`; cookie vazio como texto | mortos, `LogoutWebTest` |
| m27, m28 | job sem `@SchedulerLock`; sem `lockAtLeastFor` | mortos, `LimpezaDeTokensIT` |
| m29 | ShedLock com `usingDbTime()` | morto, `LimpezaDeTokensIT` |
| m30 | ShedLock sem `withTimeZone(UTC)` | **sobreviveu**: equivalente, o driver já manda o instante com o fuso da JVM |
| m31 | sem `@EnableScheduling` | morto, `LimpezaAgendadaIT` |

m10 a m12: o `any(array(...))` protege contra um plano que reavalie o `limit` e apague mais que o lote. Com o volume dos
testes o plano não faz isso, e nada o prova. A ficha não pede essa forma; é buraco de teste, não divergência.

#### Sondas contra a aplicação real (no clone, teste descartável)

| Sonda | Resultado |
|---|---|
| 18 cookies hostis (aspas, NUL, bytes altos, 7 000 e 20 000 caracteres, repetidos) | 15 × 204, 3 × 400; nenhum 500 |
| 10 `Authorization` hostis, inclusive dois cabeçalhos | 401 ou 400; `bearer` minúsculo dá 204; nenhum 500 |
| dois logouts juntos, 60 vezes | 204/204, uma auditoria em todas |
| logout × refresh, 200 vezes | 204/200, nenhuma linha viva; o sucessor dá 401 em todas. O refresh chegou primeiro nas 200 |
| logout × redefinição de senha, 100 vezes (buraco declarado) | 204/204; nenhum deadlock |
| expurgo junto com logout e refresh de família vencida, 40 vezes | expurgo sem erro, logout 204, refresh 401 |
| token a 2 s do fim; a 100 ms e depois | 204 com PTTL de 1 325 ms; 401 sem chave |
| logs com `security` em TRACE | sem access token, assinatura ou refresh token |

O `AuthenticatedUser` nos detalhes da autenticação aparece no log em TRACE do Spring Security, com id, papéis, `jti` e
validade. Nada disso é credencial, e não aparece em resposta.

Redis pendurado: coberto pelo `RevogacaoComDependenciaForaIT` (teto de 5 s); não medi sob carga. O expurgo não apaga o que
um refresh em curso use: só rotaciona token não vencido, e a família só sai com tudo vencido há 1 min; a FK `RESTRICT`
impede que um pai saia deixando filho.

#### Observações, sem pedir mudança

- Se o commit do logout valer e a confirmação se perder, a resposta é 503 «nada foi revogado» com a revogação gravada; a
  repetição dá 401. Janela estreita.
- O Postgres que aceita a conexão e não responde não foi sondado; é o risco de timeout já declarado.

### 2º confronto, 2026-12-26, commit `fd1dfdc`

**CONFORME**: o índice da V7 resolve o item que divergia, e a suíte e os alvos seguem verdes.

#### Mecânico e escopo

`task confrontar -- M-0009` (desde `553af64` até `fd1dfdc`): 36 arquivos, todos dentro de `arquivos:`, CONFORME.
`git diff f3fef21 fd1dfdc` traz só a V7, o `schema.yml`, o `README.md` dos artefatos, a `fase-1.md` (V7 aqui, V8 na
M-0014), esta ficha e os dois testes da emenda. De produção, só a V7. Os testes não mudaram entre `a1e6ee6` (vermelho) e
`fd1dfdc`. V7, `schema.yml` e `README.md` estão no mesmo commit.

#### O expurgo, medido de novo

`postgres:16.16-alpine` com as migrations V1 a V7, `shared_buffers` padrão (128 MB), teto de 700 MB, famílias de 10 linhas
encadeadas por `parent_id`:

| Linhas na tabela | 1 lote, sem índice (1º confronto) | 1 lote, com a V7 | Escoar os vencidos | Estado estável, nada a apagar |
|---|---|---|---|---|
| 10 000 | 2,0 s | 170 ms (200 famílias) | 1 lote, 134 ms | 7 ms |
| 50 000 | 26,3 s | 440 ms | 1 000 famílias, menos de 1 s | 36 ms |
| 500 000 | cancelado após 5 min | 672 ms | 10 000 famílias (100 000 linhas, 20 lotes) em 16 s, o maior com 1,0 s | 775 ms |

O lote fica cerca de 600 vezes abaixo do `lockAtMostFor` de 10 min, e sobraram as 400 000 linhas vivas. No 1º confronto as
linhas não tinham `parent_id` preenchido; agora têm, como na aplicação.

**O que sobra do `group by`:** cresce com a tabela. Cada lote lê famílias até juntar 500 vencidas, e quando não há 500 lê
tudo: 775 ms por hora a 500 mil linhas. No lote de 500 mil, cerca de 210 ms dos 672 ms são dele. Uma fila grande custa o
número de lotes vezes essa leitura. Não pede mudança nesta escala; acima disso (não medi) o caminho seria escolher as
famílias sem agrupar a tabela inteira.

#### Suíte e alvos

Logs da sessão principal, salvo o `secrets`.

| Alvo | Resultado |
|---|---|
| `task cover` (`m09-cover2.log`) | 822 de unidade, 335 de IT e E2E, 0 falhas; gates cumpridos |
| `task lint` (`m09-lint3.log`) | Checkstyle 0, SpotBugs 0 |
| `task mutation` (`m09-mut2.log`) | 251 de 342 (73%), força 97% |
| `task smoke` (`m09-smoke2.log`) | 37 `ok`, «tudo respondeu»; 7 migrations; logout 204 e 401 depois |
| `task api:check` (`m09-apic2.log`) | sem quebra de contrato |
| `task scan` (`m09-scan2.log`) | 0 vulnerabilidades HIGH/CRITICAL |
| `task db:check` (`m09-db2.log`) | só migrations novas |
| `task secrets` (clone do `qa-tester` em `fd1dfdc`) | 86 commits, sem vazamento |

Os mutantes e as sondas do 1º confronto não foram repetidos: o código Java não mudou. O índice tem o vermelho da Emenda 1
como prova.

#### Segue aberto, sem divergir

`any(array(...))` sem teste (m10 a m12); Redis pendurado sob carga e Postgres que aceita a conexão e não responde, não
sondados; o tempo do lote não tem teste.

Commits: `553af64` (expectativa), `f3fef21` (implementação), `a1e6ee6` (testes da emenda), `fd1dfdc` (correção).

## Reforço (CI do PR)

A CI do PR #19 reprovou só em `task mutation:diff`: 67 de 99 mutantes das classes alteradas (68%, mínimo 70%), 32 sem
cobertura de unidade. O `task mutation`, que o «Pronto quando» cobra, mede todo o `auth` e passava (73%); o recorte do
`diff` não foi rodado em nenhum dos confrontos. O limiar não mudou: faltavam testes de unidade.

### Casos

| Teste | Prova |
|---|---|
| `CacheDeRevogadosNoRedisTest` | chave, valor e TTL exatos; nada gravado com o token vencido (0 ms e 999 999 ns não, 1 ms sim); não lança ao gravar nem ao ler; resposta nula ou falsa é «não está»; log só na mudança de estado, percebida por leitura ou por gravação, sem o `jti` |
| `LimpezaDeTokensTest` | o expurgo roda uma vez; as três contagens saem no lugar certo; falha sobe sem anunciar contagem |

O segundo fecha o buraco declarado na expectativa (a linha de log do expurgo).

### Resultado

| Alvo | Resultado |
|---|---|
| `task mutation:diff` | 79 de 99 (80%), força 100%; antes, 67 (68%) |
| `task test` | 837 testes, 0 falhas |
| `task lint` | Checkstyle 0, SpotBugs 0 |

Os testes já nasceram verdes: o código existia. O PIT não muta chamada de log, então o `LimpezaDeTokensTest` foi conferido
à mão numa cópia descartável: com duas contagens trocadas, falha.

Seguem sem unidade os 20 mutantes de `AccessTokensRevogadosJdbc`, `RefreshTokenStoreJdbc` e `PasswordResetTokenStoreJdbc`:
são SQL, provados pelos testes de integração, e um dublê de `JdbcTemplate` só repetiria a consulta.

A CI do PR #20 reprovou em `task cover` por um teste instável, `RevogacaoComDependenciaForaIT`: religado o proxy, o pool
ainda entregava conexão cortada usada há menos de 500 ms e o cadastro da preparação do caso seguinte levava 500. A
preparação agora descarta as conexões e espera o banco atender. Causa proposta `E`, sem confirmação do Arthur.
