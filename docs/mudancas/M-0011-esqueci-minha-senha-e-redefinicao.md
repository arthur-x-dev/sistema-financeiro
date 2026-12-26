---
id: M-0011
titulo: Redefinir a senha por um link de uso único enviado por e-mail, encerrando as sessões
origem: docs/fases/fase-1.md (M-0011, D6 e D8), ADR-0001 (tabelas, rotas, módulos), ADR-0002
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: a7a3bea
ultimo_commit: af8cc37
arquivos:
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/java/com/fintrack/notifications/**
  - backend/src/main/java/com/fintrack/security/SecurityConfig.java
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/java/com/fintrack/shared/openapi/OpenApiConfig.java
  - backend/src/main/resources/db/migration/V5__*.sql
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-prod.yml
  - backend/src/main/resources/messages*.properties
  - backend/pom.xml             # só a dependência spring-boot-starter-mail
  - docker-compose.yml          # FINTRACK_APP_BASE_URL e FINTRACK_FORGOT_LIMIT_PER_IP no app
  - .env.example
  - README.md
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
  - docs/fases/fase-1.md        # SÓ a numeração das migrations (M-0011 = V5, M-0009 = V6)
fora_do_escopo:
  - logout e revogação do access token por jti (M-0009); o access token emitido vale até expirar
  - troca de senha com a pessoa logada e «manter a sessão atual» (M-0012)
  - exportação e exclusão de dados (M-0014, M-0015); só ficam anotadas abaixo
  - telas e a rota /redefinir-senha do front (M-0018, M-0020)
  - tabela, regras, webhook e preferências de notificação (Fase 4)
  - verificação de e-mail; outbox, fila ou reenvio automático do e-mail
  - limpeza das linhas vencidas de password_reset_tokens (entra no job da M-0009)
  - editar V1 a V4
testes:
  - backend/src/test/java/com/fintrack/architecture/EmailArquiteturaTest.java
  - backend/src/test/java/com/fintrack/auth/ConfiguracaoDeRedefinicaoInvalidaIT.java
  - backend/src/test/java/com/fintrack/auth/LimiteComRedisForaIT.java
  - backend/src/test/java/com/fintrack/auth/LoginComPapelRestritoIT.java
  - backend/src/test/java/com/fintrack/auth/LoginNoPerfilOpenApiIT.java
  - backend/src/test/java/com/fintrack/auth/RedefinicaoComSmtpForaIT.java
  - backend/src/test/java/com/fintrack/auth/RedefinicaoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/auth/RedefinicaoDeSenhaE2E.java
  - backend/src/test/java/com/fintrack/auth/api/RedefinicaoDeSenhaWebTest.java
  - backend/src/test/java/com/fintrack/auth/application/ForgotPasswordServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/LoginServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/RefreshServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/ResetPasswordServiceTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/AuthConfigTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/AvisoDeRedefinicaoPorEmailTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/LimiteDeTaxaContrato.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/LimiteDeTaxaEmMemoriaTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ratelimit/LimiteDeTaxaNoRedisIT.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/build/LimiteConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/build/RedefinicaoConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/testsupport/CaixaDeEmail.java
  - backend/src/test/java/com/fintrack/testsupport/Containers.java
  - backend/src/test/java/com/fintrack/testsupport/DoisPapeis.java
  - backend/src/test/java/com/fintrack/testsupport/Imagens.java
  - backend/src/test/java/com/fintrack/testsupport/ImagensSincronizadasTest.java
  - backend/src/test/java/com/fintrack/testsupport/LimitesDeTaxaNoAmbiente.java
  - backend/src/test/java/com/fintrack/users/application/ChangePasswordServiceTest.java
  - backend/src/test/java/com/fintrack/users/application/VerifyCredentialsServiceTest.java
  - tests/smoke/smoke.sh
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
regras: [2, 4]
---

## O quê

`POST /api/v1/auth/password/forgot` responde 202 sem corpo, exista ou não o e-mail, e, se a conta está ativa, manda um
link de uso único que vale 30 minutos; `POST /api/v1/auth/password/reset` usa o link para trocar a senha e encerrar todas
as sessões da conta.

## Por quê

`docs/fases/fase-1.md`, M-0011: quem esquece a senha não tem como voltar. O ADR-0001 já prevê a tabela
`password_reset_tokens`, as duas rotas e a porta `notifications.application.port.in.NotificationSender`.

## Como

### Rotas

| Rota | Corpo | Sucesso | Erros |
|---|---|---|---|
| `POST /api/v1/auth/password/forgot` (pública) | `{email}` (formato de e-mail, até 254) | 202 sem corpo | 400 `validation`, 429 `rate-limited` com `Retry-After` |
| `POST /api/v1/auth/password/reset` (pública) | `{token, password}`: token até 128; senha 12 a 128, como no cadastro | 204 sem corpo e sem cookie | 400 `validation` |

O OpenAPI das duas rotas traz exemplo do pedido (o `OpenApiCompletudeIT` já cobra).

Token desconhecido, usado, vencido ou de conta não ativa: o mesmo 400 `validation` com
`errors[{field: "token", message: <validation.reset-token>}]`. As rotas são liberadas por (método, rota). O IP é o da
conexão, nunca o `X-Forwarded-For`.

### Pedido (`ForgotPasswordService`)

1. Na thread do pedido, só os limites: primeiro o do IP, depois o do e-mail. Nada que dependa de a conta existir.
2. O resto vai para um executor próprio e limitado (2 threads, fila de 100): procura a conta ativa, grava o token e a
   linha `PASSWORD_RESET_REQUESTED` numa transação e, **depois do commit**, envia o e-mail ao endereço **guardado** (nunca
   ao digitado). Fila cheia: 202 do mesmo jeito, com aviso no log. Sem `CallerRuns`. O `correlationId` (MDC) vai junto.
   O bean do executor não pode virar o `Executor` padrão do Spring.
3. Conta inexistente, `LOCKED`, `PENDING_DELETION` ou apagada: nada é gravado, enviado ou auditado.
4. **SMTP fora do ar**: a resposta não muda. A falha grava `PASSWORD_RESET_EMAIL_FAILED` na trilha (entidade = usuário) e
   um aviso no log só com o nome da classe da exceção (a mensagem do JavaMail traz o endereço). O pedido **se perde**: o
   token em claro não é guardado, então não há reenvio; a pessoa pede de novo (e isso conta nos 3 por hora).

### Token e link

32 bytes de `SecureRandom` em base64url (43 caracteres); no banco, só o SHA-256. Vale 30 minutos pelo `Clock` (vencido
quando `agora >= expires_at`). Pedido novo marca os anteriores como usados, serializado por usuário no banco (trava por
usuário), para o índice único nunca estourar.

Link: `{base}/redefinir-senha#token=<token>`. A base vem de `fintrack.app.base-url`
(`${FINTRACK_APP_BASE_URL:http://localhost:8088}`; em `prod`, sem padrão), **nunca** do `Host`, `Forwarded` ou `Origin`.
O token vai no fragmento, que o navegador não manda ao servidor nem no `Referer`. `/redefinir-senha` é a rota que o front
terá de criar (M-0018/M-0020); até lá o link abre uma página que não existe e o reset se faz pela API. A base precisa ser
`http`/`https` absoluta, sem query nem fragmento; a barra final é tirada.

### Redefinição (`ResetPasswordService`), uma transação, nesta ordem

1. Consome o token com um só `update ... where used_at is null and expires_at > ? returning user_id`. Nada: 400, sem
   gastar Argon2.
2. Troca a senha (`users.application.port.in.ChangePassword`; só conta ativa; `version + 1`). **Antes** de revogar.
3. Encerra as sessões: trava a linha raiz de **todas** as famílias do usuário (`order by id for update`) e só então, em
   outro comando, `update` das linhas não revogadas, motivo `LOGOUT`.
4. Audita `PASSWORD_RESET` (ator = o usuário).

Depois do commit, libera o bloqueio de login do e-mail (M-0010).

**Corridas.** Rotação em curso: sem a trava da raiz, o sucessor ainda sem commit escaparia do `update` (confronto da
M-0008). Login em curso com a senha antiga: o `LoginService` passa a chamar, **dentro** da transação que grava a sessão,
`VerifyCredentials.stillValid(usuario)` (`select ... for share` na linha do usuário, conferindo `version` e status); falso
é 401, `LOGIN_FAILED`, sem sessão, e o bloqueio só é liberado depois de a sessão abrir. **Ordem de travas**: a redefinição
pega a linha de `users` com um `update` comum (`NO KEY UPDATE`) e depois as raízes; o refresh pega a raiz e, pela FK do
sucessor, `KEY SHARE` em `users`, que é compatível. **Nunca `for update` na linha de `users`**: daria deadlock.

### Limites (D6, reusando a M-0010)

Duas cotas novas no `LimiteDeTaxa`: `ESQUECI_POR_IP` (10 por hora, `FINTRACK_FORGOT_LIMIT_PER_IP`, zero derruba a partida)
e `ESQUECI_POR_EMAIL` (3 por hora, fixo; a chave normaliza a caixa e é um HMAC com domínio próprio). Reposição contínua.
O limite por e-mail vale para qualquer e-mail, exista ou não, então o 429 não revela nada. Redis fora: memória da
instância, como na M-0010. O `reset` não tem limite: o token tem 256 bits e o inválido custa uma consulta.

### Banco

**V5** (`V5__tokens_de_redefinicao_de_senha.sql`): `password_reset_tokens(id uuid PK, user_id uuid not null FK restrict,
token_hash bytea not null unique, expires_at timestamptz not null, used_at timestamptz)`, com o índice único parcial
`(user_id) where used_at is null`. Sem GRANT próprio (o padrão do papel `fintrack_app` basta).

A `fase-1.md` reservava V5 para a M-0009 (que ainda não existe) e V6 para esta. Aplicar V6 antes faria o Flyway recusar a
V5 depois. **Esta usa V5; a M-0009 passa a V6; a M-0014 continua V7.** A numeração vive só na `fase-1.md`, não em ADR.

`revoked_reason`: o `CHECK` da V4 só aceita `LOGOUT`, `ROTATED` e `REUSE_DETECTED`. O reset grava `LOGOUT`; o que
distingue é a trilha (`PASSWORD_RESET`). Nenhuma tabela existente é alterada.

### `notifications` mínimo

`application.port.in.NotificationSender { void send(Email email) }` e `record Email(String to, String subject, String body)`
(`toString` sem conteúdo); adaptador SMTP em `notifications.infrastructure`. Sem tabela e sem regra. Só esse pacote
depende de `org.springframework.mail`/`jakarta.mail`.

### Configuração por perfil

| Item | Regra |
|---|---|
| Remetente | `fintrack.mail.from: ${FINTRACK_MAIL_FROM:nao-responder@fintrack.local}` |
| SMTP | em `prod`, `spring.mail.host: ${SPRING_MAIL_HOST:}`; em branco derruba a partida dizendo a variável |
| Base do link | em `prod`, `${FINTRACK_APP_BASE_URL:}`; em branco ou inválida derruba a partida dizendo a variável |
| Prazos do SMTP | `spring.mail.properties.mail.smtp.{connectiontimeout,timeout,writetimeout}` finitos (5000) |
| Saúde | `management.health.mail.enabled: false` (SMTP fora não põe o app em DOWN) |
| Perfil `openapi` | sem banco, Redis nem SMTP: `RequestPasswordReset` e `ResetPassword` que só lançam |
| Compose | o Mailpit já existe; o app ganha `FINTRACK_APP_BASE_URL` e `FINTRACK_FORGOT_LIMIT_PER_IP` com padrão |

### Portas e nomes que os testes usam

| Onde | Contrato |
|---|---|
| `users.application.port.in` | `FindActiveUserByEmail { Optional<UserContact> findActiveByEmail(String) }`; `record UserContact(UUID id, String email)` (`toString` sem e-mail); `ChangePassword { Optional<UserContact> changePassword(UUID id, String password) }`; `VerifyCredentials.stillValid(VerifiedUser)`; `record VerifiedUser(UUID id, List<String> roles, long version)` |
| `users.application.port.out` | `UserStore` ganha `buscarContatoAtivo(String email)`, `trocarSenha(UUID, String hash, Instant)`, `travarSeInalterado(UUID, long versao)`; `CredencialArmazenada(id, passwordHash, status, roles, long version)` |
| `users.application` | `ChangePasswordService(UserStore, PasswordHasher, Clock)` |
| `auth.application.port.in` | `RequestPasswordReset.request(ForgotPasswordCommand(email, ip))`; `ResetPassword.reset(ResetPasswordCommand(token, password, ip))` |
| `auth.application.port.out` | `PasswordResetTokenStore { substituir(NovoTokenDeReset); Optional<UUID> consumir(byte[] hash, Instant agora) }`; `NovoTokenDeReset(id, usuario, hash, criadoEm, expiraEm)`; `AvisoDeRedefinicao.enviar(email, token)`; `RefreshTokenStore.encerrarSessoes(UUID usuario, Instant)`; `Cota.ESQUECI_POR_IP`, `ESQUECI_POR_EMAIL` |
| `auth.application` | `ForgotPasswordService(LimiteDeTaxa, Executor, FindActiveUserByEmail, PasswordResetTokenStore, AvisoDeRedefinicao, TrilhaDeAuditoria, Clock, TransactionOperations)`; `ResetPasswordService(PasswordResetTokenStore, ChangePassword, RefreshTokenStore, BloqueioDeLogin, TrilhaDeAuditoria, Clock, TransactionOperations)` |
| `auth.api` | `PasswordResetController` |
| `auth.infrastructure` | `AvisoDeRedefinicaoPorEmail(NotificationSender, MessageSource, String base)`; `AuthConfig.SemBanco.requestPasswordReset()` e `resetPassword()`; `LimiteDeTaxaEmMemoria(clock, login, cadastro, esqueci, maxChaves)` |
| `shared.problem` | `TokenDeRedefinicaoInvalidoException` (sem argumentos) |
| `messages*` | `validation.reset-token`, `email.redefinicao.assunto`, `email.redefinicao.corpo` (`{0}` = link; o corpo diz «30 minutos»), `openapi.esqueci.*`, `openapi.redefinir.*` |
| Propriedades | `fintrack.app.base-url`, `fintrack.mail.from`, `fintrack.rate-limit.esqueci-por-hora-por-ip` |

## Decisões

**D8, respondida pelo Arthur em 2026-12-25: «Encerrar as sessões».** A redefinição por e-mail encerra todas; a troca de
senha logada (M-0012, fora daqui) encerra todas menos a atual; o access token já emitido vale até expirar, no máximo 15
minutos.

As demais foram **adotadas pela recomendação, sob o aval geral que o Arthur deu para esta ficha; ele não as examinou uma a
uma**.

| # | Adotada | Alternativa descartada | Consequência |
|---|---|---|---|
| 1 | Migration V5; M-0009 passa a V6 | V6 com `outOfOrder` | muda a tabela da `fase-1.md` |
| 2 | Motivo `LOGOUT` | novo `PASSWORD_RESET` no `CHECK` | o motivo sozinho não diz que foi reset; altera menos o banco e o DER |
| 3 | Envio em executor, sem outbox | outbox/fila com reenvio | e-mail perdido se o SMTP cair ou o processo reiniciar; a pessoa pede de novo |
| 4 | Token no fragmento da URL | query string | o front lê do `location.hash` |
| 5 | Pedido novo invalida o anterior | vários links vivos | quem pediu duas vezes usa o último |
| 6 | Só conta ativa recebe e redefine | e-mail «conta bloqueada» | bloqueado não sabe por quê |
| 7 | Redefinir libera o bloqueio de login | manter os 15 min | quem controla a caixa de e-mail entra na hora |
| 8 | 400 `validation` no campo `token` | 401, 404 ou código novo | nenhum código novo no catálogo do ADR-0004 |
| 9 | 3/h por e-mail fixo; 10/h por IP configurável | os dois configuráveis | igual ao bloqueio da M-0010 |
| 10 | Sem limite no `reset` | cota por IP | ver Riscos |

## Riscos

- **Negação do reset alheio**: quem sabe o e-mail gasta os 3 pedidos por hora e a vítima espera; cada pedido invalida o
  link anterior. Limite por IP reduz, não impede.
- **Tempo**: o 202 não depende da conta, mas não há teste de tempo estatístico; o que se prova é a estrutura (nada da conta
  na thread do pedido, unidade) e que o 202 chega com o SMTP mudo.
- **Fila em memória**: pedidos aceitos se perdem num reinício.
- **Access token** continua válido por até 15 minutos depois do reset (D8).
- **LGPD**: `password_reset_tokens` tem `user_id`: a M-0014 a exporta sem `token_hash`, e a M-0015 a apaga antes de
  `users`. A M-0012 deve invalidar os tokens de redefinição pendentes ao trocar a senha.

## Tamanho e corte

Estimativa (pela referência): perto de 50 arquivos fora de teste, acima de 30. Cabe cortar em M-0011a (`forgot`, `notifications`, tabela,
limite) e M-0011b (`reset`, sessões, corridas, login). **Recomendo não cortar**: a primeira metade sozinha manda um link
que não funciona. A decisão é do Arthur, no gate.

## Varredura do raio

| Procura | Achado | Destino |
|---|---|---|
| `grep -rnE 'implements (UserStore|RefreshTokenStore|VerifyCredentials)'` | `UserStoreJdbc`, `RefreshTokenStoreJdbc`, `VerifyCredentialsService`; dublês em `LoginServiceTest`, `RefreshServiceTest`, `VerifyCredentialsServiceTest` | produção em `arquivos:`; dublês atualizados aqui |
| `grep -rnE 'new (VerifiedUser|CredencialArmazenada|LimiteDeTaxaEmMemoria)\('` | `VerifyCredentialsService`, `UserStoreJdbc`, `LimiteConfig` | em `arquivos:` |
| `grep -rn 'Cota\b'` | `TetosPorIp`, `ChavesDoLimite`, as duas implementações, `LoginService`, `LimiteDoCadastroService` | em `arquivos:`; `TetosPorIp.de`/`banda` hoje tratam tudo que não é login como cadastro |
| rotas públicas (`permitAll`, listas de teste) | `SecurityConfig`, `MatrizDeAutorizacao`, `MatrizDeAutorizacaoTest` | atualizados |
| `grep -rnE '\bV[567]\b' docs` | `fase-1.md`: tabela de migrations, M-0009, M-0011 e o diagrama | em `arquivos:`, só a numeração |
| textos de «redefinir», `password/`, `M-0011` em `backend/src/main`, compose, `.env.example`, README, artefatos | nenhum | nada a corrigir |
| `TODO.md` (revogar famílias trava a raiz antes) | vale para o passo 3 da redefinição | coberto por `RedefinicaoConcorrenteIT` |

`tests/smoke/smoke.sh` ganhou o passo 9 (pedido, e-mail no Mailpit, redefinição, login com a nova). **Não foi rodado**:
precisa do compose com a implementação.

## Vermelho e conferência

**Vermelho** (2026-12-26): a suíte não compila, só por símbolos que ainda não existem (`task test:filtro`, o mesmo para
qualquer classe).

```
[ERROR] COMPILATION ERROR :
[ERROR]   symbol:   class UserContact
[ERROR]   symbol:   class ForgotPasswordCommand
[ERROR]   symbol:   class PasswordResetTokenStore
[ERROR]   symbol:   class NovoTokenDeReset
[ERROR]   symbol:   class ResetPasswordCommand
[ERROR]   symbol:   variable ESQUECI_POR_EMAIL
[ERROR]   symbol:   class TokenDeRedefinicaoInvalidoException
[ERROR]   symbol: class PasswordResetController
[ERROR]   symbol:   class ResetPasswordService
[INFO] BUILD FAILURE
```

(o javac para em 100 erros; a lista acima é uma amostra). `task lint` e `task secrets` verdes.

**Conferência dos testes.** Para saber que os casos podem ficar verdes, uma implementação de referência descartável foi
escrita num clone no scratchpad (nada dela está no repositório): `task verify` verde, 686 de unidade e 277 `*IT`/`*E2E`,
gates do JaCoCo cumpridos. A rodada levou 21 min porque a máquina suspendeu no meio (16 min num caso trivial). Mutantes
não foram aplicados (ficam para o confronto). `task mutation`, `task smoke` e `task api:check` não foram rodados.

**Ajuste na infraestrutura de teste.** O Postgres dos testes passa a `max_connections=300` (`Containers`). Cada contexto
Spring em cache segura um pool de 10, já são mais de 10 contextos, e com o padrão de 100 a suíte caía em «too many
clients» conforme a ordem sorteada (aconteceu na primeira rodada da referência: `CadastroConcorrenteIT` e
`RefreshConcorrenteIT`).

**Sem teste:** o tamanho do pool e da fila de envio e o executor não virar o padrão do Spring; análise estatística do
tempo do 202; TLS e autenticação do SMTP real; o comportamento do processo ao reiniciar com envios na fila.

## Aprovação

Aprovada pelo aval geral do Arthur de 2026-12-25 («Sim, igual às anteriores»): vale a opção recomendada em cada decisão,
inclusive a de não cortar a mudança em duas. Ele respondeu só a D8; as demais ele não examinou uma a uma.

## Pronto quando

- [x] `task test`, `task test:it` e `task test:e2e` verdes, com os testes de `testes:` (vermelhos no `expectativa_commit`)
- [x] `task cover` verde (gate PACKAGE de `com.fintrack.auth*`, 95% e 85%) e `task mutation` com 70% ou mais
- [x] `task lint`, `task api:check`, `task db:check` e `task secrets` verdes
- [x] `docs/artifacts/api.yml` (duas rotas), `schema.yml` (versão 5) e o «Estado» do `docs/artifacts/README.md` no mesmo commit
- [x] `task smoke` verde com o passo 9, num compose recriado pela implementação
- [x] `git diff <expectativa_commit> -- backend/src/test tests` vazio no diff da implementação

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito: CONFORME** (2026-12-26, commit `af8cc37` sobre a expectativa `a7a3bea`). O diff faz o «O quê», e só ele.

**Mecânico.** `task confrontar -- M-0011`: «CONFORME (mecânico)», todos os arquivos no escopo.
`git diff a7a3bea..af8cc37 -- backend/src/test tests` vazio.

**Suíte.**

| Comando | Resultado | Quem rodou |
|---|---|---|
| `task cover` | 686 de unidade e 277 `*IT`/`*E2E` verdes, gates do JaCoCo cumpridos | implementador; log conferido |
| `task mutation` | 189 de 250 mutações mortas (76%) | implementador; log conferido |
| `task api:check` | `OpenApiSnapshotIT` 2 de 2 | implementador; log conferido |
| `task smoke` | tudo respondeu, com o passo 9 (202, link no Mailpit, 204, senha antiga 401, nova 200), num compose recriado | implementador; log conferido |
| `task lint`, `task db:check`, `task secrets` | verdes | este confronto |

**O diff contra o «Como».** Rotas, pedido, token e link, ordem da redefinição, travas, login, limites, V5,
`notifications`, configuração por perfil e portas estão como descritos. Escolhas que a ficha não fixava, todas dentro de
`arquivos:` e sem mudar o comportamento pedido:

- `FilaDeEnvio` envolve o `ThreadPoolTaskExecutor` (2 threads, fila de 100) sem ser um bean `Executor`, como o «Como» pede;
- `TokenOpaco` saiu de `SessaoEmitida` (refresh e redefinição geram e resumem o token do mesmo jeito);
- `TetosPorIp` virou `TetosDasCotas`, porque agora há cota por e-mail;
- `OpenApiConfig` dá ao 400 do `reset` um exemplo no campo `token`, com o caminho da rota escrito no código;
- `atender()` engole `RuntimeException` e registra só a classe;
- o login recusado por `stillValid` conta como falha no bloqueio (a tentativa já é contada antes do hash, desde a M-0010).

`artefatos:`: `api.yml` ganhou só as duas rotas e os dois esquemas; `schema.yml` descreve a V5; o «Estado» do
`docs/artifacts/README.md` mudou. `regras: [2, 4]`: a stack continua a do ADR-0001 (entrou o `spring-boot-starter-mail`,
para o SMTP já previsto); docs em pt-BR.

**Mutantes** (num clone de `af8cc37` no scratchpad, um de cada vez; `sha256` do arquivo igual antes e depois em todos;
o repositório não foi mutado). 24 de 30 mortos.

| Mutante | Arquivo | Resultado | sha256 (início) |
|---|---|---|---|
| u1 encerrar-antes-de-trocar | `ResetPasswordService.java` | morto: `ResetPasswordServiceTest` | `57918d0fb4ab` |
| u2 liberar-dentro-da-transacao | `ResetPasswordService.java` | morto: `ResetPasswordServiceTest` | `57918d0fb4ab` |
| u3 limite-email-antes-do-ip | `ForgotPasswordService.java` | morto: `ForgotPasswordServiceTest` | `7dcfdc11f382` |
| u4 envio-dentro-da-transacao | `ForgotPasswordService.java` | morto: `ForgotPasswordServiceTest` | `7dcfdc11f382` |
| u5 envia-ao-endereco-digitado | `ForgotPasswordService.java` | morto: `ForgotPasswordServiceTest` | `7dcfdc11f382` |
| u6 excecao-do-envio-no-log | `ForgotPasswordService.java` | **sobreviveu** | `7dcfdc11f382` |
| u7 falha-da-tarefa-sem-captura | `ForgotPasswordService.java` | **sobreviveu** | `7dcfdc11f382` |
| u8 liberar-antes-da-sessao | `LoginService.java` | morto: `LoginServiceTest` | `074e34b688ed` |
| u9 sem-stillValid | `LoginService.java` | morto: `LoginServiceTest` | `074e34b688ed` |
| u10 stillValid-fora-da-transacao | `LoginService.java` | morto: `LoginServiceTest` | `074e34b688ed` |
| u11 versao-nao-levada | `VerifyCredentialsService.java` | morto: `VerifyCredentialsServiceTest` | `cc334a76e0aa` |
| u12 token-na-query | `AvisoDeRedefinicaoPorEmail.java` | morto: `AvisoDeRedefinicaoPorEmailTest` | `dc70c80d60ef` |
| u13 base-com-query-aceita | `AvisoDeRedefinicaoPorEmail.java` | morto: `AvisoDeRedefinicaoPorEmailTest` | `dc70c80d60ef` |
| u14 email-sem-normalizar-na-cota | `ChavesDoLimite.java` | morto: `LimiteDeTaxaEmMemoriaTest` | `74b5342de32f` |
| u15 cota-com-toLowerCase | `ChavesDoLimite.java` | **sobreviveu** | `74b5342de32f` |
| u16 quatro-por-email | `TetosDasCotas.java` | morto: `LimiteDeTaxaEmMemoriaTest` | `3315196262e9` |
| u17 prod-com-base-padrao | `application-prod.yml` | morto: `RedefinicaoConfiguracaoTest` | `d740677f0900` |
| u18 validade-31min | `ForgotPasswordService.java` | morto: `ForgotPasswordServiceTest` | `7dcfdc11f382` |
| i1 sem-for-share | `UserStoreJdbc.java` | morto: `RedefinicaoConcorrenteIT` | `0e8caed1af9e` |
| i2 versao-ignorada | `UserStoreJdbc.java` | morto: `RedefinicaoConcorrenteIT` | `0e8caed1af9e` |
| i3 versao-nao-incrementada | `UserStoreJdbc.java` | morto: `RedefinicaoConcorrenteIT`, `RedefinicaoDeSenhaE2E` | `0e8caed1af9e` |
| i4 sem-trava-das-raizes | `RefreshTokenStoreJdbc.java` | morto: `RedefinicaoConcorrenteIT` | `dc58e550f7a8` |
| i5 consumo-incondicional | `PasswordResetTokenStoreJdbc.java` | morto: `RedefinicaoConcorrenteIT`, `RedefinicaoDeSenhaE2E` | `7b11100d0c28` |
| i6 validade-fronteira-inclusiva | `PasswordResetTokenStoreJdbc.java` | **sobreviveu** | `7b11100d0c28` |
| i7 sem-advisory-lock | `PasswordResetTokenStoreJdbc.java` | morto: `RedefinicaoConcorrenteIT` | `7b11100d0c28` |
| i8 contato-sem-status | `UserStoreJdbc.java` | morto: `RedefinicaoDeSenhaE2E` | `0e8caed1af9e` |
| i9 troca-sem-status | `UserStoreJdbc.java` | morto: `RedefinicaoDeSenhaE2E` | `0e8caed1af9e` |
| i10 sem-mdc-na-fila | `FilaDeEnvio.java` | morto: `RedefinicaoDeSenhaE2E` | `77a1d004f7b5` |
| i11 excecao-do-envio-no-log | `ForgotPasswordService.java` | **sobreviveu** | `7dcfdc11f382` |
| i12 caller-runs-com-fila-cheia | `FilaDeEnvio.java` | **sobreviveu** | `77a1d004f7b5` |

**Tentativas de quebrar** (uma sonda descartável, só no clone):

- 25 rodadas com 2 redefinições do mesmo token, 2 rotações, 3 logins com a senha antiga e 1 pedido ao mesmo tempo: nenhum
  500 nem deadlock; sempre um 204 e um 400; nenhuma sessão viva depois (os 30 logins que passaram antes da troca caíram).
- Banco recusando a gravação do token, com o e-mail na mensagem de erro: 202 sem corpo, o log diz só a classe
  (`UncategorizedSQLException`), com o `correlationId` do pedido, e o e-mail não aparece.
- Conta bloqueada depois do pedido: 400, o token **não** é gasto (a transação volta atrás) e, reativada a conta dentro dos
  30 minutos, o mesmo link troca a senha (204).

**Testes que faltam** (dos mutantes sobreviventes; nenhum aponta defeito no código de hoje):

1. A fronteira exata da validade no banco: `consumir(hash, expires_at)` não devolve nada (`i6`).
2. A falha do envio não leva a exceção para o log: exceção com o endereço na mensagem, olhando o log (`u6`, `i11`).
3. A falha do banco na tarefa em segundo plano não sobe nem escreve a mensagem (`u7`).
4. A chave da cota por e-mail com «İ», como o `citext` a vê (`u15`).
5. `FilaDeEnvio` cheia recusa, em vez de rodar na thread do pedido (`i12`). A ficha a declarava sem teste; com a classe
   própria, um teste de unidade cobre.

**Observações para o Arthur** (não mudam o veredito):

- Token de conta não ativa continua válido até vencer, e cada tentativa paga um Argon2 (cerca de 90 ms, contra 18 ms do
  token inválido), sem limite no `reset`. A decisão 10 supunha que a recusa custa uma consulta. Só quem tem o link faz
  isso. Falta decidir se a recusa deve gastar o token.
- `stillValid` compara `users.version`: quando a M-0012 editar o perfil, uma edição no meio de um login dará 401 e contará
  no bloqueio.
- `schema.yml` usa `condicao:` no índice parcial novo; os anteriores usam `parcial:`.
- `task scan` (CVE da dependência nova) não foi rodado neste confronto; não está no «Pronto quando».

- Commits: `a7a3bea` (expectativa), `af8cc37` (implementação).
