---
id: M-0013
titulo: Listar, conceder e revogar os próprios consentimentos, com um só vigente por finalidade
origem: docs/fases/fase-1.md, seção «M-0013»; ADR-0001 (seções 2, 3 e 4); ADR-0002 (M5, B16); ADR-0004
status: fechada
expectativa_commit: 28da0d0
ultimo_commit: 05e2ba8
arquivos:
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/java/com/fintrack/auth/api/CadastroRequest.java
  - backend/src/main/java/com/fintrack/auth/api/ConsentimentosObrigatorios*.java
  - backend/src/main/resources/db/migration/V8__*.sql
  - backend/src/main/resources/messages*.properties
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md   # SÓ o parágrafo «Estado»
  - docs/fases/fase-1.md   # SÓ a renumeração das migrations (V8 aqui, V9 na M-0014)
fora_do_escopo:
  - "Consumidor do `ConsentRevoked` e efeito do `BANK_SHARING` sobre polling ou conexão bancária: Fase 3."
  - "Outbox (`outbox_events`) e relay: decisão 6."
  - "Histórico completo por rota (paginado) e exportação: a M-0014 lê a tabela inteira."
  - "Excluir a conta (M-0015), que é o caminho para retirar `TERMS` e `DATA_PROCESSING`."
  - "Obrigar a reaceitar a política nova (bloquear rotas de quem tem versão antiga) e a versão no corpo do cadastro: ficha própria, se o Arthur quiser."
  - "Limite de taxa nestas rotas."
  - "`UserStore` e `RegisterUserService`: a gravação do cadastro fica como está."
  - "`security/**`, `shared/**`, `backend/pom.xml`, `Taskfile.yml`, compose, `.env.example`, CI, `frontend/**`, `TODO.md`."
testes:
  - backend/src/test/java/com/fintrack/users/application/ConsentServiceTest.java
  - backend/src/test/java/com/fintrack/users/api/ConsentimentosWebTest.java
  - backend/src/test/java/com/fintrack/users/infrastructure/ConsentimentoNaPortaIT.java
  - backend/src/test/java/com/fintrack/users/ConsentimentoE2E.java
  - backend/src/test/java/com/fintrack/users/ConsentimentoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/users/application/port/in/ContratoDoCadastroTest.java
  - backend/src/test/java/com/fintrack/auth/api/ConsentimentosObrigatoriosValidatorTest.java
  - backend/src/test/java/com/fintrack/auth/api/CadastroWebTest.java
  - backend/src/test/java/com/fintrack/auth/LoginNoPerfilOpenApiIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/contract/OpenApiSnapshotIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/testsupport/ConsentRevokedCapturado.java
  - tests/smoke/smoke.sh
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
  - docs/fases/fase-1.md
regras: [2, 4]
---

## O quê

`GET /api/v1/users/me/consents` mostra a situação das três finalidades e a versão vigente da política; `POST` na mesma
rota registra o consentimento da versão que a pessoa viu; `DELETE …/consents/{purpose}` grava `revoked_at` e publica
`ConsentRevoked`. Há no máximo um consentimento vigente por usuário e finalidade, e nenhuma linha é apagada nem
reescrita.

## Por quê

A LGPD dá ao titular o direito de ver e de retirar o consentimento, e hoje só o cadastro grava na tabela
(`RegisterUserService.gravar`). As rotas estão no ADR-0001 (seção 4) e na fase 1. `consents` só tem o índice
`ix_consents_user` (`V3__usuarios_e_consentimentos.sql`): nada impede dois vigentes da mesma finalidade.

## Como

### Contrato

| Rota | Sucesso | Erros |
|---|---|---|
| `GET /users/me/consents` | 200 `{currentPolicyVersion, consents: [item × 3]}` | 401 |
| `POST /users/me/consents` `{purpose, policyVersion}` | 201 item (nasceu) ou 200 item (já valia) | 400 `validation`, 401, 409 `conflict` (versão que não é a vigente) |
| `DELETE /users/me/consents/{purpose}` | 204 sem corpo | 400 `validation` campo `purpose`, 401, 404 `not-found` (sem vigente), 409 `conflict` (`TERMS`, `DATA_PROCESSING`) |

- **Item:** `{purpose, status, mandatory, policyVersion?, grantedAt?, revokedAt?}`; `status` é `GRANTED`, `REVOKED` ou
  `NOT_GRANTED`. Campo sem valor é **omitido** (nunca `null`). Ordem fixa: `TERMS`, `DATA_PROCESSING`, `BANK_SHARING`.
  O item é a linha vigente; sem vigente, a revogada por último.
- `purpose` (corpo e caminho) só na caixa exata, sem aparar espaço, sem número no lugar do nome. `policyVersion` é texto
  de 1 a 100 caracteres não só de espaços, comparado sem `strip` nem caixa. `null`, tipo errado (sem coerção), campo
  desconhecido, `{}`, vazio, lista, texto solto, JSON truncado ou muito aninhado: 400, sem gravar, nunca 500. Outro
  `Content-Type`: 415.
- O dono vem só do bearer. Não há id de consentimento na rota nem no corpo.
- **Cadastro:** continua aceitando só `TERMS` e `DATA_PROCESSING` (os dois); `BANK_SHARING` no cadastro é 400, e o
  esquema publicado do cadastro lista só os dois.
- OpenAPI: `security: bearer` nas três; `purpose` e `status` com `enum`; exemplo do pedido com a versão padrão (`v1`);
  textos por chave nos dois bundles (descrição de `@Header`, se houver, literal ou ausente).

### Nomes que os testes usam

- `users.application.port.in`:
  - `enum ConsentPurpose { TERMS, DATA_PROCESSING, BANK_SHARING }` (nesta ordem);
  - `record Consent(UUID id, ConsentPurpose purpose, String policyVersion, Instant grantedAt, Instant revokedAt)`;
  - `enum ConsentStatus { GRANTED, REVOKED, NOT_GRANTED }`;
  - `record ConsentState(ConsentPurpose purpose, ConsentStatus status, String policyVersion, Instant grantedAt, Instant revokedAt)`;
  - `record ConsentOverview(String currentPolicyVersion, List<ConsentState> consents)` (copia a lista: o SpotBugs cobra);
  - `interface ListConsents { ConsentOverview list(UUID usuario); }`;
  - `interface GrantConsent { GrantResult grant(GrantConsentCommand comando); }`,
    `record GrantConsentCommand(UUID usuario, ConsentPurpose purpose, String policyVersion, String ip)`,
    `record GrantResult(ConsentState consent, boolean created)`;
  - `interface RevokeConsent { void revoke(RevokeConsentCommand comando); }`,
    `record RevokeConsentCommand(UUID usuario, ConsentPurpose purpose, String ip)`;
  - os `toString` dos dois comandos não levam o IP e levam a finalidade.
- `users.application.port.out.ConsentStore`:
  `void travar(UUID usuario, ConsentPurpose finalidade)` (até o fim da transação);
  `Optional<Consent> buscarVigente(UUID usuario, ConsentPurpose finalidade)`;
  `void inserir(UUID usuario, Consent consentimento)` (`created_at = updated_at = granted_at`, `created_by` o usuário,
  `version` 0); `void encerrar(UUID id, Instant quando)` (só se `revoked_at` nulo; `updated_at`, `version + 1`);
  `List<Consent> ultimos(UUID usuario)` (uma por finalidade já concedida, em qualquer ordem).
- `users.application`: `public final class ConsentService implements ListConsents, GrantConsent, RevokeConsent`, com
  `ConsentService(ConsentStore, TrilhaDeAuditoria, Clock, TransactionOperations, ApplicationEventPublisher, String versaoDaPolitica)`.
- `users.domain.event.ConsentRevoked(UUID userId, String purpose, Instant occurredAt)` (`String`: `domain` não pode
  depender de `application`, R1).
- `users.api.ConsentController(ListConsents, GrantConsent, RevokeConsent)`; `users.infrastructure.ConsentStoreJdbc`.
- `UsersConfig`: beans de `ConsentStore` e `ConsentService` fora do perfil `openapi` (com a `versaoDaPolitica` já
  validada) e, em `SemBanco`, `ListConsents`, `GrantConsent` e `RevokeConsent`, que lançam.
- `ConsentimentosObrigatoriosValidator`: o conjunto tem de ser **exatamente** `{TERMS, DATA_PROCESSING}`.

### Regras do caso de uso

- **Conceder:** versão diferente da vigente → `ConflitoException`, antes de tocar no banco. Numa transação: `travar`;
  `buscarVigente`; mesma versão → devolve o que há (`created = false`, sem gravar nem auditar); versão antiga →
  `encerrar` no mesmo instante do novo; `inserir` (id UUID v7); auditar `CONSENT_GRANTED`.
- **Revogar:** `TERMS` ou `DATA_PROCESSING` → `ConflitoException`, antes de tocar no banco. Numa transação: `travar`;
  `buscarVigente` (vazio → `RecursoNaoEncontradoException`); `encerrar`; auditar `CONSENT_REVOKED`. **Depois do commit**,
  publicar `ConsentRevoked`.
- **Instante:** o do `Clock`, truncado em microssegundos (o que o banco guarda).
- **Auditoria:** ator o usuário, entidade `consent` com o id da linha, IP (HMAC pela trilha),
  `details = {"purpose", "policyVersion"}` e, na troca de versão, `previousPolicyVersion`.

### Migration V8 e corridas

- `create unique index ux_consents_vigente on consents (user_id, purpose) where revoked_at is null;` e nada mais: a
  migration não altera dado. Hoje só o cadastro grava, uma linha por finalidade (`Set`), então não há duplicata
  esperada; se houver, a migration **falha** e uma pessoa decide qual vale.
- `travar` é `pg_advisory_xact_lock(hashtext(usuario), hashtext(finalidade))` (a forma de duas chaves não colide com a
  trava do cadastro, de uma). **Nunca** `for update` em `users`.

| Corrida | Resultado |
|---|---|
| dois `POST` | 201 e 200, uma linha, uma auditoria |
| dois `DELETE` | 204 e 404, uma revogação |
| `DELETE` durante a troca de versão | 201 e 204, nada vigente |
| `POST` durante um `DELETE` | 204 e 201, um vigente |

Sem a trava, o índice sozinho deixa o segundo `POST` em 500 e faz o `DELETE` da terceira linha responder 404 com o
consentimento novo vigente.

Consultas novas: o vigente usa `ux_consents_vigente`; o «mais recente por finalidade» usa `ix_consents_user`.

## Decisões

**Adotadas pela recomendação, sob o aval geral do Arthur de 2026-12-26; ele não as examinou uma a uma.** Nenhuma
contradiz ADR.

| # | Pergunta | Adotada | Alternativas recusadas | Motivo e consequência |
|---|---|---|---|---|
| 1 | Revogar `TERMS` ou `DATA_PROCESSING` | 409 `conflict`, nada muda | revogar e deixar a conta sem base; 400 `validation` com texto próprio; 403; bloquear a conta | A conta não existe sem eles (D3 da fase), e o estado não permite a ação, que é o sentido do 409 no catálogo. O `detail` genérico fala em «atualize e tente de novo»: quem explica é a descrição do contrato e o `mandatory` do `GET`, que o front usa para não oferecer o botão. **Até a M-0015 não há caminho de autoatendimento para retirar esses dois** |
| 2 | Conceder o que já está vigente | mesma versão: 200 sem gravar; versão nova: encerra a antiga e abre outra, na mesma transação | sempre linha nova; atualizar `policy_version` na linha; manter as duas vigentes (índice com a versão) | Um vigente por finalidade é o que o consumidor da Fase 3 precisa. Na linha antiga, `revoked_at` passa a significar «deixou de valer»: distingue-se da revogação pela sucessora com `granted_at` igual, e pela trilha |
| 3 | Corrida | trava de transação por usuário e finalidade, mais índice único parcial (V8; a M-0014 passa a V9) | só o índice, com `on conflict` e nova tentativa; `for update` em `users`; só a aplicação | A trava resolve as quatro corridas sem laço de repetição; o índice é a garantia contra quem escrever por fora. Duas finalidades com o mesmo hash só esperam uma à outra |
| 4 | O que o `GET` devolve | as três finalidades, sempre, com a situação atual, e `currentPolicyVersion` | só vigentes; histórico inteiro; histórico paginado | Limitado por natureza (3 itens), sem paginação. O histórico cresce a cada conceder e revogar; fica no banco e sai na exportação (M-0014) |
| 5 | Quem escolhe a versão | o cliente manda a do texto que mostrou, o servidor exige igualdade (409) | o servidor grava a sua sem perguntar; aceitar qualquer versão | Sem isso, uma troca de política entre o `GET` e o `POST` registraria aceite de um texto não visto. O cadastro continua gravando a do servidor |
| 6 | Evento | `ConsentRevoked(userId, purpose, occurredAt)`, `ApplicationEvent` depois do commit, só em revogação de fato; substituição de versão não publica | outbox; publicar dentro da transação; evento também ao conceder | Não há consumidor: nada a perder numa queda. **A ficha da Fase 3 que criar o consumidor decide a durabilidade** (ADR-0001: outbox para o que precisa sobreviver a queda) ou confere o consentimento na hora do polling |
| 7 | `DELETE` do que não está vigente; `{purpose}` inválido | 404 `not-found`; 400 `validation` campo `purpose`, caixa exata | 204 idempotente; 404 para finalidade inválida | O `OpenApiCompletudeIT` cobra 400 e 404 de rota com parâmetro, e assim os dois existem de verdade. Repetir a revogação não é erro grave para o cliente: 404 significa «já não vale» |
| 8 | `BANK_SHARING` no cadastro | recusado (400 `consents`) | aceitar junto dos obrigatórios | Consentimento específico se dá à parte, não embutido nos termos |
| 9 | `consents` em porta própria (`ConsentStore`) | sim | crescer o `UserStore` | Não mexe nos dublês do `UserStore`; o `inserirConsentimento` do cadastro fica onde está |

## Casos

Cada método de teste traz o seu `prova: … · mata: …`. Resumo:

| Classe e caso | Prova | Mata |
|---|---|---|
| `ConsentServiceTest` · listar | três itens em ordem, versão vigente, só do usuário | só o que tem linha; linha de outro |
| idem · conceder novo | trava antes de ler, tudo na transação, microssegundos, trilha, sem evento | sem trava; nanossegundos; evento |
| idem · mesma versão / versão antiga / depois de revogado | idempotência; substituição sem reescrever | linha nova a cada `POST`; `policy_version` atualizado; `revoked_at` limpo |
| idem · versão errada | 409 sem tocar no armazenamento | aceitar qualquer versão; comparar sem caixa ou com `strip` |
| idem · revogar, 404, obrigatórios, falha da transação | `revoked_at`, trilha, evento só depois do commit | apagar linha; evento dentro da transação; revogar o de outro |
| idem · evento e `toString` | sem dado pessoal | IP no evento ou no log |
| `ConsentimentosWebTest` | formas do contrato, 201/200, corpo hostil campo a campo, caixa do caminho, 415, 404, 409, 401 | enum por número; coerção; `trim` do Spring; `null` no corpo |
| `ConsentimentoNaPortaIT` | colunas, filtros, encerrar uma vez, «mais recente», trava solta no fim | `created_by` nulo; sem `revoked_at is null`; ordenar por `granted_at`; `pg_advisory_lock` de sessão |
| `ConsentimentoE2E` | fluxo inteiro, histórico, trilha, evento visível depois do commit, obrigatórios, troca de versão, isolamento, corpo hostil real | apagar na revogação; reusar linha; revogar o de outro; 500 |
| `ConsentimentoConcorrenteIT` | as quatro corridas, seguradas por gatilho | sem trava; sem índice |
| `IndicesERestricoesIT` | um vigente, vários revogados; V8 sobre dado existente; V8 recusa duplicata sem alterar | sem índice; índice não parcial; migration que «corrige» dado |
| `ConsentimentosObrigatoriosValidatorTest`, `CadastroWebTest` | cadastro sem `BANK_SHARING` | só conferir que os obrigatórios estão |
| `OpenApiCompletudeIT` | respostas, `enum`, exemplo aceito pela rota, itens do cadastro | 201/404/409 ausentes; `BANK_SHARING` anunciado no cadastro |
| matriz, `LoginNoPerfilOpenApiIT`, `EsquemaDocumentadoTest` | rotas `USER`, perfil `openapi`, `schema.yml` | rota pública; bean fora do `SemBanco`; artefato parado |
| `smoke.sh` passo 7b2 | `GET` 200, conceder 201, revogar 204, repetir 404, `TERMS` 409 no compose | V8 que não sobe; rota ausente na imagem |

**Testes que mudaram de regra** (dizer no commit): `ContratoDoCadastroTest` exigia só duas finalidades e anunciava a
terceira para esta ficha.

**Defeito meu corrigido:** o `OpenApiSnapshotIT` comparava pelo `toString()` um instante sem aspas do `api.yml` (lido
como `Date`, no fuso da JVM) com o texto do documento gerado. Esta é a primeira ficha com data e hora em exemplo, e o
snapshot nunca ficaria verde. O caso novo dessa classe prova a comparação (nasce verde).

## O que as fichas seguintes precisam saber

- M-0014: passa a escrever a **V9**. A exportação leva todas as linhas de `consents`.
- M-0015: apagar `consents` antes de `users` (FK `restrict`); é o caminho de retirar os obrigatórios.
- M-0019 (front): mostrar o texto da `currentPolicyVersion`; 409 no `POST` é recarregar e mostrar de novo; não oferecer
  revogar o que tem `mandatory`.
- Fase 3: decisão 6.

## Riscos declarados

- Decisões 1 e 6.
- Mudar a `FINTRACK_CONSENT_POLICY_VERSION` não obriga ninguém a reaceitar: o `GET` mostra a versão antiga como vigente
  do usuário.
- Versão configurada com mais de 100 caracteres impede qualquer `POST` (não há conferência na partida).
- Sem limite de taxa: conceder e revogar em laço cresce `consents` e `audit_log`.
- Banco caindo no meio: 500, como nas outras rotas.
- Chave JSON repetida no corpo: comportamento não fixado.
- **O PIT não cobre `users/**`** (`backend/pom.xml`, `targetClasses`; ADR-0002 seção 5). O gate `task mutation:diff`
  passa sem olhar as classes desta ficha, tirando o validador do cadastro. A medição abaixo foi feita à parte.

## Varredura do raio

Na raiz, com `G='grep -rnI --exclude-dir=target --exclude-dir=.git --exclude-dir=node_modules'`:

| Comando | Achado | Destino |
|---|---|---|
| `$G 'ConsentPurpose' backend/src` | `ConsentimentosObrigatorios*`, `CadastroRequest`, `RegisterUser*`, `UserStore*`; `CadastroWebTest`, `ContratoDoCadastroTest`, `VerifyCredentialsServiceTest` | o enum maior muda o cadastro: validador e esquema em `arquivos:`; o dublê não muda |
| `$G 'BANK_SHARING' backend/src` | `IndicesERestricoesIT` (já aceito pela V3), `CadastroWebTest` (400 no cadastro) | o segundo vira guarda da decisão 8 |
| `$G 'implements UserStore\|UserStore\b' backend/src/test` | dublês e mocks do `UserStore` | não mudam (decisão 9) |
| `$G 'insert into consents' backend/src` | `UserStoreJdbc`, `IndicesERestricoesIT` | nenhum insere dois vigentes da mesma finalidade |
| `$G 'from consents' backend/src/test` | `CadastroE2E`, `CadastroConcorrenteIT`, `PrimeiroUsuarioAdminIT`, `CadastroComPapelRestritoIT` | não mudam |
| `$G 'users/me' backend/src tests` | matriz, `LoginNoPerfilOpenApiIT`, `OpenApiCompletudeIT`, `smoke.sh` | em `testes:` |
| `$G 'V8\|M-0014' docs/fases/fase-1.md` | a V8 reservada para `data_exports` | em `arquivos:` |

## Pronto quando

- [ ] Os testes de `testes:` passam (vermelhos em `expectativa_commit`).
- [ ] `task test`, `task test:it`, `task test:e2e`, `task cover`, `task lint`, `task api:check`, `task db:check` e
  `task secrets` verdes.
- [ ] `task mutation` e `task mutation:diff` com 70% ou mais.
- [ ] `task smoke` passa pelo passo 7b2, e `task scan` verde.
- [ ] `api.yml` regenerado, `schema.yml` na versão 8 com `ux_consents_vigente`, o «Estado» do
  `docs/artifacts/README.md` e a renumeração em `docs/fases/fase-1.md`, no mesmo commit.

## Vermelho e conferência dos casos

Medido em clones descartáveis sobre `8f2dcbe` (2026-12-26). No repositório o vermelho é de compilação
(`task test:filtro -- ConsentServiceTest`: `COMPILATION ERROR`, `cannot find symbol`). O motivo de cada caso foi
conferido com um **esqueleto** (tipos, enum com `BANK_SHARING` e beans, sem comportamento, sem rota e sem V8):

```
task test:        Tests run: 1080, Failures: 68, Errors: 10
  ConsentimentosWebTest 57, ConsentServiceTest 18, ConsentimentosObrigatoriosValidatorTest 1, CadastroWebTest 1,
  EsquemaDocumentadoTest 1

task test:filtro: Tests run: 78, Failures: 22, Errors: 8
  ConsentimentoE2E 14, ConsentimentoNaPortaIT 5, ConsentimentoConcorrenteIT 4, MatrizDeAutorizacaoE2E 2,
  IndicesERestricoesIT 2, OpenApiCompletudeIT 1, LoginNoPerfilOpenApiIT 1, OpenApiSnapshotIT 1
```

Já passam no esqueleto os casos que a segurança garante (401 sem bearer), os de forma dos records e
`deve_migrar_o_banco_que_ja_tem_historico_sem_mexer_em_linha` (guarda contra a V8 alterar dado).

Com uma **implementação de referência** (só no clone):

| Alvo | Resultado |
|---|---|
| `task cover` | 1080 de unidade e 399 de IT e E2E, 0 falhas; gate do JaCoCo cumprido |
| `task lint`, `task api:check`, `task db:check`, `task secrets` | verdes (`oasdiff`: sem quebra) |
| `task mutation:diff` (contra `c26cc02`) | **81%** (99 de 122), força 99%; das classes desta ficha, só o validador e o `CadastroRequest` entram |
| `task mutation` com `com.fintrack.users.*` acrescentado só no clone | `ConsentService` 28/28, `ConsentController` 7/7; total 70% (382 de 542) |

Mutantes no SQL, um de cada vez, todos mortos: sem a trava (os 4 casos de `ConsentimentoConcorrenteIT` falham); trava
de sessão; «mais recente» ordenado só por `granted_at`; encerrar sem `revoked_at is null`; vigente sem filtro de
finalidade.

O passo 7b2 do `smoke.sh` rodou contra um servidor de mentira (5 `ok`). **`task smoke`, `task scan` e o
`task mutation` do gate (sem o acréscimo) não rodaram**: o compose usa volumes do ambiente local, e a V8 ficaria
aplicada no banco de desenvolvimento.

A referência: 19 arquivos novos e 6 alterados em `backend/src/main`, cerca de 600 linhas. **Tamanho: M.**

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### 1º confronto, 2026-12-26, commit 05e2ba8

**Veredito: CONFORME** (metade semântica). O diff de produção faz o que «Como» e «Decisões» pedem, e não achei
divergência da implementação. Ficam três lacunas da suíte (mutantes vivos; duas fechadas no «Reforço», abaixo) e
observações. Os alvos que o coordenador rodou em paralelo terminaram verdes.

#### Mecânico e escopo

`task confrontar -- M-0013`: CONFORME (mecânico), 31 arquivos de `28da0d0` a `05e2ba8`, todos em `arquivos:`. O diff
não toca teste (`backend/src/test`, `tests`). Os dois bundles são idênticos. `V9` para a M-0014 está na `fase-1.md`
(tabela, seção da M-0014 e diagrama).

#### Suíte e alvos

| Alvo | Resultado | Quem rodou |
|---|---|---|
| `task cover` | 1080 de unidade e 399 de IT e E2E verdes, com o gate | coordenador |
| `task lint` | 0 | coordenador |
| `task mutation:diff` | 81% (98 de 121) | coordenador |
| `task mutation` | 77% (276 de 360) | coordenador |
| `task smoke` (com o passo 7b2), `scan`, `image`, `image:test`, `secrets`, `db:check`, `api:check` | verdes | coordenador |

#### Mutantes

51, um de cada vez, **num clone** em `05e2ba8`, aplicados por script (não pelo `Edit` no repositório, então o hook de
escopo não os avaliou; todos em arquivos de `arquivos:`), com o `sha256` conferido depois de cada restauração. **46
mortos, 5 vivos.** O PIT não cobre `users/**`: esta é a medida das classes da ficha.

- Morreram: sem trava (no caso de uso e no SQL), trava depois da leitura, trava de sessão, escrita fora da transação,
  relógio do sistema ou do banco, nanossegundos, evento na troca de versão ou dentro da transação, linha nova no `POST`
  repetido, comparação de versão frouxa, obrigatório revogável, trilha e `toString` errados, coerção e `trim` na API,
  `null` no corpo, sem `@Valid`, validador «contém», filtros e colunas do `ConsentStoreJdbc`, a ordem do «mais recente»,
  quatro versões erradas da V8 e o esquema do cadastro sem `allowableValues`.

| Vivo | O que é | Teste que falta | Causa proposta |
|---|---|---|---|
| `ConsentRevoked` com outra leitura do relógio | o teste declara matar «instante diferente no evento», mas usa `Clock.fixed`: não mata | em `ConsentServiceTest`, revogação com um relógio que anda a cada leitura | `E` (teste meu) |
| instante lido antes da trava, na revogação e na concessão (2 mutantes; 103 testes verdes em cada) | a garantia do javadoc do `ConsentService` não tem prova | em `ConsentServiceTest`, o relógio entra no diário: `travar`, `buscar`, só então a leitura | `E` (a ficha não pedia) |
| `ultimos` sem `id desc` e com `id asc` (2 mutantes) | o desempate só age com dois `revoked_at` idênticos | em `ConsentimentoNaPortaIT`, duas revogadas no mesmo instante; vale pouco | `E` |

**Reforço** (depois do confronto, só em `ConsentServiceTest`): dois casos com um relógio que anda a cada leitura e anota a
leitura no diário. A leitura vem depois da trava, na concessão (com troca de versão: o fim do antigo é o começo do novo)
e na revogação (o `ConsentRevoked` leva o mesmo instante do `revoked_at`). Os dois passam no código de `05e2ba8` (22 de
22) e, no clone, mataram os três mutantes dos dois primeiros vivos; `task lint` verde. **Ficou de fora** o terceiro
(desempate por `id` em `ultimos`, 2 mutantes): vale pouco.

#### Sondas (aplicação e Postgres reais, no clone)

- **Corrida sem gatilho:** 400 pedidos (`POST` e `DELETE`) em 16 linhas de execução: só 200, 201, 204 e 404; 110 linhas,
  110 `CONSENT_GRANTED`, 110 `CONSENT_REVOKED`, nenhuma vigência sobreposta.
- **Vazamento:** marcadores em `purpose`, `policyVersion`, corpo truncado e texto solto não voltam no corpo nem vão ao
  log. O nome de campo desconhecido volta em `errors[].field` e o caminho em `instance`, só para quem os enviou.
- **Corpo hostil:** 2 MB, aninhamento fundo, número enorme, lixo depois do JSON, vazio e `null`: 400. Outro
  `Content-Type`: 415. Conta `PENDING_DELETION`: 401. Finalidade com `İ`, `ı`, espaço ou `.json`: 400.
- **Planos com 700 mil linhas:** vigente por `ux_consents_vigente` (0,2 ms), «mais recente» por `ix_consents_user`
  (0,1 ms com 12 linhas do usuário), encerrar pela chave. Com 100 mil linhas de **um** usuário o `GET` ordena tudo em
  disco (256 ms na consulta, 374 ms na rota).

#### Observações, sem pedir mudança nesta ficha

1. **Relógio para trás** (NTP, ou instâncias desalinhadas): nada no banco impede `revoked_at` menor que `granted_at`, e
   o `GET` passa a mostrar como última revogada uma linha mais antiga (reproduzido adiantando as datas no banco). Ler o
   instante depois da trava só garante a ordem com o relógio monotônico.
2. **`api.yml`, exemplos de erro:** o 400 do `POST` e o do `DELETE` mostram `field: email` e «deve ser um e-mail
   válido», e os quatro erros do `DELETE` têm `instance: /`. A rota responde `field: purpose` e o caminho real. Vem do
   gerador de `shared/openapi` e de `FabricaDeProblemas` (fora do escopo); o `PATCH /users/me` já publica o mesmo
   `email`. Importa para os mocks do front: corrigir em ficha própria.
3. `..`, `%25`, `%0A` e `;x=1` no caminho são barrados antes da rota e respondem o JSON padrão do Spring, e `%2F` o HTML
   do Tomcat, não `ProblemDetail` (buraco do `/error`, anterior).
4. Chave JSON repetida: vale a última (risco já declarado).
5. O cadastro aceita finalidade repetida, embora o contrato publique `uniqueItems: true` (anterior, e há teste que
   aceita).
6. `publishEvent` é síncrono: um consumidor da Fase 3 que lance depois do commit devolve 500 com a revogação gravada.
7. `TODO.md`, entrada da M-0009, ainda diz «a M-0014 passa a V8» (agora V9). É de quem coordena.
8. A `fase-1.md` diz que nenhuma migration da Fase 1 altera tabela existente; a V8 cria índice em `consents`, como a V7
   em `refresh_tokens`. Os casos de V7 para V8 no `IndicesERestricoesIT` cobrem o dado existente.

#### Sem verificar

Os planos com parâmetros preparados (medi com literais); queda do banco no meio do pedido; a V8 sobre o volume local.
