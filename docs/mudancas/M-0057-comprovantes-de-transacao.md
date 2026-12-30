---
id: M-0057
titulo: Anexar, baixar, listar e apagar os comprovantes de uma transação
origem: docs/fases/fase-2.md, seção «M-0057», com a seção 1, as 4.2 e 4.5, a janela J3 e as decisões D2, D6 e D9 (aprovadas pelo Arthur em 2026-12-29)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: fd6c83f
ultimo_commit: 24f10b8
arquivos:
  - backend/src/main/java/com/fintrack/transactions/*/attachments/**
  - backend/src/main/java/com/fintrack/transactions/infrastructure/OuvintesDasTransacoesJdbc.java   # só a ordem do expurgo
  - backend/src/main/java/com/fintrack/shared/problem/ManipuladorDeProblemas.java
  - backend/src/main/java/com/fintrack/shared/problem/ConteudoGrandeException.java
  - backend/src/main/java/com/fintrack/shared/openapi/OpenApiConfig.java   # o exemplo do 413
  - backend/src/main/resources/db/migration/V15__*.sql
  - backend/src/main/resources/application*.yml
  - backend/src/main/resources/messages.properties
  - backend/src/main/resources/messages_pt_BR.properties
  - backend/Dockerfile
  - docker-compose.yml
  - README.md
  - docs/security.md   # as quatro linhas da matriz e o item do multipart
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
fora_do_escopo:
  - "`TransactionService` e o resto de `transactions`: excluir a transação não muda (G1); M-0052, M-0053 e M-0054 mexem ali"
  - "`users/**`: a exportação acha `attachments` pela coluna `user_id`, e o expurgo avisa por `AccountPurging`"
  - "`security/**`: rota protegida por padrão, e `nosniff` e `no-store` já são o padrão"
  - "`.env.example`: a pasta é literal no compose, sem variável nova para a pessoa preencher"
  - "`backend/pom.xml` e `Taskfile.yml`: `transactions` já está no alcance da mutação"
  - "`tests/smoke/smoke.sh`: o envio e o download pelo contêiner entram na M-0058"
  - "Antivírus, backup do volume, S3/MinIO (D6) e telas"
testes:
  # novos
  - backend/src/test/java/com/fintrack/transactions/domain/attachments/AttachmentTypeTest.java
  - backend/src/test/java/com/fintrack/transactions/domain/attachments/AttachmentNameTest.java
  - backend/src/test/java/com/fintrack/transactions/application/attachments/AttachmentServiceTest.java
  - backend/src/test/java/com/fintrack/transactions/infrastructure/attachments/DiskAttachmentStorageTest.java
  - backend/src/test/java/com/fintrack/transactions/api/attachments/AnexosWebTest.java
  - backend/src/test/java/com/fintrack/transactions/api/attachments/ContratoDosAnexosTest.java
  - backend/src/test/java/com/fintrack/transactions/attachments/AnexosE2E.java
  - backend/src/test/java/com/fintrack/transactions/attachments/AnexosFalhasIT.java
  - backend/src/test/java/com/fintrack/transactions/attachments/ApoioDosAnexos.java
  - backend/src/test/java/com/fintrack/testsupport/BytesDeAnexo.java
  # linhas novas em teste de varredura
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/PreparosDaMatriz.java
  - backend/src/test/java/com/fintrack/contract/ExemplosDeErroReaisE2E.java   # corpo multipart e o 413
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  - backend/src/test/java/com/fintrack/shared/MultipartIT.java   # um caso muda de 200 para 400 (G8)
  - backend/src/test/java/com/fintrack/users/LgpdColetaIT.java
  - backend/src/test/java/com/fintrack/users/LgpdExpurgoIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/build/ComposeEstaticoTest.java
  # ampliado na execução: o teste só sabia ler corpo `application/json`
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
regras: [2, 5, 7]
---

## O quê
Quem está autenticado anexa PDF, PNG ou JPEG a uma transação sua, lista, baixa e apaga (`POST` e `GET
/transactions/{id}/attachments`; `GET` e `DELETE /transactions/{id}/attachments/{attachmentId}`, todas `USER`), com até
10 MiB por arquivo e 5 por transação.

## Por quê
`docs/fases/fase-2.md`, seção «M-0057». É o primeiro upload do projeto: o multipart está desligado desde a M-0041, e disco e
banco não têm transação comum.

## Como
**Banco (V15).** `attachments`: `id`, `user_id` (D2), `transaction_id`, `storage_key`, `file_name` (G7), `content_type`
(`CHECK` com os três), `size_bytes` (`CHECK > 0`), `sha256`, «aud» e «sd». FKs `RESTRICT`, cada uma com índice não parcial
que comece por ela. A V14 é da M-0053, que entra antes na `main`.

**Multipart só nesta rota.** `spring.servlet.multipart.enabled: true` com um `MultipartResolver` de nome `multipartResolver`,
no subpacote, de leitura tardia, que responde `true` só para `POST` em `/api/v1/transactions/{id}/attachments` (global, a
porta de gestão volta a dar 500). Isso não basta para as outras rotas: com o `MultipartConfig` no servlet, o Tomcat lê o
corpo `multipart/form-data` em qualquer `getParameter`, e a rota que tem parâmetro de consulta passa de 200 a 400
`request-rejected` com o corpo quebrado (G8). `MultipartException` vira 400 `request-rejected` no `ManipuladorDeProblemas`;
o `MaxUploadSizeExceededException` segue 413. `max-file-size: 10MB`, `max-request-size: 11MB` e um
`server.tomcat.max-swallow-size` que deixe o 413 chegar ao cliente.

**Entrada.** Uma parte, `file` (nenhuma ou duas: 400 no campo). O tipo sai dos bytes: `%PDF-`, a assinatura do PNG ou
`FF D8 FF` no começo, e `%%EOF`, o bloco `IEND` ou `FF D9` nos últimos 1024 bytes (G2); o `Content-Type` e a extensão não
contam. Vazio ou outro tipo: 400 em `file`. O nome só serve para exibir: fica o último pedaço depois de `/` ou `\`, sem
controles, inversores de direção nem surrogate solto, sem espaço nas pontas, até 255 pontos de código (nome com U+0000 não chega lá: o Tomcat recusa a parte, 400
`request-rejected`); sobrando nada, `.` ou
`..`, `anexo.pdf`, `anexo.png` ou `anexo.jpg`.

**Resposta.** `id`, `transactionId`, `fileName`, `contentType`, `size` e `createdAt`, todos sempre. `POST` é 201; a lista é
um vetor, por `createdAt` (no máximo 5); o download leva o tipo detectado, `Content-Disposition: attachment` montado pelo
`ContentDisposition` do Spring (que não escapa CR nem LF: o nome já chega limpo) e `produces` com os três tipos; `DELETE` é 204. Id de outra pessoa, anexo de outra transação
ou transação excluída: 404. Teto de 10 MiB ou de 5: 413 `content-too-large`. `operationId`: `anexarComprovante`,
`listarComprovantes`, `baixarComprovante`, `excluirComprovante`; o 503 entra no contrato do envio e do download.

**Disco.** Volume local (D6), atrás da porta `AttachmentStorage`, em `fintrack.attachments.dir` (`FINTRACK_ATTACHMENTS_DIR`;
padrão `target/anexos`), no caminho `<dir>/<userId>/<attachmentId>`, gravado em temporário e renomeado. Falha do disco,
cheio inclusive, e arquivo que sumiu são 503 `provider-unavailable`, com log (G6).

**Ordem.** Envio: trava a linha da transação (`for update`), conta, grava o arquivo, insere; qualquer falha, o commit
inclusive, apaga o arquivo. Exclusão: linha (`deleted_at`), commit e só então o arquivo; o disco que falha aí só loga (204).
Expurgo: as linhas na transação do `AccountPurging`, **antes** das de `transactions` (o ouvinte delas cede a
`HIGHEST_PRECEDENCE`), e os arquivos no `afterCommit`; repetir não falha.

**LGPD (D2, D6).** A exportação leva a linha de cada anexo (nome, tipo, tamanho, datas), sem os bytes nem o `sha256`.

**Trilha:** `ATTACHMENT_ADDED` e `ATTACHMENT_DELETED`, entidade `attachment`, sem nome. `toString()` sem o nome.

**Contêiner.** A imagem cria a pasta com `--chown=nonroot:nonroot`; o compose monta um volume nomeado nela e passa o
caminho em `FINTRACK_ATTACHMENTS_DIR`.

**Assinaturas que os testes usam:**
- `transactions.domain.attachments`: `AttachmentType { PDF, PNG, JPEG }` com `contentType()` e
  `static Optional<AttachmentType> detect(byte[])`; `AttachmentName.clean(String, AttachmentType)`.
- `transactions.application.attachments`: `record Attachment(id, transactionId, fileName, contentType, long sizeBytes,
  Instant createdAt)`; `Attachments` (`add(userId, transactionId, sentName, byte[], ip)`, `list`, `open` → `Content` com
  construtor `(Attachment, byte[])`, `attachment()` e `bytes()`, `delete(userId, transactionId, id, ip)`);
  `AttachmentStore` (`lockTransaction`, `transactionExists`, `count`, `insert(userId, anexo, sha256)`, `list`, `find`,
  `softDelete(..., Instant)`, `purge`); `AttachmentStorage` (`save(userId, id, InputStream)`, `Optional<byte[]> read`,
  `delete`, `deleteAll`, falha = `ServicoIndisponivelException`);
  `AttachmentService(AttachmentStore, AttachmentStorage, TrilhaDeAuditoria, Clock, TransactionOperations)`.
- `transactions.api.attachments.AttachmentController` (`public`); `transactions.infrastructure.attachments.DiskAttachmentStorage(Path)`.
- `shared.problem.ConteudoGrandeException()`.

**Armadilhas:** nenhum componente de `record` chamado `storageKey` (o `PedidosSemSegredoNoTextoTest` reprova «key»); o perfil
`openapi` precisa de `Attachments` sem banco; no `api.yml`, o corpo `multipart/form-data` pede exemplo como os outros;
ouvinte e SQL em classe `*Jdbc*` ou `*Config*` ficam fora do gate de mutação.

**Referência de implementação:** houve, num clone fora da árvore, pelo multipart tardio e pelo disco contra o banco (um
resolvedor, o caso de uso, o SQL, o disco e um controller sem anotações de OpenAPI). Não entra no commit. Foi ela que
mostrou o G8 e a recusa do U+0000 pelo Tomcat.

## Varredura (3a)
| Comando | Achado |
|---|---|
| `git grep -lniE "multipart" -- backend/src/main tests README.md docs/security.md docs/artifacts` | `application.yml` (o comentário e o `false`), `ManipuladorDeProblemas`, `docs/security.md` («Upload está desligado»): os três em `arquivos:` |
| `git grep -lE "content-too-large\|MaxUploadSize" -- backend/src tests docs/artifacts` | o manipulador, os bundles e testes do catálogo, que não mudam |
| `git grep -lE "AccountPurging" -- backend/src/main` | quatro ouvintes; só o de `transactions` disputa a ordem |
| `git grep -lE "CODIGO_POR_STATUS\|OpenApiConfig" -- backend/src/test` | `ExemplosDeErroReaisE2E` (muda), `ExemplosDeErroTest` e `PedidosSemSegredoNoTextoTest` (não mudam) |
| `git grep -lE "application\.yml\|docker-compose\|Dockerfile" -- backend/src/test/java/com/fintrack/build tests` | testes de configuração; nenhum fala de multipart, volume ou pasta |
| `git grep -nE "attachment\|anexo\|comprovante" -- backend/src/main README.md tests docs/security.md` | nada: módulo novo |

Comportamento antigo que muda: o multipart desligado (M-0041). Fora da rota ele segue não aceito e nunca é 500; o único
caso do `MultipartIT` que muda é o da rota com parâmetro (G8), e o commit o justifica. O item «Religar o multipart» do `TODO.md` é do loop principal.

## Testes
Cada caso tem a linha `prova: … · mata: …`.

**Medido em 2026-12-30**, sobre `949bf58`.

**Sem a implementação, compilação.** `task test:filtro` para no `testCompile` (o `javac` corta em 100 erros): faltam
`transactions.{domain,application,api,infrastructure}.attachments` e `ConteudoGrandeException`, em `AttachmentTypeTest`,
`AttachmentNameTest`, `AttachmentServiceTest`, `DiskAttachmentStorageTest`, `AnexosWebTest` e `AcceptNaoAtendidoWebTest`.

**Sem a implementação, execução** (fora esses seis): 116 casos, 36 falhas e 6 erros.

| Teste | Vermelho | Saída |
|---|---|---|
| `AnexosE2E` | 20/21 | a rota responde 404 (o caso verde é o 401 sem token, guarda) |
| `AnexosFalhasIT` | 7/7 | 404; `relation "attachments" does not exist`; «o envio não esperou a trava» |
| `ContratoDosAnexosTest` | 3/3 | `api.yml` sem as rotas |
| `MatrizDeAutorizacaoE2E` | 3/7 | linhas da matriz sem rota; `POST .../attachments` dá 404 |
| `LgpdColetaIT` | 3/6 | `bad SQL grammar [insert into attachments ...]` |
| `LgpdExpurgoIT` | 1/1 | `tabela nova com user_id: semeie-a aqui e apague-a no expurgo` |
| `IndicesERestricoesIT` | 2/49 | `relation "attachments" does not exist` |
| `ComposeEstaticoTest` | 2/9 | `FINTRACK_ATTACHMENTS_DIR do app` |
| `EsquemaDocumentadoTest` | 1/13 | `deve_documentar_attachments_quando_a_v15_existe` |

O caso do `MultipartIT` que mudou é vermelho por construção: hoje a rota responde 200 e ele pede 400.

**Com a referência:** verdes `AttachmentTypeTest` 20, `AttachmentNameTest` 11, `AttachmentServiceTest` 11,
`DiskAttachmentStorageTest` 4, `AnexosWebTest` 11, `AcceptNaoAtendidoWebTest` 355, `AnexosE2E` 21 (com o filtro de contrato
desligado na lista), `AnexosFalhasIT` 7, `MultipartIT` 26, `MatrizDeAutorizacaoE2E` 7, `LgpdColetaIT` 6, `LgpdExpurgoIT`
1, `IndicesERestricoesIT` 49, `ComposeEstaticoTest` 9 e `DockerfileEstaticoTest` 8.

**Nunca vistos verdes:** `ContratoDosAnexosTest`, o caso do `EsquemaDocumentadoTest` e o ramo multipart e 413 do
`ExemplosDeErroReaisE2E` (dependem do `api.yml` e do `schema.yml`); o filtro de contrato na lista do `AnexosE2E`.

**Mutantes já aplicados na referência, os três mortos:** contar sem travar a transação (`AnexosFalhasIT`, os dois casos de
corrida); apagar os arquivos antes do commit do expurgo (`deve_apagar_os_arquivos_so_quando_o_expurgo_confirma`);
resolvedor para todas as rotas (`MultipartIT`, porta de gestão).

**Sem cobertura:** o `task lint` não foi rodado (não há código de produção na árvore); `task smoke` (contêiner não-root e volume de verdade: só há a conferência estática); disco cheio real
(simulado por diretório impossível e por fluxo que quebra); processo morto entre o commit e a remoção deixa arquivo órfão,
e não há varredura; anexo de transação excluída fica no disco até o expurgo; o teto de partes e de cabeçalho de parte é o do
Tomcat; várias cargas simultâneas de 10 MiB (memória) não são medidas. O SQL e os ouvintes só têm IT.

## Gate (recomendada → alternativa)
- **G1. Excluir a transação:** os anexos somem das quatro rotas e ficam até o expurgo, como a linha da transação → apagar
  linhas e arquivos na hora (evento novo e mudança no `TransactionService`, que M-0052 a M-0054 disputam).
- **G2. Arquivo truncado:** exigir a marca de fim nos últimos 1024 bytes (foto com vídeo colado no fim é recusada) → conferir
  só o começo (aceita truncado e qualquer coisa depois do cabeçalho).
- **G3. O 6º anexo:** 413 `content-too-large`, como o «acima do limite» da fase → 409 `conflict`.
- **G4. Apagar o anexo:** linha com `deleted_at` (ADR-0001: «sd») e arquivo removido → manter o arquivo até o expurgo.
- **G5. `Accept` no download:** vale qualquer um dos três tipos (`image/png` num PDF entrega o PDF) → 406 pelo tipo do anexo.
- **G6. Disco que falha e arquivo sumido:** 503 `provider-unavailable` → 404 no sumido; 507 para cheio pede mudança no
  ADR-0004.
- **G7. Nome do arquivo:** coluna `file_name`, que o DER do ADR-0001 não tem (nota do `tech-lead`) → sem nome: exibir
  «anexo.pdf».
- **G8. Multipart quebrado em outra rota que lê parâmetro:** 400 `request-rejected` (o Tomcat lê; nenhum código a mais) →
  manter o 200 com um filtro que responda os parâmetros só pela consulta.

Nenhuma outra muda ADR, e não há biblioteca nova.

**Gate de 2026-12-30:** o Arthur aprovou a coluna do G7 (nota no ADR-0001); as outras seguiram as recomendadas, sob a
autorização geral dele. A expectativa passou da base `949bf58` para a M-0055 fechada: só listas de varredura foram juntadas.

## Pronto quando
- [x] `task test:filtro -- 'AttachmentTypeTest,AttachmentNameTest,AttachmentServiceTest,DiskAttachmentStorageTest,AnexosWebTest,ContratoDosAnexosTest,AcceptNaoAtendidoWebTest,EsquemaDocumentadoTest,ComposeEstaticoTest,DockerfileEstaticoTest'` passa
- [x] `task test:filtro -- 'AnexosE2E,AnexosFalhasIT,MultipartIT,MatrizDeAutorizacaoE2E,ExemplosDeErroReaisE2E,IndicesERestricoesIT,LgpdColetaIT,LgpdExpurgoIT'` passa
- [x] `task test`, `task cover`, `task lint`, `task api:check` e `task mutation:diff` verdes
- [x] `api.yml`, `schema.yml`, `docs/artifacts/README.md` e a matriz do `docs/security.md` no mesmo commit
- [ ] com a stack de pé, um arquivo enviado e baixado pelo contêiner não-root (o loop principal; o `smoke.sh` é da M-0058)

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### 2026-12-30: DIVERGE (`qa-tester`, sobre `8500031`, com a emenda dos testes)

**Emenda, sem afrouxar.** Três casos estavam vermelhos por defeito do teste: `entradasDe` só lia corpo
`application/json` (no multipart valem as partes, sem `body`), e os 400 das duas rotas com `{attachmentId}` deixavam o
outro parâmetro de caminho sem preencher. Depois dela, `task test`: 2661, 0 falhas.

**Dois defeitos de produção, um caso vermelho cada, no `AnexosE2E`.**

| # | Defeito | Caso | Causa proposta |
|---|---|---|---|
| 1 | Nome longo é recusado: `ç` 251 vezes mais `.pdf` (255 pontos de código), num arquivo de 45 bytes, dá **413** «passa do tamanho». O teto é o cabeçalho de parte do Tomcat (512 bytes), e nome ASCII de 600 cai igual, sem chegar ao corte em 255. A ficha promete nome limpo, nunca recusado | `deve_aceitar_o_nome_longo_com_acento` | **E**: a ficha deixou o teto do Tomcat em «sem cobertura» sem ver que ele contradiz os 255; os testes só usavam nome curto. Conserto provável: o teto de cabeçalho de parte no `application.yml` |
| 2 | Em rota que lê parâmetro (`GET /transactions?size=1`), multipart grande demais (arquivo acima de 10 MiB, pedido acima de 11 MB ou partes demais) sai **413 `request-rejected`**. O ADR-0004 (C2) dá ao 413 o código `content-too-large` | `deve_responder_413_content_too_large_tambem_na_rota_que_le_parametro` | **E**: o G8 só decidiu o corpo quebrado. A última linha da seção 3 do ADR («qualquer outra 4xx») permite a outra leitura: se o Arthur preferir `request-rejected`, o caso muda. Conserto provável: `codigoDe` no `ManipuladorDeProblemas` |

**Conferido.** Tipo pelos bytes (vazio, truncado, disfarçado, marca fora da janela); arquivo de dois formatos passa como o
do começo e sai sempre como anexo com `nosniff`. Nome: caminho, CR, LF, aspas, inversores, surrogate, só espaços. 10 MiB,
um byte a mais, envios inteiros de 12 a 45 MiB (413 chega; sem token, 401). Ordem disco e banco, commit e expurgo.
Isolamento nas quatro rotas. Multipart só no envio e depois da autenticação. 413 e 503 no `api.yml`. Sem nome na trilha,
no `toString()` nem no log das sondas.

**Mutantes aplicados em 2026-12-30, um de cada vez.** Mortos: tirar `user_id`, `transaction_id` ou `deleted_at` das
consultas e da exclusão (6); ordem dos ouvintes do expurgo; arquivos apagados antes do commit. Mortos só pelos casos novos
do confronto: trava `for share`; `purge` sem `where`; lista em ordem inversa; janela de 1025 bytes; compensação sem
`Error`. **Vivo:** `max-swallow-size` em 2 MB (o cliente de socket da suíte lê o 413 mesmo assim). Os demais `mata:` não
foram reaplicados.

**Lacunas.**
- O contêiner não-root com o volume é conferido na M-0058.
- O exemplo de 400 do envio mostra o campo `id`, não `file`: é alcançável, então é lacuna e não defeito; o ramo do arquivo
  no `ExemplosDeErroReaisE2E` fica sem uso, e os erros de `file` estão no `AnexosE2E` e no `AnexosWebTest`.
- Commit de resultado desconhecido apaga o arquivo e pode deixar linha sem ele (503 no download, a exclusão funciona).
  Download que cruza com a exclusão pode dar 503 no lugar de 404.
- Nome só de caracteres invisíveis (espaço não separável, largura zero) é mantido.
- O `detail` do 413 fala em tamanho também para o 6º arquivo (G3).
- Disco cheio real, memória sob envios simultâneos e link simbólico posto dentro do volume não foram medidos.

### 2026-12-30, segundo: CONFORME (`qa-tester`, sobre `24f10b8`)

O conserto faz só o que os dois defeitos pediam: `codigoDe` dá `content-too-large` à `InvalidParameterException` de status
413, e `server.tomcat.max-part-header-size` passa a 8 KB. A consulta que o Tomcat não decodifica segue 400
`request-rejected`. Os dois casos que estavam vermelhos ficaram verdes.

**Nome.** 255 pontos de código de 4 bytes (em `filename`, em `filename*` e nos dois juntos) dão 201; nome mais longo é
cortado em 255. **Limite da promessa:** «nunca recusado» vale enquanto o cabeçalho da parte cabe em 8 KB (um nome ASCII de
8000 passa, um de 8100 não); acima disso é **413 `content-too-large`**. É aceitável: nome de arquivo real fica muito
abaixo. O mesmo teto vale para o multipart das outras rotas.

**Mutantes.** Mortos: sem a propriedade; propriedade em 1 KB (só por um caso novo, com nome de 4 bytes por ponto:
o do acento passa com 1 KB); sem a condição do 413; sem a conferência do status (a consulta ilegível viraria
`content-too-large`).

**Suíte completa, loop principal, sobre `24f10b8`:** `cover` 2663 + 1020, `lint` e `api:check` verdes; `mutation:diff` 144 de 158 (91%). O envio pelo
contêiner com a stack de pé fica para a M-0058.
