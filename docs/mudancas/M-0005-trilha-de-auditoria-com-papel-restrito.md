---
id: M-0005
titulo: Criar a trilha de auditoria (audit_log, V2) e a porta shared.audit, com a aplicação num papel do Postgres sem UPDATE/DELETE nela
origem: ADR-0001 seção 3 (índices e restrições de audit_log) e seção 8 (risco LGPD); docs/fases/fase-1.md, seção «M-0005»; decisão D5 aprovada pelo Arthur (dois papéis, não trigger); ADR-0002 B15 e B16
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 3c2bf39
inicio_commit: 9207758
ultimo_commit: 02295ac
arquivos:                      # globs do que a implementação PODE tocar; o hook recusa o resto
  - backend/src/main/resources/db/migration/V2__*.sql
  - backend/src/main/java/com/fintrack/shared/audit/**
  - backend/src/main/resources/application*.yml
  - backend/pom.xml            # SÓ o bloco do flyway-maven-plugin (task db:migrate passa a usar o dono)
  - docker-compose.yml
  - docker/postgres/**
  - .env.example
  - Taskfile.yml
  - README.md                  # SÓ a seção «Configuração» (variáveis novas e os dois papéis)
  - docs/artifacts/schema.yml
fora_do_escopo:
  - docs/artifacts/api.yml e docs/artifacts/env.yml: nenhuma rota nova; o env.yml não existe (README dos artefatos) e não nasce aqui.
  - .github/workflows/ci.yml: não muda. Os `*IT`/`*E2E` usam Testcontainers e recebem a chave do HMAC pela anotação de teste (`ChavesDeTeste`); o job `smoke` roda `task smoke`, que roda `task up`, que gera as senhas novas. Nenhum job precisa de variável de senha própria.
  - .claude/**: a lista `segredos.sem_literal_em_lugar_nenhum` de `.claude/hooks/config.json` ganha os nomes abaixo no loop principal (`causa: M-0005 D`), não aqui.
  - Quem chama a porta (login, exclusão de conta, replay de DLQ...): cada ficha de módulo (M-0006 em diante). A M-0005 entrega a porta e a tabela, sem nenhum chamador.
  - Retenção de 5 anos do audit_log (ADR-0001 Q7) e o expurgo: M-0015 e Fase 3. Esta ficha só garante que a aplicação não apaga.
  - backend/src/test/**, tests/**: da suíte, não da implementação (a implementação não edita os testes desta ficha).
  - Mutação (PIT) em `shared.audit`: fora do alvo do PIT hoje; ver «Buraco declarado».
testes:                        # os testes vermelhos que viram verdes — por nome
  - backend/src/test/java/com/fintrack/migration/PapelDaAplicacaoIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/shared/audit/TrilhaDeAuditoriaIT.java
  - backend/src/test/java/com/fintrack/shared/audit/DoisPapeisNoContextoIT.java
  - backend/src/test/java/com/fintrack/shared/audit/ChaveDoHmacAusenteIT.java
  - backend/src/test/java/com/fintrack/shared/audit/IpHmacTest.java
  - backend/src/test/java/com/fintrack/build/DoisPapeisNoComposeTest.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/build/PerfisDeConfiguracaoTest.java
  - tests/taskfile/alvos-infra.sh        # inclui os casos do volume antigo (P2); roda por backend/.../build/ScriptsDeComposeTest e ScriptsNoAmbienteDeCiTest
  - tests/smoke/smoke.sh                 # roda em `task smoke` (ver «Buraco declarado»)
artefatos:                     # o que acompanha no mesmo commit
  - docs/artifacts/schema.yml
regras: [2, 7]
---

## Particularidade

Esta expectativa não compila sozinha: os testes novos referenciam três classes de produção que não existem
(`com.fintrack.shared.audit.TrilhaDeAuditoria`, `EventoDeAuditoria` e `IpHmac`), então `task test` e `task test:it` hoje
param no `testCompile`. Elas **são o contrato da porta** e estão definidas abaixo; a compilação vermelha é o motivo certo
(a classe nasce na implementação). Para medir o resto do vermelho sem tocar na produção, a suíte foi rodada numa cópia
descartável com três classes vazias (só assinatura): saída em «Vermelho medido».

Apoios de teste que moram na árvore de teste e não são do implementador: `testsupport/DoisPapeis.java` (Postgres com os dois
papéis, criado pelo MESMO script de `docker/postgres/` que o compose monta), `testsupport/ChavesDeTeste.java` (chave do HMAC
dos contextos de teste), `Containers.propriedadesDeConexao()`, e a propriedade `fintrack.audit.ip-hmac-key` agora presente em
`@IntegrationTest`, `@E2ETest` e no `ClockDeProducaoIT` (a aplicação passa a recusar a partida sem a chave).

## O quê

A aplicação grava uma trilha de auditoria imutável na tabela `audit_log` (migration V2) por uma porta `shared.audit` que
registra ação, entidade, ator, `correlationId`, IP só como HMAC-SHA256 e `details` mascarado; e o Postgres do compose, do
`task up` e dos testes tem **dois papéis**: o dono (Flyway) e o papel `fintrack_app` (aplicação), que não tem
`UPDATE`, `DELETE` nem `TRUNCATE` em `audit_log` e tem DML em todo o resto.

## Por quê

- ADR-0001 seção 3, linha `audit_log`: «papel da aplicação sem `UPDATE`/`DELETE` nesta tabela»; seção 8: «dado pessoal em log,
  métrica ou `audit_log` → `audit_log.details` mascarado; IP só como hash»; seção 2: o `correlationId` vai ao `audit_log`.
- Decisão D5 (`fase-1.md`, seção 4), aprovada pelo Arthur: dois papéis, `spring.flyway.user` separado, script de criação do
  papel no compose, senha nova gerada pelo `task up`. Não é trigger.
- M-0015 (exclusão LGPD) depende da tabela para provar B16 («preserva `audit_log` sem dado pessoal»); sem a restrição no banco,
  qualquer bug de aplicação apagaria a trilha.
- Hoje não existe `audit_log` (`V1` só tem `shedlock` e `outbox_events`) e a aplicação conecta com o dono
  (`docker-compose.yml:13-14`, `backend/src/main/resources/application.yml:31-32`).

## Como

Dentro do ADR-0001 e da D5 (nenhuma decisão nova de arquitetura; os pontos que a ficha fixou estão em «Perguntas»).

**Banco.** `V2__*.sql` cria `audit_log` exatamente como o teste de colunas exige (`id bigint` com identidade e PK;
`actor_user_id uuid` nulo, **sem FK**; `action text` e `entity_type text` obrigatórios; `entity_id uuid` nulo; `occurred_at
timestamptz` obrigatório; `correlation_id text` nulo; `ip_hash bytea` nulo; `details jsonb` obrigatório) e os dois índices do
ADR: `(entity_type, entity_id)` e `(actor_user_id, occurred_at)`. No fim, revoga `UPDATE`, `DELETE` e `TRUNCATE` de
`audit_log` do papel `fintrack_app` **só se o papel existir** (`pg_roles`), porque o banco do contexto de teste padrão e o de
um dev sem compose não têm o papel e a migration não pode falhar neles. O nome `fintrack_app` é fixo (as migrations o citam).

**Script do papel** em `docker/postgres/` (montado em `/docker-entrypoint-initdb.d`, somente leitura): cria `fintrack_app`
com `LOGIN` e a senha de `POSTGRES_APP_PASSWORD`, sem nenhum poder extra (nada de superusuário, `CREATEDB`, `CREATEROLE`,
`REPLICATION`, `BYPASSRLS`, nem membro do dono); dá `USAGE` no schema `public` e DML nas tabelas existentes; e deixa
`ALTER DEFAULT PRIVILEGES` do dono para que as tabelas das migrations seguintes (V3, V4...) nasçam com DML para a aplicação
sem GRANT em cada migration. A senha nunca em literal no script. **O script é idempotente** (roda de novo sem erro): o
`initdb.d` só roda em volume vazio, e um volume antigo precisa recebê-lo à mão (pergunta P2).

**Compose.** No `postgres`: a pasta montada e `POSTGRES_APP_PASSWORD: ${POSTGRES_APP_PASSWORD}`. No `app`:
`SPRING_DATASOURCE_USERNAME: fintrack_app`, `SPRING_DATASOURCE_PASSWORD: ${POSTGRES_APP_PASSWORD}` e o Flyway no dono por
`SPRING_FLYWAY_URL: jdbc:postgresql://postgres:5432/${POSTGRES_DB}`, `SPRING_FLYWAY_USER: ${POSTGRES_USER}`,
`SPRING_FLYWAY_PASSWORD: ${POSTGRES_PASSWORD}`; e `FINTRACK_AUDIT_IP_HMAC_KEY: ${FINTRACK_AUDIT_IP_HMAC_KEY}`.

**Configuração.** `application.yml` ganha `fintrack.audit.ip-hmac-key: ${FINTRACK_AUDIT_IP_HMAC_KEY:}` (sem padrão). **Não**
define `spring.flyway.url` em nenhum perfil: uma URL padrão sobrescreveria a conexão que o Testcontainers injeta por
`@ServiceConnection` e mandaria todo `*IT` para `localhost:5432`. O Flyway usa o dono pelas variáveis `SPRING_FLYWAY_*` do
ambiente (relaxed binding). `backend/pom.xml`, bloco do `flyway-maven-plugin` (`task db:migrate`): `url`, `user` e
`password` passam de `SPRING_DATASOURCE_*` para `SPRING_FLYWAY_URL/USER/PASSWORD`, porque o papel da aplicação não cria tabela.

**`task up`.** Gera `POSTGRES_APP_PASSWORD` e `FINTRACK_AUDIT_IP_HMAC_KEY` (32 caracteres aleatórios cada, sem imprimir) no
`.env` novo **e acrescenta as que faltam a um `.env` que já existe**, sem regravar nenhuma antiga. O `.env` continua em modo
600.

**`task up` e o volume antigo (P2, aprovada).** O `initdb.d` só roda em volume vazio. Por isso o `up` faz, nesta ordem:
(1) `docker compose up -d --wait postgres`; (2) pergunta ao banco, por `docker compose exec -T postgres psql ... pg_roles`, se
`fintrack_app` existe; (3) **só se não existe**, aplica os scripts `/docker-entrypoint-initdb.d/*.sh` por `docker compose exec`;
(4) `docker compose up -d --wait --build` do compose inteiro (o app conecta com o papel, então não pode subir antes). **Escolha da
ficha: papel presente, não reaplica** (o script é idempotente, mas reaplicar a cada `up` regravaria a senha à toa). Nenhum caminho
usa `down`, `-v` ou `volume`. (A primeira parte da regra, o `.env` já existente, é da ficha: sem ela quem já subiu o compose ficaria com a variável
vazia e a aplicação não sobe.)

**Porta `shared.audit`** (contrato exato que os testes usam):

```java
public interface TrilhaDeAuditoria { void registrar(EventoDeAuditoria evento); }          // só este método público
public record EventoDeAuditoria(UUID ator, String acao, String tipoDaEntidade, UUID idDaEntidade,
                                String ip, Map<String, Object> detalhes) {}               // ator, id, ip, detalhes podem ser null
public final class IpHmac { public IpHmac(String chave); public byte[] de(String ip); }   // HMAC-SHA256
```

- `registrar`: insere uma linha com `occurred_at` do bean `Clock` da aplicação (nunca `now()` do banco nem do sistema),
  `correlation_id` lido do MDC (`CorrelationIdFilter.CHAVE`, nulo se não há), `ip_hash = IpHmac.de(ip)` (nulo sem IP),
  `details` mascarado (nulo vira `{}`). `acao` ou `tipoDaEntidade` nulo, vazio ou em branco: `IllegalArgumentException`, nada gravado.
  Participa da transação do chamador (como o outbox): desfazer a ação desfaz o registro (pergunta P3). O IP em claro não vai a
  coluna, a `details`, nem a log.
- `IpHmac`: chave = bytes UTF-8 do texto da variável (não base64), mensagem = bytes UTF-8 do IP como chegou, HMAC-SHA256, 32
  bytes. Chave nula, vazia, em branco ou com menos de 32 caracteres: `IllegalArgumentException`.
- Máscara de `details`: percorre mapas, listas e textos; todo texto passa por `Mascaramento.mascarar`; o valor de uma chave
  de nome sensível (`senha`, `password`, `token`, `authorization`, `conta`... as mesmas do `Mascaramento`) é mascarado inteiro
  mesmo sem `=` no texto; número e booleano ficam como são; o resultado tem de ser JSON válido (`jsonb`).
- Fiação: um bean `IpHmac` lê `fintrack.audit.ip-hmac-key`; chave ausente ou curta derruba a partida com mensagem que cita
  `FINTRACK_AUDIT_IP_HMAC_KEY`. O perfil `openapi` (`task api:export`, sem banco) não pode exigir nada disso (o
  `OpenApiSnapshotIT` guarda).
- Camadas: fica em `shared`, sem importar módulo de negócio (R4 do ArchUnit).

## Variáveis de segredo novas (para a lista do hook, no loop principal)

| Nome | Onde nasce | Quem lê |
|---|---|---|
| `POSTGRES_APP_PASSWORD` | `task up` (`.env`) | script de `docker/postgres/` (cria o papel) e `SPRING_DATASOURCE_PASSWORD` do `app` |
| `FINTRACK_AUDIT_IP_HMAC_KEY` | `task up` (`.env`) | `fintrack.audit.ip-hmac-key` da aplicação (variável de ambiente lida no servidor) |
| `SPRING_FLYWAY_PASSWORD` | compose, a partir de `${POSTGRES_PASSWORD}` | o Flyway da aplicação e o `task db:migrate` |

`POSTGRES_APP_PASSWORD` e `FINTRACK_AUDIT_IP_HMAC_KEY` entram em `.env.example` só como nome. Valores de teste da suíte
começam com `test`.

## Testes (prova · mata)

**`PapelDaAplicacaoIT`** (`task test:it`; Postgres criado pelo script real, Flyway com o dono; 11 casos):
- `deve_aceitar_insert_e_select_em_audit_log_quando_quem_grava_e_o_papel_da_aplicacao` · prova: a aplicação grava e lê a trilha ·
  mata: revogar tudo; papel sem `INSERT`.
- `deve_recusar_update_com_permissao_negada_…` e `deve_recusar_delete_com_permissao_negada_…` · prova: `UPDATE`/`DELETE` como
  `fintrack_app` falham com SQLSTATE **42501** e a linha continua intacta · mata: V2 sem o `REVOKE`; `GRANT ALL`; trigger no lugar do papel.
- `deve_recusar_truncate_com_permissao_negada_…` · prova: `TRUNCATE` também é negado · mata: revogar só `UPDATE`/`DELETE`
  (a trilha continuaria apagável). **Mutante aplicado numa implementação descartável e morto.**
- `deve_negar_update_delete_e_truncate_e_dar_insert_e_select_quando_se_consulta_o_catalogo` · prova: `has_table_privilege` vê também o que vem de PUBLIC · mata: privilégio herdado por PUBLIC.
- `deve_manter_update_e_delete_nas_outras_tabelas_…` · prova: `outbox_events` e `shedlock` aceitam INSERT/UPDATE/DELETE pela aplicação · mata: papel somente leitura; restrição larga demais.
- `deve_dar_dml_ao_papel_da_aplicacao_quando_o_dono_cria_uma_tabela_depois` · prova: tabela criada depois pelo dono já nasce com DML para `fintrack_app` · mata: script sem `ALTER DEFAULT PRIVILEGES` (cada migration teria de repetir GRANT, e uma esquecida derrubaria a aplicação).
- `deve_ser_um_papel_comum_que_nao_e_dono_nem_membro_do_dono_…` · prova: `LOGIN`, sem superusuário, `CREATEROLE`, `CREATEDB`, replicação, `BYPASSRLS`; não é membro do dono; o dono é dono de toda tabela · mata: `GRANT dono TO fintrack_app`; aplicação conectando com o dono.
- `deve_recusar_ddl_com_permissao_negada_…` · prova: `DROP`, `ALTER ... DISABLE TRIGGER` e `CREATE TABLE` negados (42501) · mata: papel dono do esquema.
- `deve_registrar_o_dono_e_nao_a_aplicacao_como_autor_das_migrations_…` · prova: `flyway_schema_history.installed_by` é só o dono · mata: Flyway rodando com a aplicação.
- `deve_rodar_o_script_de_novo_sem_erro_e_sem_perder_a_restricao_quando_o_volume_ja_existe` · prova: o script roda de novo (exit 0) e o papel segue com INSERT e sem UPDATE/DELETE · mata: `CREATE ROLE` sem guarda (volume antigo não recebe o papel).

**`IndicesERestricoesIT`** (4 casos novos sobre o Postgres do contexto, sem o papel): colunas e nulidades de `audit_log` na
ordem do ADR; `id` gerado sozinho; os dois índices do ADR; nenhuma FK de/para `audit_log` · mata: coluna a menos ou com
tipo/nulidade errado; índice esquecido; FK para `users` (a trilha tem de sobreviver à exclusão, B16). Prova também, por existir
no mesmo `latest`, que a V2 não falha quando o papel não existe.

**`TrilhaDeAuditoriaIT`** (`@IntegrationTest`, Postgres real, `TestClock`; 12 casos):
- `deve_gravar_ator_acao_entidade_e_instante_do_clock_…` · prova: `occurred_at` fica entre duas leituras do `TestClock` · mata: `now()` do banco ou do sistema (R9).
- `deve_gravar_o_correlation_id_do_mdc_…` e `deve_gravar_correlation_id_nulo_quando_nao_ha_…` · prova: o id do MDC chega à coluna; sem MDC, nulo, nada inventado · mata: id novo por chamada; coluna sempre vazia.
- `deve_gravar_o_ip_como_hmac_sha256_com_a_chave_do_ambiente_…` · prova: `ip_hash` = HMAC-SHA256(chave de teste, IP), 32 bytes, **diferente do SHA-256 puro** · mata: IP em claro; hash sem chave (refeito com a tabela na mão); chave fixa no código.
- `deve_gravar_hash_igual_para_o_mesmo_ip_e_diferente_para_outro_…` · prova: determinístico e sensível ao IP (dá para contar acessos do mesmo IP, não para ler o IP) · mata: sal aleatório por linha; hash constante.
- `deve_gravar_ip_hash_nulo_quando_o_evento_nao_traz_ip` · mata: hash de string vazia ou da palavra «null».
- `deve_manter_o_ip_fora_da_linha_inteira_e_do_log_…` · prova: `audit_log::text` (a linha inteira) e a saída capturada do log não contêm o IP · mata: IP em `details`, em outra coluna ou no log.
- `deve_mascarar_o_details_inteiro_e_manter_o_que_nao_e_sensivel_…` · prova: e-mail, CPF, cartão, `token=...`, valor da chave `senha`, `Authorization: Bearer`, tudo aninhado em mapa e em lista, não chega ao `jsonb`; texto comum, número (`jsonb_typeof = number`) e booleano ficam · mata: gravar `details` cru; mascarar só o texto e ignorar a chave; mascarar tudo (perder o dado útil); JSON inválido.
- `deve_gravar_objeto_vazio_quando_o_evento_nao_traz_detalhes` · mata: `details` nulo (coluna obrigatória).
- `deve_recusar_o_evento_sem_acao_ou_sem_tipo_de_entidade_…` · prova: `IllegalArgumentException` e nenhuma linha · mata: trilha com ação vazia.
- `deve_participar_da_transacao_de_quem_chama_…` · prova: `rollback` do chamador não deixa linha; `commit` deixa · mata: `REQUIRES_NEW` (decisão P3).
- `deve_expor_so_registrar_quando_a_porta_e_lida` · prova: o único método público da porta é `registrar` · mata: `remover`/`atualizar` na porta.

**`DoisPapeisNoContextoIT`** (contexto Spring completo; `datasource` no papel restrito, `spring.flyway.*` no dono; 4 casos):
`current_user` da aplicação é `fintrack_app`; o Flyway migrou com o dono e a V2 está aplicada; a porta grava pelo papel restrito;
`UPDATE` e `DELETE` pela conexão da própria aplicação falham com 42501 vindos do banco. · mata: aplicação no dono; Flyway no papel
restrito; `ddl-auto: validate` quebrando com o papel restrito; restrição só no código.

**`ChaveDoHmacAusenteIT`** (2 execuções): aplicação real sobe e falha na partida com a chave vazia ou curta, e a mensagem cita
`FINTRACK_AUDIT_IP_HMAC_KEY`. · mata: padrão silencioso (chave vazia = hash que qualquer um refaz). Os contêineres entram por
propriedade, não como bean (fechar o contexto os pararia para o resto da JVM; medido).

**`IpHmacTest`** (unidade, 7 métodos / 10 execuções, **vetores calculados fora do código de produção em Python**): IPv4 e IPv6
conhecidos, a chave muda o hash, o hash não contém o IP, 32 é aceito e 31 recusado, nulo/vazio/branco recusados · mata:
SHA-256 puro; chave ignorada; limite de comprimento errado (`<` por `<=`); algoritmo trocado.

**`DoisPapeisNoComposeTest`** (8 casos): pasta `./docker/postgres:/docker-entrypoint-initdb.d:ro` montada; `POSTGRES_APP_PASSWORD`,
`SPRING_FLYWAY_PASSWORD` e `FINTRACK_AUDIT_IP_HMAC_KEY` só por `${...}`; `app` no papel `fintrack_app` e Flyway no dono
(`POSTGRES_USER`, mesma base); `.env.example` com os dois nomes novos vazios; script com a senha só do ambiente, sem poder extra
e com sintaxe de shell válida; `task db:migrate` com `SPRING_FLYWAY_*` no `pom.xml` · mata: senha em literal; app no dono;
`db:migrate` quebrando silenciosamente na V3 (o papel da aplicação não cria tabela).

**`EsquemaDocumentadoTest`** (2 casos; o primeiro é guarda e passa hoje): `schema.yml` lista todos os `V*.sql` e a última versão;
descreve `audit_log` (colunas, tipos, nulidades, índices) e a restrição de `UPDATE`/`DELETE` na descrição · mata: migration
sem o artefato (o `artifact-reminder` só avisa).

**`PerfisDeConfiguracaoTest`** (6 execuções: 3 vermelhas, 3 guardas verdes): `fintrack.audit.ip-hmac-key` é exatamente
`${FINTRACK_AUDIT_IP_HMAC_KEY:}` nos três perfis; `spring.flyway.url` não existe em perfil nenhum · mata: chave com valor padrão
(literal); URL do Flyway fixa que desviaria todos os `*IT` do Testcontainers.

**`tests/taskfile/alvos-infra.sh`** (roda no `task test` por `ScriptsDeComposeTest`, com um `docker` de mentira e o Taskfile
copiado para um diretório temporário; o `.env` real nunca é tocado): `task up` sem `.env` gera as duas senhas novas (≥ 32
caracteres) e as antigas; com `.env` antigo acrescenta as novas e **não regrava** as velhas; não imprime nenhum valor; não troca a
senha numa segunda subida; `.env` fica em 600. **P2, três casos com o `docker` falso que registra as chamadas e responde `pg_roles`
conforme `PAPEL_EXISTE`:** (a) papel ausente: o `up` sobe o postgres sozinho com `--wait`, consulta `pg_roles`, aplica
`/docker-entrypoint-initdb.d/` por `exec` e só então sobe o compose inteiro (`--build`); (b) papel presente: consulta e não
reaplica, e sobe o compose; (c) nenhuma chamada contém `down`, `volume` ou `-v` · mata (a): `up` que não aplica o script em volume
antigo, que aplica depois de subir o app, ou que aplica sem esperar o postgres; mata (b): reaplicar às cegas ou sem consultar;
mata (c): volume apagado para «resolver» o papel · mata: `.env` antigo sem a variável (aplicação sem papel/chave); regravar senha que o
volume já usa (o papel criado deixaria de bater); segredo no log.

**`tests/smoke/smoke.sh`** (item 4b): o `app` está conectado como `fintrack_app`, esse papel não tem UPDATE/DELETE/TRUNCATE em
`audit_log` e o histórico do Flyway tem o dono como autor. Só roda no `task smoke`/CI (ver «Buraco declarado»).

## Vermelho medido

`task test` e `task test:it` no repositório: `testCompile` falha por três símbolos (`TrilhaDeAuditoria`, `EventoDeAuditoria`,
`IpHmac`). Para medir o resto, as três classes foram stubadas numa cópia fora do repositório (assinaturas, sem lógica):

- `task test` (cópia): vermelhos `IpHmacTest` 8, `DoisPapeisNoComposeTest` 8, `PerfisDeConfiguracaoTest` 3, `EsquemaDocumentadoTest` 1,
  `ScriptsDeComposeTest` 1 e `ScriptsNoAmbienteDeCiTest` 2 (o mesmo `alvos-infra.sh`); o resto da suíte verde.
- `task test:it` (cópia): 70 testes, 4 falhas e 19 erros, todos nas classes novas ou nos 4 casos novos de `IndicesERestricoesIT`;
  as 47 `*IT` antigas seguem verdes com o `Containers` e a anotação alterados. `PapelDaAplicacaoIT` e `DoisPapeisNoContextoIT`
  falham na criação de `DoisPapeis` com «docker/postgres/ sem o script de criação do papel da aplicação».
- Prova de que os testes são satisfazíveis e mordem: com uma implementação descartável (V2, script, compose, `task up`, porta e
  `schema.yml`, **só na cópia, não entregue**), `task test:it` ficou em 80/0 e `task test` verde; três mutantes na V2 (sem
  `REVOKE`; `REVOKE` sem `TRUNCATE`; `REVOKE` retirado) foram mortos por `PapelDaAplicacaoIT` e `DoisPapeisNoContextoIT`. Esse
  exercício achou e corrigiu dois defeitos meus: um teste de partida que fechava os contêineres singleton da JVM e uma máscara que
  gerava JSON inválido (o teste exige JSON válido).

## Perguntas ao Arthur (todas decididas no gate; texto original das opções)

- **P1. Nome fixo `fintrack_app`** para o papel (a V2 o cita). Alternativa: configurável por variável, com placeholder do Flyway
  na migration (a V2 deixa de ser texto fixo). Assumido: fixo.
- **P2. Volume antigo:** decidida no gate (ver «Decisões do gate»); o trecho do `up` agora tem teste.
- **P3. Transação.** `registrar` entra na transação do chamador (assumido, como o outbox): ação desfeita não deixa trilha. Para
  auditar tentativa que falha (login recusado, acesso negado) com o chamador desfazendo, precisaria de `REQUIRES_NEW` e o teste
  `deve_participar_da_transacao…` muda. Quem decide é o tech-lead/Arthur antes da M-0006.
- **P4. Chave do HMAC.** Mínimo de 32 caracteres, tratada como texto UTF-8 (não base64), sem rotação nesta ficha (trocar a chave
  quebra a comparação com hashes antigos; rotação seria ficha própria).
- **P5. `backend/pom.xml` e `README.md` em `arquivos:`** (só o bloco do `flyway-maven-plugin` e a seção «Configuração»): necessários
  para o `task db:migrate` não quebrar na V3 e para as variáveis novas não ficarem sem doc. Se preferir, o README sai e vira dívida.
- **P6. `ClockDeProducaoIT` editado** (um teste existente) só para receber a chave nova; sem ela passaria a falhar na partida.

## Decisões do gate (Arthur, 2026-12-20)

Ficha aprovada e as seis perguntas decididas como recomendadas:

- **P1.** Nome fixo `fintrack_app`; só a senha varia por ambiente.
- **P2.** O `task up` aplica o script de `docker/postgres/` por `docker compose exec` quando o papel não existe (volume antigo).
  Na ficha: ordem postgres sozinho, consulta a `pg_roles`, aplica, compose inteiro; com o papel presente não reaplica. Teste em
  `tests/taskfile/alvos-infra.sh` (três casos).
- **P3.** `registrar` participa da transação do chamador (REQUIRED). **Revisitar na M-0007** (auditoria de tentativa que falha).
- **P4.** Chave do HMAC com no mínimo 32 caracteres, texto UTF-8, sem rotação nesta ficha.
- **P5.** `backend/pom.xml` (só o bloco do `flyway-maven-plugin`) e `README.md` (só «Configuração») em `arquivos:`.
- **P6.** `ClockDeProducaoIT` editado só para receber a chave nova.

## Buraco declarado

- **`tests/smoke/smoke.sh` (item 4b) não foi executado**: depende do compose completo (`task smoke` constrói a imagem e sobe sete
  serviços) e o compose atual não tem os papéis. Só `bash -n` e a leitura do script. Será exercitado no `task smoke` do CI.
- **Mutação (PIT)**: `shared.audit` não está nos pacotes-alvo do PIT (`backend/pom.xml`) nem no filtro do `task mutation:diff`. O
  `IpHmacTest` tem vetores fixos e os limites do tamanho da chave e mataria os mutantes aritméticos; incluir o pacote é um ajuste
  de suíte que fica para o confronto/Arthur (muda `PomGatesTest`).
- **Chamadores**: sem chamador de produção nesta ficha, a trilha só é provada pela porta; o fluxo «ação de usuário gera linha com
  `correlationId` da requisição» é teste de quem chamar (M-0006 em diante). `correlationId` no header AMQP e no worker (B15) fica
  para a Fase 3.
- **`task db:check`/Squawk**: não existe Squawk neste repositório; `task db:check` só compara com `origin/main` (V2 é arquivo novo, passa).
- **Concorrência de gravação e volume** da trilha: nenhum teste (a tabela é append-only, sem lock próprio); fica para quando houver chamador real.

## Pronto quando

- [ ] `task test` verde: `IpHmacTest`, `DoisPapeisNoComposeTest`, `EsquemaDocumentadoTest`, `PerfisDeConfiguracaoTest`,
  `ScriptsDeComposeTest` e `ScriptsNoAmbienteDeCiTest` (estavam vermelhos em `expectativa_commit`)
- [ ] `task test:it` verde, com `PapelDaAplicacaoIT`, `TrilhaDeAuditoriaIT`, `DoisPapeisNoContextoIT`, `ChaveDoHmacAusenteIT` e os
  4 casos novos de `IndicesERestricoesIT`; as `*IT` antigas continuam verdes sem edição
- [ ] `task test:e2e`, `task api:check` (api.yml inalterado) e `task lint` verdes
- [ ] `task db:check` verde (V2 é arquivo novo; nenhum `V1` alterado)
- [ ] `task smoke` verde no CI (inclui o item 4b)
- [ ] `docs/artifacts/schema.yml` atualizado no mesmo commit (V2, `versao_do_esquema: 2`)
- [ ] `task confrontar -- M-0005` sem arquivo fora de `arquivos:`, e `git diff <expectativa_commit> -- backend/src/test tests` vazio
  no diff da implementação
- [ ] `.claude/hooks/config.json` com os três nomes da tabela de segredos (loop principal, `causa: M-0005 D`), com `task hooks:test`

## Confronto

**`task confrontar -- M-0005`** (mecânico, 2026-12-20):

```
== M-0005-trilha-de-auditoria-com-papel-restrito.md (em-execucao) desde 9207758 ==
  dentro do escopo: 15 arquivo(s)  (.env.example, README.md, Taskfile.yml, backend/pom.xml, 6 classes em shared/audit,
  application.yml, V2__trilha_de_auditoria.sql, docker-compose.yml, docker/postgres/10-papel-da-aplicacao.sh, schema.yml)
  → CONFORME (mecânico) — falta o veredito do qa-tester
```

**Suíte** (rodada pelo qa-tester, árvore de trabalho não commitada):

| Alvo | Resultado |
|---|---|
| `task test` | 348 testes, 0 falhas (inclui `IpHmacTest`, `DoisPapeisNoComposeTest`, `EsquemaDocumentadoTest`, `PerfisDeConfiguracaoTest`, `ScriptsDeComposeTest`, `ScriptsNoAmbienteDeCiTest`) |
| `task test:it` | 80 testes, 0 falhas (`PapelDaAplicacaoIT` 11, `TrilhaDeAuditoriaIT`, `DoisPapeisNoContextoIT` 4, `ChaveDoHmacAusenteIT`, 4 casos novos de `IndicesERestricoesIT`) |
| `task test:e2e` | 21 testes, 0 falhas |
| `task lint`, `task api:check`, `task db:check` | exit 0 |
| `task smoke` | não rodado (compose completo; fica para o CI, como declarado em «Buraco declarado») |

- `git diff 3c2bf39 -- backend/src/test tests` vazio: nenhum teste foi alterado nem apagado para passar.
- Os testes de `testes:` estavam vermelhos (não compilavam) em `3c2bf39` e agora estão verdes; nenhum outro ficou vermelho.

**Mutantes** (um de cada vez, `Edit` com caminho absoluto, `task test:it` completo; a ordem dos métodos é aleatória, semente = timestamp):

| # | Arquivo | Mutante | Resultado | sha256 antes / depois da restauração |
|---|---|---|---|---|
| 1 | `V2__trilha_de_auditoria.sql` | `revoke ...` vira `null;` (sem REVOKE) | **morto**, só por `PapelDaAplicacaoIT.deve_recusar_update_...` (1 falha em 80); DELETE, TRUNCATE e catálogo passaram | `763dcd56...b734fe0` / igual |
| 2 | `V2__trilha_de_auditoria.sql` | `revoke update, delete` (sem `truncate`) | **SOBREVIVEU**, 2 de 2 rodadas (sementes 261221002312 e outra), `exit 0`, 80/0 | `763dcd56...b734fe0` / igual |
| 3 | `V2__trilha_de_auditoria.sql` | bloco `do $$ ... revoke ... $$` inteiro retirado | **morto**, só por `DoisPapeisNoContextoIT.deve_recusar_update_e_delete_...` (semente 261221002148); `PapelDaAplicacaoIT` passou inteiro | `763dcd56...b734fe0` / igual |
| 4 | `docker/postgres/10-papel-da-aplicacao.sh` | `revoke` final vira `null;` (o stub visto no loop principal) | **morto** por `PapelDaAplicacaoIT.deve_rodar_o_script_de_novo_...`, `...deve_recusar_delete_...` e `DoisPapeisNoContextoIT.deve_recusar_update_e_delete_...` (3 falhas) | `c7648467...63d617` / igual |

No fim, `git status --short` é igual ao do início e nenhum mutante entrou em commit. (Nos mutantes 1 a 3 a restauração foi por `cp` de cópia exata da V2 ou por `sed` inverso, e o sha256 foi conferido igual.)

**Análise do achado dos mutantes 1 a 3.** O `deve_rodar_o_script_de_novo_sem_erro_...` reaplica o script no **mesmo** Postgres singleton (`DoisPapeis`), compartilhado por `PapelDaAplicacaoIT` e `DoisPapeisNoContextoIT`, e o script agora termina com `revoke update, delete, truncate on public.audit_log`. Depois que esse teste roda, o banco tem a restrição **vinda do script, não da V2**, e todo teste que roda depois dele não enxerga mais a V2. Como a ordem é aleatória (`MethodOrderer$Random`), a V2 só é provada pelos testes que caem antes da reaplicação: «sem REVOKE» e «REVOKE retirado» morreram porque algum teste caiu antes; «REVOKE sem TRUNCATE» sobreviveu porque só o teste de TRUNCATE e o de catálogo o veem, e nas duas rodadas vieram depois. A ficha prometia matar esse mutante («`REVOKE` sem `TRUNCATE`... mortos por `PapelDaAplicacaoIT` e `DoisPapeisNoContextoIT`»), medido numa implementação descartável sem o `revoke` final no script. Em produção a V2 é a única que revoga na ordem real (o `initdb.d` roda antes de a tabela existir), então uma regressão da V2 com TRUNCATE não seria pega de forma confiável.

**O diff contra O quê / Como / Pronto quando:**
- Faz o pedido: V2 com as colunas, os dois índices, sem FK e `revoke update, delete, truncate` guardado por `pg_roles`; script do papel idempotente (`create role` guardado, senha por `\getenv`, sem poder extra, `ALTER DEFAULT PRIVILEGES`); compose com a pasta montada, app em `fintrack_app`, Flyway no dono, tudo por `${...}`; `task up` completa o `.env` sem regravar, sobe o postgres sozinho, consulta `pg_roles`, aplica por `exec` só se ausente e nunca usa `down`/`-v`/`volume`; porta `TrilhaDeAuditoria` com só `registrar`, `EventoDeAuditoria`, `IpHmac` (HmacSHA256, chave UTF-8, mínimo 32).
- `registrar`: `occurred_at` do `Clock` injetado, `correlation_id` do MDC, `ip_hash` só do HMAC (o IP em claro não vai a coluna, a `details` nem a log; nenhuma chamada de log no pacote), `@Transactional` REQUIRED, `IllegalArgumentException` antes de gravar. O bean `IpHmac` troca a falha por `IllegalStateException` citando `FINTRACK_AUDIT_IP_HMAC_KEY`; a config é `@Profile("!openapi")`.
- Escopo: `pom.xml` só no bloco do `flyway-maven-plugin` (3 propriedades e o comentário); README só na seção «Configuração»; `application.yml` só ganha `fintrack.audit.ip-hmac-key: ${FINTRACK_AUDIT_IP_HMAC_KEY:}`; `spring.flyway.url` ausente; segredos só por `${...}`; `shared.audit` importa só `shared.web` (nenhum módulo de negócio).
- `schema.yml` com a V2, `audit_log` completo e `versao_do_esquema: 2` (artefato presente). `regras: [2, 7]` atendidas (Taskfile único; segredo só por variável).
- Mudança fora de `arquivos:` no diff: `.claude/hooks/config.json` (os três nomes da lista de segredos), prevista na ficha para o loop principal (`causa: M-0005 D`); conferir `task hooks:test` e o commit `fix(framework):`.
- Fica de fora, como declarado: `task smoke` (item 4b), PIT em `shared.audit`, chamadores, concorrência.

**Correção do stub feito no loop principal (registro).** Na primeira rodada de `task test:it`, `PapelDaAplicacaoIT` teve 2 falhas porque o bloco final do script `docker/postgres/10-papel-da-aplicacao.sh` era `null;` e reaplicar o script devolvia `UPDATE`/`DELETE` em `audit_log` (o `ALTER DEFAULT PRIVILEGES`/`GRANT ... ON ALL TABLES` do script regrava DML). O loop principal trocou por `revoke update, delete, truncate on public.audit_log from fintrack_app;`. **Causa proposta: `I`** (implementação incompleta, não erro da expectativa: o teste `deve_rodar_o_script_de_novo_...` já pedia exatamente isso). Evidência: o mutante 4 restaura o stub e é morto por 3 testes; com o `revoke` o `task test:it` fecha em 80/0. A correção está dentro de `arquivos:` (`docker/postgres/**`) e não toca teste.

- **Veredito (rodada 1, 2026-12-20): DIVERGE** (superado pelo reconfronto da rodada 2, abaixo)

**O que precisa mudar:**
1. **Mutante «V2 com `REVOKE` sem `TRUNCATE`» sobrevive** (2 de 2 rodadas, 80/0). A suíte não prova a V2 sozinha: o teste de reaplicação do script contamina o Postgres singleton com a restrição do script, e a ordem aleatória decide se algum teste ainda enxerga a V2. Correção do lado do `qa-tester` (teste, fora do escopo da implementação): dar ao caso de reaplicação um Postgres próprio (ou recriar o estado) para não contaminar o singleton, e/ou provar a V2 em um teste que recria o banco com o script **sem** o `revoke` final (ou que reconcede DML antes) e roda a V2. Não exige mudar a implementação, que está correta.
   - **Causa proposta: `E`** (erro da expectativa: lacuna de isolamento do teste; a ficha media o kill numa implementação descartável sem o `revoke` final no script, e a regra do script idempotente ensinou o contrário depois). Evidência: mutante 2 sobreviveu em duas sementes; mutantes 1 e 3 só morreram por teste que caiu antes do `deve_rodar_o_script_de_novo_...`.
2. Sem divergência de implementação: `git diff 3c2bf39 -- backend/src/test tests` vazio, tudo dentro de `arquivos:`, nenhuma exigência de «Pronto quando» vermelha além do `task smoke` (CI) e do `task hooks:test`, ainda por conferir no loop principal.

- **Causa (rodada 1):** `E` (item 1); o stub do script foi `I`, já corrigido.
- Commits: nenhum (a implementação segue não commitada na branch `m-0005`).

### Ajuste da expectativa (causa E, confirmada pelo Arthur em 2026-12-20)

**O que mudou no teste** (só `backend/src/test/java/com/fintrack/migration/PapelDaAplicacaoIT.java`; nada em produção, nada em `DoisPapeis`):

1. `deve_rodar_o_script_de_novo_sem_erro_...` passou a usar um **Postgres próprio** (Testcontainers, com a pasta `docker/postgres/` montada como o compose faz), em vez do singleton de `DoisPapeis`. Ele migra com o dono, reaplica o script e prova o mesmo de antes: exit 0, a mesma senha entra, INSERT sim, UPDATE e DELETE recusados com 42501. Motivo: o script termina com um `revoke` em `audit_log`; reaplicá-lo no singleton trocava a origem da restrição e escondia a V2 dos testes seguintes (ordem aleatória). Escolhi o contêiner próprio por ser a opção mais simples: não depende de ordem, não exige reconceder DML no singleton e não toca o apoio compartilhado.
2. **Teste novo** `deve_revogar_update_delete_e_truncate_pela_propria_v2_quando_o_papel_ja_os_recebeu_por_privilegio_padrao`, também em Postgres próprio e **sem reaplicar o script**. Achado ao medir: o script só concede `select, insert, update, delete`, nunca `TRUNCATE`; logo, no singleton o `TRUNCATE` já nasce negado e o mutante «V2 sem `truncate`» é invisível a qualquer teste que parta do script (a rodada «sobreviveu» de antes não era só de ordem: nem na melhor ordem ele morreria). O teste faz o dono conceder `all` por privilégio padrão **antes** da V2 (o cenário que o `revoke` da V2 existe para cobrir: papel com mais do que DML), migra, e exige `has_table_privilege` falso para UPDATE, DELETE e TRUNCATE e 42501 para os três comandos, com INSERT ainda funcionando. A V2 passa a ser provada sozinha, independente da ordem e do `revoke` do script.

**Mutantes** (um de cada vez, `Edit` com caminho absoluto, `task test:it` completo em 2 rodadas, sementes de timestamp; sha256 conferido após cada restauração):

| # | Arquivo | Mutante | Resultado (2 de 2 rodadas) | sha256 depois |
|---|---|---|---|---|
| 1 | `V2__trilha_de_auditoria.sql` | `revoke ...` vira `null;` | **morto** (sementes 261221003303 e 261221003342), 4 falhas: `PapelDaAplicacaoIT.deve_recusar_update_...`, `...deve_recusar_delete_...`, `...deve_negar_update_delete_e_truncate_...` (catálogo) e `DoisPapeisNoContextoIT.deve_recusar_update_e_delete_...`. Medido com o teste novo ainda ausente; o teste novo também morre neste mutante (ver 3) | igual a `763dcd56...b734fe0` |
| 2 | `V2__trilha_de_auditoria.sql` | `revoke update, delete` (sem `truncate`) | **morto** (sementes 261221003718 e 261221003804) por `PapelDaAplicacaoIT.deve_revogar_..._pela_propria_v2_...`, 1 falha em 81. Antes do teste novo: sobreviveu também em 2 rodadas (80/0, sementes 261221003432 e 261221003523), medido de novo nesta rodada | igual |
| 3 | `V2__trilha_de_auditoria.sql` | bloco `do $$ ... revoke ... $$` retirado | **morto** (sementes 261221003857 e 261221003942), 5 falhas, entre elas o teste novo, o de UPDATE, o de DELETE, o de catálogo e `DoisPapeisNoContextoIT` | igual |
| 4 | `docker/postgres/10-papel-da-aplicacao.sh` | `revoke` final vira `null;` | **morto** (sementes 261221004035 e 261221004122) por `PapelDaAplicacaoIT.deve_rodar_o_script_de_novo_...`, 1 falha em 81 | igual a `c7648467...63d617` |

Os mutantes 1 e 3 já não dependem de sorte de ordem: o teste novo os mata em qualquer ordem, em Postgres que ninguém mais toca. O mutante 4 deixou de ser morto também por `...deve_recusar_delete_...` e por `DoisPapeisNoContextoIT`, o que é esperado: o singleton não é mais reaplicado, então só o teste de reaplicação (agora dono do `revoke` do script) o vê.

**Suíte** (árvore não commitada): `task test` 348 testes, 0 falhas; `task test:it` 81 testes, 0 falhas (`PapelDaAplicacaoIT` 12); `task lint` exit 0. `task test:e2e` não foi rodado nesta rodada (nada do e2e mudou).

**Sem veredito novo e `status:` inalterado (`confrontada`):** o reconfronto é a próxima rodada de `/confrontar`. `git status --short` no fim: os mesmos arquivos do início, mais `PapelDaAplicacaoIT.java`; nenhum mutante restou.

### Reconfronto (rodada 2, 2026-12-20)

**`task confrontar -- M-0005`** (mecânico):

```
== M-0005-trilha-de-auditoria-com-papel-restrito.md (confrontada) desde 9207758 ==
  dentro do escopo: 15 arquivo(s)   (os mesmos 15 da rodada 1, todos ✓)
  → CONFORME (mecânico) — falta o veredito do qa-tester
```

**Suíte** (árvore não commitada):

| Alvo | Resultado |
|---|---|
| `task test` | 348 testes, 0 falhas |
| `task test:it` | 81 testes, 0 falhas (`PapelDaAplicacaoIT` 12) |
| `task test:e2e` | 21 testes, 0 falhas |
| `task lint`, `task api:check`, `task db:check` | exit 0 |
| `task smoke` | não rodado (compose completo; fica para o CI, como declarado em «Buraco declarado») |

**Diff dos testes contra a expectativa** (`git diff 3c2bf39 -- backend/src/test tests`): só `PapelDaAplicacaoIT.java`, o ajuste de causa `E` autorizado. Não enfraquece nada:
- `deve_rodar_o_script_de_novo_...` mantém todas as afirmações de antes (script `.sh` existe, exit 0 de cada script, a mesma senha entra, INSERT funciona, UPDATE e DELETE recusados com 42501) e agora roda num Postgres próprio, com o Flyway do dono e a pasta montada como no compose. O estado inicial é mais fiel (volume com V2 migrada, script reaplicado), não mais fraco. Perdeu-se só o uso do singleton, que era a causa da contaminação.
- O teste novo `deve_revogar_update_delete_e_truncate_pela_propria_v2_...` acrescenta prova (V2 sozinha, com o papel já tendo `ALL` por privilégio padrão; `has_table_privilege` falso para UPDATE, DELETE e TRUNCATE; 42501 para os três comandos; INSERT segue).
- Os outros 10 casos e as demais classes não mudaram (nenhuma outra linha no diff). Nenhum teste apagado, nenhuma asserção afrouxada.

**Mutantes** (um de cada vez, `Edit` com caminho absoluto, `task test:it` completo, 2 rodadas com sementes diferentes; produção restaurada pelo `Edit` inverso):

| # | Arquivo | Mutante | Resultado | sha256 depois |
|---|---|---|---|---|
| 2 | `V2__trilha_de_auditoria.sql` | `revoke update, delete` (sem `truncate`) | **morto** em 2 de 2 (sementes 261221004826 e 261221004915), 1 falha em 81: `PapelDaAplicacaoIT.deve_revogar_..._pela_propria_v2_...:254` («TRUNCATE em audit_log depois da V2») | `763dcd56...b734fe0` (igual) |
| 4 | `docker/postgres/10-papel-da-aplicacao.sh` | `revoke` final vira `null;` | **morto** em 2 de 2 (sementes 261221005010 e 261221005054), 1 falha em 81: `PapelDaAplicacaoIT.deve_rodar_o_script_de_novo_...:223` | `c7648467...63d617` (igual) |

Os mutantes 1 e 3 não foram refeitos: a rodada de ajuste já os mediu com o teste novo (mortos em 2 de 2), e o teste novo não depende de ordem. No fim, `git status --short` é o mesmo do início (nenhum mutante restou, nenhum entrou em commit).

**Análise contra O quê / Como / Pronto quando.** Nada mudou em produção desde a rodada 1 (sha256 da V2 e do script idênticos aos medidos lá). O diff continua dentro de `arquivos:` (15 arquivos), o contrato da porta, a V2, o script, o compose, o `task up` e o `schema.yml` seguem como na análise da rodada 1. A lacuna da rodada 1 (mutante «V2 sem `truncate`» sobrevivente, V2 escondida pelo `revoke` do script) está fechada: a V2 e o script agora são provados cada um por teste próprio, em Postgres isolado. Itens de «Pronto quando» ainda abertos, fora do que este confronto mede: `task smoke` no CI (item 4b) e `task hooks:test` / commit `fix(framework):` do `config.json` no loop principal. Continuam declarados e sem cobertura: `smoke.sh` 4b não executado, PIT em `shared.audit`, chamadores, concorrência.

- **Veredito (rodada 2, 2026-12-20): CONFORME**
- **Causa:** não se aplica (a divergência `E` da rodada 1 foi corrigida pelo ajuste da expectativa; o stub `I` já estava corrigido).
- Commits: `bb63eb0` (test(audit), ajuste da expectativa, causa `E`) e `02295ac` (feat(audit), implementação). `task hooks:test` 13/0 e `task check` verde no fechamento; o `fix(framework):` do `config.json` é `9207758`. Fechada em 2026-12-20.
