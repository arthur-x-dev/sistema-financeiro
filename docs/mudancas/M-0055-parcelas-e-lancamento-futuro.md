---
id: M-0055
titulo: Lançar parcelado e com data futura, e efetivar por job o que venceu
origem: docs/fases/fase-2.md, seção «M-0055», com as seções 1, 4.2 e 4.5 e as decisões D5 e D8
status: em-execucao
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 25e9c23
ultimo_commit: 04a1f6a
arquivos:
  - backend/src/main/java/com/fintrack/transactions/**
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
fora_do_escopo:
  - "Migration: a V12 já tem `status`, `installment_group_id`, `installment_number` e `installment_total`; o índice do job fica para a V16 (G10)"
  - "`accounts/**`, `categories/**`, `users/**`, `security/**` e `shared/**`: `Money.split` já existe"
  - "Editar ou excluir o parcelamento inteiro, filtrar por grupo, transferência futura (G2) e recorrências (M-0056)"
  - "`docs/security.md`: nenhuma rota nova. `backend/pom.xml` e `Taskfile.yml`: `transactions` já está no alcance da mutação"
testes:
  # novos
  - backend/src/test/java/com/fintrack/transactions/ParcelasE2E.java
  - backend/src/test/java/com/fintrack/transactions/EfetivacaoIT.java
  - backend/src/test/java/com/fintrack/transactions/api/ParcelasWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/ParcelasServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/ParcelasPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/application/EfetivacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/EfetivacaoDeTransacoesTest.java
  # casos novos ou que mudam de regra
  - backend/src/test/java/com/fintrack/transactions/application/LivroDeTeste.java
  - backend/src/test/java/com/fintrack/transactions/application/TransacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/api/TransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/TransacoesE2E.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/TransacaoNaPortaIT.java
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  # só o `null` do campo novo nos construtores de `Transaction` e de `CreateTransaction.Command`
  - backend/src/test/java/com/fintrack/transactions/api/BuscaDeTransacoesWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/CategoriaDaTransacaoWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/TagsWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/TransferenciasWebTest.java
  - backend/src/test/java/com/fintrack/transactions/application/BuscaDeTransacoesServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/CategorizacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/SaldoPropriedadeTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TagsDaTransacaoServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/application/TransferenciaServiceTest.java
artefatos:
  - docs/artifacts/api.yml
regras: [1, 2]
---

## O quê
`POST /api/v1/transactions` aceita `installments` (2 a 48) e data futura; o que é de depois de hoje nasce `PENDING`, fora do
saldo, e um job de hora em hora o efetiva no dia.

## Por quê
Fase 2, M-0055 e D8. Hoje `bookedAt` futuro é 400 (`TransactionService.exigirData`, M-0049) e todo lançamento nasce `POSTED`.

## Como
**Pedido.** `installments` opcional, inteiro JSON de 2 a 48, só no `POST`; `null` é ausente. Recusa no campo `installments`.
`amount` é o **total**: `Money.split(n)`, sobra na primeira; total menor que `n` unidades mínimas da moeda é 400 em `amount`.

**Datas.** A primeira é o instante enviado. A parcela `k` é o horário local da primeira, no fuso do perfil, mais `k` meses
(sempre a partir da primeira): dia 31 cai no último dia do mês sem «grudar»; hora que o horário de verão pula avança, e a
repetida é a primeira. `bookedAt` vai de 1900 até **5 anos depois de hoje** no fuso (G1), no `POST` e no `PATCH`; o teto vale
para a data enviada, não para as parcelas calculadas. Transferência segue sem futuro (G2).

**Estado (D8).** Dia no fuso até hoje: `POSTED`; depois: `PENDING`. Cada parcela pela própria data. Só `POSTED` mexe no saldo,
na criação, na edição e na exclusão. No `PATCH`, o estado se recalcula **quando `bookedAt` vem** (G5): o saldo desfaz o efeito
antigo, se havia, e aplica o novo, se houver.

**Criação.** Numa transação de banco: categoria travada ou motor **uma vez**; as `n` linhas; a conta, uma vez; as tags de cada
linha; um `TRANSACTION_CREATED` por parcela. Lançamento só pendente também passa pela conta (**move zero** no `MoveBalance`,
G11), que a trava e confere que vive: sem isso a exclusão da conta passa ao lado, porque a chave estrangeira não a segura, e
o job falharia para sempre. A troca de conta de uma pendente idem. Resposta: a parcela 1, com `installmentGroupId`,
`installmentNumber` e `installmentTotal`, omitidos fora de parcela (G6).

**Job.** `infrastructure.EfetivacaoDeTransacoes.efetivar()`, `@Scheduled(cron = "${fintrack.efetivacao.cron}", zone =
"UTC")`, `@SchedulerLock(name = "efetivacao-de-transacoes")`, de hora em hora, `"-"` no perfil `test`. Lista as pendentes
vivas até `agora + 2 dias` em lotes de até 100, por posição `(bookedAt, id)` até acabar. **Uma transação de banco por item:**
perfil ativo (senão pula, G8); `update` condicional (`status = 'PENDING'`, viva, `booked_at` antes do começo de amanhã no fuso
dela) que sobe a versão e devolve a linha; saldo pela linha devolvida; `TRANSACTION_POSTED` sem ator (G7). Falha desfaz só o
item, vai para o log em `WARN` com o id (sem a mensagem do banco, sem valor nem texto) e é tentada na próxima rodada (G9).

**Ordem de trava:** a de sempre, linha e depois conta. Versão que sobe é o que dá 409 ao `PATCH` que leu a pendente.

**Assinaturas que os testes usam:**
- `Transaction.Installment(groupId, number, total)`, nulo fora de parcela, último componente de `Transaction`;
- `Integer installments` em `CreateTransaction.Command`, antes de `ip`;
- `port.in.PostDueTransactions.postDue()`, que devolve quantas efetivou, implementada pelo `TransactionService`;
- `TransactionStore.Pending(id, userId, bookedAt)`, `findPending(before, after, limit)` (ordem `(bookedAt, id)`, `after` nulo
  é o começo) e `post(userId, id, before, now)`; o `update` passa a gravar o `status`.

**Armadilhas:** o `toString()` sem valor nem texto; `CreateTransferRequest.bookedAt` usa hoje a mesma chave de descrição do
lançamento, e precisa de chave própria; `openapi.transacoes.bookedAt`, `.status` e `.criar.descricao` descrevem a regra antiga;
`exigirData` é hoje comum à transferência.

**Referência de implementação:** houve, num clone e fora do commit, pelo risco do job contra `DELETE`, `PATCH` e a exclusão
de conta e categoria.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -niE "futur\|fim de hoje\|efetivad\|installment\|parcela\|PENDING" -- backend/src/main/java/com/fintrack/transactions backend/src/main/resources/messages_pt_BR.properties docs/security.md docs/artifacts/README.md README.md tests Taskfile.yml .env.example docker-compose.yml` | três descrições nos bundles e o javadoc do `CreateTransaction`; o resto é de outro assunto (exportação, admin, smoke) |
| `git grep -nE "implements (CreateTransaction\|TransactionStore)\b\|new Transaction(Service)?\(\|new CreateTransaction.Command\(" -- backend/src/main` | só `transactions/**` |
| `grep -rlE "new (Transaction\|CreateTransaction\.Command)\(" backend/src/test` | os arquivos de construtores de `testes:` |
| `grep -rn "futur\|installment\|PENDING" backend/src/test` | o comportamento antigo abaixo |

**Comportamento antigo que muda**
- `TransacaoServiceTest.deve_aceitar_ate_o_fim_de_hoje_no_fuso_da_pessoa_e_recusar_o_dia_seguinte`: amanhã deixa de ser 400.
  Vira `deve_aceitar_so_datas_dentro_do_piso_e_do_teto` (ficam o piso, o ano extremo e 2100); a borda do dia agora separa
  `POSTED` de `PENDING` no `ParcelasServiceTest`.
- `TransacaoServiceTest.deve_recusar_a_data_futura_tambem_na_edicao`: depois de amanhã passa a valer; o caso usa 2100.
- `TransacoesE2E…recusar_a_data_futura`: usa 2100, que segue 400 pelo teto; só mudam o nome e o comentário.
- `TransacoesWebTest`: `installments` sai da lista de campos que a pessoa não manda (a recusa no `PATCH` está no
  `ParcelasWebTest`), e entram `installmentGroupId` e `installmentNumber`.
- `TransferenciaServiceTest`, «amanhã no fuso»: **não muda** (G2).

## Testes
Cada caso tem a linha `prova: … · mata: …`.

**Medido em 2026-12-30**, sobre a M-0054 fechada, num clone com um esqueleto só de assinaturas (a expectativa sozinha não
compila: faltam `Installment`, `installments`, `PostDueTransactions`, `Pending`, `findPending`, `post` e o job).

| Teste | Vermelho | Saída |
|---|---|---|
| `ParcelasServiceTest` | 35/42 | futuro dá `bookedAt` recusado; um lançamento só, sem `installment()` |
| `ParcelasPropriedadeTest` | 1/1 | uma linha no lugar de `n` |
| `EfetivacaoServiceTest` | 17/17 | `UnsupportedOperationException` do esqueleto, ou futuro recusado |
| `EfetivacaoDeTransacoesTest` | 3/3 | job vazio, sem agenda, sem cron |
| `ParcelasWebTest` | 3/18 | `installments` é campo desconhecido (400) |
| `EfetivacaoIT` | 14/16 | 400 ao lançar no futuro |
| `ParcelasE2E` | 3/3 | `installments` fora do contrato; 400 no futuro |
| `TransacaoNaPortaIT` | 2/9 | `findPending` e `post` |
| `ContratoPublicadoTest` | 2/15 | contrato sem os campos |

**Passam já no vermelho:** as recusas do `ParcelasWebTest` (hoje o campo é desconhecido) e os dois casos de conta em exclusão do
`EfetivacaoIT` (hoje o futuro é 400). Só discriminam depois.

**Com a referência:** todos verdes, com os vizinhos (`Transac*`, `Transfer*`, matriz, `ExemplosDeErroReaisE2E`, LGPD,
ArchUnit, corridas de saldo) e `task lint`. **Mutantes já vistos morrer**, só no clone: não mover a conta quando nada é
efetivado; `post` sem `status = 'PENDING'`; `post` sem subir a versão.

**Mutantes do confronto além dos dos casos:** `findPending` sem `deleted_at`; `post` sem o corte de data; trava da conta antes
da linha no job.

**Sem cobertura**
- SQL em `*Jdbc*`: o gate de mutação não o vê (só IT e E2E). A lógica do job está em `application`, que o gate vê.
- Dois contêineres com o ShedLock: só a anotação e a condicional do `update`.
- Exclusão da conta de usuário no meio de uma efetivação, e troca de fuso durante a rodada: sem caso.
- Duração da rodada com muitas pendentes (`lockAtMostFor`): sem teste de carga.
- `ExemplosDeErroReaisE2E` e o snapshot só medem os campos novos com o `api.yml` exportado.
- O teto de 3 comandos da busca segue no `ConsultasPorListagemIT`, sem caso novo: são três colunas a mais.

## Gate (recomendada → alternativa)
- **G1. Até quando no futuro:** 5 anos depois de hoje, pela data enviada → 1 ano; ou sem teto.
- **G2. Transferência futura** (a fase não decide): 400 como hoje → as duas pernas `PENDING`, efetivadas juntas pelo job.
- **G3. Total menor que `n` unidades:** erro em `amount` → em `installments`.
- **G4. `installments: 1`:** 400 → aceito como lançamento único.
- **G5. `PATCH` recalcula o estado:** quando `bookedAt` vem → em toda edição.
- **G6. Parcela:** três campos na resposta e descrição igual em todas → sufixo «1/3» na descrição.
- **G7. Trilha da efetivação:** `TRANSACTION_POSTED` sem ator → com o dono como ator.
- **G8. Usuário não `ACTIVE`** (em exclusão ou bloqueado): não efetiva, e efetiva quando voltar → efetivar o bloqueado, com
  porta nova em `users`.
- **G9. Item que falha:** `WARN` a cada rodada, sem desistir → contador de tentativas, que pede coluna.
- **G10. Índice do job:** a V12 **não tem** índice para achar pendentes de todos (os de `booked_at` começam por usuário ou
  conta). Sem migration agora, varredura por hora, e índice parcial `(booked_at, id) where status = 'PENDING' and deleted_at
  is null` na V16 → migration nesta ficha, com número a acertar com a V15 e a V16 reservadas.
- **G11. Trava da conta sem valor:** mover zero, que atualiza `balanceUpdatedAt` da conta → porta de trava em `accounts`.

Nenhuma muda ADR nem pede biblioteca.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [ ] `task test:filtro -- 'Parcelas*Test,Efetivacao*Test,Transac*Test,ContratoPublicadoTest'` passa
- [ ] `task test:filtro -- 'ParcelasE2E,EfetivacaoIT,TransacaoNaPortaIT'` passa
- [ ] Avançar o `TestClock` um mês e rodar o job muda o saldo por exatamente uma parcela
- [ ] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [ ] `api.yml` no mesmo commit

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
