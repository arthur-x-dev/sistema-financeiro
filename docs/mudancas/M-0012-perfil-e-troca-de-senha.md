---
id: M-0012
titulo: Editar o próprio perfil com lock otimista e trocar a própria senha encerrando as outras sessões
origem: docs/fases/fase-1.md, seção «M-0012» e D8; ADR-0001 (seções 2, 3 e 4); ADR-0002 (M5); ADR-0004; TODO.md («Decidir na M-0012: o que sobe users.version»)
status: em-execucao
expectativa_commit: 78788f6
arquivos:
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/java/com/fintrack/security/**
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/resources/messages*.properties
  - docs/artifacts/api.yml
  - docs/artifacts/README.md   # SÓ o parágrafo «Estado»
fora_do_escopo:
  - "Migration: nenhuma (a V8 continua reservada para a M-0014)."
  - "Claim nova no JWT (`sid`, `fam`), mudança no `Path` do cookie `fintrack_rt` e revogação de access token já emitido na troca de senha (D8)."
  - "E-mail avisando da troca de senha; trocar o e-mail; lista de sessões."
  - "O 500 do cadastro com U+0000 no nome (item do TODO, ficha própria)."
  - "503 para banco fora nestas rotas: seguem em 500 (o filtro do bearer já responde 503)."
  - "`shared/openapi/**`, `shared/audit/**`, `backend/pom.xml`, `Taskfile.yml`, compose, `.env.example`, CI, `frontend/**`, `TODO.md`."
testes:
  - backend/src/test/java/com/fintrack/users/application/UpdateProfileServiceTest.java
  - backend/src/test/java/com/fintrack/users/application/OwnPasswordServiceTest.java
  - backend/src/test/java/com/fintrack/users/application/VerifyCredentialsServiceTest.java
  - backend/src/test/java/com/fintrack/users/api/EditarPerfilWebTest.java
  - backend/src/test/java/com/fintrack/users/api/MeWebTest.java
  - backend/src/test/java/com/fintrack/users/infrastructure/PerfilNaPortaIT.java
  - backend/src/test/java/com/fintrack/users/PerfilE2E.java
  - backend/src/test/java/com/fintrack/users/PerfilConcorrenteIT.java
  - backend/src/test/java/com/fintrack/auth/application/ChangeOwnPasswordServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/AuthenticateServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/LoginServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/RefreshServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/ResetPasswordServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/ForgotPasswordServiceTest.java
  - backend/src/test/java/com/fintrack/auth/api/TrocaDeSenhaWebTest.java
  - backend/src/test/java/com/fintrack/auth/LinksDeSenhaNaPortaIT.java
  - backend/src/test/java/com/fintrack/auth/TrocaDeSenhaE2E.java
  - backend/src/test/java/com/fintrack/auth/TrocaDeSenhaConcorrenteIT.java
  - backend/src/test/java/com/fintrack/auth/LoginNoPerfilOpenApiIT.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/shared/web/CorsPorAmbienteWebTest.java
  - tests/smoke/smoke.sh
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
regras: [2, 4]
---

## O quê

`PATCH /api/v1/users/me` edita nome, `locale` e `timezone` do próprio usuário, com `If-Match` sobre a `ETag` do
`GET`: versão velha é 409 e campo fora dessa lista é 400. `PUT /api/v1/users/me/password` confere a senha atual,
grava a nova, encerra **todas** as sessões e os links de redefinição pendentes e devolve uma sessão nova a quem pediu.

## Por quê

As duas rotas estão no ADR-0001 (seção 4) e na fase 1. O TODO deixou para esta ficha decidir o que sobe
`users.version`: hoje o login em curso confere essa versão (`VerifyCredentialsService.stillValid`), e editar o perfil
no meio de um login daria 401 e contaria no bloqueio do dono.

## Como

- **Perfil**: fica em `users`. `UPDATE` condicional em `users.version` (sem `select … for update`), sobe a versão em 1.
- **Troca de senha**: a rota é `/api/v1/users/me/password`, o controller e o caso de uso moram em **`auth`**, que já
  tem sessões, links e bloqueio e fala com `users` só pela porta de entrada (como em `ResetPasswordService`). Uma
  transação só: não existe senha trocada com sessão antiga viva.
- **Login em curso**: `stillValid` deixa de comparar `version` e passa a comparar um **carimbo** opaco derivado de
  `password_hash` (por exemplo `encode(sha256(convert_to(password_hash,'UTF8')),'hex')` no SQL; os testes não fixam o
  algoritmo). O carimbo nunca é o hash e não sai em `toString`, log ou resposta.

### Nomes que os testes usam

Em `users.application.port.in`:

- `UserProfile(id, email, displayName, roles, locale, timezone, long version)`
- `interface UpdateProfile { UserProfile update(UpdateProfileCommand c); }`
- `record UpdateProfileCommand(UUID usuario, long versaoEsperada, String displayName, String locale, String timezone,
  String ip)`, com `toString` sem nome nem IP; campo ausente é `null`
- `interface OwnPassword { Optional<VerifiedUser> check(UUID id, String password); boolean replace(VerifiedUser
  checked, String newPassword); }`
- `VerifiedUser(id, roles, String carimbo)`, com `toString` sem o carimbo

Em `users.application`: `UpdateProfileService(UserStore, TrilhaDeAuditoria, Clock, TransactionOperations)` e
`OwnPasswordService(UserStore, PasswordHasher, Clock)`, ambos `final`.

Em `UserStore`: `Optional<UserProfile> atualizarPerfil(UUID id, long versao, String displayName, String locale,
String timezone, Instant quando)` (`null` mantém); `Optional<CredencialArmazenada> buscarCredencial(UUID id)` (só ativo
e não excluído); `boolean trocarSenhaSeInalterada(UUID id, String carimbo, String passwordHash, Instant quando)`;
`travarSeInalterado(UUID id, String carimbo)`; `CredencialArmazenada(id, passwordHash, status, roles, carimbo)`.

Em `auth`: `interface ChangeOwnPassword { LoginResult change(ChangeOwnPasswordCommand c); }` e `record
ChangeOwnPasswordCommand(UUID usuario, String currentPassword, String newPassword, String ip)` (sem senha nem IP no
`toString`), em `application.port.in`; `application.ChangeOwnPasswordService(OwnPassword, PasswordResetTokenStore,
RefreshTokenStore, AccessTokenIssuer, BloqueioDeLogin, TrilhaDeAuditoria, Clock, TransactionOperations)`;
`api.ChangePasswordController`; `PasswordResetTokenStore.int invalidar(UUID usuario, Instant quando)`.

`UsersConfig` e `AuthConfig` precisam de bean também no perfil `openapi` (`SemBanco`).

### Contrato do PATCH

- `GET /users/me` passa a responder `ETag: "<version>"` (forte). O corpo não muda.
- `PATCH` exige `If-Match` exatamente na forma `"(0|[1-9][0-9]{0,17})"`. Ausente ou em outra forma (`*`, `W/`, lista,
  sem aspas): 400 `validation`, campo `If-Match`. Versão diferente: 409 `conflict`. Sucesso: 200 com o `MeResponse` de
  sempre (6 campos) e a `ETag` nova.
- Só `application/json` (senão 415). Campo ausente mantém o valor. `null` explícito, tipo errado (número, booleano,
  lista, objeto; sem coerção para texto), campo desconhecido (`roles`, `status`, `id`, `version`, `email`, `password`,
  `deletedAt`…), `{}`, corpo vazio, `null`, lista, texto solto, JSON truncado ou muito aninhado: 400 `validation`, sem
  gravar nada e nunca 500.
- `displayName`: `strip()`, depois 1 a 100. Recusa controles (inclusive U+0000, quebra de linha e tabulação), controles
  bidi, U+2028/2029, surrogate solto e nome sem nenhum caractere visível. ZWJ dentro de emoji, outros alfabetos e
  `<b>` entram como texto.
- `locale`: só `pt-BR`, com essa caixa.
- `timezone`: id de `ZoneId.getAvailableZoneIds()`, com a caixa exata (inclui `UTC` e apelidos antigos). Offset
  (`+03:00`, `Z`, `GMT+3`, `UTC+3`) é 400.
- Zero linhas no `UPDATE`: relê o perfil; sumiu (bloqueado ou excluído) é 401, existe é 409.
- Auditoria `PROFILE_UPDATED`, `details = {"fields": [...]}` com os **nomes** enviados (ordem `displayName`, `locale`,
  `timezone`), sem valores. Sempre grava e sobe a versão, mesmo com os mesmos valores.
- CORS: `If-Match` entra nos cabeçalhos aceitos e `ETag` nos expostos.

### Contrato da troca de senha

- Corpo `{currentPassword (1 a 128), newPassword (12 a 128)}`; campo desconhecido é 400; nova igual à atual é 400 no
  campo `newPassword`, antes do caso de uso.
- **Senha atual errada: 400 `validation`, campo `currentPassword`** (não 401, para o front não confundir com sessão
  expirada).
- Limite: o `BloqueioDeLogin` com a chave exata `troca-de-senha:<id do usuário>` (5 erros bloqueiam 1 min, dobrando até
  15). Bloqueado: 429 `rate-limited` com `Retry-After`, sem auditoria. O login do dono não é afetado. Acerto libera
  depois do commit.
- Ordem: reservar; `check` (Argon2, fora da transação); na transação: `links.invalidar`, `senhas.replace` (`false`
  desfaz tudo e responde como senha errada), `sessoes.encerrarSessoes`, sessão nova inserida, auditoria.
- Sucesso: 200 com `LoginResponse` e cookie `fintrack_rt` novo, com os mesmos atributos do login.
- Auditoria `PASSWORD_CHANGED`, `PASSWORD_CHANGE_FAILED` e `PASSWORD_CHANGE_BLOCKED` (ator e entidade `user` = o
  próprio; IP; `details` nulo).

### Contrato OpenAPI

`PATCH` 200/400/401/409 com o parâmetro `If-Match` obrigatório; `PUT` 200/400/401/429 com `Retry-After`; `ETag`
documentada nos 200 de `GET` e `PATCH`; `security: bearer`; exemplos; textos nos dois bundles.

## Decisões

Adotadas pela recomendação, sob o aval geral do Arthur de 2026-12-26; ele não as examinou uma a uma. A decisão 2
é exceção: contrariava a tabela do ADR-0001, foi perguntada à parte, e o Arthur escolheu «em `auth`, com nota no ADR».

| # | Decisão | Alternativa recusada | Consequência |
|---|---|---|---|
| 1 | A troca encerra **todas** as sessões e **abre uma nova** na resposta | Manter a atual: o cookie não chega a `/users/me` (`Path=/api/v1/auth`); exigiria mudar o cookie ou a rota (ADR) ou claim `sid` | Mesmo efeito do D8, com a sessão rotacionada. O front troca o access token; se a resposta se perder, a pessoa entra de novo |
| 2 | Controller e caso de uso da troca em `auth` | Controller em `users` com porta implementada por `auth` (`users` passaria a conhecer token e cookie); evento de domínio (não garante a mesma transação sem mais peça) | A rota e o dono do dado não mudam. A tabela da seção 4 do ADR-0001 dizia módulo `users`; a nota de 2026-12-26 nela registra a mudança |
| 3 | Access tokens já emitidos, o atual inclusive, valem até expirar (até 15 min) | Revogar por `jti` | É o D8. Quem roubou um access token segue com ele até vencer |
| 4 | `ETag` + `If-Match` obrigatório; versão velha é 409 | `version` no corpo (M5 manda 400); 412 (no catálogo vira `request-rejected`); 428 | Cliente que não manda `If-Match` leva 400 |
| 5 | `users.version` é o lock da linha; o login em curso confere o carimbo da senha | Editar perfil não subir a versão (perde o lock); coluna nova (migration) | Sem migration. A `ETag` também muda depois da troca de senha |
| 6 | `locale` só `pt-BR` | Aceitar qualquer BCP 47 | Idioma novo é ficha nova |
| 7 | Limite da senha atual por usuário, reusando o bloqueio do login com chave própria | Sem limite; usar a chave do e-mail (um ladrão de access token bloquearia o login do dono) | Ladrão tem 5 tentativas e depois espera; o dono pode usar «esqueci minha senha» |
| 8 | A troca invalida os links de redefinição pendentes | Deixar vivos | Um `forgot` concorrente pode criar link novo depois; ele vai para a caixa do dono |
| 9 | Sem e-mail de aviso | Enviar pelo `notifications` | O dono não é avisado se outra pessoa trocar a senha com um token roubado e a senha atual |
| 10 | A troca não libera o bloqueio de login por e-mail | Liberar | Quem estava bloqueado espera o prazo |

## Corridas

- Duas edições com a mesma versão: uma 200, outra 409 (`PerfilConcorrenteIT`, segurada por gatilho).
- Duas trocas de senha juntas: uma 200, outra 400, uma sessão viva. `UPDATE` condicional no carimbo; **não** fazer
  `for share` e depois `update` (as duas travariam uma à outra).
- Troca × redefinição com link vivo: um vence, sem deadlock. Ordem de travas: linhas de `password_reset_tokens`,
  depois `users`, depois as raízes das famílias de refresh (a mesma do `ResetPasswordService`).
- Login em curso × troca: o login que já travou a linha termina e a troca encerra a sessão dele; login com a senha
  velha durante a troca não confirmada é 401.
- Edição de perfil × login: o login não se importa (carimbo).
- Refresh em voo com o cookie antigo: 401 `unauthenticated` (família encerrada), não `token-reused`.

## O que as fichas seguintes precisam saber

- M-0014: nenhuma tabela nova; a exportação já pega o perfil. M-0015: nada novo.
- M-0019 (front): serializar a troca de senha no mesmo Web Lock do refresh. Um `Set-Cookie` de rotação anterior que
  chegue atrasado pode sobrescrever o cookie novo. As outras abas compartilham o cookie novo. Guardar a `ETag`.

## Tamanho

M, no limite de cima: a referência descartável ficou em 16 arquivos novos e 15 alterados de produção, cerca de 700
linhas, sem contar `api.yml`. Daria para cortar em perfil e troca de senha; **não recomendo**: a decisão sobre
`users.version` amarra as duas, e o corte dobraria o custo de matriz, contrato e smoke.

## Riscos declarados

- Os das decisões 3, 8, 9 e 10.
- Conta bloqueada ou excluída entre a autenticação e o `check` responde 400 de senha atual, não 401.
- Banco caindo no meio do pedido: 500.
- Chaves JSON repetidas no mesmo corpo: comportamento não fixado.
- Os índices usados já existem (`pk_users`, `ux_password_reset_tokens_vivo`, `ix_refresh_tokens_usuario_expiracao`):
  `explain` no Postgres 16 com as migrations atuais mostrou uso de índice nos dois `UPDATE` novos.

## Varredura do raio

Rodada em `backend/src`:

- `grep -rlE "implements (UserStore|PasswordResetTokenStore|VerifyCredentials)\b|…"`: dublês em
  `ResetPasswordServiceTest`, `ForgotPasswordServiceTest` e `VerifyCredentialsServiceTest` (atualizados); em produção,
  `UserStoreJdbc`, `PasswordResetTokenStoreJdbc`, `VerifyCredentialsService`.
- `grep -rlE "new (VerifiedUser|UserProfile|CredencialArmazenada)\("`: `AuthenticateServiceTest`, `LoginServiceTest`,
  `RefreshServiceTest`, `MeWebTest` (atualizados); em produção, `UserStoreJdbc` e `VerifyCredentialsService`.
- `grep -rl "travarSeInalterado\|carimbo\|\.version()" main`: só `UserStore`, `UserStoreJdbc`, `VerifyCredentialsService`.
- `grep -rl "users/me"` e `"LINHAS"`: matriz de autorização (2 linhas `USER` novas; o E2E passa a criar um usuário por
  linha e mandar `If-Match` ou o corpo da troca), `LoginNoPerfilOpenApiIT`, `OpenApiCompletudeIT`, `MeWebTest`.
  `LogoutE2E`, `MeE2E`, `JwtAdulteradoE2E` e `RevogacaoComDependenciaForaIT` só usam o `GET` e não mudam.

## Vermelho e conferência dos casos

Medido num clone descartável sobre `708347f`, com um esqueleto só de tipos (sem comportamento; o carimbo do
esqueleto é a própria versão). O esqueleto não entra em commit. Sobre `708347f` puro, a árvore de testes não compila.

`task test`:

```
[ERROR] Tests run: 968, Failures: 140, Errors: 2, Skipped: 0

users.api.EditarPerfilWebTest                 105, falhas 104   (sem rota PATCH: 405)
auth.api.TrocaDeSenhaWebTest                   21, falhas 20    (controller vazio)
auth.application.ChangeOwnPasswordServiceTest   8, falhas 6, erros 2
users.application.UpdateProfileServiceTest      5, falhas 5
users.application.OwnPasswordServiceTest        5, falhas 3
users.api.MeWebTest                             6, falha 1      (sem ETag)
shared.web.CorsPorAmbienteWebTest               5, falha 1      (sem If-Match/ETag no CORS)
```

`task test:filtro` nas classes de IT e E2E novas ou alteradas:

```
[ERROR] Tests run: 52, Failures: 22, Errors: 8, Skipped: 0

users.PerfilE2E                        13, falhas 12, erro 1
users.infrastructure.PerfilNaPortaIT    9, erros 4
users.PerfilConcorrenteIT               1, falha 1
auth.TrocaDeSenhaE2E                    4, erros 3
auth.TrocaDeSenhaConcorrenteIT          4, falhas 4
auth.LinksDeSenhaNaPortaIT              1, falha 1
auth.LoginNoPerfilOpenApiIT             1, falha 1
security.MatrizDeAutorizacaoE2E         5, falhas 2
contract.OpenApiCompletudeIT           14, falha 1
```

O que passa já no esqueleto são os casos negativos (porta vazia não grava; 401 sem bearer).

**Conferência de que ficam verdes**, com uma referência descartável em outro clone: `task cover` verde (968 de
unidade, 368 de IT e E2E, gate do JaCoCo), `task lint`, `task api:check`, `task db:check`, `task secrets` e
`task smoke` verdes. `task mutation:diff`: **80%** (24 de 30) só com as classes da M-0012; **81%** (98 de 121) contra o
`origin/main` de `c26cc02`, que ainda inclui as classes da M-0009 (com os testes de `29e5cdf` no clone).

**Mutantes nas corridas**, na referência, um de cada vez e restaurados: `UPDATE` do perfil sem a condição de versão
(morto por `PerfilConcorrenteIT`); `stillValid` sem o carimbo e `UPDATE` da senha incondicional (mortos, cada um por um
caso de `TrocaDeSenhaConcorrenteIT`); links invalidados depois do `UPDATE` de `users` (deadlock, 500, morto pelo caso
troca × redefinição).

## Pronto quando

- [ ] Os testes de `testes:` passam (vermelhos em `expectativa_commit`).
- [ ] `task test`, `task test:it`, `task test:e2e`, `task cover`, `task lint`, `task api:check`, `task db:check` e
  `task secrets` verdes.
- [ ] `task mutation:diff` com 70% ou mais (a CI cobra; `task mutation` verde não basta).
- [ ] `docs/artifacts/api.yml` regenerado e o parágrafo «Estado» de `docs/artifacts/README.md` no mesmo commit.
- [ ] `task smoke` passa pelo passo 7d.

## Confronto

_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
