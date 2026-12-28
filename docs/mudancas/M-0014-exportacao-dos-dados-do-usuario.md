---
id: M-0014
titulo: Exportar os próprios dados em JSON, por job, sem hash nenhum
origem: docs/fases/fase-1.md, seção «M-0014» e decisão D9; ADR-0001 (seções 2 a 4); ADR-0002 (B16, matriz 4.2, E2E 6); ADR-0004
status: fechada
expectativa_commit: 89aa2ee
ultimo_commit: 3924c6f
arquivos:
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/resources/db/migration/V9__*.sql
  - backend/src/main/resources/messages*.properties
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - backend/config/spotbugs/exclude.xml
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

### Ampliação de `arquivos:`

Em 2026-12-28, aprovada pelo Arthur: `backend/config/spotbugs/exclude.xml`. O coletor monta o SQL com os nomes do
`information_schema`, e o SpotBugs acusa `SQL_INJECTION_SPRING_JDBC`. A exceção vale só para o método `linhas` do
`ColetorDeDadosJdbc`: os nomes vêm do catálogo e vão citados, e os valores vão por parâmetro.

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
| `DataExportServiceTest` (emenda de 2026-12-28) | `Error` na coleta, na gravação e no apagamento marca só aquele como `FAILED`, preserva o `READY`, atende o seguinte e chega ao expurgo, com o log sem mensagem nem pilha; `Error` ao marcar o `FAILED` não para a fila | captura só de `RuntimeException`, no pedido ou na marcação |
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

Feito em 2026-12-28 por um `qa-tester` que não escreveu a expectativa nem o código, sobre a árvore sem commit em cima de
89aa2ee (`expectativa_commit`).

### Relatório mecânico

`task confrontar -- M-0014` (rodado pelo loop principal): código 0, 24 arquivos dentro do escopo, nenhum fora,
CONFORME (mecânico). Nenhum arquivo de `backend/src/test/**` ou `tests/**` mudou desde 89aa2ee.

### Suíte

Números do primeiro confronto, antes da correção; os atuais estão em «Segundo confronto».

| Alvo | Resultado | Quem rodou |
|---|---|---|
| Classes de `testes:` (`task test:filtro`, num clone com o código) | 102 testes, 0 falhas | este confronto |
| `task smoke` (projeto compose `m0014smoke`, volume novo) | 0; passo 7b3: 202, `READY`, sem hash | este confronto |
| `task scan` | 0 vulnerabilidades HIGH/CRITICAL | este confronto |
| `task test` (1099), `test:it` (241), `test:e2e` (178), `cover` (1099 + 419), `api:check`, `db:check` | 0 | `implementador` (relato dele, antes da mudança no `exclude.xml`) |
| `task lint` (já com a exceção do SpotBugs), `task secrets` | 0 | loop principal |

`task secrets` só examina commits: o código novo foi lido aqui, sem segredo em literal; o alvo vale de novo depois do
commit.

### Análise

- **Faz o pedido:** rotas, contrato, job, lock, V9, coletor, substituição na mesma transação (decisão 3), prazo de 7
  dias, auditoria só do pedido, `openapi`/`SemBanco`, textos nos dois bundles, `api.yml`, `schema.yml` e «Estado».
- **Não faz uma parte (DIVERGE 1):** ver o veredito.
- **A mais, dentro do escopo:** `concluir` falha se o pedido já não está `PENDING` (protege o apagamento quando duas
  instâncias atendem o mesmo pedido); `falhar` só altera `PENDING`; segunda captura em `marcarFalha`;
  `DataExportResponse.toString` sem os dados. A guarda do `concluir` não tem teste.
- **Isolamento:** toda consulta do coletor filtra pelo dono; o `or` do `audit_log` está entre parênteses e não há outro
  predicado para ele capturar; `ip_hash`, `password_hash` e `token_hash` ficam de fora. O `correlation_id` de evento
  anônimo sobre a conta vem de quem fez o pedido, mas o filtro só aceita UUID: não leva texto de terceiro.
- **SpotBugs:** a exceção está restrita à classe, ao método `linhas` e ao padrão `SQL_INJECTION_SPRING_JDBC`.
- **Laço do pedido:** não há isolamento configurado (vale o `read committed`), em que a releitura vê a linha que causou o
  conflito; o laço só dá outra volta se o job atender o pendente nesse intervalo. Em `repeatable read` o Postgres
  devolveria erro de serialização, não zero linhas (comportamento documentado, não testado aqui).
- **Contrato:** nenhuma chave de texto crua; `enum`, `format: uuid`, `security: bearer` e exemplos sem coluna de hash. O
  400 do `GET` publica `errors[].field: email` e `instance: /`, e o 401/404 também `instance: /`: é a dívida de
  `shared/openapi` já no `TODO.md` e em `fora_do_escopo`, agora também nesta rota.
- **`artefatos:` e `regras: [2, 4]`:** os três artefatos mudaram; sem dependência nova, docs em pt-BR. O «mesmo commit»
  fica para o `/session-end`.

### Mutantes

Cada um num clone do scratchpad, um por vez em cada clone (dois clones: unidade num, Testcontainers no outro), pelo
`Edit`. **76 aplicados, 76 mortos, nenhum sobrevivente.** Ao fim os dois clones conferem com o sha256 dos 25 arquivos da
árvore principal.

| Alvo (sha256 original) | Mutantes | Quem matou |
|---|---|---|
| `DataExportService` (ed9176f0) | sem auditoria; auditoria fora da transação; nanossegundos; id que não é v7; pedido com prazo; uma linha por `POST`; audita o repetido; ignora o `false` da inserção; duas leituras do relógio; prazo do pedido; coleta de outro; sem `try`; `try` só na gravação; `FAILED` sem prazo; exceção no log; `FAILED` apaga o anterior; apagar antes em transação própria; prazo inclusivo; sem expurgo; expurga o que vale; cópias convivendo; apagar no pedido; apagar fora da transação | `DataExportServiceTest` |
| `DataExport` (1bef09f9), `RequestDataExportCommand` (a6845220) | `toString` com os dados; com o IP | `DataExportServiceTest` |
| `GeracaoDeExportacoes` (7d2abb0e) | corpo vazio; sem `@Scheduled`; cron fixo; sem lock; lock de outro job | `GeracaoDeExportacoesTest` |
| `application.yml` (46491831), `application-test.yml` (5c3ce77b) | sem agenda; agenda ligada nos testes | `ExportacaoConfiguracaoTest` |
| `schema.yml` (dc0162a8) | versão 8 | `EsquemaDocumentadoTest` |
| `ColetorDeDadosJdbc` (c6fa38a5) | lista fixa de tabelas; `users` por `user_id`; trilha de fora; `select *`; lista fixa de colunas; só `bytea`; só nome; sem aspas; visão enumerada; tabela vazia vira `null`; leva `content`; só o ator; `entity_id` sem o tipo; `users`, enumeradas e trilha sem filtro; tudo como texto | `LgpdColetaIT` |
| `V9__…sql` (0e98468c) | sem `SELECT` para `fintrack_app` | `LgpdColetaIT` |
| `V9__…sql` | sem `check` de status; `check` de conteúdo frouxo; `on delete cascade`; sem índice por usuário | `IndicesERestricoesIT` |
| `DataExportStoreJdbc` (10e60501), `V9` | sem `on conflict`; sem índice único e sem `on conflict` | `ExportacaoConcorrenteIT` |
| `DataExportStoreJdbc`, `DataExportService` | busca sem o dono; `delete` sem o dono; `delete` só de `READY`; pendente sem filtro de status; engole a falha do `delete`; apaga antes em transação própria; prazo não conferido; `FAILED` vira 404; 403 no lugar do 404 | `LgpdExportacaoE2E` |
| `DataExportController` (c30261e2), `DataExportResponse` (1aa30f7e), `UsersConfig` (d1058b5e) | 200 no `POST`; `id` como `String` (500); resposta em cache; `data: null` presente; `data` no `POST`; job sem bean | `LgpdExportacaoE2E` |
| `UsersConfig` | porta fora do `SemBanco` | `LoginNoPerfilOpenApiIT` |
| `DataExportController` | sem o 404 no contrato; sem `security` | `OpenApiCompletudeIT` |
| `application.yml` | cron que não dispara na imagem | `smoke.sh` 7b3 (`PENDING` após 100 s) |

Percalços do próprio confronto: duas restaurações por `Edit` não voltaram ao original (uma linha perdida no coletor, um
espaço no `DataExportStoreJdbc`) e só foram vistas rodadas depois; os 5 e os 3 mutantes rodados empilhados foram
**refeitos isolados**, e a tabela só traz os resultados isolados. «Uma linha por `POST`» trava a classe inteira (o duplo
da corrida devolve `false` para sempre): foi medido só no método que o mata. Não aplicado: rota pública em
`security/**` (fora de `arquivos:`).

### Veredito

**DIVERGE**: um item.

1. **A fila não sobrevive a um `Error`** (`DataExportService.atender`, `catch (RuntimeException e)`). A ficha promete
   «qualquer falha na coleta ou na gravação marca aquele como `FAILED` e segue». Sonda descartável, com o coletor lançando
   `OutOfMemoryError` para o primeiro de dois pendentes, em 3 rodadas: o `Error` sobe nas três, `falhar` 0 vezes,
   expurgo 0 vezes, o segundo nunca é coletado. O pedido continua o mais antigo, então a cada minuto a fila inteira para
   nele e os vencidos deixam de ser apagados (a leitura continua 404 no prazo). Hoje é improvável (pede um export que
   estoure a memória), mas não há limite de tamanho (decisões 1 e 2) e não se recupera sozinho.
   **Causa proposta: `I`**: o texto diz «qualquer falha» e o código capturou só `RuntimeException`. Contribui `E`: os
   casos só injetam `IllegalStateException`. Ajuste: capturar também o `Error` da coleta e da gravação, com um caso novo
   no `DataExportServiceTest`; ou, se o Arthur preferir aceitar, emendar a regra e declarar o risco.
   **Causa confirmada pelo Arthur em 2026-12-28:** `I`, com `E` secundária.

### Riscos para o Arthur aceitar (além dos declarados acima)

- `lockAtMostFor = PT10M`: fila que passe de 10 min pode ser atendida por duas instâncias. A guarda do `concluir` impede
  apagamento errado, mas há trabalho dobrado, aviso falso no log e uma falha passageira na segunda pode marcar `FAILED`
  um pedido que a primeira ainda ia concluir.
- O agendador tem uma thread só (sem `spring.task.scheduling.pool.size`): uma fila longa atrasa a limpeza de tokens.
- O log de falha leva só o id, sem nem a classe da exceção: não dá para diagnosticar pelo log.
- Quando existir ação de um administrador sobre a conta, a trilha exportada levará o `actor_user_id` dele.
- Sem cobertura: a guarda do `concluir`, o `marcarFalha` que também falha e o laço do pedido com o pendente atendido no
  meio.

### Emenda da expectativa (2026-12-28)

Motivo: o item 1 do DIVERGE acima; os casos só injetavam `RuntimeException`. A regra «qualquer falha» fica como está e o
`DataExportServiceTest` ganhou dois métodos (4 casos), vermelhos contra o código atual; o duplo de transação passou a
desfazer também no `Error`, como a de verdade. O veredito acima é o do primeiro confronto.

### Segundo confronto

Feito em 2026-12-28, pelo mesmo `qa-tester`, só sobre o que mudou desde o primeiro.

**O que mudou.** Em produção, só `DataExportService` (sha256 ed9176f0 → 096b39c6): `catch (RuntimeException | Error e)`
em `atender` e em `marcarFalha`, e o javadoc de `atender`. Os outros 23 arquivos conferem por sha256 com o primeiro
confronto. Na suíte, a emenda no `DataExportServiceTest`: a única linha removida desde 89aa2ee é o `catch` do duplo de
transação, que passou a desfazer também no `Error`; nenhuma asserção existente mudou.

**Análise.** A regra «qualquer falha na coleta ou na gravação marca aquele como `FAILED` e segue» agora vale também para
`Error`. A transação do Spring já desfazia no `Error`, então a substituição continua inteira ou nada. O log segue sem
mensagem nem pilha.

**Suíte atual**

| Alvo | Resultado | Quem rodou |
|---|---|---|
| `task cover` (inclui unidade, IT e E2E) | 1103 + 419, 0 falhas, gate atendido | loop principal, com a correção |
| `task lint` | 0 | loop principal, num clone com o mesmo diff |
| `task confrontar -- M-0014` | CONFORME (mecânico) | loop principal |
| `task smoke` (imagem com a correção, volume `m0014smoke` já migrado) | 0; 7b3: 202, `READY`, sem hash | este confronto |
| `task scan` | 0 (rodada anterior à correção) | este confronto |
| `task api:check`, `task db:check` | 0 (rodada anterior à correção) | `implementador` |

`scan`, `api:check` e `db:check` continuam valendo: dependências, `Dockerfile`, imagem base, contrato e migrations não
mudaram. `task secrets` só vê commits e fica para depois do commit.

**Mutantes da correção.** Um por vez, num clone, em `DataExportService`; sha256 096b39c6 antes de cada um e conferido de
novo logo após cada restauração. Todos mortos pelo `DataExportServiceTest`.

| Mutante | sha256 mutado | Casos que falharam |
|---|---|---|
| `atender` volta a capturar só `RuntimeException` | 88c1aa81 | 3 |
| `marcarFalha` volta a capturar só `RuntimeException` | 77429e98 | 1 |
| exceção no log de `atender`, no caminho do `Error` | 85c69b27 | 3 |
| exceção no log de `marcarFalha` | 07c0c69d | 1 |
| `Error` engolido sem marcar `FAILED` | 898a59b7 | 3 |
| `FAILED` sem prazo | 5695c992 | 6 |
| `FAILED` apaga o anterior | 60f5147c | 6 |
| sem `try` | e281a359 | 8 |
| `try` só na gravação | 72e1032d | 4 |

**Dos 76 anteriores, 71 continuam valendo** sem repetir: ou mutam arquivo que não mudou, ou mutam linha de
`DataExportService` que não mudou, e os casos que os mataram são os mesmos. Na tabela, 5 são anteriores refeitos por
tocarem o trecho alterado (exceção no log de `atender`, `FAILED` sem prazo, `FAILED` apaga o anterior, sem `try` e `try`
só na gravação) e 4 são novos. Ao todo, 80 distintos, nenhum
sobrevivente.

**Riscos.** Valem os do primeiro confronto, menos a falta de cobertura do `marcarFalha` que também falha. Um a mais: o
`Error` agora é absorvido e o log leva só o id, então uma falta de memória no export aparece como `FAILED` sem dizer que
foi memória. O caminho do `Error` é provado com duplo, não com memória esgotada de verdade, e o smoke não passa por ele.

**Veredito do segundo confronto: CONFORME.**
