---
id: M-0015
titulo: Excluir a própria conta, com carência de 30 dias e expurgo por job
origem: docs/fases/fase-1.md, seção «M-0015» e decisão D4; ADR-0001 (seções 2, 3, 4 e 7); ADR-0002 (B16, matriz 4.2); ADR-0004
status: fechada
expectativa_commit: a5b2bb8
ultimo_commit: d199203
arquivos:
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/resources/messages*.properties
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - docs/artifacts/api.yml
fora_do_escopo:
  - "Endpoint de desistir da exclusão, expurgo do audit_log aos 5 anos e backups (D4; Q7)."
  - "Aviso por e-mail do pedido ou do expurgo, e corpo com a data do expurgo."
  - "Migration: `users.status` e `deleted_at` já existem; a V10 continua livre."
  - "Publicar `UserDeletionRequested` e revogar `BANK_SHARING` para o polling: não há consumidor antes da Fase 3."
  - "Pedir a senha no `POST` da exportação (item próprio do TODO)."
  - "Nota no ADR-0001 sobre a rota morar em `auth` (decisão 2), feita fora desta implementação."
  - "`security/**`, `shared/**`, `backend/pom.xml`, `Taskfile.yml`, `tests/smoke/**`, compose, `.env.example`, CI, `frontend/**`, `docs/fases/fase-1.md`, `TODO.md`."
testes:
  - backend/src/test/java/com/fintrack/users/application/AccountDeletionServiceTest.java
  - backend/src/test/java/com/fintrack/users/infrastructure/ExpurgoDeContasTest.java
  - backend/src/test/java/com/fintrack/build/ExpurgoConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/auth/application/DeleteOwnAccountServiceTest.java
  - backend/src/test/java/com/fintrack/auth/api/ExclusaoDeContaWebTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/ExpurgoDaAutenticacaoTest.java
  - backend/src/test/java/com/fintrack/users/LgpdExclusaoE2E.java
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/users/ExclusaoDoAdminIT.java
  - backend/src/test/java/com/fintrack/users/ExclusaoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
artefatos:
  - docs/artifacts/api.yml
regras: [2, 4]
---

## O quê

`DELETE /api/v1/users/me`, com a senha atual no corpo, responde 202, põe a conta em `PENDING_DELETION` com `deleted_at`
e tira todo o acesso na hora. Trinta dias depois, um job apaga as linhas da conta em todas as tabelas com `user_id`, a
linha de `users` e as chaves do Redis ligadas ao e-mail. A trilha de auditoria fica como está e não tem dado em claro.

## Por quê

A LGPD dá ao titular o direito de excluir os seus dados. A rota está no ADR-0001 (seção 4), o B16 do ADR-0002 define o
que o expurgo tem de provar e a D4 (aprovada) fixa 30 dias. É também o único caminho para retirar `TERMS` e
`DATA_PROCESSING` (M-0013).

## Como

### Contrato

| Rota | Sucesso | Erros |
|---|---|---|
| `DELETE /users/me` `{currentPassword}` | 202 sem corpo, `Set-Cookie` apagando `fintrack_rt` | 400 `validation` (`currentPassword` ausente, vazia ou errada; campo a mais), 401, 409 `conflict` (último `ADMIN` com outros usuários), 429 |

OpenAPI: `security: bearer`, `currentPassword` obrigatória, exemplo do pedido, exatamente 202, 400, 401, 409 e 429, textos
por chave nos dois bundles. Na recusa o cookie não é apagado.

### Pedido (em `auth`, como a troca de senha)

1. Reserva a tentativa em `troca-de-senha:<id>` (o mesmo orçamento da troca de senha) e confere a senha por
   `OwnPassword.check`. Errada: audita `ACCOUNT_DELETION_FAILED` (e `ACCOUNT_DELETION_BLOCKED` quando o erro bloqueia).
2. Numa transação, nesta ordem: invalida os links de redefinição; `users` marca a conta; encerra as sessões por
   `RefreshTokenStore.encerrarSessoes` (que trava as raízes, M-0008). Marcar antes de encerrar é o que não deixa vivo o
   login em curso.
3. Depois do commit, libera a contagem. A recusa por conflito (409), com a senha certa, também a libera. A recusa por senha
   mudada conta como erro, como na troca de senha, e não é auditada. Outra falha depois da senha certa (banco fora, por
   exemplo) não libera.

O `carimbo` devolvido por `check` vai no pedido a `users`, que o confere junto do `UPDATE` da marca ou depois dele, com a
linha já travada, e nunca com `FOR SHARE` antes (duas exclusões da mesma conta se travariam). Senha mudada no meio
(redefinição ou troca): `users` lança `SenhaAtualIncorretaException` (`shared.problem`), a transação desfaz tudo e a resposta
é 400 em `currentPassword`. `users` continua sem depender de `auth`, e `OwnPassword` não muda.

`users`, nessa marca: trava a trava consultiva do cadastro, recusa com `ConflitoException` se a conta é `ADMIN`, não há
outro `ADMIN` ativo e há outro usuário não excluído; marca só se `ACTIVE` (senão `NaoAutenticadoException`), sobe
`version` e `updated_at`; reconfere a senha pelo carimbo (senão `SenhaAtualIncorretaException`); apaga os `data_exports` da conta; audita `ACCOUNT_DELETION_REQUESTED` (ator, `user`, IP).

### Expurgo (em `users`)

- Job `ExpurgoDeContas` (`fintrack.expurgo-de-contas.cron`: `0 37 * * * *`, `-` nos testes;
  `@SchedulerLock(name = "expurgo-de-contas")`). Vence quem tem `deleted_at <= agora - 30 dias`, pelo `Clock`.
- Uma transação por conta: relê e trava a linha; publica `AccountPurging` (síncrono, na mesma transação); apaga, em ordem
  explícita, `data_exports`, `consents` e `users`; audita `ACCOUNT_PURGED` (sem ator, sem IP).
- `auth` ouve o evento (`@EventListener`, nunca assíncrono) e apaga `refresh_tokens` e `password_reset_tokens`; se o
  evento trouxe o e-mail, apaga `fintrack:bloqueio:*` e `fintrack:limite:ESQUECI_POR_EMAIL:*` dele. O e-mail vem nulo
  quando outra conta não excluída já o usa (recadastro). A chave `troca-de-senha:<id>` é liberada no próprio pedido.
- Falha (`RuntimeException | Error`) desfaz aquela conta inteira, deixa só o id no log e segue; a rodada seguinte tenta
  de novo. Redis fora ao apagar a chave do «esqueci» é uma falha dessas.
- `users` nunca depende de `auth` (R4, R5).

### A trilha

O papel da aplicação não altera `audit_log`, e não precisa: ela nunca gravou e-mail, nome nem IP em claro (`details`
só tem papéis, nomes de campo, finalidade e versão). Ficam o UUID da conta, que depois do expurgo não aponta para
ninguém, e o HMAC do IP, a forma que o ADR-0001 (riscos) admite. Ver a decisão 7.

### Nomes que os testes usam

- `users.application.port.in`: `record RequestAccountDeletionCommand(UUID usuario, String carimbo, String ip)` (`toString`
  sem o carimbo nem o IP);
  `RequestAccountDeletion.request(comando)`; `PurgeDeletedAccounts.purge()`.
- `users.application.port.out.AccountDeletionStore`: `record ContaVencida(UUID id, String emailLivre)`;
  `travarAdministracao()`, `boolean deixariaSemAdministrador(usuario)`, `boolean marcar(usuario, quando)`,
  `boolean senhaInalterada(usuario, carimbo)` (chamada depois do `marcar`, só se ele marcou; não filtra por `status`),
  `apagarExportacoes(usuario)`, `List<UUID> vencidas(ate)`, `Optional<ContaVencida> travarVencida(usuario, ate)`,
  `apagar(usuario)`.
- `users.application.AccountDeletionService(AccountDeletionStore, TrilhaDeAuditoria, Clock, TransactionOperations,
  ApplicationEventPublisher)`; eventos da trilha com entidade `user` e `detalhes` nulo.
- `users.domain.event.AccountPurging(UUID userId, String email)` (`toString` sem o e-mail).
- `users.infrastructure.ExpurgoDeContas(PurgeDeletedAccounts)`, `public void expurgar()`, bean.
- `auth.application.port.in`: `record DeleteOwnAccountCommand(UUID usuario, String currentPassword, String ip)`
  (`toString` sem senha nem IP); `DeleteOwnAccount.delete(comando)`.
- `auth.application.port.out`: `DadosDeAutenticacao.apagar(usuario)`; `RastrosDeTentativas.esquecer(email)`.
- `auth.application.DeleteOwnAccountService(OwnPassword, RequestAccountDeletion, PasswordResetTokenStore,
  RefreshTokenStore, BloqueioDeLogin, TrilhaDeAuditoria, Clock, TransactionOperations)`.
- `auth.infrastructure.ExpurgoDaAutenticacao(DadosDeAutenticacao, RastrosDeTentativas)`,
  `public void aoExpurgar(AccountPurging)`.
- `auth.api.ExclusaoDeContaController`.
- `UsersConfig` e `AuthConfig`: beans fora do perfil `openapi` e, em `SemBanco`, as portas de entrada.

## Decisões do gate

A coluna «Recomendada» é o que os testes afirmam.

| # | Pergunta | Recomendada | Alternativa |
|---|---|---|---|
| 1 | Pedir a senha atual | sim, com limite de tentativas: a exclusão não tem volta, e um access token roubado bastaria | só o bearer |
| 2 | Onde mora a rota | `auth`, que tem o limite, as sessões e o cookie; pede nota no ADR-0001 como a da senha (o ADR a põe em `users`) | `users`, sem senha, com evento síncrono para revogar as sessões |
| 3 | Recadastro na carência | permitido (`UNIQUE` parcial, como já é); o expurgo da conta antiga não toca na nova | 409 no cadastro até o expurgo |
| 4 | Único `ADMIN` | 409 se há outros usuários; sozinho, exclui. Em `FIRST_USER_ONLY` o cadastro reabre depois do expurgo | 409 sempre (em produção, o dono nunca excluiria); ou nunca recusar |
| 5 | Exportações na carência | apagadas no pedido: ninguém mais pode lê-las | ficam até o expurgo |
| 6 | Consentimentos na carência | intocados até o expurgo | revogados no pedido |
| 7 | «Trilha sem dado pessoal» | não se altera; UUID e HMAC do IP ficam 5 anos como pseudônimos | apagá-los, o que exige `UPDATE` na trilha e muda o ADR-0001 (seção 3) e a D5: é do `tech-lead` |
| 8 | Falha no expurgo | isolada por conta, repetida de hora em hora, sem contador | marcar a conta e parar de tentar |
| 9 | Resposta | 202 sem corpo | 202 com a data do expurgo |

Gate de 2026-12-29: seguem as recomendadas. A 2 foi apresentada ao Arthur à parte, por tocar o ADR-0001, e a nota entrou no
commit da expectativa; as demais seguem o aval geral dele, da mesma data.

## Casos

Cada método traz o seu `prova: … · mata: …`.

| Classe | Prova | Mata |
|---|---|---|
| `AccountDeletionServiceTest` | marca, conferência da senha, exportações e trilha na transação; 409, 401 e senha mudada sem gravar; corte de 30 dias, o mesmo na releitura de cada conta; evento antes do `delete`; uma transação por conta; e-mail nulo; segunda instância; falha e `Error` isolados; `toString` | conferir sem trava; duas leituras do relógio; senha mudada ignorada ou conferida antes da marca; apagar antes de publicar; lote numa transação; captura só de `RuntimeException`; mensagem no log |
| `DeleteOwnAccountServiceTest` | reserva, senha, carimbo no pedido, ordem na transação, liberação; trilha da recusa e do bloqueio; 429; 409 libera; senha mudada e outra falha não liberam | senha não conferida; encerrar antes de marcar; contagem nunca liberada; 409 contado como erro; liberar em qualquer recusa |
| `ExclusaoDeContaWebTest` | 202, cookie apagado, 400, 409, 429, 401 | 200 ou 204; senha opcional; cookie apagado na recusa |
| `ExpurgoDaAutenticacaoTest`, `ExpurgoDeContasTest`, `ExpurgoConfiguracaoTest` | tokens e chaves; ouvinte síncrono; job, agenda e lock | `@TransactionalEventListener`; esquecer com e-mail nulo; sem `@Scheduled` |
| `LgpdExclusaoE2E` | B16 pela API: acesso cai na hora, 429, fronteira dos 30 dias, Redis, trilha, outra conta intocada, recadastro, falha de uma conta | expurgo antes do prazo; chave mantida; chaves da conta nova apagadas; `auth` em transação própria |
| `LgpdExpurgoIT` | zero linha em toda tabela com `user_id`, com o papel restrito; tabela nova quebra o teste | tabela fora do expurgo; `update`/`delete` na trilha; `GRANT` faltando |
| `ExclusaoDoAdminIT` | último `ADMIN`, em banco próprio; 409 repetido não vira 429 nem tranca a troca de senha | 409 sempre ou nunca; contar o admin em carência; conflito contado como erro |
| `ExclusaoConcorrenteIT` | login, renovação, redefinição e troca de senha em curso | encerrar antes de marcar; `UPDATE` sem travar a raiz; marcar sem reconferir a senha |
| `OpenApiCompletudeIT`, matriz | contrato e rota `USER` | rota pública; contrato sem 409 ou 429 |

## Referência

Houve, num clone descartável, só pela corrida e pela ordem do expurgo no banco real (com o mínimo de rota e de Redis
para os E2E chegarem lá): os IT e E2E desta ficha passaram, menos o `OpenApiCompletudeIT`, não medido; na unidade, só os
dois casos de `toString`, não implementado, falharam. Encerrar as sessões antes de marcar a conta derrubou o
`ExclusaoConcorrenteIT` (caso do login).

## Riscos declarados

- **O `task mutation:diff` vê `auth/**` e não vê `users/**`:** o caso de uso do expurgo só tem a prova dos testes. Os
  adaptadores JDBC e Redis de `auth` só são provados por IT e E2E.
- A fronteira exata de 30 dias é provada no corte que o caso de uso calcula; o `<=` do SQL não tem caso.
- Sem caso para a segunda instância no banco real, o Redis fora durante o expurgo e dois `ADMIN` excluindo juntos (a
  trava só é provada com duplo).
- Sem limite de tamanho do lote: um acúmulo grande é expurgado numa rodada só e pode passar do `lockAtMostFor`.
- Pseudônimos na trilha (decisão 7); `created_by` sem chave estrangeira também guarda só o UUID.
- Exportação que o job esteja concluindo no instante do pedido: a linha já foi apagada, o `concluir` falha e nada sobra.
- Pedido por engano só se desfaz à mão no banco, e sem as exportações.
- O `smoke.sh` não ganha passo: a carência não deixa o job ser observado no compose.

## O que as fichas seguintes precisam saber

- Tabela nova com `user_id` (Fase 2 em diante): o módulo dono ouve `AccountPurging` e a semeia no `LgpdExpurgoIT`. Com
  chave estrangeira entre módulos, a ordem dos ouvintes passa a importar.
- Anexos no storage (B16): quem os criar apaga no mesmo ouvinte.

## Varredura do raio

Na raiz, com `G='grep -rnI --exclude-dir=target --exclude-dir=.git --exclude-dir=node_modules'`:

| Comando | Achado | Destino |
|---|---|---|
| `$G -E 'delete\(.*users/me"\|"DELETE", "/api/v1/users/me"' backend/src/test tests` | nada: ninguém esperava 405 nesta rota | |
| `$G 'Allow' backend/src/test/java` filtrado por perfil e `users/me` | nada que fixe os métodos de `/users/me` | |
| `$G -l 'PENDING_DELETION\|deleted_at' backend/src tests docs TODO.md` | login, refresh, redefinição, perfil e cadastro já recusam a conta excluída; `schema.yml` já a descreve | nada muda |
| `$G -i 'UserDeletion\|M-0015' backend/src tests docs/artifacts README.md` | comentários em `IndicesERestricoesIT` e `ConsentServiceTest` | continuam verdadeiros |
| `$G -l 'delete from users' backend/src` | três IT que limpam o próprio banco | não mudam |
| `$G -i 'excluir a conta\|exclus[ãa]o da conta\|conta exclu' backend/src/main README.md tests docs/artifacts` | nada | |
| Duplos de `UserStore`, `RefreshTokenStore`, `PasswordResetTokenStore`, `LimiteDeTaxa` | as operações novas ficam em portas novas | nenhum duplo muda |

`LoginNoPerfilOpenApiIT` já cobre a partida no perfil `openapi`, e o caminho `/api/v1/users/me` já está na lista dele.
`EsquemaDocumentadoTest` e `MigrationsDoZeroIT` não mudam: não há migration.

## Pronto quando

- [ ] Os testes de `testes:` passam (vermelhos em `expectativa_commit`).
- [ ] `task test`, `task test:it`, `task test:e2e`, `task cover`, `task lint`, `task mutation:diff`, `task api:check`,
  `task db:check` e `task secrets` verdes.
- [ ] `task smoke` e `task scan` verdes.
- [ ] `docs/artifacts/api.yml` regenerado no mesmo commit.

## Vermelho

No repositório, `task test` falha na compilação dos testes (`cannot find symbol`). O motivo de cada caso foi conferido
num clone com um **esqueleto** (tipos, portas e beans sem comportamento, controller sem rota):

```
task test:                                      Tests run: 1133, Failures: 29, Errors: 0
task test:filtro (IT e E2E desta ficha):        Tests run: 38, Failures: 12, Errors: 5
```

Na unidade: 404 no lugar de 202/400/409/429, nada chamado, nada gravado e sem `@Scheduled`. Nos IT e E2E: 405 no
`DELETE`, «linha da matriz sem rota», `[consents] expected 0 but was 1` e, nos cinco `LgpdExclusaoE2E`, o validador
recusando a operação que não está no contrato. Já passam, e são guardas: o 401 sem bearer da fatia web e o
`MatrizDeAutorizacaoTest`, que só lê a lista.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

Confronto de 2026-12-29, sobre a árvore não commitada de `m-0015` contra `a5b2bb8`.

### Relatório mecânico

`task confrontar -- M-0015`: **CONFORME (mecânico)**. Os arquivos de produção tocados estão em `arquivos:` e o
`docs/artifacts/api.yml` mudou. `git diff a5b2bb8 -- backend/src/test` é vazio: nenhum teste mudou desde a expectativa.

### Suíte

| Alvo | Resultado | Quem rodou |
|---|---|---|
| Testes de `testes:` (`task test:filtro`, unidade, IT e E2E) | 74, 0 falhas | `qa-tester` |
| `task smoke` | verde (`smoke: tudo respondeu`) | `qa-tester` |
| `task scan` | verde, 0 vulnerabilidades | `qa-tester` |
| `task test` / `task cover` | 1133 e 1133 + 434, 0 falhas, gate do JaCoCo atendido | `implementador`, mesma árvore |
| `task lint` / `api:check` / `db:check` | verdes | `implementador` |
| `task mutation:diff` | 31 de 37 (84%), força 86%; sobram 4 em `TetosDasCotas` e 2 em `toString` | `implementador` |
| `task secrets` | não rodado: só vê commits, roda depois do commit | |

Os vermelhos de `a5b2bb8` estão verdes sem alteração de teste. O vermelho em si não foi reexecutado (vale a seção acima).

### O diff contra «O quê» e «Pronto quando»

Faz o pedido: a rota, o 202 com o cookie apagado, a marca, o fim do acesso em todas as rotas (o `AuthenticateService` relê o
usuário ativo a cada pedido), o expurgo e o `api.yml`. Nada a mais: as mudanças em `RespostaDeSessao`, `LimiteConfig`,
`TetosDasCotas` e `UserStoreJdbc` são o mínimo para o resto compilar. Sem migration; a nota do ADR-0001 veio na
expectativa. `artefatos:` confere. `regras: [2, 4]`: stack mantida, nada commitado. Fica um comportamento que contraria
«com a senha atual» (D1).

### Os cinco ataques (casos de investigação num clone descartável, fora do repositório)

1. **Senha conferida fora da transação: confirmado (D1).** A linha de `users` presa por `for update`; dispara
   `POST /auth/password/reset` e, com ele esperando, o `DELETE` com a senha antiga; solta. Resultado: `reset=204`,
   `delete=202`, `status=PENDING_DELETION`. O controle, a troca de senha com a senha antiga na mesma corrida, responde 400.
2. **409 do último `ADMIN` conta como erro: confirmado (D2).** Senha certa: `409 409 409 409 409 429 429`, e a troca de
   senha em seguida responde 429. O login continua em 200.
3. **Chaves do Redis: descartado.** E-mail cadastrado com maiúsculas, ASCII e com acento; login errado e «esqueci» em
   outras caixas; depois do expurgo, nenhuma das duas chaves sobra. O cadastro grava em minúsculas e o `normalizar` é o
   mesmo nos dois lados.
4. **Expurgo: nenhum defeito.**
   - Fronteira: `deleted_at` igual ao corte entra em `vencidas` e `travarVencida`; 1 µs antes do corte, não.
   - Segunda instância (duas chamadas de `purge()`, a primeira presa no `delete`): a segunda espera e sai sem apagar; uma só
     linha `ACCOUNT_PURGED`.
   - Recadastro durante o expurgo: 201, e o login da conta nova segue 200.
   - Redis fora (porta fechada): a conta com e-mail fica inteira (usuário, 2 consentimentos, 1 token, sem `ACCOUNT_PURGED`);
     a de e-mail já recadastrado, que não toca no Redis, é expurgada.
   - Travas (por leitura): pedido e redefinição travam os links antes de `users`; numa conta pendente a redefinição não
     casa linha em `users`, logo não há ciclo com o expurgo.
5. **Dois `ADMIN` juntos: correto.** Três rodadas, os dois presos na trava consultiva: sempre um 202 e um 409, um `ADMIN`
   ativo no fim.

### Mutantes

Clone no scratchpad, um de cada vez, pelo `Edit`. 29 mutantes (teto 30).

| Id | Mutante | Quem matou | sha256 mutado |
|---|---|---|---|
| M01 | sem `travarAdministracao` | `AccountDeletionServiceTest` (2) | `5e723c650fbd` |
| M02 | segunda leitura do relógio no corte de cada conta | **sobreviveu** (unidade e E2E) | `a4dbca9565f5` |
| M03 | apagar antes de publicar | `AccountDeletionServiceTest` | `c4267b1e75c6` |
| M04 | lote numa transação só | `AccountDeletionServiceTest` | `429d53b52275` |
| M05 | captura só de `RuntimeException` | `AccountDeletionServiceTest` | `70503494bfb4` |
| M06 | exceção no log | `AccountDeletionServiceTest` | `32d0c3fa8148` |
| M07 | senha não conferida | `DeleteOwnAccountServiceTest` (2) | `a969690ffa33` |
| M08 | encerrar antes de marcar | `DeleteOwnAccountServiceTest` (2), `ExclusaoConcorrenteIT` (login) | `b4d65804533b` |
| M09 | contagem nunca liberada | `DeleteOwnAccountServiceTest` | `97263d754b72` |
| M10 | 204 no lugar de 202 | `ExclusaoDeContaWebTest` | `5419149ad150` |
| M11 | senha opcional | `ExclusaoDeContaWebTest` | `313e7084294a` |
| M12 | cookie apagado na recusa | `ExclusaoDeContaWebTest` (2) | `60712f111c55` |
| M13 | `@TransactionalEventListener` | `ExpurgoDaAutenticacaoTest`, `LgpdExpurgoIT` | `b89fa0c7c422` |
| M14 | esquecer com e-mail nulo | `ExpurgoDaAutenticacaoTest` | `122a3e4270e7` |
| M15 | sem `@Scheduled` | `ExpurgoDeContasTest` | `c38615c29fd2` |
| M16 | carência de 29 dias | `AccountDeletionServiceTest`, `LgpdExclusaoE2E` | `9c60595ebd4b` |
| M17 | cota do «esqueci» mantida no Redis | `LgpdExclusaoE2E` | `e06b84f12533` |
| M18 | e-mail nunca nulo | `LgpdExclusaoE2E` (recadastro) | `444a83f8af34` |
| M19 | ouvinte em transação própria | `LgpdExclusaoE2E` (falha de uma conta) | `c6e370fb92b8` |
| M20 | consentimentos fora do expurgo | `LgpdExpurgoIT` | `d6ad7f590f87` |
| M21 | `update` em `audit_log` no expurgo | `LgpdExpurgoIT` (o papel não altera a trilha; o log só leva o id) | `8a2ee16a3261` |
| M22 | 409 para o `ADMIN` mesmo sozinho | `ExclusaoDoAdminIT` (2) | `3aa184c86826` |
| M23 | contar `ADMIN` em carência | `ExclusaoDoAdminIT` | `c4d4d7a6771f` |
| M24 | encerrar sessões sem travar a raiz | `ExclusaoConcorrenteIT` (renovação) | `86be26953460` |
| M25 | contar conta excluída como «outro usuário» | `ExclusaoDoAdminIT` | `bbef4c9d0fa2` |
| M26 | contrato sem o 409 | `OpenApiCompletudeIT` | `c951c3831f1c` |
| M27 | exportações mantidas no pedido | `AccountDeletionServiceTest` | `0757baf8ba8f` |
| M29 | bloqueio não auditado | `DeleteOwnAccountServiceTest` | `5022da406dc1` |
| M30 | retorno de `marcar` ignorado | `AccountDeletionServiceTest` | `bbe7aad8db0f` |

Restauração: os nove arquivos mutados terminam com o `sha256` de antes (`AccountDeletionService` `e6586f8f3953`,
`AccountDeletionStoreJdbc` `321ba3bc6834`, `ExpurgoDeContas` `9b17813bf6b5`, `DeleteOwnAccountService` `72ec1c04e5e5`,
`ExclusaoDeContaController` `fc67384c8ab6`, `DeleteAccountRequest` `9824e8c42a0b`, `ExpurgoDaAutenticacao` `df0824ca87cf`,
`RefreshTokenStoreJdbc` `5222ed3cd5e3`, `RastrosNoRedis` `8a8f043fc31e`).

Dois desvios do procedimento:

- O `Edit` inverso do M21 juntou duas linhas, e o hash só foi conferido depois do M22, do M23 e do M24. Restaurado o
  arquivo, M22 e M23 (o mesmo arquivo) foram repetidos sobre o hash exato, com o mesmo resultado; o M24 é de outro arquivo.
- O hook de escopo recusou um `sed` de caminho relativo sobre um caso de investigação do clone (leu o caminho como da
  árvore principal). Nada foi executado; o ajuste foi feito por `Edit` com caminho absoluto. Nenhum mutante foi recusado.

Sem mutante, por caírem fora de `arquivos:`: `GRANT` faltando (migration) e rota pública (`security/**`).

### Riscos que ficam

- O limite e o bloqueio em memória (reserva para o Redis fora) não são limpos no expurgo; expiram sozinhos.
- Pedido em voo de exportação ou consentimento pode gravar linha depois da marca; ninguém a lê e o expurgo a apaga.
- A falha do expurgo só deixa o id no log, como a ficha pede: quem opera não sabe a causa de uma falha que se repete.
  Registrar a classe da exceção, sem mensagem, resolveria.
- Segunda instância no banco real, Redis fora e dois `ADMIN` juntos se comportam bem, mas continuam sem teste na suíte.
- O exemplo do 400 no `api.yml` cita o campo `email`, que a rota não tem: é o exemplo genérico que as outras rotas já usam.
- Fora desta ficha (M-0006/M-0007): um e-mail com `Σ` no fim da palavra local cadastra e depois não entra com a mesma
  grafia, porque o `toLowerCase` do Java grava `ς` e o `citext` compara com `σ`.

### Veredito: **DIVERGE**

| # | O que mudar | Onde | Causa proposta |
|---|---|---|---|
| D1 | A exclusão tem de recusar (400 em `currentPassword`, nada gravado) se a senha mudou entre a conferência e a marca, como a troca faz no `replace`. | Código e emenda: caso concorrente contra a redefinição e contra a troca | `E`: a ficha manda conferir por `OwnPassword.check` e não pede a reconferência; o código a segue |
| D2 | O 409 com a senha certa não pode gastar o orçamento de palpites (liberar ao recusar por conflito); se o Arthur preferir manter, declarar na ficha e corrigir o texto `openapi.exclusao.429`, que hoje diz «muitos erros na senha atual». | Código ou ficha | `E`: «depois do commit, libera» não diz o que fazer na recusa, e nenhum caso cobre |
| D3 | «duas leituras do relógio» está declarado como morto e sobrevive (M02): o duplo de `travarVencida` ignora o `ate`. Fazer o duplo registrar o corte, ou tirar o item de «Mata». O efeito no código atual é nenhum: ele lê uma vez. | `AccountDeletionServiceTest` ou ficha | `E` |

Sobre D1: a janela é o tempo do Argon2 mais a abertura da transação, e exige a senha antiga e um access token; o efeito,
porém, é sem volta pela API (a conta cai e as exportações são apagadas) justo quando o dono acaba de recuperá-la. Se
entrar a reconferência, ela precisa vir depois ou junto do `UPDATE` de `users`: um `FOR SHARE` antes dele trava duas
exclusões simultâneas da mesma conta. As causas são propostas; quem confirma é o Arthur.

### Emenda da expectativa (2026-12-29)

**Motivo:** os três itens do DIVERGE acima, aceitos pelo loop principal sob o aval geral do Arthur de 2026-12-29. As causas
`E` seguem propostas: ele ainda não as confirmou. O veredito acima fica como está.

| Item | Decisão | Casos |
|---|---|---|
| D1 | 400 em `currentPassword`, sem gravar nada, se a senha mudou entre a conferência e a marca. Conta não ativa continua 401. | `ExclusaoConcorrenteIT` (redefinição e troca, no banco real); `AccountDeletionServiceTest` (2 novos e a ordem do pedido); `DeleteOwnAccountServiceTest` (conta como erro; carimbo no pedido) |
| D2 | O 409 com a senha certa libera a contagem; outra falha depois da senha certa não libera. | `DeleteOwnAccountServiceTest` (2 novos); `ExclusaoDoAdminIT` (1 novo) |
| D3 | O duplo de `travarVencida` registra o corte. | `AccountDeletionServiceTest` |

Mudanças em asserção existente: a chamada do comando ganhou o carimbo, a ordem esperada do pedido ganhou `conferirSenha` e o
`toString` passou a excluir também o carimbo. Nenhuma asserção saiu ou afrouxou. `arquivos:` e `testes:` não mudam.

**Vermelho** contra o código atual, num clone com esqueleto (o componente `carimbo` no comando, `senhaInalterada` devolvendo
sempre `true` e sem ninguém chamá-la):

- `task test`: 1138, 4 falhas. O carimbo não vai no pedido; o 409 não libera; a ordem não tem `conferirSenha`; a senha
  mudada não é recusada.
- `task test:filtro` (`ExclusaoConcorrenteIT`, `ExclusaoDoAdminIT`, `LgpdExclusaoE2E`, `LgpdExpurgoIT`): 17, 3 falhas.
  Redefinição e troca: esperado 400, veio 202. Admin: no 6º pedido veio 429 em vez de 409.
- Já passam, e são guardas: senha mudada conta como erro, outra falha não libera, conta não ativa responde 401.
- D3 já passa com o código atual, que lê o relógio uma vez só. Com o M02 aplicado, `AccountDeletionServiceTest` falha
  (12, 1 falha): o mutante morre.

**Referência:** uma implementação mínima no clone (conferência depois do `UPDATE` e liberação no conflito) deixou verdes as
oito classes rodadas (51 testes, 0 falhas).

### Segundo confronto

Confronto de 2026-12-29, só sobre o que mudou desde o primeiro: a árvore não commitada contra `3c7f4c3`.

**Mecânico.** `task confrontar -- M-0015`: CONFORME. `backend/src/test` não mudou desde `3c7f4c3`. Mudaram os sete arquivos
de produção declarados pelo `implementador` (`DeleteOwnAccountService`, `AccountDeletionService`,
`RequestAccountDeletionCommand`, `RequestAccountDeletion`, `AccountDeletionStore`, `AccountDeletionStoreJdbc`,
`UserStoreJdbc`), e só eles; todos em `arquivos:`. `pom.xml`, `Dockerfile` e compose não mudaram.

| Alvo | Resultado | Quem rodou |
|---|---|---|
| Testes de `testes:` (`task test:filtro`) | 82, 0 falhas | `qa-tester` |
| `task smoke` | verde (`smoke: tudo respondeu`) | `qa-tester` |
| `task test` / `task cover` | 1138 e, de IT e E2E, 437; 0 falhas, gate atendido | `implementador` |
| `task lint` / `api:check` / `db:check` | verdes | `implementador` |
| `task mutation:diff` | 33 de 39 (85%), força 87% | `implementador` |
| `task scan` | vale o do primeiro confronto (dependências e imagem base iguais) | `qa-tester` |

**D1, resolvido.** As duas corridas de investigação agora dão `reset=204`, `delete=400`, conta `ACTIVE`, e
`reset=204`, `troca=400` no controle. A reconferência é um comando depois do `UPDATE`, sem `FOR SHARE`:

- Duas exclusões simultâneas da mesma conta, com e sem link de redefinição vivo, presas na linha de `users`: 202 e 401, um só
  pedido na trilha.
- Rajada de 40 pares sem trava do teste (exclusão contra exclusão, redefinição, troca e login): nenhum 500, nenhuma
  conta marcada com a exclusão recusada e `pg_stat_database.deadlocks` em zero.

**D2, resolvido.** Sete pedidos seguidos do único `ADMIN` dão 409, e a troca de senha em seguida responde 200.

**D3, resolvido.** O M02 morre.

**Mutantes do trecho alterado** (clone novo, um de cada vez, 8 de teto 10, todos mortos):

| Id | Mutante | Quem matou | sha256 mutado |
|---|---|---|---|
| N1 | retorno de `senhaInalterada` ignorado | `AccountDeletionServiceTest`, `ExclusaoConcorrenteIT` (redefinição e troca) | `3479ee5acc2e` |
| N2 | conferência antes do `marcar` | `AccountDeletionServiceTest` (3), `ExclusaoConcorrenteIT` (só a troca) | `df6a40c2dd0f` |
| N3 | liberar em qualquer falha | `DeleteOwnAccountServiceTest` (2) | `4c0b5f9ac7d0` |
| N4 | não liberar no conflito | `DeleteOwnAccountServiceTest`, `ExclusaoDoAdminIT` | `99971d4fd39c` |
| N5 | carimbo trocado no pedido | `DeleteOwnAccountServiceTest`, `ExclusaoDoAdminIT` | `64712d4fad19` |
| N6 | SQL que aceita qualquer carimbo | `ExclusaoConcorrenteIT` (redefinição e troca) | `d953c94731dd` |
| N8 | liberar também na senha mudada | `DeleteOwnAccountServiceTest` | `bb6e08abf886` |
| M02 | segunda leitura do relógio | `AccountDeletionServiceTest` | `9bda768297a4` |

Depois de cada um, o `sha256` voltou ao de antes: `AccountDeletionService` `784c78e3ec0c`, `AccountDeletionStoreJdbc`
`06ec0e662f01`, `DeleteOwnAccountService` `bfb7c4bda871`, iguais aos da árvore principal. Na redefinição, o pedido fica
preso nos links antes de chegar à conferência; por isso só o caso da troca distingue a ordem (N2).

**Mutantes do primeiro confronto.** Continuam valendo sem repetir os de arquivo com o mesmo `sha256`: M10, M11, M12, M13,
M14, M15, M17, M19, M24 e M26. Nos três arquivos alterados (M01, M03 a M09, M16, M18, M20 a M23, M25, M27, M29 e M30), valem
por leitura: a emenda não retirou nem afrouxou asserção que os matava. Não foram repetidos.

**PIT.** Os 6 sobreviventes declarados pelo `implementador` (4 na validação de `TetosDasCotas`, que já existia, e 2 em
`toString`) ficam como estão. O `task mutation:diff` não vê `users/**`.

**Riscos.** Os do primeiro confronto continuam, menos o que dizia respeito a D1 e D2. Mais um: o javadoc de
`shared/problem/SenhaAtualIncorretaException` fala só da troca de senha, e a exclusão agora também a lança; o arquivo está
fora de `arquivos:`. Falta `task secrets`, depois do commit.

**Veredito do segundo confronto: CONFORME** — D1, D2 e D3 resolvidos, sem achado novo que peça mudança.
