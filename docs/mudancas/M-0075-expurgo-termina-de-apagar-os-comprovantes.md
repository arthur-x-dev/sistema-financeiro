---
id: M-0075
titulo: Terminar de apagar os arquivos dos comprovantes de conta expurgada
origem: TODO.md, «Expurgo que não termina de apagar os arquivos» (LGPD, achado no confronto da M-0058)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 467cb72
ultimo_commit: 8b04f55
arquivos:
  - backend/src/main/java/com/fintrack/transactions/application/attachments/AttachmentStorage.java
  - backend/src/main/java/com/fintrack/transactions/application/attachments/AttachmentStore.java
  - backend/src/main/java/com/fintrack/transactions/infrastructure/attachments/**
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/application-test.yml
  - docs/security.md   # seção «Exclusão da conta»
fora_do_escopo:
  - "Arquivo solto de pessoa que existe (temporário velho, arquivo sem linha viva): sai com a pasta no expurgo da conta (G3)"
  - "Pasta sem expurgo registrado na trilha (banco recriado ou restaurado com o volume antigo): não é apagada (G2)"
  - "`users/**` e `shared/**`: o expurgo e a trilha não mudam"
  - "Migration: o índice `ix_audit_log_entidade` atende a consulta"
  - "`application-openapi.yml`: o job fica fora do perfil `openapi`, como os demais comprovantes"
  - "`docker-compose.yml`, `.env.example` e `README.md`: sem variável nova; o que o README diz continua verdadeiro"
  - "`backend/pom.xml` e `Taskfile.yml`: `transactions` já está no alcance da mutação"
testes:
  - backend/src/test/java/com/fintrack/transactions/infrastructure/attachments/VarreduraDeAnexosTest.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/attachments/DiskAttachmentStorageTest.java
  - backend/src/test/java/com/fintrack/transactions/attachments/VarreduraDeAnexosIT.java
  - tests/docs/security-secoes.sh
artefatos: []
regras: [2, 5]
---

## O quê

Os arquivos dos comprovantes de uma conta expurgada acabam saindo do disco: uma falha num arquivo não segura os outros, e
um job de hora em hora apaga as pastas que sobraram, inclusive as que sobraram antes desta mudança.

## Por quê

`DiskAttachmentStorage.deleteAll` para no primeiro arquivo que falha, não há nova tentativa, e uma queda entre o commit do
expurgo e a remoção deixa os arquivos sem registro. É dado de pessoa que devia ter sido apagado (LGPD). O
`docs/security.md` hoje declara o buraco.

## Como

- `deleteAll` tenta todos os arquivos, apaga o que der e só então lança `ServicoIndisponivelException`.
- `AttachmentStorage.owners()`: `List<UUID>` das pastas da raiz que são diretórios de verdade (sem seguir link) e cujo nome
  é o UUID na forma que a aplicação grava. Raiz ausente é lista vazia.
- `AttachmentStore.purged(Collection<UUID>)`: `Set<UUID>` dos que têm `ACCOUNT_PURGED` (`entity_type = 'user'`) na trilha
  **e** não têm linha em `users`. A prova é positiva: banco vazio, trocado ou que não responde não apaga nada. A consulta
  lê `audit_log` e só o `id` de `users`, sem dependência Java entre módulos.
- `VarreduraDeAnexos` (pública, em `transactions.infrastructure.attachments`, construtor `(AttachmentStore,
  AttachmentStorage)`, fiada no `AttachmentsConfig` fora do perfil `openapi`), método `varrer()`: `deleteAll` nos donos
  expurgados, na ordem de `owners()`. A pasta que falha vira log só com o id e não para a rodada. Teto de **100 pastas
  apagadas** por rodada; a que falha não conta. Ao fim, log com a contagem.
- `@Scheduled(cron = "${fintrack.varredura-de-anexos.cron}", zone = "UTC")`, `0 12 * * * *`, `-` no perfil `test`;
  `@SchedulerLock(name = "varredura-de-anexos")`, sem `lockAtLeastFor`.
- `docs/security.md`, «Exclusão da conta»: dizer que a varredura tenta de novo de hora em hora, que só apaga pasta de conta
  expurgada, e o que continua de fora (arquivo que o disco não deixa sair fica, com registro no log).

**Referência de implementação:** não houve; o risco (apagar arquivo de quem existe) está nos vermelhos.

## Casos

Cada caso leva no código a linha `prova: … · mata: …`. Os casos da varredura e de `owners()` não compilam sem a produção.

| Arquivo | Casos | Mutantes principais |
|---|---|---|
| `DiskAttachmentStorageTest` | 3 novos | parar na primeira falha; engolir a falha; listar link, arquivo ou nome que não é UUID |
| `VarreduraDeAnexosTest` | 7 | apagar quem não foi expurgado; consulta vazia ou com falha lida como «ninguém existe»; seguir link; teto por tentativa; sem lock |
| `VarreduraDeAnexosIT` | 1 | «fora de `users`» como único critério; esquecer `action` ou `entity_type`; confiar só na trilha |
| `tests/docs/security-secoes.sh` | 3 verificações | texto que ainda declara o buraco |

## Varredura do raio

- `grep -rn 'AttachmentStorage\b\|AttachmentStore\b\|implements Attachment' backend/src`: uma implementação de cada porta
  (`DiskAttachmentStorage`, `AttachmentStoreJdbc`); os testes usam `mock`, então método novo não os quebra.
- `grep -rn 'deleteAll\|ficaram no disco\|ficam sem registro\|nova tentativa'` em `backend/src`, `docs` e `tests`: o texto
  antigo está só em `docs/security.md` («Exclusão da conta») e no `OuvintesDosAnexosJdbc`; nenhum teste o compara.
  O `security-secoes.sh` pede «arquivo … log» nessa subseção, e o texto novo tem de continuar dizendo.
- `grep -rn 'expurgo-de-contas\|recorrencias' backend/src/test`: cada job confere só o próprio cron.
- `PitAlcanceTest`: `VarreduraDeAnexos` e `DiskAttachmentStorage` contam na mutação; a consulta, em `*Jdbc`, só o IT prova.

## Gate (recomendada → alternativa)

- **G1. Falha parcial:** tentar todos e avisar no fim → parar na primeira e deixar o resto para a varredura.
- **G2. O que autoriza apagar:** `ACCOUNT_PURGED` na trilha e nenhuma linha em `users` → só «não está em `users`», que
  pega qualquer pasta órfã, mas apaga o volume inteiro se o banco for vazio ou outro. Variante: perguntar a existência por
  uma porta de `users.application.port.in` em vez de SQL (amplia `arquivos:` para `users/**`).
- **G3. Arquivo solto de quem existe:** fica de fora, porque a exclusão da conta leva a pasta inteira → a varredura também
  apagar temporário velho e arquivo sem linha viva (mexe em pasta de quem existe e disputa com o envio em curso).
- **G4. Frequência, trava e teto:** de hora em hora (minuto 12), ShedLock, 100 pastas apagadas por rodada → diário; sem teto.
- **G5. Log:** id e contagem; a causa da falha vai junto, e o caminho nela só tem ids → sem a causa.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando

- [x] `task test:filtro -- 'DiskAttachmentStorageTest,VarreduraDeAnexosTest,AttachmentServiceTest,ScriptsDeInfraTest,PitAlcanceTest'` passa
- [x] `task test:filtro -- 'VarreduraDeAnexosIT,AnexosFalhasIT,LgpdExpurgoIT'` passa
- [x] `docs/security.md` não declara mais que não há nova tentativa

## Confronto
**2026-12-30, `qa-tester`, sobre `467cb72..1c67c38`: CONFORME.**

- **Diff:** dentro de `arquivos:`; nenhum teste alterado pela implementação.
- **Rodada final:** 95 testes verdes em `task test:filtro` (`DiskAttachmentStorageTest`, `VarreduraDeAnexosTest`,
  `VarreduraDeAnexosIT`, `AttachmentServiceTest`, `ScriptsDeInfraTest`, `PitAlcanceTest`, `ArchitectureRulesTest`);
  `AnexosFalhasIT` e `LgpdExpurgoIT` verdes na rodada de base. `cover`, `mutation:diff`, `lint` e `api:check` não
  rodaram neste confronto.
- **Caso acrescentado** em `DiskAttachmentStorageTest`: link no lugar da pasta sai como link e o alvo fica.
- **Mutantes (todos mortos):** sem a guarda do link no `deleteAll` (só o caso novo matou); `owners()` seguindo link;
  parar na primeira falha; engolir a falha; teto por tentativa; `purged` invertido; SQL sem `not exists`, sem
  `entity_type` e sem `action`.
- **Não apaga quem existe:** a trilha é gravada na transação do expurgo, a consulta exige a linha nela e nenhuma em
  `users`, e a falha da consulta sobe antes de qualquer remoção.
- **Corrida (por leitura do código, sem caso):** o envio grava o arquivo com a transação dele travada, e o expurgo não
  apaga essa linha antes do commit do envio; não há gravação depois do commit do expurgo. Varredura e `afterCommit` na
  mesma pasta repetem remoções que toleram o arquivo já ausente.
- **Muitos donos:** 70 000 ids num só parâmetro responderam em menos de 0,5 s, com 200 000 linhas na trilha; o plano usa
  `ix_audit_log_entidade` por `entity_type` e `entity_id`.
- **`docs/security.md`:** as frases novas conferem com o código.
- **Observações, sem divergência:**
  - o javadoc de `apagarArquivos` diz que sobe a primeira falha; sobe a última;
  - a pasta que falha para sempre gera um `ERROR` com a causa a cada hora; não gasta o teto, e as outras têm vez. A causa
    traz o caminho, que na forma que a aplicação grava só tem ids;
  - pasta trocada por link à mão: o expurgo remove o link e os arquivos do alvo ficam, sem nova tentativa.
- **Sem cobertura:** erro no meio da listagem (`DirectoryIteratorException`).

**Suíte completa, loop principal (2026-12-30):** `task lint`, `task cover` (2821 testes de unidade e 1061 de integração e E2E) e
`task api:check` verdes; `task mutation:diff` com 525 de 584 (90%). O comentário do `apagarArquivos` foi acertado depois do confronto
(`8b04f55`, sem mudar código).
