---
id: M-0034
titulo: Exigir a senha atual no pedido de exportação dos próprios dados
origem: pedido do Arthur em 2026-12-28 (TODO.md, «Exigir a senha atual no `POST` da exportação», achado da M-0014); ADR-0001 (seções 2 e 4); ADR-0004
status: fechada
expectativa_commit: 4f532e1
ultimo_commit: 730746e
arquivos:
  - backend/src/main/java/com/fintrack/auth/api/PedidoDeExportacaoController.java
  - backend/src/main/java/com/fintrack/auth/api/DataExportPasswordRequest.java
  - backend/src/main/java/com/fintrack/auth/api/DataExportAcceptedResponse.java
  - backend/src/main/java/com/fintrack/auth/application/RequestOwnDataExportService.java
  - backend/src/main/java/com/fintrack/auth/application/port/in/RequestOwnDataExport.java
  - backend/src/main/java/com/fintrack/auth/application/port/in/RequestOwnDataExportCommand.java
  - backend/src/main/java/com/fintrack/auth/infrastructure/AuthConfig.java
  - backend/src/main/java/com/fintrack/users/api/DataExportController.java
  - backend/src/main/java/com/fintrack/users/application/DataExportService.java
  - backend/src/main/java/com/fintrack/users/application/port/in/RequestDataExportCommand.java
  - backend/src/main/java/com/fintrack/users/infrastructure/UsersConfig.java
  - backend/src/main/resources/messages*.properties
  - docs/artifacts/api.yml
  - docs/adr/0001-*.md   # só a nota da decisão 2, pelo tech-lead (gate)
fora_do_escopo:
  - "`GET /users/me/data-exports/{id}`: continua só com o bearer (decisão 5)."
  - "Migration, apagar ou invalidar pedidos já feitos (decisão 4) e limite de taxa dos pedidos aceitos (decisão 2 da M-0014)."
  - "Revogar o access token na troca de senha, segundo fator e aviso por e-mail do pedido."
  - "Geração dos exemplos de erro do OpenAPI (`shared/openapi`)."
  - "`security/**`, `shared/**`, `backend/pom.xml`, `Taskfile.yml`, compose, `.env.example`, CI, `frontend/**`, `TODO.md`."
testes:
  - backend/src/test/java/com/fintrack/auth/application/RequestOwnDataExportServiceTest.java
  - backend/src/test/java/com/fintrack/auth/api/PedidoDeExportacaoWebTest.java
  - backend/src/test/java/com/fintrack/users/application/DataExportServiceTest.java
  - backend/src/test/java/com/fintrack/users/LgpdExportacaoE2E.java
  - backend/src/test/java/com/fintrack/users/ExportacaoComTrocaDeSenhaIT.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/users/ExportacaoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExclusaoE2E.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - tests/smoke/smoke.sh
  - backend/src/test/java/com/fintrack/auth/api/PedidosSemSegredoNoTextoTest.java   # confronto: prova: o corpo com senha ou token não a escreve como texto · mata: o toString gerado do record
  - backend/src/test/java/com/fintrack/users/application/PedidoDeExportacaoNoLacoTest.java   # confronto: assinatura nova
  - backend/src/test/java/com/fintrack/users/application/port/in/DadosForaDoToStringTest.java   # confronto: assinatura nova
  - backend/src/test/java/com/fintrack/users/api/LeituraDeExportacaoWebTest.java   # confronto: prova: o GET busca pelo dono do bearer e entrega os dados como JSON · mata: corpo vazio; id de fora do Principal
artefatos:
  - docs/artifacts/api.yml
regras: [2, 4]
---

## O quê

`POST /api/v1/users/me/data-exports` passa a exigir `{"currentPassword": "…"}`. Com a senha certa responde 202 como
antes; sem corpo é 415; sem o campo, com campo a mais ou com a senha errada é 400, sem gravar pedido e sem dizer se há
um pendente. Os erros contam no mesmo limite da troca de senha e da exclusão (o 6º palpite é 429).

## Por quê

Pedido do Arthur em 2026-12-28 (`TODO.md`, M-0014): antes da primeira tabela financeira com `user_id`, que entra sozinha
no export, um access token roubado bastaria para baixar tudo (`users/api/DataExportController.java`, `pedir`, hoje só lê o
`Principal`). Fecha a decisão 9 da M-0014.

## Como

### Contrato

| Rota | Sucesso | Erros |
|---|---|---|
| `POST /users/me/data-exports` `{currentPassword}` | 202 `{id, status: "PENDING", requestedAt}` | 400 `validation` (`currentPassword` ausente, vazia, com mais de 128 ou errada; campo a mais), 401, 415 (sem corpo), 429 com `Retry-After` |
| `GET /users/me/data-exports/{id}` | sem mudança | sem mudança |

OpenAPI: `requestBody` obrigatório com exemplo, `currentPassword` com `format: password`, respostas exatamente 202, 400,
401 e 429, esquema do 202 só com `id`, `status` e `requestedAt`, `operationId` `pedirExportacao` mantido, descrição sem
«Sem corpo», textos por chave nos dois bundles.

### Em `auth`, como a troca e a exclusão

1. Reserva a tentativa em `troca-de-senha:<id>` e confere por `OwnPassword.check`. Errada: audita `DATA_EXPORT_DENIED` (e
   `DATA_EXPORT_BLOCKED` quando o erro bloqueia), entidade `user`, e responde 400; não libera.
2. Chama `users` por `RequestDataExport` com o `carimbo` conferido.
3. Só depois de o pedido voltar (já confirmado), libera a contagem. Qualquer falha no passo 2 não libera; senha mudada no
   meio é 400 e não é auditada. Não há recusa de regra depois da senha certa (pedido pendente é sucesso).

### Em `users`

`DataExportService.request` faz, na mesma transação e **antes** de olhar o pendente,
`UserStore.travarSeInalterado(usuario, carimbo)` (o `FOR SHARE` que o login usa): falso lança
`SenhaAtualIncorretaException`. A troca ou redefinição em curso faz o pedido esperar e ser recusado; a que chega depois
espera o commit do pedido. Aqui o `FOR SHARE` não repete o risco da M-0015, porque a transação não altera `users`. O
`UserStore` entra como **último** argumento do construtor.

### Nomes que os testes usam

- `users.application.port.in.RequestDataExportCommand(UUID usuario, String carimbo, String ip)` (`toString` sem carimbo nem
  IP).
- `users.application.DataExportService(DataExportStore, ColetorDeDados, TrilhaDeAuditoria, Clock,
  TransactionOperations, UserStore)`.
- `auth.application.port.in`: `record RequestOwnDataExportCommand(UUID usuario, String currentPassword, String ip)`
  (`toString` sem senha nem IP); `interface RequestOwnDataExport { DataExport request(comando); }`.
- `auth.application.RequestOwnDataExportService(OwnPassword, RequestDataExport, BloqueioDeLogin, TrilhaDeAuditoria)`.
- `auth.api.PedidoDeExportacaoController`, com `DataExportPasswordRequest` e `DataExportAcceptedResponse`. O
  `users.api.DataExportResponse` não serve: `auth` só enxerga `application.port.in` de `users` (R4). `@Tag(name =
  "data-export-controller")` mantém o agrupamento no contrato.
- `AuthConfig`: bean fora do perfil `openapi` e, em `SemBanco`, a porta. `users.api.DataExportController` perde o `POST`.

## Decisões

**Gate de 2026-12-29:** o Arthur aprovou a nota no ADR-0001 (2) e a quebra declarada, com o `api-check` vermelho no PR (6); as demais seguiram as recomendadas, sob a autorização geral dele.

A coluna «Recomendada» é o que os testes afirmam.

| # | Pergunta | Recomendada | Alternativa |
|---|---|---|---|
| 1 | Corpo | `{"currentPassword"}`, como nas outras duas rotas | `{"password"}` |
| 2 | Onde mora o `POST` | `auth`, que tem o limite de tentativas; o `GET` fica em `users`. **Pede nota no ADR-0001** (seção 4 diz `users`), como as de 2026-12-26 e 2026-12-29 | ficar em `users`, com porta de saída implementada por `auth`: o ADR-0001 já recusou isso na nota da M-0012 |
| 3 | Contagem de erros | a mesma chave `troca-de-senha:<id>`: um orçamento só de palpites | chave própria, que dobra os palpites de quem roubou o token |
| 4 | Pedido pendente ou pronto feito sem senha, antes do deploy | nada: o job atende, o `GET` entrega e vence em 7 dias; ainda não há tabela financeira | migration que apaga os `data_exports` |
| 5 | `GET` | só o bearer: não há rota que liste ids, e sem a senha o `POST` não devolve o do pendente | pedir a senha também na leitura, o que troca `GET` por `POST` |
| 6 | Quebra de contrato | aceitar como quebra declarada (não há front; o único cliente do repositório é o `smoke.sh`) e fazer o merge com o job `api` vermelho naquele PR | `--err-ignore` no `api:check` com as linhas exatas, do `qa-tester`, no commit da expectativa |
| 7 | Reconferir a senha na transação | sim, com a linha travada | só a conferência em `auth`: janela entre ela e a gravação |

### A quebra no `api.yml`

Medido com `task api:check` num clone com a referência e `origin/main` em 23e6b5c: o `OpenApiSnapshotIT` passa e o
oasdiff **reprova** (o alvo sai diferente de zero) com um único item, `1 changes: 1 error, 0 warning, 0 info`:
`error [request-body-added-required]`. A troca do esquema do 202 (saem `completedAt`, `expiresAt` e `data`, que o `POST`
nunca devolvia) não é acusada. No CI o job `api` fica vermelho no PR; depois do merge a `main` passa a ser a base e ele
volta a comparar igual. Não há como evitar sem mentir no contrato (corpo opcional). A alternativa do `--err-ignore` da
decisão 6 **não foi medida**.

## Conflitos previstos

- **M-0016** (em andamento): `UsersConfig`, `messages*.properties`, `docs/artifacts/api.yml`, `OpenApiCompletudeIT` e
  `MatrizDeAutorizacaoE2E` nas duas. O `OpenApiConfig` é só dela. Quem entrar depois junta à mão e roda `task api:export`;
  a `fixture` da matriz precisa manter os dois ramos.
- **`wt0037`** (outra frente, sem commit): o `PedidoDeExportacaoNoLacoTest` chama `new DataExportService(...)` com cinco
  argumentos e `new RequestDataExportCommand(usuario, ip)`. Quem entrar depois não compila: o segundo ganha o `carimbo`, o
  construtor ganha o `UserStore`, num commit do `qa-tester`.

## Casos

Cada método novo traz o seu `prova: … · mata: …`.

| Classe | Prova | Mata |
|---|---|---|
| `RequestOwnDataExportServiceTest` (nova) | reserva, senha, carimbo no pedido, liberação só depois; recusa e bloqueio na trilha; 429; senha mudada e falha não liberam; `toString` | pedir sem conferir; liberar antes, em `finally` ou nunca |
| `PedidoDeExportacaoWebTest` (nova) | 202 com três campos, 400, 415, 429, 401 | senha opcional; rota antiga sem corpo; senha ecoada |
| `DataExportServiceTest` (3 novos) | reconferência na transação, antes de inserir e de devolver o pendente | sem reconferir; reconferir depois; devolver o pendente antes |
| `ExportacaoComTrocaDeSenhaIT` (nova) | redefinição e troca em curso; troca que chega com o pedido aberto | não reconferir; reconferir sem `FOR SHARE` ou noutra transação |
| `LgpdExportacaoE2E` (4 novos) | só o token não abre pedido; pendente não revelado; limite compartilhado no Redis; contagem zerada no sucesso | chave própria; sem liberar; senha não conferida |
| `OpenApiCompletudeIT` | contrato novo do `POST` | sem `requestBody`, 400 ou 429; descrição antiga |

### Testes e smoke que mudam, e por quê

Todos faziam o `POST` sem senha. Nenhuma asserção saiu ou afrouxou.

| Arquivo | Mudança |
|---|---|
| `LgpdExportacaoE2E` | o `pedir` leva a senha; o resto dos casos é o mesmo |
| `ExportacaoConcorrenteIT` | os dois `POST` juntos levam a senha; segue afirmando dois 202 e uma linha |
| `LgpdExclusaoE2E` | o `comDados` leva a senha para semear a exportação |
| `MatrizDeAutorizacaoE2E` | o `POST` entra na `fixture` e no pedido que semeia o `{id}` |
| `DataExportServiceTest` | construtor e comando novos; `UserStore` de dublê, que só aceita `travarSeInalterado` |
| `OpenApiCompletudeIT` | era «202 e 401, sem `requestBody`», que passa a ser o contrário do pedido |
| `smoke.sh`, passo 7b3 | sem corpo é 415; com a senha, por arquivo (fora do argv), 202 |

Com o `api.yml` de hoje, o filtro de contrato do `ApiClient` recusa corpo no `POST`: `ExportacaoConcorrenteIT`,
`LgpdExclusaoE2E` e os casos do `LgpdExportacaoE2E` ficam vermelhos até o `task api:export`. A `MatrizDeAutorizacaoE2E`
usa o cliente sem contrato e passa antes e depois.

## Artefatos

`docs/artifacts/api.yml`, regenerado por `task api:export`. Esquema do banco sem mudança.

## Varredura do raio

Na raiz, com `G='grep -rnI --exclude-dir=target --exclude-dir=.git --exclude-dir=node_modules'`:

| Comando | Achado | Destino |
|---|---|---|
| `$G -E 'data-exports\|pedirExportacao\|openapi\.exportacao' backend/src tests README.md docs/artifacts docs/fases docs/adr` | `DataExportController`, bundles, `api.yml`; `LgpdExportacaoE2E`, `ExportacaoConcorrenteIT`, `LgpdExclusaoE2E`, matriz (3), `OpenApiCompletudeIT`, `LoginNoPerfilOpenApiIT`, `smoke.sh`; ADR-0001 (linha 432), `fase-1.md`, `docs/artifacts/README.md` | os que fazem o `POST` em `testes:`; o ADR é a decisão 2; `LoginNoPerfilOpenApiIT` só cita o caminho; o `README.md` da raiz não cita a rota |
| `$G -E 'RequestDataExport(Command)?\b\|new DataExportService' backend/src` | `DataExportController`, `DataExportService`, `UsersConfig`, `DataExportServiceTest` | em `arquivos:` e `testes:`; ver o conflito com o `wt0037` |
| `$G -E 'Sem corpo' backend/src/main/resources docs/artifacts` | a descrição do pedido nos dois bundles e no `api.yml`, e textos de outras rotas | só a da exportação muda |
| `$G 'travarSeInalterado' backend/src` | `VerifyCredentialsService`, `UserStore`, `UserStoreJdbc`, `VerifyCredentialsServiceTest` | reusado sem mudar |
| `ls frontend` | não existe | nenhum cliente além do smoke |

## O que a ficha não cobre, e por quê

- Quem tem o access token **e** o id de um export pronto (log de acesso, tela) ainda o lê: decisão 5.
- O access token roubado continua valendo até expirar depois da troca de senha; fora daqui.
- Quem sabe a senha e tem o token baixa tudo: não há segundo fator.
- Errar 5 vezes com um token roubado tranca por um tempo a troca e a exclusão do dono; já valia para a troca (M-0012).
- A recusa não é auditada quando a senha muda entre a conferência e a gravação, como na exclusão.
- O exemplo de 400 do `POST` no contrato aponta `currentPassword` (M-0035); nenhum caso desta ficha o afirma.
- Corpo JSON vazio ou malformado não tem caso próprio aqui (é do tratamento geral, `shared/problem`).
- `task mutation:diff` vê `auth/**` e, desde a M-0037, `users/**`; os adaptadores JDBC seguem fora, e o `FOR SHARE` só
  tem a prova dos testes.
- `tests/smoke/smoke.sh`: só a sintaxe foi conferida (`bash -n`); `task smoke` **não foi rodado**.

## Pronto quando

- [ ] `task test:filtro -- 'RequestOwnDataExportServiceTest,PedidoDeExportacaoWebTest,DataExportServiceTest,LgpdExportacaoE2E,ExportacaoComTrocaDeSenhaIT,OpenApiCompletudeIT,ExportacaoConcorrenteIT,LgpdExclusaoE2E,MatrizDeAutorizacaoE2E'`
  verde (vermelho em `expectativa_commit`).
- [ ] `task test`, `task test:it`, `task test:e2e`, `task cover`, `task lint`, `task mutation:diff`, `task secrets` e
  `task scan` verdes.
- [ ] `task api:export` sem diferença; `task api:check` conforme a decisão 6.
- [ ] `task smoke` passa pelo passo 7b3.
- [ ] Nota no ADR-0001 (decisão 2), aprovada no gate.

## Vermelho

Na árvore de hoje os testes não compilam (tipos novos). O motivo foi conferido num clone com um **esqueleto** (tipos,
portas e construtor novos; serviço que só lança; controller sem rota; o `POST` de `users` como está), numa rodada do
`task test:filtro` com as nove classes:

```
Tests run: 83, Failures: 21, Errors: 16   BUILD FAILURE
```

| Classe | Vermelhos | Motivo |
|---|---|---|
| `PedidoDeExportacaoWebTest` | 8 de 9 | 404 no slice: a rota nova não existe. O 401 passa |
| `RequestOwnDataExportServiceTest` | 6 de 7 | o esqueleto lança `UnsupportedOperationException`. O do `toString` passa |
| `DataExportServiceTest` | 3 de 20 | não há reconferência: nenhuma chamada a `travarSeInalterado` |
| `ExportacaoComTrocaDeSenhaIT` | 3 de 3 | 202 com a senha antiga; a troca confirma com o pedido aberto |
| `LgpdExportacaoE2E` | 11 de 14 | `POST` sem corpo dá 202 (esperado 415); os demais, o filtro de contrato recusa o corpo |
| `ExportacaoConcorrenteIT`, `LgpdExclusaoE2E` | 1 de 1 e 4 de 5 | o filtro de contrato recusa o corpo |
| `OpenApiCompletudeIT` | 1 de 19 | respostas do `POST` são só 202 e 401 |
| `MatrizDeAutorizacaoE2E` | 0 de 5 | cliente sem contrato; o código de hoje ignora o corpo |

Os casos de limite, pendente e senha errada do `LgpdExportacaoE2E` caem no filtro de contrato antes de chegar à asserção:
o motivo deles só aparece depois do `api:export`.

## Referência

O risco é a corrida e a quebra de contrato, então houve implementação de referência, num clone fora da árvore (não
entregue): com ela e o `api.yml` regenerado, as nove classes mais `OpenApiSnapshotIT`, `LoginNoPerfilOpenApiIT`,
`ArchitectureRulesTest` e as duas de i18n deram `Tests run: 119, Failures: 0`, e o `task lint` saiu 0 sem exceção nova no
SpotBugs. Um mutante: tirar o `for share` de `UserStoreJdbc` derruba os 3 casos do `ExportacaoComTrocaDeSenhaIT` (arquivo
restaurado, `sha256sum` conferido). Ele está fora de `arquivos:`: no confronto, o equivalente é reconferir sem travar
dentro do `DataExportService`. Os demais «mata:» não foram medidos.

## Confronto

**CONFORME** (2026-12-29): o diff faz o que a ficha pede, e só isso; uma lacuna de cobertura foi fechada no confronto.

**Janela.** A expectativa é `0fe4206`; `expectativa_commit` aponta `4f532e1`, o último merge das M-0032, M-0033 e M-0035 (a M-0016 veio junto). Entre os dois, dos arquivos de `testes:` só mudaram `OpenApiCompletudeIT` (34 linhas a mais) e `MatrizDeAutorizacaoE2E` (24, uma delas trocada), por acréscimos da M-0016; os casos desta ficha não mudaram.

**Lacuna fechada.** O `task cover` reprovava: `com.fintrack.auth.api` com 0,94 de linhas (mínimo 0,95), pelo `toString()` de `DataExportPasswordRequest` sem caso. Causa proposta: **E** — a ficha nomeia o tipo, o código segue o padrão das outras rotas, mas a ficha só pede caso de `toString` para o comando. Fechada com `PedidosSemSegredoNoTextoTest`; o `task cover` passou depois (1201 e 590 testes, 0 falhas, gates atendidos). `task lint` verde.

**Caso novo.** `ExportacaoComTrocaDeSenhaIT`: exclusão da conta pedida com o export aberto espera por ele, as duas respondem 202 e não sobra linha em `data_exports`.

**Mutantes** (num clone; arquivos restaurados e `sha256sum` conferido):

| Mutante | Quem matou |
|---|---|
| chave própria da exportação | `RequestOwnDataExportServiceTest` e o limite compartilhado do `LgpdExportacaoE2E` |
| liberar em `finally` | `RequestOwnDataExportServiceTest` (2) |
| nunca liberar | `RequestOwnDataExportServiceTest` |
| bloqueio fora da trilha | `RequestOwnDataExportServiceTest` |
| reserva ignorada | `RequestOwnDataExportServiceTest` |
| reconferir noutra transação (sem segurar a linha) | `ExportacaoComTrocaDeSenhaIT` (a troca e a exclusão) e `DataExportServiceTest` |
| reconferir depois de devolver o pendente | `DataExportServiceTest` |
| senha sem `@NotNull` | `PedidoDeExportacaoWebTest` |
| sem o 429 no contrato | `OpenApiCompletudeIT` |
| recusa fora da trilha | `RequestOwnDataExportServiceTest` (2) |
| senha sem máximo de 128 | `PedidoDeExportacaoWebTest` |

**Não medido:** o `toString()` de `DataExportPasswordRequest` com a senha. O hook de segredos recusou o mutante, que não foi refeito de outra forma; o caso novo só foi visto verde.

**Observações, sem pedir mudança aqui.**
- `CadastroRequest` não sobrescreve o `toString()` e, como record, escreveria a senha. Já era assim; fica fora de `arquivos:`.
- Conta que entra em exclusão entre a autenticação e a reconferência recebe 400 em `currentPassword` e gasta uma tentativa.
- `openapi.troca.429` ainda diz que só a troca fica bloqueada; a contagem é de três rotas.
- `task smoke` e `task scan` não foram rodados no confronto.

**Depois de entrar a M-0037.** `PedidoDeExportacaoNoLacoTest` e `DadosForaDoToStringTest` passaram a usar o construtor e o comando novos, sem mudar o que provam; no segundo, o carimbo também não pode sair no texto. O PIT agora mede `users`: o `GET` ganhou `LeituraDeExportacaoWebTest` (`DataExportController` estava em 0/1) e o caso do `toString` passou a recusar texto vazio (`DataExportPasswordRequest` estava em 0/1). `task mutation:diff`: 86 de 87, e todas as classes desta ficha que ele mede em 100%; o que sobra é do `TextoEstrito`. O mutante com a senha no `toString`, recusado pelo hook, segue como limite declarado.
