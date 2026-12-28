---
id: M-0014
titulo: Exportar os próprios dados em JSON, por job, sem hash nenhum
origem: docs/fases/fase-1.md, seção «M-0014» e decisão D9; ADR-0001 (seções 2 a 4); ADR-0002 (B16, matriz 4.2, E2E 6); ADR-0004
status: expectativa
expectativa_commit:
arquivos:
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/resources/db/migration/V9__*.sql
  - backend/src/main/resources/messages*.properties
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md   # SÓ o parágrafo «Estado»
fora_do_escopo:
  - "Excluir a conta e o expurgo por titular (M-0015), que reusa a enumeração de tabelas."
  - "Arquivo para baixar, CSV ou PDF, storage externo (Q8, Fase 2) e RabbitMQ (D9)."
  - "Aviso por e-mail quando o export fica pronto e listagem dos pedidos."
  - "Pedir a senha atual de novo e limite de taxa nestas rotas."
  - "Exemplos de erro do OpenAPI com campo e caminho trocados (`shared/openapi`, dívida do TODO)."
  - "`security/**`, `shared/**`, `auth/**`, `backend/pom.xml`, `Taskfile.yml`, compose, `.env.example`, CI, `frontend/**`, `docs/fases/fase-1.md`, `TODO.md`."
testes:
  - backend/src/test/java/com/fintrack/users/application/DataExportServiceTest.java
  - backend/src/test/java/com/fintrack/users/infrastructure/GeracaoDeExportacoesTest.java
  - backend/src/test/java/com/fintrack/build/ExportacaoConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExportacaoE2E.java
  - backend/src/test/java/com/fintrack/users/ExportacaoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/auth/LoginNoPerfilOpenApiIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - tests/smoke/smoke.sh
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
regras: [2, 4]
---

## O quê

`POST /api/v1/users/me/data-exports` responde 202 e, até um minuto depois, `GET …/data-exports/{id}` entrega um JSON
com a conta, toda tabela que tem `user_id` e a trilha de auditoria da conta, sem hash de senha nem de token. O export
de outra pessoa é 404, e depois de 7 dias ele deixa de ser entregue e é apagado. Cada pessoa tem no máximo uma cópia
pronta: quando um export novo fica `READY`, os anteriores já atendidos são apagados e o id antigo passa a dar 404.

## Por quê

A LGPD dá ao titular o direito de levar os seus dados. A rota está no ADR-0001 (seção 4), o B16 do ADR-0002 exige toda
tabela com `user_id` e a D9 (aprovada) fixa `data_exports` em `jsonb`, 7 dias, job com ShedLock e sem RabbitMQ.

## Como

### Contrato

| Rota | Sucesso | Erros |
|---|---|---|
| `POST /users/me/data-exports` (sem corpo) | 202 `{id, status: "PENDING", requestedAt}` | 401 |
| `GET /users/me/data-exports/{id}` | 200 `{id, status, requestedAt, completedAt?, expiresAt?, data?}` | 400 `validation` campo `id`, 401, 404 `not-found` (inexistente, de outro, vencido ou substituído) |

- `status`: `PENDING`, `READY`, `FAILED` (nesta ordem no `enum`). Campo sem valor é omitido. `data` só em `READY`.
- `data` é um objeto com uma chave por tabela (o nome dela) e uma lista de linhas, com os nomes de coluna do banco.
  Tabela sem linha do usuário sai como lista vazia. O formato do instante dentro de `data` é ISO 8601 com fuso.
- O dono vem só do bearer. OpenAPI: `security: bearer` nas duas, `id` com `format: uuid`, exemplo sem coluna de hash,
  textos por chave nos dois bundles.

### Nomes que os testes usam

- `users.application.port.in`: `enum DataExportStatus { PENDING, READY, FAILED }`;
  `record DataExport(UUID id, DataExportStatus status, Instant requestedAt, Instant completedAt, Instant expiresAt,
  String data)` (`data` é o JSON; o `toString` não o leva);
  `record RequestDataExportCommand(UUID usuario, String ip)` (o `toString` não leva o IP);
  `RequestDataExport.request(comando)`, `FindDataExport.find(usuario, id)`, `ProcessDataExports.process()`.
- `users.application.port.out`: `ColetorDeDados { String coletar(UUID usuario); }`;
  `DataExportStore` com `record PedidoPendente(UUID id, UUID usuario)`, `Optional<DataExport> buscarPendente(usuario)`,
  `boolean inserirPendente(usuario, export)` (`false` se já há um pendente), `Optional<DataExport> buscar(usuario, id)`,
  `List<PedidoPendente> pendentes()`, `void concluir(id, dados, quando, expira)`, `void falhar(id, quando, expira)`,
  `void apagarAnteriores(usuario, atual)` (os `READY` e `FAILED` do usuário, menos `atual`), `int apagarVencidos(agora)`.
- `users.application.DataExportService(DataExportStore, ColetorDeDados, TrilhaDeAuditoria, Clock,
  TransactionOperations)`.
- `users.infrastructure`: `public ColetorDeDadosJdbc(JdbcTemplate)`; `public GeracaoDeExportacoes` com construtor
  `(ProcessDataExports)` e `public void gerar()`, como bean; `DataExportStoreJdbc`.
- `users.api.DataExportController`. `UsersConfig`: beans fora do perfil `openapi` e, em `SemBanco`, as três portas.

### Regras

- **Pedir:** numa transação; havendo pendente, devolve-o sem gravar nem auditar; senão insere (UUID v7, instante em
  microssegundos) e audita `DATA_EXPORT_REQUESTED` (`data_export`, IP). Se a inserção perde a corrida, devolve o do
  vencedor (`insert … on conflict do nothing`, nunca exceção).
- **Job** (`fintrack.exportacao.cron`: `0 * * * * *`, `-` nos testes; `@SchedulerLock(name = "exportacao-de-dados")`):
  atende cada pendente; qualquer falha na coleta ou na gravação marca aquele como `FAILED` e segue; `expiresAt` é
  `completedAt` mais 7 dias, também no `FAILED`; o log leva o id, sem a mensagem nem a pilha da exceção (pode conter
  dado pessoal); no fim, apaga os vencidos. Queda no meio deixa `PENDING`, atendido na rodada seguinte.
- **Substituição:** `concluir` e `apagarAnteriores` na mesma transação, um export por transação. Se qualquer um dos
  dois falha, nada é apagado e o novo fica `FAILED`. `FAILED` não apaga nada: o `READY` anterior segue até vencer.
  `PENDING` e exports de outro usuário não são tocados.
- **Ler:** por dono e id; `expiresAt <= agora` é 404, com ou sem o expurgo ter passado.

### O que o coletor leva

- Tabelas: as `BASE TABLE` do esquema com coluna `user_id`, enumeradas de `information_schema`, filtradas por ela;
  `users` por `id`; `audit_log` (não tem `user_id`) por `actor_user_id = usuario` **ou**
  `entity_type = 'user' and entity_id = usuario`.
- Colunas omitidas, em qualquer tabela: as `bytea` e as de nome que contenha `hash`, `password`, `senha`, `secret`,
  `segredo`, `token`, `cifr` ou `encrypted`; e `data_exports.content` (export dentro de export).
- Identificadores sempre entre aspas. Sem `GRANT` novo: o privilégio padrão do esquema cobre `data_exports`, e o
  `audit_log` já permite `SELECT` a `fintrack_app`.
- Tabela nova com `user_id` entra sozinha, e o `LgpdColetaIT` falha até alguém classificar as colunas dela.

### Migration V9

`data_exports(id uuid pk, user_id uuid not null → users on delete restrict, status text not null, content jsonb,
requested_at timestamptz not null, completed_at, expires_at)`; `check` de `status` nos três valores; `check`
`(status = 'READY') = (content is not null)`; `unique (user_id) where status = 'PENDING'`; índice em `(user_id)`.
Tabela nova, sem tocar em dado.

## Decisões do gate

Aprovadas pelo Arthur em 2026-12-28: a 3 foi trocada no gate, as outras dez ficaram como recomendadas.

| # | Pergunta | Aprovada (nos testes) | Recusada |
|---|---|---|---|
| 1 | Pedido repetido | com um pendente, 202 com o mesmo id; depois de atendido, abre outro | 409; 429 com um pedido por dia |
| 2 | Limite de taxa | nenhum, como na M-0013 (o job limita a um export por usuário por minuto) | um por hora ou por dia |
| 3 | Exports antigos | o novo, ao ficar `READY`, apaga os atendidos anteriores, na mesma transação | convivem até vencer |
| 4 | Falha do job | `FAILED` na primeira, sem motivo na resposta; a pessoa pede de novo | novas tentativas com contador |
| 5 | Vencido | 404, igual a inexistente; expurgo no mesmo job | 410; guardar a linha sem conteúdo |
| 6 | Auditoria | só o pedido | auditar também cada leitura do export |
| 7 | `audit_log` no export | entra (o que a pessoa fez e o que ficou registrado sobre a conta), sem `ip_hash`. **Vai além do «toda tabela com `user_id`» da fase** | só tabelas com `user_id` |
| 8 | Coluna sensível | omitir por tipo e por nome, mais o teste que exige classificar | lista branca de colunas no código |
| 9 | Reautenticação | não pede a senha: o bearer já lê o perfil e os consentimentos | exigir `currentPassword` no `POST` |
| 10 | Prazo e cadência | 7 dias contados da conclusão; job a cada minuto | contar do pedido |
| 11 | `id` que não é UUID | 400 `validation`, como a finalidade na M-0013 | 404 |

## Casos

Cada método traz o seu `prova: … · mata: …`. Resumo:

| Classe | Prova | Mata |
|---|---|---|
| `DataExportServiceTest` | pendente e trilha na transação; reuso; corrida perdida; prazo de 7 dias; falha isolada e sem dado no log; fronteira do prazo; expurgo; substituição na mesma transação; `FAILED` preserva o anterior; `toString` | linha por `POST`; duas leituras do relógio; laço que para; prazo inclusivo; sem expurgo; cópias convivendo; apagar no pedido ou fora da transação |
| `GeracaoDeExportacoesTest`, `ExportacaoConfiguracaoTest` | job, agenda e lock | sem `@Scheduled` ou lock; cron fixo; agenda ligada nos testes |
| `LgpdColetaIT` | toda tabela e coluna classificada, com o papel restrito; valores; isolamento; trilha; tabela e coluna futuras; lista vazia | lista fixa; `select *`; visão enumerada; sem aspas; sem `where`; `GRANT` faltando |
| `LgpdExportacaoE2E` | fluxo, 404 alheio, prazo com expurgo, substituição, anterior mantido com gravação ou apagamento recusado pelo banco, `FAILED`, id inválido | busca só por id; hash na resposta; prazo não conferido; 500; delete sem dono ou só de `READY`; apagar antes em transação própria |
| `ExportacaoConcorrenteIT` | dois `POST` juntos, uma linha e uma auditoria | procurar e inserir sem índice; índice sem tratar o conflito |
| `IndicesERestricoesIT`, `EsquemaDocumentadoTest` | V9 e `schema.yml` | restrição ausente; artefato parado |
| `OpenApiCompletudeIT`, matriz, `LoginNoPerfilOpenApiIT` | contrato, rotas `USER`, perfil `openapi` | 200 no `POST`; sem 404; rota pública; bean fora do `SemBanco` |
| `smoke.sh` passo 7b3 | o job roda no compose e o corpo não tem hash | agenda que não dispara na imagem |

## Referência

Só da corrida, num clone descartável (controller e V9 mínimos): o `ExportacaoConcorrenteIT` passou com
`on conflict do nothing`, deu 500 sem ele e dois ids sem o índice. O resto não tem risco que o vermelho não mostre.
Os gatilhos que o `LgpdExportacaoE2E` usa para recusar a conclusão e o apagamento foram conferidos à parte, contra
uma tabela mínima.

## Riscos declarados

- O `information_schema` só lista o que o papel pode ver: tabela futura sem `SELECT` para `fintrack_app` sumiria do
  export sem erro. O privilégio padrão do esquema cobre; não há caso para isso.
- A omissão por nome não pega segredo em coluna `text` de nome neutro; quem barra é a classificação no `LgpdColetaIT`.
- A coleta não usa uma fotografia única do banco: uma escrita durante o job pode aparecer numa tabela e não noutra.
- Sem limite de taxa nem de tamanho (decisões 1 e 2): há no máximo uma cópia pronta por usuário, mas quem pede a cada
  minuto regrava o JSON inteiro e acrescenta uma linha ao `audit_log` a cada vez.
- Quem lê o id antigo depois que o novo fica pronto recebe 404: o front precisa usar o id do último pedido.
- Um `delete` que leve também o `PENDING` do mesmo usuário não tem caso: o índice único impede que exista um segundo
  pendente enquanto o primeiro é concluído.
- Conta que deixa de ser ativa com pedido pendente: o job gera assim mesmo, e ninguém consegue ler (401).
- O pedido atendido entre a inserção recusada e a releitura não tem caso (janela de um minuto de cron).
- **O `task mutation:diff` não vê esta mudança:** `users/**` está fora dos pacotes do `Taskfile.yml` e do PIT.

## O que as fichas seguintes precisam saber

- M-0015: apagar `data_exports` antes de `users` (FK `restrict`); `audit_log` não entra na enumeração por `user_id`.

## Varredura do raio

Na raiz, com `G='grep -rnI --exclude-dir=target --exclude-dir=.git --exclude-dir=node_modules'`:

| Comando | Achado | Destino |
|---|---|---|
| `$G -il 'data.\?export\|data_export' .` | ADR-0001, `fase-1.md`, M-0013, `smoke.sh` e os testes desta ficha | nada em `main` |
| `$G -l 'users/me' backend/src tests docs/artifacts` | rotas de perfil, senha e consentimentos e os testes delas; matriz, `LoginNoPerfilOpenApiIT`, `OpenApiCompletudeIT`, `smoke.sh`, `api.yml` | os quatro primeiros em `testes:`; as rotas antigas não mudam |
| `$G -l 'information_schema' backend/src` | `MigrationsDoZeroIT`, `ExtensaoCitextIT`, `IndicesERestricoesIT` | nenhum fixa a lista ou a contagem de tabelas do esquema atual |
| `$G -w 'V8' docs TODO.md backend/src tests` | `schema.yml` e «Estado» do `docs/artifacts/README.md` descrevem até a V8 | em `arquivos:` |
| `$G 'primeiro recurso\|único parâmetro' backend/src/test` | comentários da matriz | atualizados na matriz |
| `$G 'limpeza' backend/src/main/resources` | onde moram os crons | `application.yml` e `application-test.yml` em `arquivos:` |

A contagem de migrations do `MigrationsDoZeroIT`, do `EsquemaDocumentadoTest` e do `smoke.sh` é derivada dos arquivos.

## Pronto quando

- [ ] Os testes de `testes:` passam (vermelhos em `expectativa_commit`).
- [ ] `task test`, `task test:it`, `task test:e2e`, `task cover`, `task lint`, `task api:check`, `task db:check` e
  `task secrets` verdes.
- [ ] `task smoke` passa pelo passo 7b3, e `task scan` verde.
- [ ] `docs/artifacts/api.yml` regenerado, `docs/artifacts/schema.yml` na versão 9 com `data_exports` e o «Estado» do
  `docs/artifacts/README.md`, no mesmo commit.

## Vermelho

No repositório, `task test` falha na compilação dos testes (`cannot find symbol`). O motivo de cada caso foi conferido
num clone com um **esqueleto** (tipos, portas e beans sem comportamento, sem rota e sem V9):

```
task test:        Tests run: 1099, Failures: 5, Errors: 12
task test:filtro (IT e E2E desta ficha): 78 rodados, 23 vermelhos
```

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
