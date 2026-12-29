---
id: M-0015
titulo: Excluir a própria conta, com carência de 30 dias e expurgo por job
origem: docs/fases/fase-1.md, seção «M-0015» e decisão D4; ADR-0001 (seções 2, 3, 4 e 7); ADR-0002 (B16, matriz 4.2); ADR-0004
status: expectativa
expectativa_commit:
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
3. Depois do commit, libera a contagem.

`users`, nessa marca: trava a trava consultiva do cadastro, recusa com `ConflitoException` se a conta é `ADMIN`, não há
outro `ADMIN` ativo e há outro usuário não excluído; marca só se `ACTIVE` (senão `NaoAutenticadoException`), sobe
`version` e `updated_at`; apaga os `data_exports` da conta; audita `ACCOUNT_DELETION_REQUESTED` (ator, `user`, IP).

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

- `users.application.port.in`: `record RequestAccountDeletionCommand(UUID usuario, String ip)` (`toString` sem o IP);
  `RequestAccountDeletion.request(comando)`; `PurgeDeletedAccounts.purge()`.
- `users.application.port.out.AccountDeletionStore`: `record ContaVencida(UUID id, String emailLivre)`;
  `travarAdministracao()`, `boolean deixariaSemAdministrador(usuario)`, `boolean marcar(usuario, quando)`,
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
| `AccountDeletionServiceTest` | marca, exportações e trilha na transação; 409 e 401 sem gravar; corte de 30 dias; evento antes do `delete`; uma transação por conta; e-mail nulo; segunda instância; falha e `Error` isolados; `toString` | conferir sem trava; duas leituras do relógio; apagar antes de publicar; lote numa transação; captura só de `RuntimeException`; mensagem no log |
| `DeleteOwnAccountServiceTest` | reserva, senha, ordem na transação, liberação; trilha da recusa e do bloqueio; 429; 409 | senha não conferida; encerrar antes de marcar; contagem nunca liberada |
| `ExclusaoDeContaWebTest` | 202, cookie apagado, 400, 409, 429, 401 | 200 ou 204; senha opcional; cookie apagado na recusa |
| `ExpurgoDaAutenticacaoTest`, `ExpurgoDeContasTest`, `ExpurgoConfiguracaoTest` | tokens e chaves; ouvinte síncrono; job, agenda e lock | `@TransactionalEventListener`; esquecer com e-mail nulo; sem `@Scheduled` |
| `LgpdExclusaoE2E` | B16 pela API: acesso cai na hora, 429, fronteira dos 30 dias, Redis, trilha, outra conta intocada, recadastro, falha de uma conta | expurgo antes do prazo; chave mantida; chaves da conta nova apagadas; `auth` em transação própria |
| `LgpdExpurgoIT` | zero linha em toda tabela com `user_id`, com o papel restrito; tabela nova quebra o teste | tabela fora do expurgo; `update`/`delete` na trilha; `GRANT` faltando |
| `ExclusaoDoAdminIT` | último `ADMIN`, em banco próprio | 409 sempre ou nunca; contar o admin em carência |
| `ExclusaoConcorrenteIT` | login e renovação em curso | encerrar antes de marcar; `UPDATE` sem travar a raiz |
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
