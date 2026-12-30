---
id: M-0058
titulo: Documentar dinheiro, saldo, comprovantes, recorrências e LGPD, e fechar a Fase 2
origem: docs/fases/fase-2.md, seção «M-0058», e os itens da M-0058 no TODO.md
status: em-execucao
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 8d4dd37
ultimo_commit: 6f8d628
arquivos:
  - README.md
  - docs/security.md
  - backend/src/main/java/com/fintrack/transactions/api/TransferResponse.java   # só a chave da descrição
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - docs/artifacts/api.yml   # só por `task api:export`
  - TODO.md   # marcar os três itens
fora_do_escopo:
  - "Comportamento do backend: nenhuma regra, rota, limite ou migration muda"
  - "`TransactionResponse` e a chave `openapi.transacoes.transferGroupId`: ali o «ausente nos demais lançamentos» está certo"
  - "`TransactionController`: a anotação de categorizar usa a mesma chave; muda só o texto dela nos bundles"
  - "`.github/workflows/**`, `Taskfile.yml`, `docker-compose.yml` e `backend/Dockerfile`: o smoke novo cabe no job que existe"
  - "Antivírus, cópia de segurança do volume e job que apague a trilha: o documento declara a falta, não a resolve"
testes:
  - tests/docs/security-secoes.sh
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  - tests/smoke/smoke.sh   # roda só no CI (ver «Sem cobertura»)
artefatos:
  - docs/artifacts/api.yml
regras: []
---

## O quê
O `docs/security.md` e o `README.md` explicam dinheiro e saldo, parcelas e recorrências, comprovantes e o que a exportação
leva e o expurgo apaga, com os limites da Fase 2 na tabela; o contrato publicado corrige dois textos; e o `task smoke`
percorre o fluxo novo com a stack de pé.

## Por quê
- O `security.md` só tem, da Fase 2, a matriz e alguns itens sobre comprovantes (M-0047 a M-0056 adiaram o texto para cá).
  Nada explica saldo, parcela, recorrência ou o alcance da LGPD sobre os dados novos.
- `TODO.md`: `TransferResponse.transferGroupId` publica «ausente nos demais lançamentos», e ali o campo é obrigatório.
- `TODO.md`: a correção de categoria promete que as próximas nascem com a escolhida, sem as exceções que o código tem
  (`CategorizationService`: regra da pessoa vence a aprendida e o tipo tem de casar com o sentido; texto com menos de 3
  caracteres não ensina).
- M-0057: o comprovante nunca passou pelo contêiner `nonroot` com o volume.

## Como
**Contrato.** Chave própria para o `transferGroupId` do `TransferResponse` (sugestão:
`openapi.transferencias.transferGroupId`) nos dois bundles; novo texto em `openapi.transacoes.categorizar.descricao`,
dizendo que a próxima **não** nasce com a escolhida quando uma regra da pessoa também casa, quando o texto tem menos de 3
caracteres ou quando o sentido é o oposto, sem perder o que o texto já promete. Depois, `task api:export`.

**Documentos** (`docs-writer`). O `security-secoes.sh` cobra:

- `docs/security.md`, três seções `##` novas: **Dinheiro e saldo**, **Recorrências e parcelas** e **Comprovantes**;
- em `### Exportação dos dados` e `### Exclusão da conta`, os dados nomeados (contas, transações, categorias, regras,
  tags, recorrências e comprovantes); na exportação, sem os arquivos e **inclusive o que foi excluído e ainda está
  guardado** (o coletor filtra só por `user_id`); na exclusão, os arquivos apagados, e o que não sai do disco fica, com
  registro no log (`OuvintesDosAnexosJdbc`);
- em `## Tempos e limites`, as linhas abaixo, com o rótulo e o valor exatos:

| item | valor | fonte no código |
|---|---|---|
| Tamanho do comprovante | 10 MiB | `application.yml`, `max-file-size` |
| Comprovantes por transação | 5 | `AttachmentService.TETO_POR_TRANSACAO` |
| Nome do arquivo do comprovante | 255 caracteres | `AttachmentName.TETO_DE_PONTOS` |
| Parcelas por lançamento | 2 a 48 | `CreateTransactionRequest`, `@Min` e `@Max` |
| Data mais distante de um lançamento | 5 anos depois de hoje | `ANOS_ADIANTE` (lançamento e recorrência) |
| Ocorrências por recorrência em cada rodada | 60 | `RecurrenceService.TETO` |
| Tags por transação | 10 | `ListaDeTags.MAXIMO` |
| Tamanho da tag | 1 a 40 caracteres | `TextoDeTag.MAXIMO` |
| Mínimo do padrão de regra de categoria | 3 caracteres | `CategoryRuleService.MINIMO_DO_PADRAO` |

- nos dois documentos, todo «N MiB» e todo «até N parcelas» do texto corrido iguais ao código;
- `README.md`, seção **Contas, lançamentos e comprovantes**: saldo, parcelas, recorrências, o volume `attachments-data`,
  sem antivírus nem cópia de segurança, e o link para o `security.md`.

O 7 dias da exportação e os demais prazos já eram conferidos. Os padrões pedem as palavras do fato, não uma frase pronta;
a mensagem de cada falha diz o que falta.

**Smoke.** Passo 7b4, com o usuário do passo 7: duas contas, uma categoria, um débito, o saldo (70.00), uma transferência
(50.00 e 20.00), e o envio e o download de um PDF de 256 KiB de bytes aleatórios, comparado byte a byte. Passo 11: recria
só o contêiner `app` (`--no-deps`, sem `--build`, sem tocar em volume), confere que o id mudou e baixa de novo. É a única
mexida do smoke no compose, e custa uma partida da aplicação.

Implementação de referência: nenhuma (não há corrida, criptografia, migration nem biblioteca nova). Para ver que as
asserções do script são satisfatíveis, ele foi rodado com `DOCS_RAIZ` sobre um rascunho descartado, e passou.

## Varredura do raio

| Comando | Achado |
|---|---|
| `git grep -nE "ausente nos demais\|nascem com a escolhida" -- . ':!docs/mudancas'` | os dois bundles, o `api.yml` e o `TODO.md`: todos em `arquivos:`; nenhum teste compara o texto antigo |
| `git grep -nE "openapi.transacoes.transferGroupId\|categorizar.descricao"` | `TransactionResponse` (fica) e `TransferResponse` (muda); `TransactionController` só referencia a chave |
| `git grep -nE "smoke\.sh\|security-secoes\|#comprovantes\|Tempos e limites"` | `Taskfile.yml`, `ScriptsDeInfraTest`, `alvos-infra.sh` e `roteiro.sh` só chamam os scripts; nenhuma âncora aponta para `#comprovantes`; ADR-0002 («não derruba volumes») continua verdadeiro |

## Vermelho
`task test:filtro -- 'ContratoPublicadoTest,ScriptsDeInfraTest'`:

- `ContratoPublicadoTest`: 19 casos, 2 falhas, as duas novas. O par publica «…; ausente nos demais lançamentos.», e a
  correção não tem exceção nenhuma no texto.
- `ScriptsDeInfraTest`: 3 casos, 1 falha (`security-secoes.sh`): seções ausentes, as 9 linhas da tabela e o conteúdo da
  LGPD. Nenhuma falha nas verificações antigas.

## Casos

| Caso | prova · mata |
|---|---|
| `deve_dizer_no_par_que_o_grupo_liga_as_pernas_sem_falar_em_ausencia` | texto próprio do campo obrigatório · a chave da transação reaproveitada; o «ausente» tirado também da transação |
| `deve_dizer_na_correcao_quando_a_proxima_nao_nasce_com_a_categoria_escolhida` | as três exceções publicadas · texto sem a exceção, sem a regra que também casa, sem o mínimo de 3 ou sem o sentido |
| `security-secoes.sh`, tabela e texto corrido | limite ausente ou diferente do código · «5 MiB» na prosa; 4 comprovantes na tabela (os dois vistos falhar) |
| `security-secoes.sh`, seções da Fase 2 e README | o fato dito, não só o título · cada `diz` tem o mutante no comentário do bloco |
| `smoke.sh` 7b4 | a Fase 2 funciona no compose · migration ou privilégio faltando; volume que o `nonroot` não grava; bytes trocados |
| `smoke.sh` 11 | o arquivo está no volume · compose sem o volume, ou pasta da aplicação fora dele |

## Sem cobertura
- **O `smoke.sh` não rodou aqui** (há contêineres de outro projeto na máquina): a prova dele é o job `smoke` do CI no PR.
  Conferido antes: `bash -n` e o bloco 7b4, extraído do próprio arquivo, contra a aplicação de um E2E temporário (contas,
  saldos, envio e download com bytes iguais, `Content-Disposition`; o teste foi apagado). Isso **não** prova o contêiner
  `nonroot`, o volume, o papel `fintrack_app` nem o passo 11, que nunca executou.
- Os mutantes do smoke (tirar o volume, por exemplo) não têm como ser aplicados sem a stack.
- O `security-secoes.sh` confere que o fato foi escrito, não que a frase está certa: uma negação a mais passa. A leitura
  é do confronto.
- A lista dos dados da LGPD no script é fixa: tabela nova não a obriga a crescer (quem obriga o código é o `LgpdExpurgoIT`).
- Não conferidos contra o código: os horários dos jobs («de hora em hora»), o teto de 11 MB do pedido multipart, os 12
  dígitos inteiros do valor e o 1 a 60 do nome de categoria.

## Gate (decisões; a ficha já segue a recomendada)
- **G1. Onde o README conta a Fase 2:** seção própria e curta, com link → só linhas soltas em «Configuração».
- **G2. Recriar o `app` dentro do smoke:** sim, no fim, só ele → não recriar, e o volume fica provado só pela gravação.
- **G3. Comprovantes no `security.md`:** seção `##` própria, e a LGPD fica com o que vai e o que se apaga → manter tudo
  no `###` atual.
- **G4. Arquivo órfão** (falha ao remover depois do commit): declarar na exclusão da conta → mandar para «Riscos
  declarados».

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [ ] `task test` verde, com o `security-secoes.sh` e os 19 casos do `ContratoPublicadoTest`
- [ ] `docs/artifacts/api.yml` exportado no mesmo commit, e `task api:check` e `task lint` verdes
- [ ] o job `smoke` do CI verde no PR, com «baixar depois de recriar o app: 200, bytes iguais» no log

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
