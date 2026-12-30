---
id: M-0054
titulo: Transferir entre contas próprias, com o par débito e crédito que se apaga junto
origem: docs/fases/fase-2.md, seção «M-0054», com as seções 1, 4.2 e 4.5 e a decisão D4
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 843a761
ultimo_commit: d70f2eb
arquivos:
  - backend/src/main/java/com/fintrack/transactions/**
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
  - docs/security.md   # só a linha da matriz de autorização
fora_do_escopo:
  - "Migration: `transfer_group_id` está na V12; `schema.yml` não muda. Sem índice novo"
  - "`accounts/**`, `categories/**`, `users/**`, `security/**` e `shared/**`"
  - "Ler, listar ou editar a transferência como recurso (`GET /transfers`), converter moeda, ligar lançamentos já existentes em par"
  - "`backend/pom.xml` e `Taskfile.yml`: `transactions` já está no alcance da mutação"
  - "`README.md` e o texto corrido do `docs/security.md`: M-0058"
testes:
  # novos
  - backend/src/test/java/com/fintrack/transactions/TransferenciasE2E.java
  - backend/src/test/java/com/fintrack/transactions/TransferenciaConcorrenteIT.java
  - backend/src/test/java/com/fintrack/transactions/api/TransferenciasWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TransferenciaServiceTest.java
  # casos ou linhas novas em teste que já existe
  - backend/src/test/java/com/fintrack/transactions/application/SaldoPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeTeste.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  # só o `null` do campo novo nos construtores de `Transaction`
  - backend/src/test/java/com/fintrack/transactions/api/TagsWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/TransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/BuscaDeTransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/CategoriaDaTransacaoWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/BuscaDeTransacoesServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/CategorizacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TransacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/TransacaoNaPortaIT.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
regras: [2, 5, 7]
---

## O quê
`POST /api/v1/transfers` cria um débito numa conta da pessoa e um crédito em outra, da mesma moeda, ligados por
`transferGroupId`; apagar uma perna apaga as duas, e nelas só `notes` e `tags` se editam.

## Por quê
O ADR-0001 (seção 4) e a fase 2 preveem a rota. Hoje mover dinheiro entre contas pede dois lançamentos soltos, que contam
como gasto e receita.

## Como
**Pedido:** `fromAccountId`, `toAccountId`, `amount`, `bookedAt` e `description`, todos obrigatórios, nas regras do
lançamento (M-0049); nenhum campo a mais. Recusas em `errors[].field`: conta alheia, excluída ou inexistente no campo dela,
com a mesma mensagem (`validation.conta`); as duas iguais, `toAccountId`; `amount` em moeda diferente da origem, `amount`;
destino de outra moeda, `toAccountId`; valor, data e piso de 1900 como na M-0049; estouro de qualquer saldo, 409 sem gravar
nada.

**As pernas:** `DEBIT` na origem e `CREDIT` no destino, com o mesmo grupo, valor, data e descrição; `POSTED`, `MANUAL`, a
categoria de sistema «Transferência» com `categorySource` `USER`, sem estabelecimento, nota ou tag. O motor não é consultado,
e nada é ensinado. Trilha: um `TRANSACTION_CREATED` (ou `_DELETED`) por perna, sem valor nem texto.

**Resposta:** 201 com `{transferGroupId, debit, credit}`, as duas como `TransactionResponse`, **sem `Location`**.
`operationId` `criarTransferencia`; 201, 400, 401 e 409. `TransactionResponse` ganha `transferGroupId`, omitido fora de
transferência; a busca acha as pernas por `categoryId`, com o mesmo número de comandos (é uma coluna).

**Numa perna:** `PATCH` aceita `notes` e `tags` (e `notes: null`), que valem **só nela**. Qualquer outro campo presente, mesmo
igual ao atual, misturado ou não, e o `PUT` de categoria: 409 `conflict`, sem gravar nada. A ordem é 404, 409 de versão, 409
de transferência. O corpo é o mesmo do 409 de versão (o ADR-0004, C1, fixa o texto por código): o cliente distingue pelo
`transferGroupId` que já tem. As descrições do 409 e do 204 da exclusão no contrato falam em transferência.

**Ordem de trava** (a da seção 4.5; não há categoria a travar, a do sistema não se exclui):
- criar: as duas linhas inseridas, depois as contas **pelo id** (a ordem do texto, a do banco);
- apagar: achar o grupo lendo sem trava (ele não muda), travar as **duas linhas pelo id**, depois as **contas pelo id**.
  Excluir primeiro a perna pedida dá deadlock contra o pedido pela outra. Sem a segunda linha viva, 404;
- editar perna: a linha e as tags, como hoje.

O `DELETE` segue sem `If-Match`; a versão das duas sobe.

**Assinaturas que os testes usam** (o resto é do implementador):
- `transferGroupId` (`UUID`, nulo fora de transferência) como último componente de `Transaction`;
- `application.port.in.CreateTransfer.transfer(Command)`, com `Command(userId, fromAccountId, toAccountId, amount, bookedAt,
  description, ip)`, devolve `port.in.Transfer(transferGroupId, debit, credit)`; o `TransactionService` a implementa;
- `TransactionStore.findTransfer(userId, transferGroupId)` devolve as pernas vivas, em qualquer ordem; a exclusão continua
  por `softDelete`, uma por vez;
- `api.TransferController`, `api.CreateTransferRequest(fromAccountId, toAccountId, amount, bookedAt, description)` e
  `api.TransferResponse.de(Transfer)`; `toString()` sem valor nem texto.

**Armadilhas:** o perfil `openapi` precisa do `CreateTransfer` sem banco; o `TransactionStoreJdbc` tem de gravar, ler e
devolver a coluna também no `returning`; ver `docs/references/armadilhas-de-rota-e-contrato.md`.

**LGPD:** sem tabela nova. O coletor já leva `transfer_group_id` (`LgpdColetaIT`), e o expurgo apaga as duas pernas no mesmo
comando.

**Referência de implementação:** houve, num clone e fora do commit, pelo risco das duas ordens de trava.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -lnE "api/v1/transactions\|TransactionResponse" -- backend/src/main tests Taskfile.yml .github docs/artifacts/README.md README.md docs/security.md frontend` | o controller, a resposta, a matriz do `security.md` e o `docs/artifacts/README.md`: todos em `arquivos:` |
| `git grep -nE "implements TransactionStore\|new Transaction(Service)?\(" -- backend/src/main` | só `transactions/**` |
| `grep -rn "new Transaction(" backend/src/test` | os nove arquivos de construtores de `testes:` |
| `git grep -niE "transfer" -- backend/src/main docs/security.md docs/artifacts/README.md docs/artifacts/schema.yml README.md tests Taskfile.yml` | o tipo `TRANSFER` (recusado no manual, sem mudança), a coluna na V12 e no `schema.yml`, e duas descrições de campo nos bundles que seguem certas |
| `git grep -nE "transferGroupId\|/transfers" -- backend/src/test` | **comportamento antigo:** o `TransacoesWebTest` recusa `transferGroupId` como campo de pedido, e continua valendo |

Nenhum teste nem doc descreve comportamento antigo que mude. Não há front com tipos gerados.

## Testes
Cada caso tem a linha `prova: … · mata: …`.

**Medido em 2026-12-30**, sobre o código da M-0053 (`6d0cdd7`), num clone com um esqueleto só de assinaturas (a expectativa
sozinha não compila: faltam `CreateTransfer`, `Transfer`, `TransferController`, os DTOs e `transferGroupId`).

| Teste | Vermelho | Saída |
|---|---|---|
| `TransferenciaServiceTest` | 34/34 | o serviço não transfere (`UnsupportedOperationException` do esqueleto) |
| `TransferenciasWebTest` | 30/30 | 404 em `/transfers` |
| `SaldoPropriedadeTest` | 2/2 | a sequência mínima é uma transferência |
| `AcceptNaoAtendidoWebTest` | 12/359 | rota inexistente |
| `ContratoPublicadoTest` | 2/14 | sem a rota e sem `transferGroupId` |
| `TransferenciaConcorrenteIT` | 32/32 | 404 no `POST /transfers` |
| `TransferenciasE2E` | 7/7 | erro (exceção): a rota não está no `api.yml` |
| `MatrizDeAutorizacaoE2E` | 2/7 | linha sem rota |
| `ScriptsDeInfraTest` | 1/3 | `security-secoes.sh`: a matriz do `security.md` não tem a linha |

**Com a referência:** 603 casos verdes, entre eles os novos, os da matriz e os de serviço e web da M-0049, M-0052 e M-0053
que mexem nas mesmas classes (os E2E sem o validador de contrato, que depende do `api.yml` anotado). `task lint` verde.

**Mutantes já vistos morrer**, só no clone: travar primeiro a perna pedida, e mover as contas na direção da transferência
(12 casos do `TransferenciaConcorrenteIT` e do `TransferenciaServiceTest`).

**Mutantes do confronto além dos dos casos:** `findTransfer` sem `user_id`; a perna de `deleted_at` preenchido voltando em
`findTransfer`; o `returning` da exclusão sem `transfer_group_id`.

**Sem cobertura:**
- O SQL está em `*Jdbc*`: o gate de mutação não o vê (só IT e E2E).
- Sem índice em `transfer_group_id`: apagar uma perna percorre as transações da pessoa. Fica como dívida.
- O `toString()` do `CreateTransfer.Command` e do `Transfer` é conferido; o log do framework só pelo E2E, na descrição.
- A transferência contra a troca do fuso ou da abertura da conta não tem caso próprio: usa o mesmo `move` relativo.
- Teto de 3 comandos (`ConsultasPorListagemIT`) sem caso novo: a perna é uma coluna a mais.
- `OpenApiCompletudeIT`, `OpenApiSnapshotIT` e `ExemplosDeErroReaisE2E` pegam a rota sozinhos e só medem com o `api.yml`.

## Gate (recomendada → alternativa)
- **G1. `description`:** obrigatória, como no lançamento → opcional, com texto padrão.
- **G2. `notes` e `tags` no `POST`:** não entram; vão por `PATCH`, perna a perna → aceitos e copiados nas duas.
- **G3. `categorySource` das pernas:** `USER` → `NONE`, que o contrato define como «sem categoria».
- **G4. `notes` e `tags` numa perna:** só nela → espelhadas na outra.
- **G5. `DELETE`:** sem `If-Match`, como hoje; a versão das duas sobe → `If-Match` na perna, que muda o contrato da M-0049.
- **G6. `Location`:** nenhuma (não há `GET` do par, e nenhum `POST` do projeto a manda) → a da perna de débito.
- **G7. 409 da perna:** o `conflict` de sempre → código próprio, que é mudança do catálogo (`tech-lead`).
- **G8. Erro de moeda entre as contas:** em `toAccountId` → em `amount`.
- **G9. Trilha:** uma ação de transação por perna → `TRANSFER_CREATED` e `TRANSFER_DELETED`, pelo grupo.
- **G10. Campo proibido com o valor atual:** 409 pela presença → só quando o valor muda.

Nenhuma muda ADR nem pede biblioteca.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [x] `task test:filtro -- 'Transfer*Test,SaldoPropriedadeTest,Transacoes*Test,AcceptNaoAtendidoWebTest,ContratoPublicadoTest'` passa
- [x] `task test:filtro -- 'TransferenciasE2E,TransferenciaConcorrenteIT,MatrizDeAutorizacaoE2E'` passa
- [x] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `api.yml`, `docs/artifacts/README.md` e a matriz do `docs/security.md` no mesmo commit

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito: CONFORME** (`d70f2eb`), com os gates do loop principal verdes e a emenda de testes abaixo no commit.

**Mecânico** (`task confrontar -- M-0054`, `843a761..d70f2eb`): 16 arquivos, todos em `arquivos:`; CONFORME. Nenhum teste
foi alterado pela implementação.

**Suíte**
- Do implementador: o filtro da ficha com os vizinhos (758 casos, só o vermelho conhecido), `task test` (2488), `lint` e
  `api:check`.
- Rodados pelo loop principal: `mutation:diff`, `lint` e `api:check`, sem a emenda (o resultado é dele).
- Deste confronto: `Transfer*Test`, `SaldoPropriedadeTest`, `TransacaoNaPortaIT`, `TransferenciaConcorrenteIT` e
  `TransferenciasE2E`, com a emenda, 119 verdes.
- Vermelho conhecido, da M-0053: `TagsE2E`, na linha do filtro vazio. Não mexido aqui.

**Loop principal.** Antes da emenda: `task mutation:diff` com 512 de 562 (91%), `task lint` e `task api:check` verdes. Com a
emenda e a M-0053 fechada: `task cover`, `task lint` e `task api:check`, antes do PR.

**Diff contra o pedido:** faz o que **O quê**, **Como** e **Pronto quando** pedem, e nada a mais.
- **Travas:** criar insere as duas linhas e move as contas pelo id; apagar trava as linhas pelo id e depois as contas.
  Edição que troca a conta usa a mesma ordem. Perna só trava a própria linha. Nenhum ciclo achado.
- **Conta:** excluída antes, a transferência dá 400 no campo; durante, 409 na exclusão ou 400 na transferência, sem resto;
  depois, 409 até a perna ser apagada, o que apaga o par. Não há estado preso nem saldo errado.
- **`findTransfer`** filtra dono e excluídas; o grupo volta no `returning`, na leitura, na busca e no `PATCH`.
- **Categoria:** a constante confere com a V11 (`…0017`), e há teste que quebra se divergir.
- **Perna:** `null` em campo que não se limpa (`amount`, `accountId`, `description`, …) e `amount` não positivo dão 400 antes
  do 404 e do 409. É a validação do pedido, que já vinha da M-0049; não contradiz a ordem da ficha, que é a das recusas de
  estado. `merchantName`/`categoryId` nulos dão 409; `notes: null` e `tags: null` limpam. Versão velha e perna têm o mesmo
  409: a ordem entre as duas não é observável.
- **Contrato e privacidade:** `required`, exemplos, mensagem única de conta, trilha e `toString()` conferem.

**Emenda (só teste; buraco de cobertura, o código já estava certo)**
- `TransacaoNaPortaIT`: `findTransfer` sem dono, sem `deleted_at`, e o `returning` da exclusão sem o grupo. Os três são
  mutantes que a ficha pede e que, por leitura, nada via pela API.
- `TransferenciaServiceTest`: ordem das contas na exclusão com os ids das pernas escolhidos (o caso que havia dependia do
  sorteio dos ids), e 404 com uma perna só viva.
- `TransferenciaConcorrenteIT`: falha na segunda inserção e na trilha, no banco, sem resto; e `tags`, além de `notes`, na
  perna editada contra a exclusão pela outra.

**Mutantes**, num clone, em rodadas com mutantes independentes. Aplicados por `Edit` e desfeitos pelo `Edit` inverso, com o
`sha256sum` conferido depois: `TransactionService` `7c45409e…`, `TransactionStoreJdbc` `e1105027…`, `CreateTransferRequest`
`3ff5bdb7…` (neste, a primeira restauração deixou uma linha em branco a mais, corrigida antes do mutante seguinte).

| Mutante | Quem matou |
|---|---|
| Travar a perna pedida primeiro | `TransferenciaConcorrenteIT` (ordem; 500 nas duas exclusões juntas), serviço |
| Linhas em ordem inversa de id | serviço, `TransferenciaConcorrenteIT` |
| Saldo de cada perna antes de travar a outra linha | `TransferenciaConcorrenteIT`, serviço |
| Contas na ordem das linhas, na exclusão | serviço (os dois casos de ordem) |
| Contas na direção da transferência, na criação | `TransferenciaConcorrenteIT` (ordem e cruzadas), serviço |
| Saldo antes das linhas, na criação | serviço |
| `compareTo` do UUID | **sobreviveu**: equivalente para UUID v7 |
| Apagar só a perna pedida | `SaldoPropriedadeTest` (as duas), serviço |
| Devolver o saldo de uma conta só | `SaldoPropriedadeTest` (as duas), serviço |
| Devolver cada saldo na conta da outra perna | `SaldoPropriedadeTest` (as duas) |
| Crédito gravado como `DEBIT` | `SaldoPropriedadeTest`, serviço, IT, E2E |
| Sem o `size() != 2` | caso novo do serviço |
| Retorno do movimento ignorado | `TransferenciaConcorrenteIT`, serviço |
| Sem a recusa de moeda no destino | serviço, E2E |
| `findTransfer` sem `user_id` | caso novo da porta |
| `findTransfer` sem `deleted_at` | caso novo da porta |
| `returning` da exclusão sem o grupo | caso novo da porta |
| `returning` da edição sem o grupo | `TransferenciasE2E` |
| Outra categoria na constante | serviço, E2E |
| Trilha de uma perna só | serviço |
| `PATCH` ignorando campo limpo (`null`) | serviço |
| `PUT` de categoria aceito na perna | serviço, E2E |
| `toString()` do pedido gerado pelo record | `TransferenciasWebTest` |

**Lacunas**
- Não aplicados: os `mata:` do contrato publicado, da matriz e da fatia web (fora o `toString()`), o ouvinte da conta, a
  exclusão em duas transações de banco e os de motor e `categorySource`.
- O SQL segue fora do gate de mutação. Sem índice em `transfer_group_id`, como a ficha declara.
- Transferência contra troca do fuso ou da abertura da conta: sem caso próprio, como a ficha declara.

**Para o Arthur, sem divergir**
- Para excluir uma conta que participou de uma transferência é preciso apagar o par, e o saldo da **outra** conta volta
  atrás. É o que a D9 e a ficha somam; se não for o desejado, é decisão nova.
- No `api.yml`, `TransferResponse.transferGroupId` herda a descrição «ausente nos demais lançamentos», mas ali é
  obrigatório. Cosmético: uma chave própria em `messages*.properties` resolve.
