---
id: M-0066
titulo: Ingerir lotes de transações externas uma vez só, com categoria e saldo
origem: docs/fases/fase-3.md, seção «M-0066», com a 5.1 (regras 4, 5 e 7), a 5.2 e as decisões D2, D5 e D6; ADR-0001, notas de 2026-12-30
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 66223a9
ultimo_commit: 402ffe6
arquivos:
  - backend/src/main/java/com/fintrack/transactions/**
  - backend/src/main/java/com/fintrack/shared/text/**
  - backend/src/main/java/com/fintrack/categories/domain/TextNormalizer.java          # sai daqui para shared.text
  - backend/src/main/java/com/fintrack/categories/application/CategorizationService.java   # só o import
  - backend/src/main/java/com/fintrack/categories/application/CategoryRuleService.java     # só o import
  - backend/src/main/resources/db/migration/V19__*.sql
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - backend/pom.xml                 # só `shared.text` no alcance do PIT
  - Taskfile.yml                    # só `shared.text` no filtro do `mutation:diff`
  - docs/artifacts/api.yml          # por `task api:export`
  - docs/artifacts/schema.yml
  - docs/security.md                # só o trecho do saldo: o job não efetiva o que veio do banco
fora_do_escopo:
  - "`integrations`: ninguém chama a porta ainda (M-0067 e M-0071); `transactions` não importa nada de lá"
  - "`accounts`: nada muda. `LinkBankAccounts`, `FindAccount` e `MoveBalance` bastam"
  - "Filtro `duplicate`, `duplicateOfId` na resposta, dispensar e limpar a suspeita no `DELETE`: M-0072"
  - "Rota nova, código de erro, tabela nova: não há. Matriz de autorização, `AcceptNaoAtendidoWebTest` e `ExemplosDeErro*` não mudam"
  - "Consumidor de `TransactionCreated`: Fase 4"
  - "A normalização do id do CSV em `integrations`: é própria e congelada (M-0062, decisão 12)"
testes:
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeIngestao.java
  - backend/src/test/java/com/fintrack/transactions/application/IngestaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/IngestaoPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TransacaoImportadaTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TransacaoCriadaNoOutboxTest.java
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeTeste.java        # o construtor ganha o `Outbox`
  - backend/src/test/java/com/fintrack/transactions/ApoioDaIngestao.java
  - backend/src/test/java/com/fintrack/transactions/IngestaoIT.java
  - backend/src/test/java/com/fintrack/transactions/IngestaoConcorrenteIT.java
  - backend/src/test/java/com/fintrack/categories/domain/NormalizacaoPropriedadeTest.java  # só o import do pacote novo
  - backend/src/test/java/com/fintrack/build/PitAlcanceTest.java                           # `shared.text` no alcance
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java                   # lista as colunas de `transactions`
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java                 # colunas, CHECKs, únicos e FKs
  - backend/src/test/java/com/fintrack/migration/MigracaoSobreDadosIT.java                 # a V19 altera tabela com dado
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java                             # lista toda coluna exportada
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java                            # semeia importada presa à conexão
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java                 # o contrato diz a regra da importada
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
regras: [1, 2]
---

## O quê
Entregue um lote de transações externas, cada uma vira uma linha só, com categoria, saldo e `TransactionCreated`; repetir não
muda nada, o que a pessoa apagou não volta, o banco é quem efetiva as dele, e toda transação nova (também a manual) vai ao outbox.

## Por quê
Fase 3, M-0066. A sincronização (M-0067) e a importação (M-0071) não têm por onde gravar; a V12 guarda `origin` e
`duplicate_of_id`, mas nada de id externo. Sem a marca, o job da M-0055 efetivaria pela data a pendente do banco.

## Como

### V19
`transactions` ganha `bank_connection_id` (FK `bank_connections`, `restrict`), `external_id`, `withdrawn_at` (retirada pelo
provedor) e `duplicate_dismissed_at` (suspeita dispensada). Origem (`origin`) e «parece repetida de qual» (`duplicate_of_id`)
já existem. `CHECK`: `ck_transactions_external` (`MANUAL` se e só se sem id externo), `ck_transactions_connection` (`AGGREGATOR`
se e só se com conexão), `ck_transactions_withdrawn` (retirada é pendente, do provedor e com `deleted_at`),
`ck_transactions_suspicion` (nunca de si mesma; dispensada não aponta). Únicos, **os dois com predicado**:
`ux_transactions_external (bank_connection_id, external_id) where bank_connection_id is not null` e
`ux_transactions_file_external (account_id, external_id) where bank_connection_id is null`, sem `deleted_at` (a excluída
segue ocupando o par); o `on conflict` com alvo repete o predicado. Motivo: único sem predicado faz das colunas chave da
linha, e a adoção passaria a esperar, até o deadlock, quem insere tag, comprovante ou suspeita nela. As linhas que existem
são todas `MANUAL` e não mudam.

### Portas (os testes compilam contra isto)
`transactions.application.port.in.IngestTransactions`, só com tipos que `integrations` pode usar (R4):

- `Report ingest(Batch)` e `int withdraw(Window)`; `enum Direction { DEBIT, CREDIT }`.
- `Batch(userId, connectionId ou nulo, Transaction.Origin origin, List<Item> items)`: até 500; `AGGREGATOR` com conexão, `OFX` e
  `CSV` sem; fora disso, `IllegalArgumentException`.
- `Item(externalId, accountId, Money amount, Direction direction, Transaction.Status status, Instant bookedAt, description,
  merchantName)`. `Report(created, updated, unchanged, suspected, refused)`: `suspected` está dentro de `created`.
- `Window(userId, connectionId, Instant since, Set<String> seen)`. `Batch` e `Item` não mostram valor nem texto no `toString`.

`application.port.out.IngestionStore` (implementada por `IngestionStoreJdbc`): `Key(accountId, externalId)`,
`Stored(Transaction, connectionId, externalId, deleted, withdrawn)`, `Candidate(Stored, suspected)`;
`List<Stored> lock(userId, connectionId, List<Key>)` (`FOR NO KEY UPDATE`, na ordem de id, **com as excluídas**;
`FOR UPDATE` esperaria quem insere filha);
`boolean insert(userId, Stored, duplicateOfId)` (`false` se a chave já existe); `List<Candidate> candidates(userId, accountId,
from, until, Money, Direction)` (vivas e excluídas, `[from, until)`; `suspected` = já está numa suspeita, de um lado ou do
outro); `boolean update(userId, Stored, expectedVersion, now)`; `List<UUID> withdraw(userId, connectionId, since, seen, now)`.

`application.IngestionService(IngestionStore, FindAccount, MoveBalance, Categorizer, FindProfile, TrilhaDeAuditoria, Outbox,
Clock, TransactionOperations)`. `TransactionService` ganha o `Outbox` entre a trilha e o `Clock`.

### Regras
1. **Uma transação de banco por lote, ou a de quem chama** (a M-0067 trava a conexão antes).
2. **Recusa só o item:** conta inexistente, excluída ou de outra pessoa; conta cuja conexão não é a do lote (arquivo: conta
   conectada); moeda diferente; valor zero, negativo ou acima de 15 dígitos inteiros; dia, no fuso da pessoa, antes de 1900
   ou depois de hoje + 5 anos; id externo vazio. Pessoa sem perfil ativo: recusa tudo.
3. **Texto** (descrição e estabelecimento): controle, inversor de escrita e espaços viram um espaço, apara, corta em 100 sem
   partir par; descrição vazia vira «Sem nome no extrato»; estabelecimento vazio, nulo.
4. **Id repetido no lote:** vale o último; os outros contam como `unchanged`.
5. **Ordem:** categoriza o lote inteiro, trava as linhas pelo id, insere na ordem do id externo e move cada conta **uma vez**,
   na ordem do id, também com zero quando há linha nova. Conta que sumiu no saldo: `ConflitoException`, desfaz o lote.
6. **Linha que existe**, no banco: efetivada ignora inteira a versão pendente; senão valor, sentido, data, descrição,
   estabelecimento e estado são do provedor; categoria, nota, tags e anexos ficam; o saldo anda só a diferença; sem mudança,
   não grava. Sentido novo recalcula a categoria, salvo «Transferência». Conta ou moeda diferente: recusa. No **arquivo**, id
   que existe nunca muda a linha: com outro dia (no fuso da pessoa), valor ou sentido conta como `refused`; com os três
   iguais, mesmo com outro texto, `unchanged`; apagada pela pessoa, `unchanged`, sem comparar.
7. **Apagada pela pessoa** não muda nem volta. **Retirada** (`withdraw`: pendente viva da conexão, com data de `since` em
   diante e fora de `seen`) some das listas e volta, na mesma linha, se o provedor a mandar de novo. Efetivada nunca é retirada.
8. **Categoria:** `DEBIT` pede `EXPENSE`, `CREDIT` pede `INCOME`; importar não ensina regra.
9. **Outra origem** (só na linha nova): mesma conta, dia no fuso, valor, moeda, sentido e descrição normalizada
   (`TextNormalizer`). Se a outra é do provedor, de **outra conexão**, e o lote é da conexão atual da conta, é a mesma: a linha
   passa à conexão e ao id novos, inclusive a excluída, que continua excluída. Senão, entra e aponta a outra
   (`duplicate_of_id`): o banco compara com manual e arquivo; o arquivo, com manual, provedor e o outro formato. Uma linha
   participa de uma suspeita só.
10. **Efeitos da linha nova:** `TRANSACTION_CREATED` na trilha, sem ator, e `TransactionCreated` no outbox (`aggregateType`
    `Transaction`; `data` = `userId`, `accountId`, `transactionId`). O `TransactionService` publica o mesmo para manual, cada
    parcela, cada perna e ocorrência. Atualizar, retirar, devolver e adotar não publicam.

### O que a pessoa faz com a importada (`origin` diferente de `MANUAL`)
- `PATCH`: só `notes` e `tags`; outro campo presente, mesmo igual, é 409 `conflict`.
- `PUT /category`: aceita também «Transferência», sem aprender regra. Manual segue com 400.
- `DELETE` e comprovantes: como na manual. Não vira perna, parcela nem ocorrência.
- `findPending` e `post` excluem `bank_connection_id` preenchido.

### API, LGPD e o que as próximas herdam
- A resposta não ganha campo (`origin` já sai; `externalId` nunca). Muda o texto do `PATCH`, do seu 409 e do `PUT /category`.
- Exportação leva as quatro colunas; o expurgo já apaga transações antes das conexões.
- **M-0067:** grava as contas, ingere as páginas, chama `withdraw` só depois de **todas** e informa o saldo por `link()`
  **depois** da ingestão; o saldo só bate com o do banco nesse fim.

### Emenda de 2026-12-31, do 1º confronto

- **Regra 2:** o id externo com mais de 500 caracteres, com U+0000 ou com surrogate sem par também é recusado, só naquele item.
- **Regra 6:** excluir uma categoria solta também as transações retiradas, porque elas podem voltar.
- **Regra 9:** a retirada que volta perde o apontamento de suspeita se, enquanto ela esteve fora, outra linha viva passou a
  apontar para a mesma.

## Pronto quando
- [x] Os testes de `testes:` passam (vermelhos em `expectativa_commit`)
- [x] O mesmo lote em 20 threads deixa cada transação uma vez, e o saldo bate com a invariante
- [x] `task test`, `task test:it`, `task test:e2e`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `docs/artifacts/api.yml` e `schema.yml` com a V19, no mesmo commit

**Referência:** houve, num clone descartado, da V19, da porta, do SQL e do serviço, por ser migration sobre dado e corrida.

### Vermelho
Com os testes novos, `task test:filtro` não compila: faltam `IngestTransactions`, `IngestionStore`, `IngestionService`,
`shared.text` e o parâmetro `Outbox` do `TransactionService`. Sem os arquivos novos, nas 7 classes alteradas: 174 testes, 8
falhas e 3 erros (sem as colunas da V19, sem `shared.text` no PIT, contrato sem a regra). Uma delas é da base, e não desta
ficha: `EsquemaDocumentadoTest`, colunas de `accounts`, que a M-0065 corrige.

## Tamanho
17 arquivos de produção, configuração e artefato, e 17 de teste. Publicar o `TransactionCreated` das manuais custa **zero
arquivos a mais** (`TransactionService` e `TransactionsConfig` já mudam): não se corta.

## Varredura do raio

| Busca | Achado | Destino |
|---|---|---|
| `grep -rn "new TransactionService("` | `TransactionsConfig` e `LivroDeTeste` | `arquivos:` e `testes:` |
| `grep -rln "TextNormalizer" backend/src` | 2 serviços de `categories`, `NormalizacaoPropriedadeTest`, `PitAlcanceTest`; `TagsE2E` só em comentário | `arquivos:`/`testes:` |
| `grep -rln "TransactionStore\|findPending" backend/src` | o JDBC, o serviço, ouvintes, `LivroDeTeste`, `TransacaoNaPortaIT` | porta nova à parte: a assinatura não muda |
| `grep -rn "new Transaction("` nos testes | 11 arquivos | o record não muda |
| `grep -rn "'OFX'\|'CSV'\|'AGGREGATOR'"` nos testes e dados | nenhuma linha importada sem id | os `CHECK` novos não quebram nada |
| `grep -rn "outbox_events" backend/src/test` | `OutboxRelayIT`, `RabbitMudoIT` e `SubidaSemRabbitIT` apagam antes de contar; `Conexao*` filtram por agregado | nada |
| `grep -rn "editar.409"` e «perna de uma transferência» | bundles e `api.yml`; `ContratoPublicadoTest` procura «transferência», que fica | `arquivos:` |
| `grep -n "efetiva" docs/security.md` | o trecho do saldo | `arquivos:` |
| `ArchitectureRulesTest`, `FintrackArchRules` | nenhum módulo novo; R4 já barra `transactions.domain` em `integrations` | nada |

## Casos: o que provam e o que matam
Cada caso traz `prova:` e `mata:` no próprio teste.

## Perguntas do gate
A recomendada vem primeiro.

| # | Pergunta | Recomendada | Alternativa |
|---|---|---|---|
| G1 | Transação de banco da porta | **A de quem chama, ou uma própria.** Motivo: a M-0067 confere o `sync_token` e grava na mesma | sempre própria: a conferência da vez fica fora |
| G2 | Tamanho do lote | **500, erro acima.** Motivo: trava curta; a M-0071 fatia 20 000 linhas | sem teto |
| G3 | Como se sabe que a pendente sumiu | **`withdraw` com tudo o que foi visto, só na janela buscada.** Motivo: uma página sozinha não prova ausência | retirar toda pendente não vista, sem janela: apaga a anterior aos 7 dias de sobreposição |
| G4 | Como marcar a retirada | **`deleted_at` mais `withdrawn_at`.** Motivo: toda consulta que existe já a esconde | só `withdrawn_at`, com filtro novo em cada consulta |
| G5 | Pendente atrasada de efetivada | **Ignora a linha inteira.** Motivo: o resultado não depende da ordem das mensagens | aplicar valor e texto |
| G6 | Mudança de conta ou moeda | **Recusa e mantém a linha.** Motivo: mover mexe em duas contas por um dado que não deveria mudar | mover a linha |
| G7 | Mudança de sentido | **Aplica e recalcula a categoria** (salvo «Transferência»). Motivo: gasto não fica em entrada | recusar |
| G8 | Saldo: a ingestão move, e o banco informa | **A M-0067 chama `link()` depois da ingestão.** Motivo: não muda `accounts`; a invariante vale em qualquer ordem | a ingestão deslocar a abertura em conta conectada: porta nova em `accounts` |
| G9 | Item inválido | **Recusa só ele.** Motivo: um dado ruim não para a sincronização | recusar o lote |
| G10 | Descrição vazia | **«Sem nome no extrato».** Motivo: o gasto não pode sumir do total | recusar |
| G11 | Valor zero | **Recusa** (o `CHECK` já exige positivo) | ignorar sem contar |
| G12 | Id externo de arquivo que volta com outro conteúdo (M-0062: o `FITID` reaproveitado dá o mesmo hash) | **A linha não muda; outro dia, valor ou sentido conta como `refused`**, só outro texto como `unchanged`. Motivo: um gasto perdido em silêncio não pode parecer sucesso, e a M-0071 precisa avisar | nada muda e conta como igual; ou suspeita nova, com id derivado |
| G13 | Conta adotada: comparar com a excluída da conexão antiga | **Sim, e ela segue excluída.** Motivo: «apagada não volta» vale ao reconectar | só as vivas: a apagada renasce |
| G14 | «Conexão encerrada», sem importar `integrations` | **Linha do provedor cuja conexão não é a atual da conta.** Motivo: a conta só troca de conexão depois de desligada (M-0065, G1) | a M-0067 mandar os ids encerrados |
| G15 | Arquivo contra arquivo | **Compara OFX com CSV, nunca o mesmo formato.** Motivo: o mesmo extrato nos dois formatos dobraria o gasto sem aviso | arquivo nunca compara com arquivo (leitura estrita de «dentro da mesma origem») |
| G16 | Manual digitada depois da importada | **Não marca**: só a ingestão marca (Fase 3). Motivo: não muda o `POST` | marcar também na criação manual |
| G17 | Uma linha em mais de uma suspeita | **Não.** Motivo: uma digitada não explica dois cafés do banco | marcar todas |
| G18 | «Transferência» na importada | **Entra aqui.** Motivo: a Fase 3 aprovou marcar por categoria, e hoje o `PUT` responde 400 | ficha própria; até lá não há como marcar |
| G19 | `TransactionCreated` das manuais | **Aqui.** Motivo: zero arquivos a mais | ficha própria |
| G20 | Mostrar a suspeita na API | **Na M-0072**, com o filtro e a rota de dispensar | `duplicateOfId` já |
| G21 | `external_id` na exportação | **Sai**, como o das contas (M-0065) | esconder |

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur, com a G12 mudada: o código reaproveitado conta como recusado.

Nada pede mudança de ADR. A G15 e a G18 detalham a D2 e o «Decidido aqui» da fase.

## Sem cobertura
- Duas sincronizações diferentes da mesma conta ao mesmo tempo, com itens só em parte iguais: a M-0067 serializa pela conexão.
- Dois lotes concorrentes podem apontar a mesma manual como suspeita: não há único em `duplicate_of_id`.
- Pendente que volta do provedor com **outro** id é linha nova: categoria, nota e tag da retirada não passam.
- Pendente anterior à janela da busca que some do banco fica para sempre; a pessoa a apaga.
- A ordem das categorias entre si no lote: trava compartilhada, sem deadlock entre ingestões.
- `SaldoPropriedadeTest` não mudou: a invariante com ingestão está em `IngestaoPropriedadeTest` e nos IT.
- O gate de mutação não vê `IngestionStoreJdbc` (`*Jdbc*`): o SQL só tem os IT.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### 1º confronto, 2026-12-30: **DIVERGE**

Dois defeitos, os dois na retirada que volta, cada um com um caso vermelho em `IngestaoIT`. O resto da janela
`66223a9`..`ac216b0` cumpre a ficha, inclusive a G12 do gate. O diff da janela não altera teste. As causas são propostas; quem
confirma é o Arthur.

1. **A retirada volta com a categoria que a pessoa excluiu, causa `E`.** A exclusão de categoria só solta as linhas com
   `deleted_at` nulo (`TransactionStoreJdbc`), e a retirada tem `deleted_at`. Se o provedor a manda de novo, a linha volta às
   listas apontando para uma categoria que não existe mais (a regra 6 manda a categoria ficar, e ela fica). A varredura do raio
   não olhou as consultas que ignoram excluídas, agora que há excluída que volta. A correção cabe em `arquivos:`: a exclusão
   alcançar também `withdrawn_at is not null`. Caso: `nao_deve_devolver_com_a_categoria_excluida_a_que_estava_retirada`.
2. **Duas suspeitas vivas sobre a mesma manual, causa `I`.** Contra a regra 9 («uma linha participa de uma suspeita só»): a
   consulta das parecidas ignora quem aponta e está excluído, também a retirada. Pendente marca a manual, é retirada, outra igual
   marca a mesma manual, a primeira volta: as duas apontam. É caso raro (o provedor precisa trazer de volta o id). Duas
   correções passam no caso: contar a retirada como quem aponta, que deixa a manual ocupada por uma que talvez nunca volte; ou,
   na volta, apagar o apontamento se a manual já tem outro, que é a que recomendo. Na primeira, o `LivroDeIngestao` muda junto.
   Caso: `nao_deve_deixar_duas_suspeitas_da_mesma_linha_quando_a_retirada_volta`.

**Os pontos do implementador:**

- **Id externo com mais de 500 caracteres ou com U+0000:** concordo com a recusa. Coberto, com o 500 aceito.
- **Deadlock na adoção: acontece.** Sonda repetível, em clone: lote A com `n1` (texto X) e `n2` (texto Y), lote B com `n0` (Y)
  e `n1` (X), duas linhas antigas. Um dos dois termina em `deadlock detected` e é desfeito inteiro; o outro grava. Precisa de
  dois lotes **diferentes** da mesma conexão ao mesmo tempo: lotes iguais só esperam. É o caso já declarado em «Sem cobertura»,
  e não entra no veredito. Travar as candidatas num comando só exigiria lê-las todas antes da primeira escrita; como a M-0067
  serializa pela conexão e só o agregador adota, não recomendo. **A M-0067 precisa** segurar a conexão até o commit da ingestão.
- **Viva antes da excluída na adoção:** concordo. Não tinha caso (o mutante sobreviveria); agora tem.
- **Retirada, atualização e adoção fora da trilha:** é o que a regra 10 pede.
- **`IngestaoConcorrenteIT`:** 5 rodadas seguidas verdes (a primeira com 4 casos, as outras já com o caso novo).

**Casos acrescentados**, verdes salvo os dois acima: id externo longo, com U+0000 e no teto; o dia do arquivo no fuso (hora que
cai em outro dia em UTC); viva antes da excluída; duas corridas da adoção contra outro pedido; candidata que muda antes da
escrita; retirada que volta em conta que sumiu; `withdraw` com `seen` vazio, no instante de `since` e de outra pessoa; saldo em
cada passo de criar, atualizar, inverter, retirar, devolver e adotar; e, em `IngestaoConcorrenteIT`, a adoção contra a pessoa
que apaga a linha ao mesmo tempo. `LivroDeIngestao` ganhou dois ganchos para as corridas.

**Mutantes:** 38, um por vez, em clone, com `sha256sum` conferido em cada restauração. 37 mortos.

| Mutante | Quem matou |
|---|---|
| adota sem reler a chave do item | `nao_deve_adotar_segunda_linha_quando_outro_pedido_adotou_o_mesmo_id` (novo) |
| depois da escrita que falha, não relê a chave | `deve_procurar_o_id_de_novo_quando_a_adocao_perde_a_corrida` (novo; sobrevivia) |
| depois da escrita que falha, guarda as parecidas velhas | `deve_ler_de_novo_quando_a_candidata_muda_antes_da_adocao` (novo) |
| `update` sem a versão no `WHERE` | `nao_deve_reviver_na_adocao_o_que_a_pessoa_apaga_ao_mesmo_tempo` (novo; sobrevivia) |
| a retirada que volta não trava a conta | `nao_deve_devolver_a_retirada_quando_a_conta_some_no_meio` (novo; sobrevivia) |
| adoção pelo id, sem a viva primeiro | `deve_adotar_a_linha_viva_antes_da_excluida_igual` (novo) |
| adoção dentro da mesma conexão | uma suspeita só |
| a adotada apagada volta | apagada não volta pela conexão nova |
| apagada pela pessoa muda | apagada não volta (banco e arquivo) |
| retirada que volta igual fica fora | devolve a retirada que volta igual |
| efetivada aceita pendente | versão atrasada e a propriedade |
| «Transferência» recategorizada; sentido novo sem recategorizar | os dois casos de categoria |
| dia do arquivo em UTC (caso novo); sem o sentido | G12 |
| conta diferente aceita; arquivo em conta conectada | as duas recusas |
| primeira ocorrência no lugar da última | id repetido e a propriedade |
| último dia exclusivo; teto do id em 499 (novo); U+0000 aceito | os limites |
| candidata já suspeita; suspeita não retirada da lista; sem o `exists` | uma suspeita só |
| sem ordenar pelo id externo | a ordem das travas |
| corte que parte o par | o texto |
| outbox só com ator; `Transferência` na manual; `PATCH` da importada livre | os casos de `TransactionService` |
| `for update` na trava | `nao_deve_esperar_quem_esta_anexando_um_comprovante_a_linha` |
| busca pela chave sem as excluídas | retirada e saldo |
| `withdraw` sem o dono (novo); `booked_at >` no lugar de `>=` (novo) | `withdraw` do intruso e no instante |
| `findPending` e `post` sem o filtro da conexão | o job não efetiva |
| `REQUIRES_NEW` | entra na transação de quem chama |
| `ux_transactions_external` sem predicado | `IndicesERestricoesIT` e o caso do comprovante |

Sobreviveu um, **equivalente**: somar `novo - antes` também na que volta. A retirada é sempre pendente (`CHECK`), e «antes» é zero.

**Rodada final:** `task test` (3501 casos) e `task lint` verdes; `IngestaoServiceTest`, `IngestaoPropriedadeTest`, `IngestaoIT` e
`IngestaoConcorrenteIT`, 87 casos com só os dois vermelhos. Não rodei `test:it` e `test:e2e` inteiros, `api:check`, `cover` nem
`mutation:diff`.

**Sem cobertura:** o `SaldoPropriedadeTest` segue sem a ingestão. Por leitura, sem caso: um id externo com surrogate solto
passaria na recusa e não voltaria igual do banco, e a linha nunca mais seria atualizada.

### 2º confronto, 2026-12-31: **DIVERGE**

Restrito ao conserto. Os três pontos fazem o que a emenda diz, e os dois casos vermelhos do 1º confronto passam. Fica um resto
do defeito 2: a regra 9 ainda se quebra quando a volta e outra nova chegam **no mesmo lote**. Causa proposta `I`.

**O que falta.** O lote guarda as parecidas lidas de cada grupo (conta, dia, valor, sentido). Se foram lidas antes de a retirada
voltar, seguem dizendo que a manual está livre. Sequência, pela ordem do id externo: `test-a` (mesmo grupo, outro texto) lê o
grupo; `test-b`, retirada, volta e mantém o apontamento, porque ninguém mais aponta; `test-c` (texto da manual) usa a leitura
velha e aponta também. Caso vermelho: `nao_deve_apontar_duas_para_a_mesma_quando_a_retirada_volta_no_meio_do_lote`. É raro: o
banco precisa devolver a retirada junto de duas outras do mesmo dia e valor.

**Correção sugerida:** descartar as parecidas guardadas quando uma excluída volta (`lote.parecidas.clear()` depois de `aplicar`
com `antes.deleted()`). A adoção de uma retirada da conexão antiga passa pelo mesmo `aplicar` e faz em seguida
`lote.parecidas.get(grupo).remove(…)`: com o descarte, essa linha precisa virar `computeIfPresent`, ou dá
`NullPointerException`. A adoção não tem caso próprio aqui; é leitura do código.

**Casos acrescentados**, verdes salvo o acima: surrogate alto e baixo sem par recusados, e o par (emoji) aceito, na unidade e
no banco, com a retirada recebendo o id solto em `seen`; a que volta mantém o apontamento quando quem apontou depois foi
apagada pela pessoa; a atualização comum não tira o apontamento; a exclusão de categoria não toca na apagada pela pessoa.

**Mutantes do conserto**, um por vez, em clone, com `sha256sum` conferido: 5, todos mortos.

| Mutante | Quem matou |
|---|---|
| exclusão de categoria sem o `withdrawn_at` | `nao_deve_devolver_com_a_categoria_excluida_a_que_estava_retirada` |
| na volta, sem o `exists` | `deve_manter_o_apontamento_da_que_volta_quando_ninguem_vivo_aponta` |
| no `exists`, sem o `d.deleted_at is null` | o mesmo |
| sem o `deleted_at is not null` | `nao_deve_tirar_o_apontamento_numa_atualizacao_comum` |
| surrogate sem par aceito | os itens inválidos (unidade) e `deve_guardar_o_par_de_surrogates_…` |

**Regressão**, numa rodada: os testes da ficha, `TransacaoServiceTest`, os `IT` e `E2E` de `categories` e
`EsquemaDocumentadoTest`, 385 casos com só o vermelho acima. `cover`, `mutation:diff`, `lint` e `api:check` ficam com o loop
principal.

### 3º confronto, 2026-12-31: **CONFORME**

Restrito ao último conserto. O resto do defeito 2 está consertado: o caso da volta no meio do lote passa. O descarte fica em
`aplicar`, por onde passam os dois caminhos que devolvem uma retirada (a linha com a chave do item e a adoção), e a remoção da
lista aceita a lista já descartada.

**Caso acrescentado:** `deve_adotar_a_retirada_e_seguir_com_os_outros_itens_do_mesmo_grupo`. No mesmo grupo e no mesmo lote, um
item lê as parecidas, outro adota a viva, o terceiro adota a retirada e o quarto é novo: a devolvida mantém o apontamento, a nova
não aponta e o saldo é o das quatro efetivadas.

**Mutantes**, um por vez, em clone, com `sha256sum` conferido: 2, os dois mortos.

| Mutante | Quem matou |
|---|---|
| sem o `clear` | a adoção da retirada e a volta no meio do lote |
| `parecidas.get(grupo).remove` | a adoção da retirada (`NullPointerException`) |

**Regressão**, numa rodada: `IngestaoServiceTest`, `IngestaoPropriedadeTest`, `IngestaoIT` e `IngestaoConcorrenteIT`, 96 casos
verdes. A suíte inteira, `cover`, `mutation:diff`, `lint` e `api:check` ficam com o loop principal.

**Suíte completa, loop principal (2026-12-31), com a M-0065 junto:** `task lint`, `task cover` (3504 testes de unidade e 1224 de
integração e E2E), `task api:check` e `task mutation:diff` (536 de 585, 92%, com as classes da M-0065) verdes; `gitleaks` sobre
o histórico, sem achado.

`task confrontar` deu CONFORME na janela `66223a9`..`ac216b0`. Com o `ultimo_commit` dos consertos, ele acusa arquivos fora do
escopo: são todos do merge da M-0065, que caiu no meio da janela. Os commits próprios desta ficha depois do merge só tocam
arquivos de `arquivos:`, conferido um a um.
