# TODO — sistema-financeiro

## Em aberto

- [x] **Stack escolhida**: ADR-0001 aceito em 2026-12-12 (Java 21, Spring Boot 4, React 19).
- [x] **M-0001** (Fase 0, frentes A, B e E): fechada em 2026-12-14, CONFORME no segundo confronto.
- [x] **M-0002** (Fase 0, frentes C e D): fechada em 2026-12-20, CONFORME no primeiro confronto. Compose com 7
  serviços, imagem distroless `java21-debian13` não-root, CI E0–E3, esqueleto do noturno, `task secrets` e `task scan`.
- [x] **M-0003** (scripts do Taskfile sem cor no CI): fechada em 2026-12-20, CONFORME. Corrige o E1 do PR #1, que
  quebrou porque `CI=true` colore a saída do `task --dry` (causa `E` na M-0001, confirmada). A varredura local de
  E2 e E3 com `CI=true` passou inteira.
- [x] **Verificações manuais 5 e 6 da M-0002**: PR #1 com CI verde (E0 a E3, execução 50578700178) e mergeado
  (`4d280e4`); noturno verde por `workflow_dispatch` (50580326853, 2ª tentativa) e a execução agendada sem commit
  novo (50620237558) pulou os jobs.
- [x] **Decomposição da Fase 1** (`docs/fases/fase-1.md`): aprovada em 2026-12-20 com D1 a D13 como recomendadas.
- [x] **ADR-0003** (D12: como a SPA é servida): aceito pelo Arthur em 2026-12-20 (PR #2).
- [x] **M-0004** (fundação HTTP do kernel): fechada CONFORME em 2026-12-20 (`8afcf4f` → `a241741`).
- [x] **Código de erro para 405, 415 e 406** (causa `M-0004 D`): ADR-0004 aceito em 2026-12-20 (PR #5), executado na M-0024.
- [ ] **Promessas da M-0004 sem teste**: as das linhas 117, 156, 160 e 174 da ficha. Os 2 mutantes sobreviventes morreram na M-0037.
- [x] **M-0023** (cache do Maven Wrapper no CI): fechada CONFORME em 2026-12-20; id fora da ordem porque M-0005 a M-0022 estão reservadas pela Fase 1.
- [x] **M-0024** (catálogo de códigos de erro, ADR-0004): fechada CONFORME no 2º confronto em 2026-12-20; causas I e E.
- [x] **M-0032** (erro do `/error` e do conector do Tomcat no catálogo): fechada CONFORME no 2º confronto em 2026-12-29. Vale na porta
  da aplicação; no `TRACE`, o `Allow` é a lista do servidor (exceção da C6 no ADR-0004). Causas do 1º, propostas e a confirmar pelo
  Arthur: `I` (notas a mais no ADR-0004) e `E` (faltava o caso do `correlationId` igual ao do log).
- [ ] **Porta de gestão (8081) fora do catálogo** (M-0032): o firewall responde JSON sem `ProblemDetail` e a consulta malformada, HTML do Tomcat.
- [ ] **Cabeçalhos de segurança e log dos erros fora do dispatcher** (M-0032): essas respostas saem sem os cabeçalhos do Spring Security, e
  a linha `ERROR` do Tomcat para exceção em filtro sai sem `correlationId`.
- [ ] **`sendError` e a C4 do ADR-0004** (M-0032): um `sendError` 401, 403, 409, 413, 415 ou 429 sairia `request-rejected`, e um 503,
  `internal`. Nenhum código nosso chama `sendError` hoje; decidir quando o primeiro chamar.
- [x] **M-0005** (trilha de auditoria com papel restrito): fechada CONFORME no 2º confronto em 2026-12-20; causas
  `I` (stub no fim do script do papel) e `E` (o teste de reaplicação contaminava o Postgres singleton e escondia a V2;
  confirmada pelo Arthur).
- [ ] **`task smoke` com os dois papéis** (item 4b da M-0005): só roda no CI; conferir no PR da `m-0005`.
- [x] **P3 da M-0005 na M-0007**: `registrar` segue em `REQUIRED` (gate da M-0007); o login recusado audita sem
  transação em volta, e um teste guarda isso.
- [x] **M-0006** (cadastro de usuário com consentimento): fechada CONFORME no 2º confronto em 2026-12-21; ajuste
  pós-confronto 502 → 503 do `provider-unavailable` no customizer do OpenAPI (causa `I`, decisão do Arthur).
- [x] **M-0025** (gitleaks verde no PR #8): fechada CONFORME em 2026-12-21. A senha de exemplo do OpenAPI do
  cadastro ganhou o prefixo `exemplo-`, e o `.gitleaksignore` cala só os dois achados do `eb2e7e0` (causa `M-0006 I`).
  A ficha da expectativa citava o valor antigo e também disparou o gitleaks (causa `E`, corrigida por amend local).
  O PR #8 entra por **merge commit** (decisão do gate), senão o `.gitleaksignore` perde o hash.
- [x] **M-0026** (hook de segredos e `secrets` no `check`): fechada CONFORME no 2º confronto em 2026-12-22. A causa
  escrita na M-0025 estava errada: o hook não via chave entre aspas nem valor YAML sem aspas (1a) e liberava prefixos
  fora da `.gitleaks.toml` (1b). `task check` roda o `secrets` (ADR-0005, aceito); `task secrets:test` roda o
  `gitleaks.sh` no job `secrets` do CI. Causas propostas no confronto: `I` (3 formas que o hook não via; `case` sem
  pedido), `E` (casos ausentes na expectativa; `gitleaks.sh` nunca executado), `R` (coletor sem glob em `artefatos:`).
- [x] **Job `secrets` do CI verde no PR #9 (`m-0026`)**, com os dois passos (`secrets` e `secrets:test`): execução
  51160011504, em 2026-12-22.
- [x] **M-0027** (`task scan` verde): fechada CONFORME em 2026-12-22. Spring Boot 4.2.1 (traz o Tomcat 11.0.30) e
  BouncyCastle 1.87 em `<bouncycastle.version>`; o `DependenciasSemCveTest` trava o piso das duas versões. Causas
  propostas no confronto, a confirmar: `E` (a ficha pedia `api:export` sem diff, que não é garantido), `I` da M-0006
  e `E` do teste instável (corrigidos na M-0028).
- [x] **CI verde no PR #10 (`m-0027`)**, inclusive `scan` e `smoke`: execução 51185603128; mergeado na `main` em
  2026-12-22 por merge commit, antes do PR #9 (decisão do gate).
- [x] **M-0028** (os dois instáveis achados na M-0027): fechada CONFORME em 2026-12-22. (a)
  `ProblemasDeDominioWebTest` procura `403` fora dos UUIDs, com UUIDs fixos; (b) o exemplo de `errors[]` do
  `OpenApiConfig` tem ordem de chaves fixa, e `task api:export` não suja mais o `api.yml` (causa `M-0006 I`, confirmada
  pelo Arthur). O teste guarda a ordem só dos exemplos do customizer; o resto do arquivo (springdoc) não tem teste de
  ordem.
- [x] **M-0007** (login e emissão do JWT ES256, V4 `refresh_tokens`): fechada CONFORME no 2º confronto em 2026-12-23.
  O primeiro achou e-mail com U+0000 dando 500 e senha só de espaços que cadastrava e não entrava (causas propostas, a
  confirmar: `E` nas duas, e `D` na escolha de corrigir o login). `task mutation` em 44 de 44.
- [x] **M-0030** (mascaramento confunde UUID com cartão): fechada CONFORME no 3º confronto em 2026-12-25. O UUID inteiro
  sai intacto no log e no `details` da auditoria, e cartão passa a ser 16 ou mais dígitos em blocos de 4: nem o fim de um
  UUID nem um número de 4 dígitos ao lado deixam mais parte do cartão à mostra. Causa `E` nos dois
  DIVERGE e no defeito original (M-0001), confirmada pelo Arthur.
- [x] **M-0031** (defeitos antigos do mascaramento): fechada CONFORME no 1º confronto em 2026-12-25. Cartão guardado como
  número no `details` ou escrito com ponto sai `[MASCARADO]`, e a regra de e-mail leva tempo linear.
- [x] **M-0029** (validação do bearer e `GET /users/me`): fechada CONFORME no 2º confronto em 2026-12-26. Causa do 1º,
  confirmada pelo Arthur em 2026-12-26: `I`, com `E` secundária (cabeçalho JOSE `null` virava 500 e nenhum teste o cobria). O usuário é relido no banco
  a cada pedido, então bloquear, excluir ou mudar papel vale na hora. A M-0009 encaixa a revogação por `jti` no
  `AuthenticateService`, entre a conferência do token e a leitura do usuário.
- [x] **M-0009** (logout, revogação do access token e expurgo): fechada CONFORME no 2º confronto em 2026-12-26. Causa do 1º,
  confirmada pelo Arthur em 2026-12-26: `E` (a ficha pediu o expurgo por família sem o índice em `parent_id`, 26 s por lote com
  50 mil linhas); `E` também no IT instável que derrubou o CI do PR #20. Usou V6 e V7. Decisões adotadas sob o aval geral de 2026-12-26: a revogação é
  confirmada no Postgres a cada pedido autenticado, e banco fora na autenticação ou no logout é 503.
- [x] **M-0010** (rate limit e bloqueio progressivo do login e do cadastro): fechada CONFORME no 2º confronto em 2026-12-25.
  5 senhas erradas bloqueiam o e-mail por 1 min, dobrando até 15; 30 logins/min e 10 cadastros/h por IP.
- [x] **M-0008** (refresh com rotação e detecção de reuso): fechada CONFORME no 1º confronto em 2026-12-25. Cada refresh vale
  uma vez; o segundo uso encerra a sessão inteira. Quem revogar famílias depois (M-0009, M-0011, M-0012, M-0015) trava antes a
  linha raiz de cada uma: um `UPDATE` sozinho deixa vivo o sucessor de uma rotação ainda sem commit.
- [x] **M-0011** (esqueci minha senha e redefinição): fechada CONFORME no 1º confronto em 2026-12-26. O link do e-mail vale 30
  minutos e uma vez, e redefinir encerra todas as sessões. Usou a migration V5; a M-0009 passa a V6.
- [x] **M-0037** (reforço dos testes e alcance da mutação): fechada CONFORME no 1º confronto em 2026-12-29. O PIT mede também `users`,
  `shared.paging`, `shared.problem` e `shared.audit`, no PR e no noturno, fora adaptadores JDBC e fiação (nota no ADR-0002). Morreram os
  mutantes sobreviventes da M-0004, M-0011, M-0014 e M-0015. `task mutation`: 638 de 737 (87%).
- [x] **M-0012** (editar o próprio perfil e trocar a própria senha): fechada CONFORME no 2º confronto em 2026-12-26. O que sobe
  `users.version`: o perfil e a senha; o login passou a conferir um carimbo do hash, então editar o perfil não derruba quem
  está entrando. A rota da senha mora em `auth` (nota no ADR-0001, decisão do Arthur). Causas do 1º,
  confirmadas pelo Arthur em 2026-12-26: `I` (chave crua e exemplo de `If-Match` errado no `api.yml`) e `E` (a ficha não dizia o que é um nome
  visível; três testes comparavam `roles` de um jeito que dependia da ordem).
- [x] **M-0013** (consentimentos LGPD): fechada CONFORME no 1º confronto em 2026-12-26. Um só consentimento vigente por
  finalidade, garantido pela V8; a M-0014 passa a V9. `TERMS` e `DATA_PROCESSING` não se revogam: o caminho é excluir a conta
  (M-0015).
- [x] **M-0014** (exportação dos próprios dados, LGPD): fechada CONFORME no 2º confronto em 2026-12-28. Um job por minuto monta o
  JSON com a conta, toda tabela com `user_id` e a trilha da conta, sem hash; vale 7 dias, e o export novo apaga os atendidos
  anteriores. Usou a V9. Causa do 1º, confirmada pelo Arthur em 2026-12-28: `I` (um `Error` no export travava a fila), com `E`
  secundária. A M-0015 apaga `data_exports` antes de `users`, e o `audit_log` não entra na enumeração por `user_id`.
- [x] **M-0015** (exclusão da própria conta, LGPD): fechada CONFORME no 2º confronto em 2026-12-29. `DELETE /users/me` pede a senha
  atual, tira o acesso na hora e apaga as exportações; 30 dias depois, um job de hora em hora apaga tudo menos a trilha. A rota mora
  em `auth` (nota no ADR-0001). Sem migration: a V10 continua livre. Causa do 1º, proposta e a confirmar pelo Arthur: `E` nos três
  itens (senha trocada entre a conferência e a marca; 409 do último `ADMIN` gastando tentativa; mutante que sobrevivia). Tabela nova
  com `user_id`: o módulo dono ouve `AccountPurging` e a semeia no `LgpdExpurgoIT`.
- [x] **M-0016** (listagem administrativa de usuários): fechada CONFORME no 2º confronto em 2026-12-29. Tudo sob `/api/v1/admin` exige
  `ADMIN` na cadeia de segurança, e cada consulta fica na trilha sem o texto buscado. Causa do 1º, proposta e a confirmar pelo Arthur:
  `E` (a ficha não previu a consulta que o Tomcat não decodifica: 500, com o texto buscado no log).
- [x] **M-0041** (upload truncado): fechada CONFORME no 1º confronto em 2026-12-29. O multipart fica desligado até haver rota que receba
  arquivo (nota no ADR-0004); o pedido recebe a resposta da rota, e não 500.
- [x] **Religar o multipart na ficha do upload** (M-0041, Fase 3): com tratador da `MultipartException` (400 `request-rejected`), mantido o
  413 do `MaxUploadSizeExceededException`, e o `MultipartIT` atualizado.
- [x] **M-0042** (erro sem corpo com `Accept` ilegível): fechada CONFORME no 1º confronto em 2026-12-29. Todo erro sai em
  `application/problem+json`, seja qual for o `Accept`.
- [x] **M-0050** (busca de transações): fechada CONFORME em 2026-12-30. Causa proposta das emendas de teste, a confirmar pelo Arthur: `E`.
- [x] **M-0051** (regras de categoria e motor): fechada CONFORME em 2026-12-30.
- [x] **M-0052** (categoria automática e aprendizado): fechada CONFORME em 2026-12-30. A G4 (a última correção vence, mesmo entre débito e crédito) espera a revisão do Arthur.
- [x] **M-0053** (tags): fechada CONFORME em 2026-12-30. Causa proposta das emendas de teste, a confirmar pelo Arthur: `E`.
- [x] **M-0054** (transferências entre contas próprias): fechada CONFORME em 2026-12-30.
- [x] **M-0062** (leitores de OFX e CSV): DIVERGE três vezes (arquivos feitos para travar a leitura: conta gigante, repetições de hash igual e valor com milhares de zeros; e id repetido por caractere de controle), consertada, e CONFORME no 4º confronto em 2026-12-30. Causa proposta, a confirmar pelo Arthur: `I`, com `E` secundária.
- [x] **M-0055** (parcelas e lançamento futuro): DIVERGE no 1º confronto (um `Error` num item parava a rodada do job), consertada, e CONFORME no 2º em 2026-12-30. Causa proposta, a confirmar pelo Arthur: `I`, com `E` secundária; por repetir a M-0014, avaliar `R`.
- [x] **M-0057** (comprovantes): DIVERGE no 1º confronto (nome longo recusado; código do 413 em outra rota), consertada, e CONFORME no 2º em 2026-12-30. Causa proposta, a confirmar pelo Arthur: `E`.
- [x] **M-0056** (recorrências): DIVERGE no 1º confronto (exemplo do contrato com data passada), consertada, e CONFORME no 2º em 2026-12-30. Causa proposta, a confirmar pelo Arthur: `I`, com `E` secundária.
- [x] **M-0058** (documentação e fecho da Fase 2): DIVERGE nos dois primeiros confrontos (frases que não batiam com o código), corrigida, e CONFORME no 3º em 2026-12-30. Causa proposta, a confirmar pelo Arthur: `E`.
- [x] No job `smoke` do PR da M-0058, «baixar depois de recriar o app: 200, bytes iguais» (contêiner não-root com o volume): conferido em 2026-12-30.
- [x] **M-0075** (expurgo que não terminava de apagar os comprovantes, LGPD; achado no confronto da M-0058): fechada CONFORME no 1º confronto em 2026-12-30. Uma falha não segura os outros arquivos, e uma varredura de hora em hora apaga o que sobrou.
- [ ] `Schedule.parse` aceita `FREQ=MONTHLY` e `FREQ=YEARLY` sem dia, e `FREQ=WEEKLY` com dia; só falharia depois, em `after()`. Hoje o `CHECK` da V16 impede que uma regra assim chegue ao banco. Apertar quando a ficha seguinte tocar em `Schedule`.
- [x] Índice parcial das pendentes em `transactions`, `(booked_at, id) where status = 'PENDING' and deleted_at is null`: criado na V16, com a M-0056.
- [x] `transactions.transfer_group_id` sem índice (apagar uma transferência percorria as transações da pessoa): índice criado na V16, com a M-0056.
- [x] No `api.yml`, `TransferResponse.transferGroupId` herda a descrição «ausente nos demais lançamentos», mas ali é obrigatório: chave própria nos bundles.
- [x] Na M-0058, ajustar `openapi.transacoes.categorizar.descricao`: a próxima não nasce com a categoria escolhida quando uma regra da pessoa também casa, o texto tem menos de 3 caracteres ou o sentido é o oposto.
- [x] **M-0059** (portas do conector, estados e cofre; a primeira da Fase 3): fechada CONFORME no 1º confronto em 2026-12-30. As lacunas para as próximas estão na seção 8 de `docs/fases/fase-3.md`.
- [x] **M-0061** (relay do outbox e filas do RabbitMQ): DIVERGE no 1º confronto (desligamento podia mandar mensagem boa à DLQ; erro de um evento segurava os outros), consertada, e CONFORME no 2º em 2026-12-30, com ressalva para a primeira ficha com consumidor (seção 8 de `docs/fases/fase-3.md`). Causa proposta, a confirmar pelo Arthur: `I`, com `E` secundária.
- [x] **M-0060** (conector bancário simulado): DIVERGE no 1º confronto (com a autenticação pendurada, as chamadas faziam fila de 10 s cada), consertada, e CONFORME no 2º em 2026-12-30. Causa proposta, a confirmar pelo Arthur: `I`.
- [x] **M-0063** (simulador no compose e segredos da fase): DIVERGE no 1º confronto (segredo escrito de outra forma no `.env` era coberto por um novo), consertada, e CONFORME no 2º em 2026-12-30, com o contêiner provado pelo `smoke` do CI. Causa proposta, a confirmar pelo Arthur: `E`.
- [x] **M-0064** (conexões bancárias): fechada CONFORME no 1º confronto em 2026-12-30. Sem limite de tentativas por pessoa, e um provedor lento prende uma thread do servidor por tentativa: a M-0069 decide o teto (seção 8 de `docs/fases/fase-3.md`). Causa proposta, a confirmar pelo Arthur: `E` (dois testes de lista fora da expectativa).
- [x] **M-0065** (contas vindas da conexão): DIVERGE no 1º confronto (adotava conta editada no meio; deadlock com transferência pelo índice único; conta repetida na entrega criava outra), consertada, e CONFORME no 2º em 2026-12-30. Causa proposta, a confirmar pelo Arthur: `E`, com `I` secundária.
- [x] **M-0066** (ingestão de transações): DIVERGE no 1º e no 2º confronto (a retirada que volta trazia categoria excluída; duas suspeitas sobre a mesma manual), consertada, e CONFORME no 3º em 2026-12-31. Causa proposta, a confirmar pelo Arthur: `I`, com `E` secundária. A M-0067 precisa segurar a conexão até o commit da ingestão, senão dois lotes diferentes que adotem linhas antigas entram em deadlock.
- [x] **M-0068** (webhook do provedor): DIVERGE no 1º confronto (conexão que cai no meio da gravação dava 500, e não 503), consertada, e CONFORME no 2º em 2026-12-31. Causa proposta, a confirmar pelo Arthur: `I`. Limite conhecido: o processamento de um aviso e o expurgo da conta podem se cruzar em deadlock; os dois repetem sozinhos.
- [ ] **Queda do banco no meio, no bearer e no logout** (achado no confronto da M-0068): `FiltroDoBearer` e `LogoutService` reconhecem a queda pela lista de exceções que na recepção do webhook deixava passar a `JpaSystemException`; podem responder 500 no lugar de 503. Lido, não medido.
- **Pausa pedida pelo Arthur em 2026-12-30**, depois da M-0065, da M-0066 e da M-0068. A retomada é pela M-0067, na ordem de `docs/fases/fase-3.md`.
- [x] **M-0049** (lançamento manual com saldo): fechada em 2026-12-30, DIVERGE no 1º confronto e CONFORME no 2º. Causas propostas, a
  confirmar pelo Arthur: `I` na data extrema que dava 500; `E` nas emendas de teste.
- [x] **M-0048** (categorias): fechada CONFORME em 2026-12-30.
- [x] **M-0047** (instituições e contas): fechada CONFORME em 2026-12-30. Causa proposta para o `excluirConta_1` no contrato, a confirmar pelo
  Arthur: `I`.
- [x] **M-0046** (dinheiro no kernel e preparo dos testes da Fase 2): fechada CONFORME em 2026-12-30.
- [x] **M-0017** (documentação do backend da Fase 1): fechada CONFORME no 2º confronto em 2026-12-29. O `task test` confere o `README.md` e o
  `docs/security.md` contra o código, e o `task smoke` executa o roteiro. Causas do 1º, propostas e a confirmar pelo Arthur: `I` e `E`.
- [ ] **Não há como promover uma conta a `ADMIN`** (M-0017): só a primeira conta, em `FIRST_USER_ONLY` com o banco vazio. Quem começou no modo
  `OPEN` fica sem administrador. Decisão do Arthur: criar um caminho (e qual) ou manter assim.
- [x] **M-0044** (`Accept` recusado antes de gravar, e erro que não se anexa à resposta já começada): fechada CONFORME no 2º confronto em
  2026-12-29. A API só responde JSON; o conversor de YAML, que vinha com o springdoc, saiu. Causa do 1º, proposta e a confirmar pelo
  Arthur: `E` (a ficha não considerou o YAML).
- [x] **M-0038** (downloads do Maven): fechada CONFORME no 1º confronto em 2026-12-29. `task wrapper:aquecer` antes de cada job com
  Java, nova tentativa em 429 e 5xx pelo `.mvn/maven.config`, e cache mount no `backend/Dockerfile`.
- [x] **M-0040** (cache do Maven completo no CI): fechada CONFORME no 1º confronto em 2026-12-29. `task deps:baixar` baixa tudo o que os
  jobs com Java usam, e só roda quando o cache não veio; servidor parado por 30 s derruba o download em vez de prender o job.
- [ ] **Conferir no CI o cache da M-0040**: na 2ª execução com a mesma chave, o passo `task deps:baixar` tem de sair pulado nos jobs com Java.
- [x] **M-0034** (senha atual no `POST` da exportação): fechada CONFORME no 1º confronto em 2026-12-29. Um access token roubado já não basta
  para baixar os dados. Causa da emenda de teste, proposta e a confirmar pelo Arthur: `E` (faltava o caso do `toString` do pedido).
- [x] **M-0045** (senha no texto do pedido de cadastro e descrição do 429): fechada CONFORME no 1º confronto em 2026-12-29. Uma varredura reprova
  record novo que mostre campo com nome de segredo; nome genérico (`value`, `body`) ou segredo dentro de `Optional` e `Map` escapa.
- [x] **M-0035** (exemplos de erro e `required` no contrato): fechada CONFORME em 2026-12-29, com emenda de teste no mesmo confronto. O
  exemplo sai da própria rota, por uma regra só; `content`, `page`, os campos de `Metadados` e o `correlationId` são `required`. Causa da
  emenda, proposta e a confirmar pelo Arthur: `E` (duas regras da ficha sem teste que as segurasse).
- [x] **M-0036** (portas do compose só em `127.0.0.1`): fechada CONFORME no 1º confronto em 2026-12-29. Abrir para a rede é por
  `docker-compose.override.yml` pessoal (README). O `PortasDoComposeTest` reprova qualquer porta publicada fora do loopback.
- [ ] **Item 15 do ADR-0003 sem endereço na porta do `web`** (M-0036): escrito como está, `${WEB_PORT:-8088}:8080` é reprovado pelo teste.
  O `tech-lead` acrescenta `127.0.0.1:` ao abrir a M-0021, com o OK do Arthur.
- [x] **M-0039** (defeitos do `confrontar.py` e dos hooks): fechada CONFORME no 1º confronto em 2026-12-29. Janela inválida ou sem nada
  comparado é DIVERGE, campo só com comentário é vazio, `artefatos:` aceita glob, e o arquivo de outra ficha aberta sai do FORA com o
  dono à vista. O hook de escopo segue recusando rascunho de teste com a ficha `em-execucao`: a verificação roda num clone.
- [x] **M-0033** (texto de entrada e caixa do e-mail): fechada CONFORME em 2026-12-29, com emenda de teste no mesmo confronto. Texto do
  corpo com U+0000 ou surrogate solto é 400 em toda rota, senha inclusive; o e-mail é gravado com o `lower` do banco. Sem migration: conta
  antiga com `ς` ou `İ` continua como está. `sort=` vazio segue valendo «sem ordem», agora com teste.
- [x] **M-0043** (nome do cadastro com quebra de linha e inversor de escrita): fechada CONFORME no 1º confronto em 2026-12-29. A regra do nome é
  uma só, em `shared/web`, para o cadastro e a edição do perfil. Contas antigas seguem funcionando com o nome que têm.

## Dívidas conhecidas

- **`spring-boot-starter-data-jpa` sem uso de JPA** (nota D1 da Fase 2, ADR-0001): retirá-lo pede ficha própria. O
  `ManipuladorDeProblemas` importa exceções de JPA, e o `JdbcTemplate` e as transações podem vir por ele (não medido).
- **Respostas do Arthur para as fases 3 a 5, em 2026-12-29** (Q1 a Q4 do ADR-0001; o `tech-lead` as leva a cada decomposição):
  - **Q1, agregador:** simulado, atrás da porta, pronto para trocar pelo de produção, com um guia de como implementar o conector real.
  - **Q3, e-mail:** pode ser o Gmail, por SMTP configurado em variável de ambiente.
  - **Q4, notificação:** delegada. Escolhida a recomendada do ADR: webhook de saída assinado na v1, Web Push depois.
  - **Q2, hospedagem:** back e front em plataformas open source, por enquanto. Falta dizer qual e em que servidor, antes da Fase 5.
- **Campo repetido no JSON é aceito, e o último vale** (M-0046): `{"amount":"1","amount":"2",…}` grava 2. É do Jackson da aplicação
  inteira, não só do dinheiro. Candidata a ficha: recusar com 400.
- **Nome igual na tela ao de uma irmã** (M-0048): a comparação ignora a caixa, mas não a forma Unicode (NFD) nem espaço especial na ponta.
  Vale para todo `@NomeDeExibicao`; lido no código, não executado.
- **Para a Fase 3** (notas da D2 no ADR-0001): transações manuais nascem sem conexão, e a Fase 3 não cria `fingerprint` nem conexão `MANUAL`.
- **`task secrets` num `git worktree` não examina nada e sai verde** (M-0032): o contêiner não vê o `.git` principal, e o gitleaks responde
  «0 commits scanned» com saída 0. Até haver ficha, varrer num clone antes do push. O CI não é afetado.
- **O hook de escopo não vê escrita feita por script** (M-0016): barra `Edit`, `Write` e o comando que ele reconhece, mas um Python que
  abre o arquivo passa. Quem pega depois é o `task confrontar`, e só fora de `testes:`.
- **Log em DEBUG** (M-0016): a suíte roda em INFO e o perfil `dev` liga `com.fintrack` em DEBUG; um `LOG.debug` com dado do pedido não
  seria pego. E 413 vindo do `InvalidParameterException` sairia `request-rejected`, não `content-too-large`: nenhuma rota chega lá hoje.
- **`BigInteger` gigante no `details` da auditoria** (M-0031) custa tempo quadrático na conversão (13 s com 100 mil dígitos).
  Hoje o `details` só leva `roles`; antes de aceitar ali um número vindo do usuário, pôr um teto por `bitLength`.
- **Os jobs `image`, `scan` e `smoke` baixam tudo a cada execução** (M-0038, M-0040): o runner não preserva o cache mount, e ali
  404 passageiro, conexão, DNS, TLS e transferência travada não são repetidos. Saída: camada de
  dependências com `cache-to: type=gha`.
- **`maven-wrapper.properties` sem `distributionSha256Sum`** (M-0038), e checksum errado de artefato só gera aviso.
- **O hook barra `gh workflow run` para todo workflow** (`guard-dangerous-commands.py` o trata como deploy). O noturno
  não publica nada; proposta: liberar por lista (`noturno.yml`) no `config.json`, como `fix(framework):` com teste.
  Até lá, o disparo e o `gh run rerun` são do Arthur.
- **Chaves `validation.*` dos bundles nomeadas pelo implementador** (M-0004): a ficha não as fixa; registrar numa
  ficha seguinte se outra área depender delas.
- **Classes da M-0032 sem teste de unidade** (M-0037): os 29 mutantes que elas somam a `shared.problem` sobrevivem, porque só o
  `ErroForaDoDispatcherIT` as exercita e o PIT não roda `*IT`. Um PR que mude só uma delas reprova no `mutation:diff` até ganhar o teste.
- **O `mutation:diff` não mede classe aninhada** (M-0037): o perfil passa nomes exatos, sem `$*`, e o `record` dentro de uma interface só é
  visto no noturno. Vale também para `auth`. O conserto é no `pom.xml` ou no `Taskfile.yml`.
- **Refresh sem limite de taxa** (M-0008): uma linha por renovação; o expurgo da M-0009 só apaga a família que venceu inteira.
- **Logout, riscos aceitos** (M-0009, aval geral de 2026-12-26): access tokens anteriores da mesma sessão valem até expirar (15 min);
  com o banco fora, cada pedido espera o timeout do pool (30 s) antes do 503; com o Redis pendurado, cada pedido autenticado
  paga 500 ms; se a confirmação do commit se perder, o 503 diz que nada foi revogado, mas foi.
- **Troca de senha e perfil, riscos aceitos** (M-0012, aval geral de 2026-12-26): a troca não avisa por e-mail; os access tokens já
  emitidos valem até expirar (15 min); quem tem um access token roubado bloqueia a troca do dono, mas não o login.
- **Consentimentos, riscos aceitos** (M-0013, aval geral de 2026-12-26): até a M-0015 ninguém retira sozinho os obrigatórios;
  mudar a versão da política não obriga a reaceitar; sem limite de taxa, conceder e revogar em laço cresce `consents` e
  `audit_log`; se o relógio do servidor voltar, `revoked_at` pode ficar antes de `granted_at`. O `ConsentRevoked` é síncrono e
  em memória: a ficha da Fase 3 que criar o consumidor decide a durabilidade e o que fazer se ele falhar.
- **Exportação dos dados, riscos aceitos** (M-0014, pelo Arthur em 2026-12-28): fila que passe de 10 min (`lockAtMostFor`) pode ser atendida por duas
  instâncias, com trabalho em dobro e `FAILED` indevido; o agendador tem 4 threads desde a M-0061, e uma fila longa ainda pode atrasar a limpeza de tokens;
  o log da falha leva só o id, sem a classe da exceção, nem quando falta memória; sem limite de taxa nem de tamanho; quem tem um
  access token roubado baixa tudo; quando um administrador agir sobre a conta, o id dele sai no export da pessoa.
- **Exclusão da conta, riscos declarados** (M-0015, aval geral de 2026-12-29): exclusão por engano só se desfaz à mão no banco e sem as
  exportações; em `FIRST_USER_ONLY`, o cadastro reabre depois do expurgo do único usuário, e o primeiro a entrar vira `ADMIN`; UUID e
  HMAC do IP ficam na trilha como pseudônimos; o expurgo não tem limite de lote nem contador de tentativas, e o log da falha leva só
  o id; as contagens em memória, de quando o Redis esteve fora, não são limpas.
- **Javadoc de `SenhaAtualIncorretaException`** (M-0015): só fala da troca de senha, e a exclusão também a lança; ajustar na próxima
  ficha que tocar `shared/problem`.
- **Redefinição de senha, riscos aceitos** (M-0011, aval geral de 2026-12-25): quem sabe o e-mail gasta os 3 pedidos por hora do
  dono; o e-mail se perde se o SMTP cair ou o processo reiniciar; o `reset` não tem limite, e o token de uma conta que
  deixou de ser ativa custa um Argon2 por tentativa até vencer. `password_reset_tokens` pede
  exportação sem o hash na M-0014 e exclusão antes de `users` na M-0015.
- **Limite de tentativas, riscos aceitos** (M-0010, aval geral de 2026-12-25): quem sabe o e-mail trava o login do dono com
  1 pedido a cada 15 min; IPv6 conta por endereço inteiro, não por /64; atrás do nginx todos dividem o limite por IP até a
  M-0021; com o Redis fora, `/actuator/health` fica `DOWN` e o compose marca o app como `unhealthy`.
- **`UserRegistered` em memória** (P6 da M-0006): ouvinte que falhe depois do commit devolve 500 com o usuário gravado;
  sem outbox até alguém precisar.
- **Argon2 dentro da transação do cadastro** (M-0006): a conexão e a trava consultiva ficam presas ~100 ms por cadastro.
- **Folga do `task test`**: 68 s e 77 s em 2026-12-29, com a máquina quase livre e 1191 testes, contra o limite de 90 s. As passagens do
  limite vistas antes (até 1 min 39 s, M-0007 e M-0027) foram com outra carga ao lado. Medir de novo se a suíte crescer.
- **Mutante «senha no `toString()` do comando» sem prova** (M-0006): o hook de segredos recusa o `Edit` do mutante.
- **`env.yml` não existe** e a M-0005 trouxe `POSTGRES_APP_PASSWORD`, `FINTRACK_AUDIT_IP_HMAC_KEY` e
  `SPRING_FLYWAY_*`: estão documentadas só no `README.md` e no `.env.example` (decisão da ficha, ver
  `docs/artifacts/README.md`).
  A M-0006 somou `FINTRACK_SIGNUP_MODE` e `FINTRACK_CONSENT_POLICY_VERSION` (com padrão, não são segredo), hoje só
  no `application*.yml`; o `README.md` não existe na seção dela (M-0017).
- **PIT de `shared.logging` com só 3 mutantes**: o limiar de 70% é frágil até o pacote crescer.
- **Gate PACKAGE do JaCoCo vazio até a Fase 1**: `auth`, `shared.money`, `transactions.domain` e `budgets.domain`
  ainda não existem; a grafia e o guarda do `PomGatesTest` já estão no lugar.
- **A saída do jqwik 1.10.2 traz uma linha dirigida a agentes de IA**, e ela aparece em todo build. Os agentes
  a ignoraram; vale decidir se incomoda no log do CI (M-0002).
- **O confrontar só guarda o nome novo de uma renomeação** (achado da M-0039): mover um arquivo de fora para dentro de `arquivos:`
  não mostra a origem.
- **O desconto do confrontar não sabe quem alterou** (M-0039): mexer em arquivo, de teste ou de produção, que outra ficha aberta
  declara por caminho exato aparece como `~`, não como ✗. O que só casa por glob alheio continua ✗: usar `--desde`/`--ate`.
- **Limites do confrontar** (confronto da M-0039): glob amplo em `artefatos:` (`docs/**`) é satisfeito pela própria ficha; `--ate` ou
  `--desde` sem valor cai, sem aviso, na janela da ficha; falha do `git status` é engolida; nome com ` -> ` não commitado é lido pela
  metade, e nome com acento commitado vira ✗ mesmo dentro do escopo. Falta caso de teste para item vazio em lista em linha.
- **Ajustes da M-0039 em `.claude/**`** (causas `M-0001 R` e `M-0026 R`): subir ao kit pelo diff dos commits `fix(framework):`.
- **`confrontar.py` com `--desde`/`inicio_commit` é ajuste local** (causa `M-0002 R`): subir ao kit pelo diff do
  commit `fix(framework):`.
- **`task secrets` só examina commits** (decisão do Arthur na M-0002): segredo não commitado fica de fora no local.
- **`task scan` com `--ignore-unfixed`** (decisão do Arthur na M-0002): CVE sem correção publicada não quebra o scan.
- **Cada ciclo `task up`/`task down` deixa 3 volumes anônimos** (Redis, RabbitMQ, Grafana; observação do confronto
  da M-0002). Inofensivo; nomeá-los ou usar `tmpfs` se incomodar.
- **`backend/.dockerignore` não tem efeito**: o contexto do build é a raiz (`-f backend/Dockerfile .`), e vale o
  `.dockerignore` da raiz. Apagar ou manter como documentação.
- Alvos de `task` citados que ainda não existem:
  - `task test:web` e `task test:web:filtro` nascem com o frontend (fim da Fase 1);
  - `task contracts:propagate` (`hooks/config.json`) e `task limpar` (`guard-dangerous-commands.py`)
    dependem de kits não instalados (contratos, implantação).
- Os artefatos de `docs/artifacts/` serão mantidos à mão até existir gerador (ver o README de lá).
- **Formatos que o hook de segredos vai acusar quando o `frontend/` nascer** (riscos do 2º confronto da M-0026):
  chave com `.`/`-` e valor sem prefixo em i18n e no `package.json`, ternário com `?` na linha anterior, `$VAR` sem
  chaves e `*âncora` em YAML. Tratar na ficha que criar o frontend (ver `docs/references/segredos-e-task-aninhado.md`).
- **`task` do snap aninhado morre com stdout em arquivo** (código 201, sem saída; M-0026): script chamado por alvo
  que chama `task` captura por pipe.
