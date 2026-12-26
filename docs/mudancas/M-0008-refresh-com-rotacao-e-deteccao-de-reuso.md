---
id: M-0008
titulo: Renovar a sessão com rotação do refresh e revogar a família quando um token usado volta (POST /api/v1/auth/refresh)
origem: docs/fases/fase-1.md, seção «M-0008»; D7 aprovada em 2026-12-20; ADR-0001 (seções 2, 3 e 4); ADR-0002 (4.2, 4.3 B9, M4, E2E 2 do pedido); ADR-0004 (nota da M-0008)
status: fechada
expectativa_commit: 94decf5
ultimo_commit: 869e358
arquivos:
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/java/com/fintrack/security/SecurityConfig.java
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/java/com/fintrack/shared/openapi/OpenApiConfig.java
  - backend/src/main/resources/messages*.properties
  - docs/artifacts/api.yml
  - docs/artifacts/README.md   # SÓ o parágrafo «Estado»
fora_do_escopo:
  - Logout, apagar o cookie e revogar o `jti` (M-0009). Validação do bearer e `GET /users/me` (M-0029).
  - Reset e troca de senha revogando sessões (M-0011, M-0012).
  - Limite de taxa no refresh (ver P1). Os limites da M-0010 não mudam.
  - "Nenhuma migration: `refresh_tokens` (V4) já tem `parent_id`, `used_at`, `revoked_at` e `revoked_reason`. `schema.yml` não muda."
  - Evento `RefreshTokenReuseDetected` (ADR-0001 seção 2) - sem consumidor; nasce com o primeiro, como o `UserLoggedIn` na M-0007.
  - Expurgo das linhas vencidas de `refresh_tokens`.
  - "Passo de refresh no `tests/smoke/smoke.sh`, `Taskfile.yml`, `pom.xml`, `application*.yml`, compose, `.env.example`: nada muda."
  - "Serialização do refresh entre abas (`navigator.locks`, M4): é do front, M-0019."
testes:
  - backend/src/test/java/com/fintrack/auth/application/RefreshServiceTest.java
  - backend/src/test/java/com/fintrack/auth/api/RefreshWebTest.java
  - backend/src/test/java/com/fintrack/auth/RefreshE2E.java
  - backend/src/test/java/com/fintrack/auth/RefreshConcorrenteIT.java
  - backend/src/test/java/com/fintrack/auth/LoginComPapelRestritoIT.java
  - backend/src/test/java/com/fintrack/auth/LoginNoPerfilOpenApiIT.java
  - backend/src/test/java/com/fintrack/auth/application/LoginServiceTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/AuthConfigTest.java
  - backend/src/test/java/com/fintrack/users/application/VerifyCredentialsServiceTest.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
regras: [2, 4]
---

## O quê

`POST /api/v1/auth/refresh`, sem corpo, com o cookie `fintrack_rt`, devolve um access token novo e troca o cookie pelo
próximo refresh da mesma família; o anterior não vale mais. Reapresentar um refresh já usado revoga a família inteira e
responde 401 `token-reused`. De dois pedidos simultâneos com o mesmo token, nunca saem dois 200. Toda outra recusa
(cookie ausente ou desconhecido, token vencido ou revogado, usuário não ativo) é 401 `unauthenticated`.

## Por quê

Desde a M-0007 o access token dura 15 minutos e o refresh é gravado, mas nada o aceita: a sessão acaba em 15 minutos
(`LoginController.java`, `RefreshTokenStore.java` só com `inserir`). ADR-0001 seção 4 lista a rota; o pedido manda rotação
e detecção de reuso; D7 fixa 14 dias renovados a cada rotação, com teto de 30 dias por família.

## Como

### Portas e nomes que os testes usam

- `users.application.port.in`: `interface FindActiveUser { Optional<VerifiedUser> findActive(UUID id); }` (vazio para
  inexistente, apagado ou status diferente de `ACTIVE`; papéis lidos do banco na hora). Bean fora do perfil `openapi`.
- `users.application.port.out.UserStore`: `Optional<VerifiedUser> buscarAtivo(UUID id)`.
- `auth.application.port.in`: `interface Refresh { LoginResult refresh(RefreshCommand comando); }` e
  `record RefreshCommand(String refreshToken, String ip)`, com `toString` sem o token. A recusa é exceção:
  `NaoAutenticadoException` ou a nova `shared.problem.TokenReutilizadoException` (construtor sem argumento), mapeada no
  `ManipuladorDeProblemas` para 401 `token-reused` (os textos já existem nos bundles).
- `auth.application.port.out.RefreshTokenStore` ganha três métodos, todos na transação de quem chama:
  - `Optional<RefreshGravado> travarFamilia(byte[] hash)`: acha a linha pelo SHA-256, **trava a família inteira no banco
    até o fim da transação** e devolve o estado lido **depois** da trava;
  - `void rotacionar(UUID usado, NovoRefreshToken sucessor)`: no usado, `used_at = revoked_at = sucessor.criadoEm()` e
    `revoked_reason = 'ROTATED'` (DER do ADR-0001); insere o sucessor com `parent_id = usado`;
  - `int revogarFamilia(UUID familia, Instant quando)`: `REUSE_DETECTED` em toda linha da família com `revoked_at` nulo;
    devolve quantas.
- `record RefreshGravado(UUID id, UUID usuario, UUID familia, Instant expiraEm, Instant familiaCriadaEm, Instant usadoEm, Instant revogadoEm)`
  (`familiaCriadaEm` é o `created_at` da linha raiz; `usadoEm` e `revogadoEm` nulos quando não houve).
- `auth.application.RefreshService(FindActiveUser, RefreshTokenStore, AccessTokenIssuer, TrilhaDeAuditoria, Clock, TransactionOperations)`.
- `AuthConfig.ComBanco.refresh(FindActiveUser, RefreshTokenStore, AccessTokenIssuer, TrilhaDeAuditoria, Clock, PlatformTransactionManager)`
  e `AuthConfig.SemBanco.refresh()` (lança `UnsupportedOperationException` ao ser usado).
- `auth.api.RefreshController`, rota `POST /api/v1/auth/refresh`.

### A ordem no caso de uso, numa transação só

1. `travarFamilia(sha256(token))`; não achou: recusa, sem efeito e sem linha na trilha.
2. `usadoEm` preenchido (vencido ou não): `revogarFamilia`; se revogou alguma linha, uma linha
   `REFRESH_REUSE_DETECTED` (entidade `user` = o dono, ator nulo, IP, sem token nem hash). Desfecho: `token-reused`.
3. `revogadoEm` preenchido, ou `agora >= expiraEm`: recusa `unauthenticated`, sem efeito.
4. `findActive(usuario)` vazio: recusa `unauthenticated`, **sem consumir o token**.
5. Sucesso: refresh novo (32 bytes de `SecureRandom`, base64url), `expiraEm = min(agora + 14 dias, familiaCriadaEm + 30 dias)`,
   `rotacionar`, access de 15 minutos com os papéis atuais e `jti` novo. `LoginResult.refreshTokenTtl` é o que falta até
   `expiraEm`, e é o `Max-Age` do cookie. Tempo só pelo `Clock` (R9).

**A exceção é lançada depois da transação confirmada**, nunca dentro dela: lançar dentro desfaz a revogação.

### A corrida é do banco

Um `UPDATE ... WHERE family_id = ?` sozinho **não** basta: enquanto a rotação do token atual está sem commit, o reuso de um
antigo não enxerga o sucessor, que sobrevive (quem roubou o token fica com a sessão). A família tem de ser serializada no
banco (sugestão: `pg_advisory_xact_lock` sobre o hash do `family_id`, ou `SELECT ... FOR UPDATE` da linha raiz), com a
leitura do estado feita depois da trava. Trava em memória não serve.

### Rota, contrato e segurança

- `SecurityConfig`: só `POST /api/v1/auth/refresh` entra no `permitAll`, por método e rota. O javadoc e o comentário que
  citam «só o cadastro e o login» passam a citar o refresh.
- O controller lê o cookie por conta própria (ADR-0004, nota da M-0008): ausente ou vazio é 401 `unauthenticated`, sem
  chamar o caso de uso. 200 com `{"accessToken","tokenType":"Bearer","expiresIn"}` e o mesmo `Set-Cookie` do login
  (`Path=/api/v1/auth; Secure; HttpOnly; SameSite=Strict`, sem `Domain`). Os 401 não mandam `Set-Cookie` (P4). IP é o
  `remoteAddr`.
- OpenAPI: só 200 e 401; **o cookie não entra como parâmetro** (o navegador o manda sozinho, e parâmetro exigiria 400);
  o 401 traz os exemplos `unauthenticated` e `token-reused` (o segundo sai do `OpenApiConfig`: literal acentuado no
  controller é barrado pelo `SemMensagemSoltaTest`). Exemplo de token começa com `exemplo`. Chaves `openapi.refresh.*`
  nos dois bundles.

### Já decidido (não é pergunta)

- **Sem tolerância a refresh repetido entre abas:** o segundo uso é reuso e derruba a família (M4 do ADR-0002, aceito). O
  front serializa (M-0019). Mudar isso é ADR novo.
- **Validade:** renovada a cada rotação, com teto absoluto de 30 dias desde o login (D7).

## Perguntas para o Arthur

Os testes seguem a recomendação. Nada abaixo foi aprovado.

| # | Pergunta | Opções e consequência | Recomendação | O que muda se escolher outra |
|---|---|---|---|---|
| P1 | Limite de taxa no refresh? | (a) nenhum: o token tem 256 bits, não se adivinha; a rota pública faz uma consulta por pedido sem teto. (b) por IP (ex.: 30/min), reusando o `LimiteDeTaxa`: segura abuso, mas atrás do NAT ou do proxy (M-0021) derruba sessão de gente legítima | (a) | (b): `Cota` nova, construtor do `RefreshService`, `AuthConfigTest`, `RefreshServiceTest`, `RefreshWebTest` (429), `OpenApiCompletudeIT` (429) e `application.yml` |
| P2 | Token revogado sem nunca ter sido usado (o sucessor derrubado por um reuso; no futuro, o do logout) | (a) 401 `unauthenticated`. (b) `token-reused` quando o motivo é `REUSE_DETECTED`: o front poderia avisar o dono de que a sessão foi derrubada | (a): não houve reuso deste token, e o front leva ao login nos dois casos | (b): `RefreshGravado` leva o motivo; `RefreshE2E` (reuso) e `RefreshServiceTest.deve_recusar_sem_revogar_quando_o_token_foi_revogado_sem_ter_sido_usado` |
| P3 | Usuário não ativo no refresh (`LOCKED`, `PENDING_DELETION`, apagado) | (a) 401, nada consumido nem revogado: reativado, a sessão volta. (b) revogar a família: não volta, mas o `CHECK` de `revoked_reason` não tem motivo para isso (usar `LOGOUT` ou migration) | (a); a revogação na exclusão já é da M-0015 | (b): `RefreshE2E` e `RefreshServiceTest` (usuário não ativo), e a porta |
| P4 | O 401 apaga o cookie? | (a) não mexe: um 401 atrasado não apaga o cookie de um login mais novo; o token morto fica até o `Max-Age`. (b) `Max-Age=0` nos 401: navegador limpo | (a); quem apaga é o logout (M-0009) | (b): `RefreshWebTest` e `RefreshE2E` (as asserções de `Set-Cookie` nulo) |
| P5 | O que vai à trilha? | (a) uma linha por família derrubada, nada no refresh que vale. (b) também o refresh que vale: rastro completo, uma linha a cada 15 min por sessão. (c) uma linha por reapresentação: quem tem um token usado inunda a trilha | (a) | (b): `RefreshServiceTest` (rotação) e `RefreshE2E`; (c): os dois casos de «uma vez só» |
| P6 | Token já usado e já vencido | (a) ainda é reuso e derruba a família, que pode estar viva com o sucessor. (b) `unauthenticated` sem revogar: um ladrão que demorou 14 dias não é detectado | (a) | (b): `RefreshServiceTest.deve_tratar_como_reuso_mesmo_vencido...` |

## Riscos declarados

- Resposta do refresh perdida na rede: o cliente repete o token antigo, é reuso, e o usuário faz login de novo. É o preço
  da M4.
- Quem tem um refresh usado (vazado) derruba a sessão do dono uma vez. É o comportamento pedido.
- Sem limite de taxa (P1) e sem expurgo, `refresh_tokens` cresce uma linha por rotação (até ~2 900 por sessão de 30 dias).
- Com o usuário bloqueado, o access token já emitido segue até vencer (a checagem por requisição é a M-0029).

## Varredura do raio

Comandos, na raiz (`G='grep -rnI --exclude-dir=target --exclude-dir=.git --exclude-dir=node_modules'`):

| Comando | Achado | Destino |
|---|---|---|
| `$G 'implements RefreshTokenStore\|implements UserStore\|RefreshTokenStore\b.*->' backend/src` | o lambda do `LoginServiceTest`, a classe falsa do `VerifyCredentialsServiceTest`, `RefreshTokenStoreJdbc`, `UserStoreJdbc` | os dois testes em `testes:` (já ajustados); produção em `arquivos:` |
| `$G 'token-reused\|M-0008\|auth/refresh' .` (fora `docs/{mudancas,fases,adr}` e testes) | textos `problem.token-reused.*` já prontos nos bundles; comentário da `V4__refresh_tokens.sql`; `.claude/agents/qa-tester.md` | não mudam (migration aplicada não se edita) |
| `$G -i 'só o cadastro e o login\|cadastro e login são públicos' backend` | javadoc e comentário do `SecurityConfig` | em `arquivos:` |
| `$G 'token-reused' backend/src/test` antes desta ficha | `ExemplosDeErroTest` (tabela do catálogo) | não muda: a rota genérica dele só ganha o exemplo de `unauthenticated` |
| quem lista as rotas públicas (`LINHAS`, `permitAll`, `PUBLICAS_COM_401`) | `MatrizDeAutorizacao`, `MatrizDeAutorizacaoTest`, `MatrizDeAutorizacaoE2E` (esperava 400 de toda rota pública de produto), `OpenApiCompletudeIT` | em `testes:` |
| `$G 'login-controller\|CODIGO_POR_STATUS' backend/src` | `OpenApiConfig` | em `arquivos:` |
| `docs/artifacts/README.md`, «Estado» | cita as rotas de produto | em `arquivos:` |
| `LoginController`, `LoginResponse`, `LoginResult` | o refresh reusa o resultado e o DTO; assinatura não muda | `LoginWebTest` não muda |
| contextos de teste em cache | um contexto a mais estoura as 100 conexões do Postgres singleton (visto: 12 erros no `CadastroE2E`) | `@DirtiesContext` no `RefreshConcorrenteIT`, com a justificativa no código |

## Vermelho e conferência dos casos

No repositório o vermelho é de compilação: `task test:filtro -- 'RefreshServiceTest,RefreshWebTest'` sai com
`COMPILATION ERROR`, e todos os erros são de símbolos que esta ficha cria:

```
RefreshWebTest.java:[18,45] cannot find symbol          (port.in.Refresh)
RefreshServiceTest.java:[10,46] cannot find symbol      (port.out.RefreshGravado)
LoginServiceTest.java:[77,9] method does not override or implement a method from a supertype
AuthConfigTest.java:[85,9] cannot find symbol           (ComBanco.refresh)
```

`task lint` no repositório: verde (`BUILD SUCCESS`).

Os motivos foram conferidos num clone descartável, com uma implementação de referência (não está no repositório):

- `task api:export` e depois `task cover`: verde, 626 de unidade e 242 de `*IT`/`*E2E`, gates do JaCoCo cumpridos;
- **referência sem a trava da família:** os 3 casos do `RefreshConcorrenteIT` falham;
- **referência com trava em memória no lugar da do banco:** os 2 casos deterministas falham (o de 20 threads passa, numa
  instância só);
- `task mutation` com a referência: **79%** (147 de 185; 30 sem cobertura, onde ficam os adaptadores JDBC, que só os `*IT` provam).

## Aprovação

O Arthur deu aval geral em 2026-12-25 para esta ficha e a M-0011: adotar a opção recomendada em cada decisão. P1 a P6
ficam na recomendação; ele não as examinou uma a uma.

## Pronto quando

- [x] `task test`, `task test:it` e `task test:e2e` verdes, com os testes de `testes:` (vermelhos no `expectativa_commit`)
- [x] `task cover` verde (gate PACKAGE de `com.fintrack.auth*`, 95% e 85%)
- [x] `task mutation` com 70% ou mais
- [x] `task lint`, `task api:check`, `task db:check` (nenhuma migration) e `task secrets` verdes
- [x] `docs/artifacts/api.yml` com a rota (200 e os dois 401) e o «Estado» do `docs/artifacts/README.md` no mesmo commit
- [x] E2E 2: cadastro, login, refresh, reuso do token antigo dá 401 `token-reused` e o mais novo passa a dar 401
- [x] `git diff <expectativa_commit> -- backend/src/test tests` vazio no diff da implementação

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito: CONFORME** (2026-12-25, implementação ainda não commitada, sobre `94decf5`). O diff faz o «O quê», e só ele.

- `task confrontar -- M-0008`: CONFORME (mecânico), 24 arquivos no escopo; `api.yml` e `docs/artifacts/README.md` mudaram.
- `git diff 94decf5 -- backend/src/test tests`: vazio.
- Suíte, rodada num clone do estado final: `task cover` verde (242 `*IT`/`*E2E`, gates do JaCoCo cumpridos); `task lint`,
  `task api:check` e `task db:check` verdes; `task mutation` 79% (145 de 183).
- `RefreshConcorrenteIT` repetido 8 vezes, com sementes diferentes: 8 verdes (mais a do `cover`).
- `api.yml` comparado por estrutura com o de `94decf5`: só entrou o caminho do refresh; o resto é igual (o `LoginRequest`
  mudou de posição no texto).

**Mutantes** (em clones no scratchpad, um de cada vez; `sha256sum` igual antes e depois em todos; o repositório não foi mutado):

- Unidade, 16 de 16 mortos: exceção lançada dentro da transação; validade conferida antes do uso; `revogadoEm` ignorado;
  fronteira da validade; auditoria sem olhar o retorno; ator na linha do reuso; sem teto de 30 dias; `Max-Age` fixo; teto
  contado de agora; token no `toString`; cookie vazio aceito; IP do `X-Forwarded-For`; `permitAll` sem método;
  `token-reused` virando `unauthenticated`; cookie sem `Secure`; login com família antiga.
- Integração, 8 de 9 mortos: sem `FOR UPDATE` (os 3 casos de corrida); trava só na linha apresentada (o caso do sucessor em
  voo); estado lido antes da trava; revogar linha já revogada; rotação sem `revoked_at`; busca do usuário sem `status`; sem
  `deleted_at`; sem o segundo exemplo de 401.
- Sobrevivente, equivalente: `FOR UPDATE` também na consulta do estado. A trava continua sendo tomada antes, então o
  comportamento não muda.

**Pontos conferidos:**

- Trava em READ COMMITTED com o token apresentado sendo a raiz: quem espera recebe a versão nova da linha, que continua
  com `parent_id` nulo, e o estado sai de um comando posterior. É o primeiro caso do `RefreshConcorrenteIT`.
- Deadlock: não achei caminho. Só a raiz é travada com `FOR UPDATE`; a FK do sucessor pede `KEY SHARE` no pai, na mesma
  transação; o login só insere famílias novas. `findActive` e a trilha usam a conexão da própria transação.
- Login depois da extração de `SessaoEmitida` e `RespostaDeSessao`: mesmos 14 dias, 15 minutos, atributos do cookie e
  ordem das gravações.
- Cookie malformado, repetido ou enorme, por socket cru (sonda temporária, fora do repositório): nunca 500 nem 200. 401,
  ou 400 do próprio conector para byte de controle e cabeçalho acima do limite.
- Log: nenhum `toString` novo leva token; o 401 não é logado.

**Observações, sem pedir mudança nesta ficha:**

- **Para a M-0009, a M-0011 e a M-0015:** quem revogar famílias (logout, reset de senha, exclusão) precisa travar a linha
  raiz de cada uma antes do `UPDATE`. Um `UPDATE` sozinho deixa vivo o sucessor de uma rotação em voo (o mutante da trava
  mostrou isso).
- A linha do reuso vai na mesma transação da revogação, como o «Como» pede: se a trilha falhar, a revogação desfaz junto.
- `Accept: text/html` rotaciona e responde 406. O `Set-Cookie` vai junto, então o navegador não perde a sessão.
- O `task secrets` só varre o histórico do git: repetir depois do commit.
- `task scan` e `task smoke` não rodaram (nada de dependência, compose ou smoke mudou; não estão no «Pronto quando»).
- Commits: nenhum da implementação ainda.

### Fechamento

- Commits: `94decf5` (expectativa), `869e358` (implementação).
