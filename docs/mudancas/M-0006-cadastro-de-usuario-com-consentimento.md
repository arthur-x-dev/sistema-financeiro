---
id: M-0006
titulo: Cadastrar usuário com consentimento de termos e de tratamento de dados (POST /api/v1/auth/register, V3 users e consents)
origem: docs/fases/fase-1.md, seção «M-0006»; decisões D1, D2 e D3 aprovadas pelo Arthur em 2026-12-20; ADR-0001 (seções 1 a 4); ADR-0002 (4.2, 4.3, B7, B9); ADR-0004 seção 4
status: fechada
expectativa_commit: cc49e38
ultimo_commit: eb2e7e0
arquivos:
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/java/com/fintrack/security/SecurityConfig.java
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/java/com/fintrack/shared/openapi/**
  - backend/src/main/resources/db/migration/V3__*.sql
  - backend/src/main/resources/application*.yml
  - backend/src/main/resources/messages*.properties
  - backend/pom.xml            # SÓ a dependência do BouncyCastle (bcprov-jdk18on), exigida pelo Argon2PasswordEncoder
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md   # SÓ o parágrafo «Estado» (descreve o api.yml sem rotas e o schema.yml só com a V1)
fora_do_escopo:
  - Rate limit do cadastro (a D2 o pede): é da M-0010. Até lá o cadastro NÃO tem limite de taxa; o que protege o ambiente de produção é o modo FIRST_USER_ONLY (o cadastro se fecha depois do primeiro). O risco de enumeração de e-mail (409) e o de CPU do Argon2 sem limite entram em docs/security.md, que é da M-0017 (a ficha de docs).
  - docs/security.md e README.md: M-0017 (docs-writer). Esta ficha não cria nenhum dos dois.
  - Login, JWT, refresh, logout e qualquer token: M-0007 em diante. A resposta do cadastro NÃO traz token nem cria sessão.
  - .env.example, docker-compose.yml, Taskfile.yml e tests/smoke/smoke.sh: o compose roda o perfil prod, logo FIRST_USER_ONLY por padrão. Quem precisa de OPEN no compose é o smoke «cadastro → login» da M-0007, que já tem esses arquivos em arquivos:. As duas variáveis novas (FINTRACK_SIGNUP_MODE e FINTRACK_CONSENT_POLICY_VERSION) vivem só no application*.yml, com padrão, e não são segredo (nada entra em .claude/hooks/config.json).
  - Verificação de e-mail (email_verified_at fica nula) e TOTP (totp_secret_enc é da v1.1 e NÃO entra na V3).
  - Auditoria de cadastro recusado (409, 403): a trilha participa da transação do chamador (decisão P3 da M-0005), então recusa não deixa linha. Revisitar na M-0007.
  - Outbox: UserRegistered é só um ApplicationEvent publicado depois do commit (pergunta P6). Não grava em outbox_events.
  - Consentimento BANK_SHARING, listar e revogar consentimentos: M-0013. O cadastro só aceita TERMS e DATA_PROCESSING.
  - Perfil do usuário, troca de senha, reset, exclusão LGPD, listagem admin: M-0011 a M-0016.
  - Mutação (PIT) e JaCoCo: nenhuma mudança de configuração. O gate PACKAGE de com.fintrack.auth* e o alvo com.fintrack.auth.* do PIT já existem; passam a morder porque auth deixa de ser vazio.
  - backend/src/test/**, tests/**: da suíte, não da implementação (a implementação não edita os testes desta ficha).
  - .claude/**: nada muda.
  - docs/adr/0002 linha 336 («MatrizDeAutorizacaoE2E com a matriz contendo só as rotas de infraestrutura»): é a tabela histórica de critérios da Fase 0, do tech-lead; não se edita.
testes:
  - backend/src/test/java/com/fintrack/auth/api/CadastroWebTest.java
  - backend/src/test/java/com/fintrack/users/infrastructure/Argon2PasswordHasherTest.java
  - backend/src/test/java/com/fintrack/users/application/port/in/ContratoDoCadastroTest.java
  - backend/src/test/java/com/fintrack/build/CadastroConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/shared/problem/ProblemasDeDominioWebTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/testsupport/ProblemaHttpTest.java
  - backend/src/test/java/com/fintrack/shared/openapi/ExemplosDeErroTest.java   # ajuste pós-confronto (502 → 503), decisão do Arthur em 2026-12-21
  - backend/src/test/java/com/fintrack/users/CadastroE2E.java
  - backend/src/test/java/com/fintrack/users/CadastroConcorrenteIT.java
  - backend/src/test/java/com/fintrack/users/PrimeiroUsuarioAdminIT.java
  - backend/src/test/java/com/fintrack/users/CadastroAbertoEmBancoVazioIT.java
  - backend/src/test/java/com/fintrack/users/CadastroComPapelRestritoIT.java
  - backend/src/test/java/com/fintrack/users/ConfiguracaoDeCadastroInvalidaIT.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/migration/ExtensaoCitextIT.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/exemplo/fundacaohttp/ControladorDeDominio.java
  - backend/src/test/java/com/fintrack/testsupport/Cadastros.java
  - backend/src/test/java/com/fintrack/testsupport/ProblemaHttp.java
  - backend/src/test/java/com/fintrack/testsupport/BancoProprio.java
  - backend/src/test/java/com/fintrack/testsupport/UserRegisteredCapturado.java
  - backend/src/test/java/com/fintrack/testsupport/EncontroNaTrilha.java
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
regras: [2, 5, 7]
---

## Particularidade

Esta expectativa não compila sozinha: os testes novos referenciam nove classes de produção que não existem (o contrato exato
está em «Contrato das classes»). `task test` e `task test:it` hoje param no `testCompile`; a compilação vermelha é o motivo certo
(a classe nasce na implementação). Para medir o resto do vermelho sem tocar na produção, a suíte foi rodada numa **cópia
descartável fora do repositório** com as nove classes só com assinatura (sem lógica): saída em «Vermelho medido». Também numa
cópia descartável, uma implementação completa mostrou que os testes são satisfazíveis e mordem (mutantes em «Prova de que os
testes mordem»). Nada disso foi entregue.

**Apoios de teste novos** (da suíte, em `backend/src/test/java/com/fintrack/testsupport/`): `Cadastros` (corpos e valores),
`ProblemaHttp` (o contrato de erro para quem fala HTTP, com `ProblemaHttpTest` que prova que ele morde), `BancoProprio` (banco novo
e vazio para um contexto Spring), `UserRegisteredCapturado` (ouvinte que também pergunta ao banco, por conexão própria, se o
usuário já era visível quando o evento chegou) e `EncontroNaTrilha` (alarga a janela da corrida do primeiro `ADMIN`; ver B9).

**Edições em testes existentes, com justificativa** (nenhum foi apagado):

- `MatrizDeAutorizacaoTest.deve_conter_so_rotas_de_infraestrutura_e_sem_duplicata_quando_e_a_fase_0` ficou **obsoleto**: afirmava
  «nenhuma rota em `/api/` e tudo `PUBLICO`», regra da Fase 0 que esta ficha desfaz de propósito (a matriz ganha a primeira rota
  de produto). Foi trocado por `deve_ter_linhas_sem_duplicata_e_so_o_cadastro_como_rota_de_produto_publica_quando_e_a_m_0006`, que
  mantém «sem linha repetida» e «a infraestrutura é pública» e passa a exigir que a única rota pública de `/api/` seja o cadastro.
- `MatrizDeAutorizacaoE2E.deve_servir_sem_token_as_rotas_publicas...` exigia 2xx/3xx de toda linha `PUBLICO`; um `POST` sem corpo
  não dá 2xx. Para linha de produto passa a exigir **400** (chega à validação, nunca 401/403); a infraestrutura segue 2xx/3xx.
  Caso novo: `deve_negar_por_padrao_o_que_nao_esta_na_matriz_mesmo_dentro_de_auth...` (o público é por método e rota, não por prefixo).
- `MatrizDeAutorizacao` ganhou a linha `POST /api/v1/auth/register PUBLICO`.
- `EsquemaDocumentadoTest`, `IndicesERestricoesIT`, `ProblemasDeDominioWebTest` e `exemplo/fundacaohttp/ControladorDeDominio`
  ganharam casos novos; nenhum caso antigo mudou.

## O quê

`POST /api/v1/auth/register`, pública, cria um usuário (`users`) e os consentimentos `TERMS` e `DATA_PROCESSING` (`consents`)
com a versão da política vinda de configuração, com a senha em Argon2id (m=19 MiB, t=2, p=1), publica `UserRegistered` depois do
commit e grava `USER_REGISTERED` na trilha de auditoria. Com `FINTRACK_SIGNUP_MODE=FIRST_USER_ONLY` (padrão de prod) o primeiro
cadastro vira `ADMIN` e o cadastro se fecha sozinho; com `OPEN` (padrão de dev e test) fica aberto e ninguém vira `ADMIN`. E-mail
já usado é 409 `conflict`.

## Por quê

- `docs/fases/fase-1.md` seção «M-0006» e decisões D1, D2 e D3 (aprovadas pelo Arthur em 2026-12-20); ADR-0001 §4 lista a rota
  como «público», §3 define `users` e `consents` (e `UNIQUE (email) WHERE deleted_at IS NULL`), §1 fixa o Argon2id.
- É o primeiro controller de produto: nascem a primeira linha `PUBLICO` da matriz de autorização (ADR-0002 4.2), o
  `OpenApiCompletudeIT` (B7), o esquema de erro do OpenAPI (ADR-0004 §4) e o gate PACKAGE do JaCoCo em `com.fintrack.auth*` passa a
  morder (`TODO.md`, «Dívidas conhecidas»).
- Hoje `docs/artifacts/api.yml` tem `paths: {}` e não existem `users` nem `consents` (V1 e V2 só têm infraestrutura e a trilha).

## Como

Dentro do ADR-0001 e das decisões D1 a D3; os pontos que a ficha fixou além disso estão em «Perguntas ao Arthur».

**Rota.** `POST /api/v1/auth/register`, `Content-Type: application/json`, resposta `application/json` com **201**. Corpo do pedido
(campo desconhecido é 400, ADR-0002 M5):

```json
{"email": "ana@exemplo.com", "password": "…", "displayName": "Ana", "consents": ["TERMS", "DATA_PROCESSING"]}
```

| Campo | Regra | Erro |
|---|---|---|
| `email` | obrigatório, formato de e-mail, até 254 caracteres, **sem** `strip` (espaço nas pontas é 400) | 400 `validation`, `errors[].field = email` |
| `password` | obrigatória, 12 a 128 caracteres, sem regra de composição | idem, `password` |
| `displayName` | obrigatório, não em branco, até 100 caracteres | idem, `displayName` |
| `consents` | obrigatório, **contém `TERMS` e `DATA_PROCESSING`**; valor fora do enum (inclusive `BANK_SHARING`) é 400 | idem, `consents` (ausente, vazio ou incompleto) |

Resposta 201: exatamente `{id, email, displayName, roles}`. `id` é UUID v7; `email` já normalizado (minúsculas, `Locale.ROOT`: a
suíte roda com `user.language=tr` e `toLowerCase()` sem locale grava `ı`); `roles` é `["USER"]`, ou `["USER","ADMIN"]` para o
primeiro usuário em `FIRST_USER_ONLY`. Nada de senha, hash ou token. `Cache-Control: no-store` e `X-Correlation-Id` (vêm da M-0004).
Ordem das recusas: corpo inválido (400) → cadastro fechado (403) → e-mail repetido (409).

**Modo do cadastro (D1).** `fintrack.signup.mode` = `${FINTRACK_SIGNUP_MODE:OPEN}` em `application.yml`, e
`${FINTRACK_SIGNUP_MODE:FIRST_USER_ONLY}` em `application-prod.yml`. Só os valores exatos `OPEN` e `FIRST_USER_ONLY`; qualquer outro
(inclusive vazio) derruba a partida com mensagem que cita `FINTRACK_SIGNUP_MODE` (um erro de digitação que caísse em «aberto»
escancararia a produção). Em `FIRST_USER_ONLY`: se existe **qualquer** linha em `users` (apagada de forma lógica ou não) o cadastro
responde 403 `forbidden`, **antes** do 409; o primeiro recebe `USER` e `ADMIN`; dois cadastros ao mesmo tempo com o banco vazio
resultam em um 201 e os demais 403 (a corrida é resolvida no banco: trava, índice ou isolamento, escolha do implementador; o teste
mede o resultado, não o mecanismo). **O 403 vem de uma exceção nova do kernel**, `AcessoProibidoException`, mapeada em
`ManipuladorDeProblemas` para 403 `forbidden`: a `AccessDeniedException` do Spring Security, para chamador anônimo (o caso aqui), o
advice a devolve ao filtro, que responde **401** (medido; ver P1).

**Versão da política (D3).** `fintrack.consent.policy-version` = `${FINTRACK_CONSENT_POLICY_VERSION:<padrão não vazio>}` nos três
perfis; versão em branco derruba a partida citando `FINTRACK_CONSENT_POLICY_VERSION`. Cada consentimento grava essa versão.

**E-mail repetido (D2).** 409 `conflict`, com o `title`/`detail` do catálogo, sem repetir o e-mail nem o id do dono no corpo.
A unicidade é do **índice** (`UNIQUE (email) WHERE deleted_at IS NULL` sobre `citext`), não de um `SELECT` antes: sob corrida a
violação de unicidade do banco tem de virar 409, nunca 500.

**V3** (`V3__*.sql`, número reservado em `docs/fases/fase-1.md`): `create extension if not exists citext`; `users` com as colunas do
ADR-0001 §3 (sem `totp_secret_enc`) e as comuns de «aud»+«sd»: `id uuid`, `email citext`, `password_hash text`, `display_name text`,
`roles text[]`, `status text`, `locale text`, `timezone text`, `email_verified_at timestamptz` nulo, `created_at`, `updated_at`
`timestamptz`, `created_by uuid` nulo, `version bigint`, `deleted_at timestamptz` nulo; PK em `id`; índice único parcial em
`(email) WHERE deleted_at IS NULL`; `CHECK` de `status` (`ACTIVE`, `LOCKED`, `PENDING_DELETION`) e de `roles` (pelo menos um, só
`USER` e `ADMIN`). `consents`: `id`, `user_id` (FK `ON DELETE RESTRICT` para `users`), `purpose` (`CHECK`: `TERMS`,
`DATA_PROCESSING`, `BANK_SHARING`), `policy_version`, `granted_at`, `revoked_at` nulo e as colunas de «aud» (`created_at`,
`updated_at`, `created_by` nulo, `version`), PK em `id`. **Nenhum `DEFAULT` é exigido** (os testes inserem todas as colunas
obrigatórias). **A V3 não faz `GRANT` nem `REVOKE`**: `users` e `consents` nascem com DML para `fintrack_app` pelo
`ALTER DEFAULT PRIVILEGES` do script (`docs/references/privilegios-do-postgres-em-teste.md`, regra 3); `TRUNCATE` ninguém tem.
Valores de um usuário novo: `status = ACTIVE`, `locale = pt-BR`, `timezone = America/Sao_Paulo`, `version = 0`, `created_by` nulo
(nulo é «sistema/integração», ADR-0001 §3), `created_at` = `updated_at` do `Clock` da aplicação. `granted_at` também do `Clock`.

**Auditoria.** Pela porta `TrilhaDeAuditoria` da M-0005, **na transação do cadastro**: ação `USER_REGISTERED`, `entity_type = user`,
`entity_id` e `actor_user_id` = id do usuário (o auto-cadastro é o próprio ator), `ip` = `remoteAddr` da conexão (nunca
`X-Forwarded-For`, que é do cliente; proxy é a Q2, M-0010), `details` sem e-mail, nome, senha ou hash. O `correlationId` é o do MDC.

**Evento.** `UserRegistered(userId, occurredAt)` é publicado como `ApplicationEvent` **depois do commit** e só quando o cadastro
vingou (recusa e rollback não publicam). Sem dado pessoal.

**Camadas** (R1 a R12 do ArchUnit já rodam sobre o código novo). `auth.api.CadastroController` fala só com
`users.application.port.in.RegisterUser` (R4); o hash fica atrás de `users.application.port.out.PasswordHasher`, com adaptador
`users.infrastructure.Argon2PasswordHasher`; `users` não depende de `auth`; `com.fintrack.security` não muda além do `permitAll`
de `POST /api/v1/auth/register` **só por método e rota** (nada de `/auth/**`).

**OpenAPI** (ADR-0004 §4, medido pelo `OpenApiCompletudeIT`): um **único** esquema de erro em `components.schemas`
(`application/problem+json`, `type` com `pattern: '^urn:fintrack:problem:[a-z]+(-[a-z]+)*$'` e **sem** `enum`; `title`, `status`,
`detail`, `instance`, `correlationId`, `errors[{field, message}]`), reutilizado por toda resposta ≥ 400. A operação do cadastro
documenta 201, 400, 403 e 409 (não 401, não 404, não 405/406/415/5xx), com exemplo do pedido, do sucesso e de cada erro; os limites
de `password`, `email` e `displayName` do documento são os da validação. `task api:export` regenera `api.yml`; o
`task api:check` passa a ter conteúdo.

**Perfil `openapi`** (`task api:export`, sem banco): o controller precisa de um `RegisterUser` mesmo sem `JdbcTemplate`; a
aplicação tem de continuar subindo nesse perfil (o `OpenApiSnapshotIT` e o `ApiExportFalhaCedoTest` guardam).

**Mensagens.** Texto ao usuário só por chave de `messages*.properties` nos dois bundles (B20). **Mensagem de falha de partida em
ASCII, sem acento** (o `SemMensagemSoltaTest` acusa literal acentuado em código de produção, inclusive em `IllegalStateException`;
foi o que o exercício da cópia descartável mostrou). Registros (`record`) com `List`/`Set` fazem cópia defensiva
(`List.copyOf`/`Set.copyOf`), porque o SpotBugs (`EI_EXPOSE_REP`) quebra o `task lint` (também medido).

**Argon2.** Os mesmos parâmetros do ADR-0001 em todos os perfis: `new Argon2PasswordEncoder(16, 32, 1, 19456, 2)`. Medido: cerca
de 80 a 100 ms por hash neste host; `task test` não passou de 49 s para mais (ver «Prova de que os testes mordem»), então **não há
perfil `test` mais barato**: o teste prova o parâmetro de produção. A calibração para ~250 ms do ADR-0001 é do host de produção e
fica para a Fase 5 (pergunta P5).

## Contrato das classes (o que os testes usam; nomes e assinaturas exatos)

```java
// com.fintrack.users.application.port.in
public enum ConsentPurpose { TERMS, DATA_PROCESSING }                       // BANK_SHARING entra na M-0013
public record RegisterUserCommand(String email, String password, String displayName,
                                  Set<ConsentPurpose> consents, String ip) {}  // toString() SEM a senha
public record RegisteredUser(UUID id, String email, String displayName, List<String> roles) {}
public interface RegisterUser { RegisteredUser register(RegisterUserCommand command); }

// com.fintrack.users.application.port.out
public interface PasswordHasher { String hash(CharSequence password); boolean matches(CharSequence password, String hash); }

// com.fintrack.users.infrastructure
public final class Argon2PasswordHasher implements PasswordHasher { public Argon2PasswordHasher(); }  // PHC argon2id v=19 m=19456,t=2,p=1

// com.fintrack.users.domain.event
public record UserRegistered(UUID userId, Instant occurredAt) {}               // só estes dois componentes

// com.fintrack.auth.api
public class CadastroController { /* POST /api/v1/auth/register; a fatia @WebMvcTest o nomeia */ }

// com.fintrack.shared.problem
public class AcessoProibidoException extends RuntimeException { public AcessoProibidoException(); }  // 403 forbidden, mesmo anônimo
```

`matches` devolve `false` (nunca lança) para hash que não é Argon2 (a M-0007 depende disso). A senha não aparece em `toString()`
do comando, nem em log, nem em resposta, nem em `audit_log`.

## Testes (prova · mata)

**`CadastroWebTest`** (`@WebMvcTest(CadastroController)` com a fundação e a segurança REAIS e `RegisterUser` dublado; 44 execuções;
roda no `task test` e é o que dá ao PIT e ao gate PACKAGE de `auth` um corpo sem Docker):
- `deve_responder_201_com_so_id_email_nome_e_papeis...` · prova: corpo exato de quatro campos, sem `password`/`hash`/`token`, sem a
  senha enviada · mata: devolver o comando inteiro; vazar o hash.
- `deve_mandar_cache_control_no_store_e_correlation_id...` · mata: resposta cacheável com dado de usuário (M6).
- `deve_passar_ao_caso_de_uso_exatamente_o_que_o_corpo_trouxe_e_o_ip_da_conexao...` · prova: comando com e-mail, senha, nome, as duas
  finalidades e o `remoteAddr`, **ignorando** `X-Forwarded-For` · mata: IP do cabeçalho do cliente (**mutante M7 morto**).
- `deve_responder_400_validation_no_campo_certo...` (17 corpos) e `deve_apontar_os_quatro_campos...` · prova: um erro no campo certo,
  caso de uso nunca chamado, senha não volta no erro · mata: validação ausente em um campo; mensagem no campo errado; limite
  `11`/`12` e `128`/`129`, `100`/`101` e `254`/`255` (o e-mail de 254 e o de 255 são bem formados: só o tamanho decide) (**M17 morto**);
  consentimento incompleto aceito (**M11 morto**).
- `deve_aceitar_o_cadastro_quando_o_valor_esta_exatamente_no_limite` (7 casos) · mata: `<` no lugar de `<=` nos limites; rejeitar
  `+` no e-mail; rejeitar finalidade repetida.
- `deve_responder_400_validation_e_nao_chamar_o_caso_de_uso_quando_o_corpo_traz_o_que_o_contrato_nao_tem` (8 casos) · prova:
  `roles`, `status`, `id`, `BANK_SHARING`, finalidade desconhecida, JSON malformado, corpo vazio e tipo errado são 400 · mata:
  escalada de privilégio por mass assignment; campo desconhecido ignorado em silêncio.
- `deve_responder_409...`, `deve_responder_403_forbidden...`, `deve_responder_500_internal...` · prova: o erro de cada exceção do
  caso de uso, sem repetir e-mail nem senha · mata: 403 virar 401 (a `AccessDeniedException` anônima), exceção de domínio virar 500.
- `deve_responder_415...`, `deve_responder_405...com_allow_post`, `deve_responder_401_unauthenticated_quando_um_get_sem_token...` ·
  mata: `permitAll` por prefixo `/auth/**` (**M10 morto**) ou sem método; rota pública que aceita outro verbo.
- o 201 de todos os casos felizes (**M16 morto**: 200 no lugar de 201, 12 casos vermelhos).

**`Argon2PasswordHasherTest`** (7; vetor fixo calculado fora do código de produção com o OpenSSL 3.5 e `openssl kdf ARGON2ID`):
PHC `argon2id v=19 m=19456,t=2,p=1` com sal de 16 e saída de 32 bytes, sem a senha, hashes diferentes para a mesma senha, confere a
certa e recusa a errada, **confere o hash de outra implementação**, `false` sem lançar para hash que não é Argon2 (inclusive BCrypt),
senha longa com acento sem truncar em 72 bytes · mata: parâmetros trocados (**M1 morto**), BCrypt, sal fixo, truncamento.

**`ContratoDoCadastroTest`** (4): só `TERMS` e `DATA_PROCESSING` no enum; senha fora do `toString()` do comando (**M13 morto**);
`UserRegistered` só com `userId` e `occurredAt`; `RegisteredUser` só com os quatro componentes · mata: senha em log por `toString`;
dado pessoal no evento.

**`CadastroConfiguracaoTest`** (6): `fintrack.signup.mode` é `${FINTRACK_SIGNUP_MODE:OPEN}` em dev e test e
`${FINTRACK_SIGNUP_MODE:FIRST_USER_ONLY}` em prod; a versão da política é `${FINTRACK_CONSENT_POLICY_VERSION:<não vazio>}` nos
três · mata: prod aberto por padrão; versão literal ou vazia.

**`EsquemaDocumentadoTest`** (+1): `schema.yml` descreve `users` (inclui `citext`, `text[]`, índice `unico` + `parcial`) e
`consents` (`referencia: users.id`) e lista a V3 · mata: migration sem o artefato. (O caso que já existia, «lista todas as
migrations e a última versão», volta a ser o guarda da V3.)

**`ProblemasDeDominioWebTest`** (+1): `AcessoProibidoException` é 403 `forbidden` com o corpo do catálogo · mata: exceção nova sem mapeamento (500).
**`MatrizDeAutorizacaoTest`** (1 trocado, ver «Particularidade»). **`ProblemaHttpTest`** (4): o apoio `ProblemaHttp` recusa tipo de
mídia, status, código, `instance`, correlação, `errors[]` ausente ou incompleto e vazamento.

**`CadastroE2E`** (`@E2ETest`, aplicação real, Postgres real, **cada resposta validada contra `docs/artifacts/api.yml`**; 23 execuções;
`OPEN`; política `test-politica-v7` injetada por propriedade):
- 201 com `{id, email, displayName, roles}`, UUID **v7**, sem segredo, `no-store`, `X-Correlation-Id` · mata: `UUID.randomUUID()` (**M20 morto**).
- `users`: e-mail, hash PHC `m=19456,t=2,p=1` que o `Argon2PasswordHasher` confere, sem a senha, `USER`, `ACTIVE`, `pt-BR`,
  `America/Sao_Paulo`, `created_by` nulo, `version 0`, `created_at`/`updated_at` entre duas leituras do `TestClock` · mata: `now()` do
  sistema (R9); hash fraco; status/locale/fuso errados.
- hashes diferentes para a mesma senha · mata: sal fixo.
- `consents`: dois (`TERMS`, `DATA_PROCESSING`), `policy_version` = **a da propriedade** (`test-politica-v7`), `granted_at` do `Clock`
  · mata: versão literal no código (**M4 morto**).
- e-mail em maiúsculas com `I` (`TEST-INES-…`) vira minúsculas **sem depender do locale** · mata: `toLowerCase()` sem `Locale.ROOT`
  (**M2 morto**, o único caso que a JVM em turco pega).
- 409 `conflict` para o mesmo e-mail e para o e-mail em maiúsculas (2 casos), sem repetir o e-mail nem o id do dono, **sem linha,
  auditoria nem evento a mais** · mata: 500 na violação de unicidade, índice sem `citext`, gravar antes de recusar.
- e-mail do usuário apagado de forma lógica pode se cadastrar de novo · mata: índice único sem `WHERE deleted_at IS NULL`.
- 400 `validation` com **nada gravado** (5 corpos) e 400 para `roles`/`status`/`id`/`emailVerifiedAt`/`version` no corpo (5) · mata:
  gravar e depois validar; mass assignment. (O pedido inválido sai por um cliente sem o filtro do contrato: o validador do
  OpenAPI o recusaria no próprio cliente; o que se mede é o servidor.)
- 415 com `Accept` · mata: aceitar `text/plain`.
- auditoria: uma linha `USER_REGISTERED`, `user`, ator = id, `correlation_id` enviado, `ip_hash` = HMAC do IP da conexão (127.0.0.1 ou
  `::1`) e **não** o do `X-Forwarded-For`, `audit_log::text` sem e-mail, nome, senha, hash nem IP em claro · mata: IP do cabeçalho
  (**M31 morto**: `ip` nulo), dado pessoal em `details` (**M12 morto**).
- `UserRegistered` uma vez, com o instante do `Clock`, **visível para outra conexão no momento da entrega** · mata: publicar antes do
  commit (**M3 morto**).
- log (`OutputCapture`): nem senha, nem `$argon2id`, nem e-mail em claro, no sucesso, no conflito e na validação · mata: log do comando.

**`CadastroConcorrenteIT`** (B9, `@Tag("concorrencia")`, 20 threads × 5 rodadas): mesmo e-mail em paralelo = **um** 201 e 19 vezes
409 (nunca 500), um usuário, dois consentimentos, uma linha de auditoria, um evento; 20 e-mails diferentes em paralelo = 20 vezes
201, todos só `USER` · mata: `SELECT` antes do `INSERT` sem tratar a violação (**M8 morto**); trava que serializa ou recusa o modo
aberto.

**`PrimeiroUsuarioAdminIT`** (`FIRST_USER_ONLY`, banco novo e vazio por `BancoProprio`): o primeiro é `USER`+`ADMIN` e o segundo é
403 `forbidden` sem gravar, auditar nem publicar; cadastro fechado + e-mail repetido é **403, não 409** (não serve de oráculo de
e-mails); fechado também quando o único usuário foi apagado de forma lógica; **corrida B9: 20 e-mails diferentes com o banco vazio
dão exatamente um 201 e 19 vezes 403, um só `ADMIN`**, 5 rodadas · mata: sem trava (**M5 morto**, ver o achado abaixo), contar só
`deleted_at IS NULL` (**M6 morto**), `AccessDeniedException` no lugar da exceção do kernel (**M21 morto**, daria 401), só `ADMIN`
sem `USER` (**M14 morto**).

**`CadastroAbertoEmBancoVazioIT`** (`OPEN`, banco novo e vazio): o primeiro e o segundo são só `USER`, nenhum `ADMIN` · mata: «o
primeiro vira `ADMIN`» fora do modo `FIRST_USER_ONLY` (**M15 morto**).

**`CadastroComPapelRestritoIT`** (os dois papéis da D5, aplicação como `fintrack_app`, Flyway como dono): o cadastro inteiro funciona
(usuário, consentimentos, trilha) pelo papel restrito; e-mail em outra caixa é 409 (o `citext` e o índice valem para `fintrack_app`);
`has_table_privilege` dá `SELECT/INSERT/UPDATE/DELETE` e **nega `TRUNCATE`** em `users` e `consents`; a V3 foi migrada pelo dono, as
tabelas são do dono e **o texto da V3 não tem `grant` nem `revoke`** · mata: V3 sem privilégio padrão (a aplicação não gravaria);
`GRANT ALL`/`TRUNCATE`; `citext` fora do alcance do papel. Só LÊ o Postgres singleton de `DoisPapeis` (regra 1 do documento de
privilégios).

**`ExtensaoCitextIT`**: o **risco da fase medido**: o dono do banco é um papel **comum** (`nosuperuser nocreaterole nocreatedb`,
dono de um banco novo) e o Flyway migra até a V3 com ele; o `citext` fica criado e compara sem olhar a caixa. **Resultado: passa**
(o `citext` é extensão «trusted» desde o Postgres 13; a imagem é a 16). No compose o dono é `POSTGRES_USER`, superusuário, então
produção não depende disso; o teste impede que a V3 ganhe, por descuido, uma exigência que um Postgres gerenciado recusaria.

**`ConfiguracaoDeCadastroInvalidaIT`** (8): a aplicação **não sobe** com `fintrack.signup.mode` vazio, `aberto`, `FIRST_USER` ou
`CLOSED`, nem com a versão da política em branco, e a mensagem cita `FINTRACK_SIGNUP_MODE` ou `FINTRACK_CONSENT_POLICY_VERSION`;
**controle**: sobe com `OPEN` e com `FIRST_USER_ONLY` (sem ele, «falhou» poderia ser outra coisa quebrada) · mata: modo
desconhecido caindo em «aberto»; versão vazia.

**`IndicesERestricoesIT`** (+7, Postgres do contexto sem o papel): colunas e nulidades de `users` (`citext`, `text[]`) e de `consents`,
PK; índice único parcial do e-mail; e-mail repetido em outra caixa é `23505`, **e volta a ser cadastrável depois do soft delete**, mais de uma
vez; `CHECK` de `status` e `roles` (`23514`); `CHECK` de `purpose` (`23514`) e FK de `user_id` (`23503`); `ON DELETE RESTRICT`
(`confdeltype = 'r'`, apagar usuário com consentimento é `23503`) · mata: índice sem o `WHERE` (**M9 morto**), `cascade` (**M24 morto**), `email`
como `text` (**M26 morto**), sem o `CHECK` de status (**M25 morto**).

**`OpenApiCompletudeIT`** (B7, 6 casos, varre o documento inteiro): o cadastro é só `post` e documenta 201, 400, 403 e 409; **um** esquema
de erro (`$ref`) em `application/problem+json` em toda resposta ≥ 400; `type` com `pattern` e sem `enum`, e `errors[{field,message}]`;
exemplo de pedido, de sucesso e de cada erro (o exemplo de erro tem `type` no padrão, `status` igual ao código e `errors[]` no de
`validation`); erros pela lógica da operação cruzados com a **matriz** (400 se tem entrada, 401 se não é `PUBLICO`, 403 se `ADMIN`, 404
se tem id; nunca 405/406/415); limites de `password` (12 e 128), `email` (254) e `displayName` (100), `required` e as quatro propriedades
do pedido e da resposta · mata: operação sem exemplo de erro; erro de protocolo repetido por operação; `enum` no `type` (que viraria
quebra no `oasdiff` a cada código novo); limite documentado diferente do validado.

**`MatrizDeAutorizacaoE2E`** (2 casos novos ou mudados, ver «Particularidade») e **`MatrizDeAutorizacaoTest`** (1 trocado).

## Vermelho medido

**No repositório** (`task test`, `task test:it` e `task test:e2e` param no `testCompile`; 63 erros de símbolo, todos das nove classes do contrato):

```
12 class RegisterUserCommand   10 variable ConsentPurpose   10 class UserRegistered   8 class AcessoProibidoException
 6 class RegisteredUser         6 class Argon2PasswordHasher  4 class RegisterUser     2 class PasswordHasher
 2 class ConsentPurpose         2 class CadastroController    4+2 package ...domain.event / ...port.out does not exist
```

**Cópia descartável fora do repositório, com as nove classes só com assinatura** (`ConsentPurpose` com as duas constantes, os
records e as interfaces, `Argon2PasswordHasher` com `hash` devolvendo `""` e `matches` falso, `CadastroController` vazio com
`@RestController`, `AcessoProibidoException` sem mapeamento; **sem** V3, sem rota, sem `permitAll`):

| Alvo | Resultado |
|---|---|
| `task test` | 415 testes, **57 falhas**: `CadastroWebTest` 43 de 44, `CadastroConfiguracaoTest` 6 de 6, `Argon2PasswordHasherTest` 5 de 7, `ProblemasDeDominioWebTest` 1, `EsquemaDocumentadoTest` 1, `ContratoDoCadastroTest` 1. O resto da suíte (348 antigos) segue verde. |
| `task test:it` | 114 testes, **31 vermelhos**: `IndicesERestricoesIT` 7, `ConfiguracaoDeCadastroInvalidaIT` 6 (os 2 casos de controle passam), `OpenApiCompletudeIT` 6, `PrimeiroUsuarioAdminIT` 4, `CadastroComPapelRestritoIT` 4, `CadastroConcorrenteIT` 2, `ExtensaoCitextIT` 1, `CadastroAbertoEmBancoVazioIT` 1. As 47+ `*IT` antigas seguem verdes (`ClockDeProducaoIT`, `TrilhaDeAuditoriaIT`, `PapelDaAplicacaoIT`... sem edição). |
| `task test:e2e` | 45 testes, **25 vermelhos**: `CadastroE2E` 23 de 23 (o validador do contrato não acha a rota no `api.yml` vazio; as tabelas não existem), `MatrizDeAutorizacaoE2E` 2 (a linha da matriz sem rota e o `POST` público sem 400). |

**Guardas que já passam hoje, por desenho** (e continuam passando): `CadastroWebTest.deve_responder_401_unauthenticated_quando_um_get...`
(a rota nega por padrão; é o que mata o `permitAll` por prefixo na implementação), `MatrizDeAutorizacaoTest` (a matriz é código de teste),
`MatrizDeAutorizacaoE2E.deve_negar_por_padrao...`, `ProblemaHttpTest` (4), os 2 controles de `ConfiguracaoDeCadastroInvalidaIT` e o caso
«lista todas as migrations e a última versão» de `EsquemaDocumentadoTest` (guarda da V3). `OpenApiCompletudeIT` tinha dois casos que
passavam no vazio (um laço sobre zero operações); ganharam `isNotEmpty()` e ficaram vermelhos.

O motivo do vermelho é o certo: rota inexistente (401 no lugar de 201/400), `api.yml` sem o caminho, tabela inexistente, exceção sem
mapeamento, hash vazio. Nenhum vermelho é de compilação na cópia, nenhum é de ambiente (Docker presente, as 8 classes de IT novas
sobem o contexto).

## Prova de que os testes mordem (implementação descartável, fora do repositório)

Uma implementação completa **fora do repositório** (cópia em `/tmp/.../scratchpad/green1`: V3, `RegisterUserService` com
`JdbcTemplate`, Argon2 do Spring Security + BouncyCastle 1.84, controller, `permitAll` por método e rota, exceção nova do kernel,
esquema de erro do OpenAPI, `schema.yml`, `api.yml` regenerado). **Não entregue.**

| Alvo na cópia | Resultado |
|---|---|
| `task test` | **415 testes, 0 falhas, 45 s e 55 s** em duas rodadas, a segunda com outra compilação ao lado (a linha de base do repositório é 348 testes em 49 s; o limite é 90 s). Argon2 de 19 MiB/t=2: cerca de 80 a 100 ms por hash. |
| `task test:it` | **114 testes, 0 falhas** (inclui B9, `ExtensaoCitextIT` e os dois papéis). |
| `task test:e2e` | **45 testes, 0 falhas**. |
| `task cover` (`verify`) | verde, **«All coverage checks have been met»**; `com.fintrack.auth.api`: 10 de 10 linhas e 4 de 4 ramos, ou seja, o gate PACKAGE de `com.fintrack.auth*` passou a morder com código de verdade (95/85). |
| `task mutation` | verde: **7 de 7 mutantes mortos** nos pacotes-alvo (limiar 70%), só com os `*Test` de unidade. |
| `task lint` | Checkstyle passou nos testes; o SpotBugs recusou a minha implementação descartável em 6 pontos (`EI_EXPOSE_REP` dos records com `List`/`Set`, e um `Statement` que pode vazar): é o que a nota «cópia defensiva» do Como pede ao implementador. |

**Mutantes** (um de cada vez, na cópia; o teste que deve matar roda sozinho; `sha256` do arquivo conferido igual depois de cada um):

| # | Onde | Mutante | Resultado · quem matou |
|---|---|---|---|
| M1 | `Argon2PasswordHasher` | iterações 2 → 1 | morto · `Argon2PasswordHasherTest` (PHC). O vetor do OpenSSL **não** o pega (a conferência lê os parâmetros do próprio hash); por isso o comentário do teste diz que o vetor prova interoperabilidade e o PHC prova os parâmetros. |
| M2 | serviço | `toLowerCase()` sem `Locale.ROOT` | morto · `CadastroE2E.deve_gravar_o_email_em_minusculas_sem_depender_do_locale...` |
| M3 | serviço | publicar o evento dentro da transação | morto · `CadastroE2E.deve_publicar_user_registered_uma_vez_e_so_depois_do_commit...` |
| M4 | serviço | versão da política literal `"v1"` | morto · `CadastroE2E.deve_gravar_os_dois_consentimentos_com_a_versao_da_configuracao...` |
| **M5** | serviço | **sem trava na corrida do primeiro `ADMIN`** | **SOBREVIVEU** na 1ª versão do teste (exit 0, 5 rodadas × 20 threads: a janela entre a conferência e o commit é de milissegundos). Achado meu. Corrigido com `EncontroNaTrilha` (a trilha, chamada dentro da transação, espera até 600 ms por uma segunda transação): **morto** · `PrimeiroUsuarioAdminIT.deve_gerar_um_unico_admin...` (também o M5b, sem a segunda conferência). Controle sem mutante: 4/4 verde, 32 s. |
| M6 | store | fechamento conta só `deleted_at IS NULL` | morto · `PrimeiroUsuarioAdminIT.deve_continuar_fechado_quando_o_unico_usuario_foi_apagado...` |
| M7 | controller | IP vindo de `X-Forwarded-For` | morto · `CadastroWebTest.deve_passar_ao_caso_de_uso_exatamente...` |
| M8 | serviço | violação de unicidade sem virar 409 | morto · `CadastroConcorrenteIT.deve_aceitar_um_so_cadastro...` (500 sob corrida) |
| M9 | V3 | índice único sem `WHERE deleted_at IS NULL` | morto · `IndicesERestricoesIT` (2 casos) |
| M10 | `SecurityConfig` | `permitAll` em `/api/v1/auth/**` | morto · `CadastroWebTest.deve_responder_401_unauthenticated_quando_um_get...` |
| M11 | validador | consentimentos: `containsAll` → `!isEmpty()` | morto · `CadastroWebTest` (2 casos) |
| M12 | serviço | nome no `details` da auditoria | morto · `CadastroE2E.deve_auditar_o_cadastro...` |
| M13 | comando | `toString()` com a senha | morto · `ContratoDoCadastroTest` |
| M14 | serviço | primeiro usuário só `ADMIN` | morto · `PrimeiroUsuarioAdminIT.deve_tornar_o_primeiro_cadastro_admin...` |
| M15 | serviço | primeiro vira `ADMIN` também em `OPEN` | morto · `CadastroAbertoEmBancoVazioIT` |
| M16 | controller | 200 no lugar de 201 | morto · `CadastroWebTest` (12 casos) |
| M17 | request | senha com mínimo 11 | morto · `CadastroWebTest` (limite 11/12) |
| M20 | serviço | `UUID.randomUUID()` no lugar do v7 | morto · `CadastroE2E.deve_responder_201...` |
| M21 | serviço | `AccessDeniedException` do Spring no lugar da exceção do kernel | morto · `PrimeiroUsuarioAdminIT` (4 casos; dá 401) |
| M24 | V3 | `ON DELETE CASCADE` | morto · `IndicesERestricoesIT.deve_ter_on_delete_restrict...` |
| M25 | V3 | sem o `CHECK` de `status` | morto · `IndicesERestricoesIT.deve_recusar_status_e_papeis...` |
| M26 | V3 | `email` como `text` | morto · `IndicesERestricoesIT` (2 casos) |
| M31 | controller | `ip` nulo | morto · `CadastroE2E.deve_auditar_o_cadastro...` |

**O que o exercício achou e já está nos testes ou na ficha:**
1. **A `AccessDeniedException` anônima vira 401, não 403** (o `ManipuladorDeProblemas` a devolve ao filtro quando não há usuário). Daí a
   exceção nova do kernel e o caso `ProblemasDeDominioWebTest`/`CadastroWebTest`/`PrimeiroUsuarioAdminIT`. Pergunta P1.
2. **O validador do contrato (`swagger-request-validator`) valida o PEDIDO também**: recusa e-mail com TLD `.test`, corpo inválido e campo
   desconhecido no próprio cliente. Os e-mails da suíte passaram a `@exemplo.com`; o pedido inválido sai por um cliente sem o filtro
   (o servidor é o que se mede).
3. **O mutante «sem trava» sobreviveu** (M5): sem alargar a janela, B9 não prova a trava. `EncontroNaTrilha`.
4. Um bug real da primeira versão da implementação descartável: a anotação de validação com `@Target(RECORD_COMPONENT)` só **não chegava ao
   campo** e 3 corpos de `consents` davam 500; o teste pegou. (Anotação de constraint em record precisa de `FIELD` e `PARAMETER` também.)
5. Defeitos **meus**, corrigidos: o ouvinte `UserRegisteredCapturado` pedia uma segunda conexão ao pool de 10 com 20 threads (travava);
   comparar `citext` e `timestamptz` pelo `JdbcTemplate` devolve `PGobject`/`Timestamp`, não `String`/`OffsetDateTime`; uma substituição
   em massa de `exemplo.test` por `exemplo.com` atingiu 4 testes de outras fichas (revertidos com `git checkout`, `git status` confere).
6. **O risco do `citext`**: medido, não suposto. Com dono comum (sem superusuário) a V3 migra (`ExtensaoCitextIT` verde na cópia).
   Outra armadilha medida: `Hibernate ddl-auto=validate` não é problema se o implementador usa `JdbcTemplate` (como a trilha); com
   `@Entity` o `citext` pede `@JdbcTypeCode`/`columnDefinition` e o contexto de todo `*IT` falharia na partida (o guarda é o contexto).

## Varredura do raio (antes do gate)

Comandos rodados na raiz do repositório e o que encontraram:

1. **Todo caminho que o Como e o Pronto quando citam está em `arquivos:`?** Conferido item a item: `auth/**`, `users/**`,
   `SecurityConfig.java`, `shared/problem/**` (a exceção nova e o mapeamento), `shared/openapi/**` (o esquema do erro, ADR-0004 §4),
   `V3__*.sql`, `application*.yml` (modo e versão da política), `messages*.properties` (a chave de `consents`), `pom.xml` (BouncyCastle),
   `api.yml`, `schema.yml`. **Ampliações em relação à fase** (pergunta P7): entram `shared/problem/**`, `shared/openapi/**` e
   `docs/artifacts/README.md`; `security/**` encolhe para `SecurityConfig.java` (nada mais do pacote muda).
2. **Quem importa o que muda** (`grep -rln "SecurityConfig\|MatrizDeAutorizacao\|artifacts/api.yml\|artifacts/schema.yml\|messages_pt_BR\|I18nCompletude\|PomGatesTest\|FintrackArchRules" backend/src/test .claude/hooks/config.json docs Taskfile.yml tests`):
   - `SecurityConfig`: só o `permitAll` de `POST /api/v1/auth/register`. Todo `@WebMvcTest` da fundação carrega o pacote `security` por
     `FundacaoHttpDoSlice`; todos seguem verdes na cópia (415 de 415).
   - `MatrizDeAutorizacao`, `MatrizDeAutorizacaoTest`, `MatrizDeAutorizacaoE2E`: editados por esta ficha (ver «Particularidade»).
   - `OpenApiSnapshotIT`: não editado; vermelho até o `api.yml` ser regenerado (`task api:export`), verde depois.
     `ApiExportFalhaCedoTest` usa um `paths: {}` de texto fixo (fixture), independente do `api.yml` real.
   - `ApiClientResolver`/`E2ETest`: **todo** pedido e resposta de `*E2E` é validado contra `api.yml`; por isso o arquivo é obrigatório e
     por isso o pedido inválido dos testes sai por um cliente sem contrato.
   - `schema.yml`: `EsquemaDocumentadoTest` (editado). `docs/artifacts/README.md` descreve «Na Fase 0 o api.yml só tem o cabeçalho… o
     schema.yml só descreve a V1»: entra em `arquivos:` (só o parágrafo «Estado»).
   - `messages*.properties`: `I18nCompletudeTest`/`I18nCompletude` exigem as mesmas chaves nos dois bundles e as 28 chaves dos 14
     códigos; **nenhum código novo** (usa `validation`, `forbidden`, `conflict`), logo `CODIGOS` não muda (14); a chave nova do
     consentimento (nome livre) precisa estar nos dois bundles.
   - `PomGatesTest`: o `pom.xml` só ganha uma dependência; os guardas de JaCoCo (95/85 em `com.fintrack.auth*`) e do PIT continuam
     verdes na cópia. `FintrackArchRulesTest` (R1 a R12) roda sobre o código novo: verde na cópia.
   - `.claude/hooks/config.json`: aparece pelo `artefatos` e pela lista de segredos; **não muda** (`FINTRACK_SIGNUP_MODE` e
     `FINTRACK_CONSENT_POLICY_VERSION` não são segredo).
   - Fixtures e factories: nova `Cadastros`; `JwtForge`, `TestClock`, `Containers`, `DoisPapeis`, `BancoDescartavel` sem mudança.
3. **O comportamento antigo** (`grep -rn -i "sem rota de produto\|só infraestrutura\|rotas de infraestrutura\|paths: {}\|nenhuma tabela de domínio"`):
   - `docs/artifacts/api.yml:5` `paths: {}` e `docs/artifacts/schema.yml:3` «nenhuma tabela de domínio ainda»: artefatos, mudam com a ficha
     (o comentário do cabeçalho do `schema.yml` vai a «V3»).
   - `docs/adr/0002` linha 336 (critério histórico da Fase 0) e `docs/fases/fase-1.md:128` (a nota da M-0024 «sem rota de produto, o
     snapshot não muda»): históricos, do tech-lead; não se editam.
   - `MatrizDeAutorizacao.java` (javadoc e linhas), `MatrizDeAutorizacaoTest` (caso obsoleto): editados, ver «Particularidade».
   - `grep -rn "auth/register\|signup\|\"users\"\|consents"` fora dos testes novos: só o ADR-0001 (§3 e §4) e `fase-1.md`; nenhum doc,
     script, smoke ou workflow descreve o cadastro hoje. `README.md` e `docs/security.md` não falam do cadastro (a M-0017 os escreve).
   - Contagens: `MatrizDeAutorizacao.LINHAS` passa de 4 para 5 linhas; `I18nCompletude.CODIGOS` fica em 14; migrations 2 → 3
     (`versao_do_esquema: 3`).

## Perguntas ao Arthur

Todas com a minha recomendação; o texto «assumido» é o que os testes já fixam.

- **P1. Cadastro fechado responde 403 `forbidden`, por uma exceção nova do kernel.** A D1 diz «o cadastro se fecha sozinho» e não diz o
  status. Medido: a `AccessDeniedException` do Spring, lançada por chamador anônimo, vira **401** (o advice a devolve ao filtro).
  Assumido: 403 `forbidden` (código do catálogo, sem código novo) por `AcessoProibidoException` em `shared.problem` + mapeamento no
  `ManipuladorDeProblemas` (por isso `shared/problem/**` entra em `arquivos:`). Alternativas: 404 `not-found` (esconde a rota, mas ela
  está no OpenAPI) ou 409. **Recomendo 403.**
- **P2. O primeiro usuário recebe `USER` e `ADMIN`** (não só `ADMIN`). Assumido: os dois, para que as rotas de nível `USER` (M-0007 em
  diante) continuem valendo para ele sem hierarquia de papéis. **Recomendo os dois.**
- **P3. «Fechado» conta toda linha de `users`, inclusive apagada de forma lógica.** Assumido e testado. Efeito: a exclusão LGPD do
  único administrador (30 dias de carência, M-0015) não reabre o primeiro `ADMIN`. Contrapartida: o expurgo definitivo da última linha
  reabriria; a M-0015 deve declarar isso. **Recomendo contar tudo.**
- **P4. Regras dos campos.** Assumido: senha de 12 a 128 caracteres, sem regra de composição (NIST SP 800-63B); nome de 1 a 100, não em
  branco; e-mail até 254, **sem `strip`** (espaço nas pontas é 400), guardado em minúsculas com `Locale.ROOT`; `consents` tem de conter
  `TERMS` e `DATA_PROCESSING`, e só esses dois valores existem no enum (`BANK_SHARING` no cadastro é 400, entra na M-0013); o padrão da
  versão da política em `application.yml` é livre (sugiro `v1`). **Recomendo.**
- **P5. Argon2 com os mesmos parâmetros em todos os perfis** (m=19 MiB, t=2, p=1), **sem perfil `test` mais barato.** Medido: cerca de
  80 a 100 ms por hash; `task test` ficou em 45 a 55 s na cópia (linha de base 49 s, limite 90 s). Os parâmetros «mínimos permitidos pelo
  OWASP» de menor custo têm produto memória×tempo parecido, então o perfil barato não economizaria nada e o teste deixaria de provar o
  parâmetro de produção. A calibração para ~250 ms do ADR-0001 é do host de produção e fica para a Fase 5. **Recomendo assim.**
- **P6. `UserRegistered` é só um `ApplicationEvent` publicado depois do commit, sem passar pelo `outbox_events`.** Não há consumidor nem
  relay hoje; o outbox entra quando o primeiro consumidor precisar sobreviver a uma queda (e-mail de boas-vindas, Fase 4). O evento não
  leva dado pessoal (`userId`, `occurredAt`). **Recomendo.**
- **P7. Escopo em relação à fase.** Entram em `arquivos:`: `shared/problem/**` (P1), `shared/openapi/**` (o esquema único do erro do
  ADR-0004 §4 não cabe em `auth.api`: é de toda rota futura) e `docs/artifacts/README.md` (o parágrafo «Estado» ficaria falso);
  `security/**` encolhe para `SecurityConfig.java`. **Recomendo aprovar.**
- **P8. Rate limit do cadastro e `docs/security.md` ficam fora** (M-0010 e M-0017). A D2 pede os dois; entre a M-0006 e a M-0010 o cadastro
  em `OPEN` não tem limite (CPU do Argon2 e oráculo de e-mails por 409). Em prod o modo é `FIRST_USER_ONLY`, que se fecha sozinho depois
  do primeiro. **Recomendo aceitar e deixar registrado**, ou, se preferir, a M-0010 antes da exposição de qualquer ambiente em `OPEN`.
- **P9. O 409 usa o texto genérico do catálogo** («O recurso foi alterado por outra operação ou está em um estado que não permite esta
  ação»): não fala de e-mail, não o repete. Um `detail` próprio para «e-mail já cadastrado» mudaria o significado do `conflict` (regra
  C5 do ADR-0004: ADR novo). **Recomendo aceitar o texto do catálogo agora.**
- **P10. O compose roda o perfil `prod`, logo `FIRST_USER_ONLY`.** Esta ficha não toca `docker-compose.yml`, `.env.example` nem
  `Taskfile.yml`. O `task smoke` «cadastro → login» da M-0007 vai precisar de `OPEN` (ou de volume limpo a cada rodada); a M-0007 já
  tem os dois arquivos em `arquivos:`. **Recomendo adiar para a M-0007 e a ficha dela carregar isto.**

## Decisões do gate (Arthur, 2026-12-20)

Ficha aprovada e as dez perguntas decididas como recomendadas:

- **P1.** Cadastro fechado responde 403 `forbidden`, por `AcessoProibidoException` no kernel (`shared/problem`).
- **P2.** O primeiro usuário recebe `USER` e `ADMIN`.
- **P3.** «Fechado» conta toda linha de `users`, inclusive a apagada logicamente.
- **P4.** Senha de 12 a 128 caracteres sem regra de composição; nome até 100; e-mail até 254, sem `strip`, em
  minúsculas; `consents` exige exatamente `TERMS` e `DATA_PROCESSING`.
- **P5.** Os mesmos parâmetros do Argon2 em todos os perfis; a calibração de 250 ms fica para a Fase 5.
- **P6.** `UserRegistered` só como `ApplicationEvent` depois do commit, sem outbox.
- **P7.** A ampliação de `arquivos:` em relação à fase está aprovada.
- **P8.** Risco aceito e registrado: entre a M-0006 e a M-0010, o modo `OPEN` não tem rate limit; em `prod` vale
  `FIRST_USER_ONLY`.
- **P9.** O 409 usa o texto genérico do catálogo (mudar exigiria ADR, regra C5 do ADR-0004).
- **P10.** O modo `OPEN` no compose para o smoke fica para a ficha da M-0007.

## Buraco declarado

- **`task smoke` não cobre o cadastro** (o smoke «cadastro → login» é da M-0007); o cadastro pelo compose real (`prod`, `FIRST_USER_ONLY`,
  Postgres com os dois papéis) só é provado pelo `CadastroComPapelRestritoIT`, que sobe a aplicação com `fintrack_app`.
- **Rate limit e `docs/security.md`**: M-0010 e M-0017 (P8). Nenhum teste de limite aqui.
- **`RegisterUserService` sem teste de unidade com portas dublês**: nenhum `*IT` mocka repositório (ADR-0002 P3), e `users` não está no alvo
  do PIT nem do gate 95/85; o serviço é provado por `CadastroE2E`, `CadastroConcorrenteIT` e `PrimeiroUsuarioAdminIT` contra o Postgres
  real, e pelos mutantes da tabela. Se o Arthur quiser `users.application` no PIT, é ficha de configuração (`PomGatesTest`).
- **Corrida B9: mede o resultado, não o mecanismo.** `EncontroNaTrilha` alarga a janela até a trilha de auditoria; um mecanismo que
  serialize **antes** dela (trava, `INSERT ... WHERE NOT EXISTS`, serializável) passa, e é o que se quer. Um mecanismo que deixasse duas
  transações passarem e as desfizesse só no commit também passaria, desde que o resultado seja um 201 só.
- **`UserRegistered` em rollback**: não há como provocar rollback depois do `INSERT` por HTTP; está provado «publicado só depois do
  commit» e «nenhum evento nas recusas», não «nenhum evento quando o commit falha».
- **E-mail internacionalizado (IDN), senha com caracteres fora do BMP e limite de senha em bytes**: limites contados em caracteres; sem teste.
- **Tempo de resposta do 409 contra o 201** (enumeração por tempo): não medido (ADR-0002 4.2: tempo não é medido).
- **IP atrás de proxy**: só `remoteAddr` (Q2, M-0010).
- **`consents` sem `UNIQUE (user_id, purpose)` ativo**: o ADR-0001 não lista; a M-0013 (conceder e revogar) decide.
- **Hibernate `validate` com `citext`**: não há teste específico de entidade JPA; se a implementação usar `@Entity`, o guarda é o contexto
  de todo `*IT` (a partida falharia).
- **Dado de teste nunca limpo**: os `*IT` dividem o Postgres singleton e usam e-mail único por teste; só `PrimeiroUsuarioAdminIT` e
  `CadastroAbertoEmBancoVazioIT` precisam de banco vazio, e usam banco próprio (`BancoProprio`).

## Pronto quando

- [ ] `task test` verde, em **no máximo 90 s** (hoje 49 s; a cópia ficou em 45 a 55 s): `CadastroWebTest`, `Argon2PasswordHasherTest`,
  `ContratoDoCadastroTest`, `CadastroConfiguracaoTest`, `EsquemaDocumentadoTest`, `ProblemasDeDominioWebTest` e `MatrizDeAutorizacaoTest`
  (estavam vermelhos ou não compilavam em `expectativa_commit`)
- [ ] `task test:it` verde: `IndicesERestricoesIT`, `ExtensaoCitextIT`, `OpenApiCompletudeIT`, `CadastroConcorrenteIT`,
  `PrimeiroUsuarioAdminIT`, `CadastroAbertoEmBancoVazioIT`, `CadastroComPapelRestritoIT` e `ConfiguracaoDeCadastroInvalidaIT`; as `*IT`
  antigas continuam verdes sem edição
- [ ] `task test:e2e` verde: `CadastroE2E` e `MatrizDeAutorizacaoE2E`
- [ ] `task api:export` regenera `docs/artifacts/api.yml` (com o cadastro e o esquema de erro) e `task api:check` fica verde
  (`OpenApiSnapshotIT` e `oasdiff`: acrescentar caminho não é quebra)
- [ ] `task lint` verde (inclui SpotBugs: cópia defensiva nos records com `List`/`Set`)
- [ ] `task db:check` verde (V3 é arquivo novo; V1 e V2 intactas)
- [ ] `task cover` verde: o gate PACKAGE de `com.fintrack.auth*` (95% de linhas, 85% de ramos) passa **com classes dentro do pacote**
  (o relatório lista `com.fintrack.auth.api`), e o geral continua em 85/75
- [ ] `task mutation` verde: ≥ 70% de mutantes mortos em `com.fintrack.auth` (na cópia: 7 de 7)
- [ ] `docs/artifacts/schema.yml` atualizado no mesmo commit (V3, `versao_do_esquema: 3`, `users` e `consents`) e o parágrafo «Estado» de `docs/artifacts/README.md`
- [ ] `task smoke` verde no CI (o compose sobe com `SPRING_PROFILES_ACTIVE=prod`, ou seja, `FIRST_USER_ONLY` e a V3 migrada pelo dono)
- [ ] `task confrontar -- M-0006` sem arquivo fora de `arquivos:`, e `git diff <expectativa_commit> -- backend/src/test tests` vazio no diff
  da implementação

## Confronto
_Preenchido pelo `qa-tester` (2026-12-21), depois do diff, com a implementação ainda não commitada na árvore de trabalho._

- `task confrontar -- M-0006`: **CONFORME (mecânico)**. Relatório colado do loop principal: `dentro do escopo: 32 arquivo(s)`, todos ✓
  (`pom.xml`, `auth/api/*` (5), `SecurityConfig`, `shared/openapi/{OpenApiConfig,Problema}`,
  `shared/problem/{AcessoProibidoException,ManipuladorDeProblemas}`, `users/**` (13), `application{,-prod}.yml`,
  `V3__usuarios_e_consentimentos.sql`, `messages*.properties`, `docs/artifacts/{README.md,api.yml,schema.yml}`). Conferi por conta
  própria: `git diff cc49e38 -- backend/src/test tests` vazio (0 linhas); `git diff cc49e38 -- .claude Taskfile.yml docker-compose.yml
  .env.example` vazio.

- **Suíte** (rodada por mim, na árvore de trabalho, antes dos mutantes):

  | Alvo | Resultado |
  |---|---|
  | `task test` | **415 testes, 0 falhas**, 52 s (limite 90 s). Uma segunda rodada, no fim, logo depois de uma recompilação total causada pelos mutantes: 415/0 em **1 min 25 s** (ver «Margem do tempo» abaixo). |
  | `task test:it` | **114 testes, 0 falhas**, 1 min 51 s |
  | `task test:e2e` | **45 testes, 0 falhas**, 52 s |
  | `task lint` | verde (Checkstyle 0 violações, SpotBugs 0 bugs) |
  | `task api:check` | verde (`OpenApiSnapshotIT` 2/2; `oasdiff`: «No breaking changes to report») |
  | `task db:check` | verde (só migrations novas em relação a `origin/main`) |
  | `task cover` | verde, «All coverage checks have been met» (159 testes de unidade+IT+E2E mesclados; 45 classes) |
  | `task mutation` | verde: **10 mutantes, 9 mortos (90%)**, limiar 70%; `com.fintrack.auth.api`. O sobrevivente: `ConsentimentosObrigatoriosValidator.isValid`, o `return true` do ramo `consentimentos == null` trocado por `false` (o `@NotNull` do campo já devolve o 400 no mesmo campo, então o ramo é redundante por desenho; não é buraco de regra) |

  Os testes de `testes:` que estavam vermelhos (não compilavam) em `cc49e38` estão **todos verdes**: `CadastroWebTest` (44),
  `Argon2PasswordHasherTest` (7), `ContratoDoCadastroTest`, `CadastroConfiguracaoTest`, `EsquemaDocumentadoTest`,
  `ProblemasDeDominioWebTest`, `MatrizDeAutorizacaoTest`, os 8 `*IT` novos (`ConfiguracaoDeCadastroInvalidaIT` 8/8, `CadastroConcorrenteIT`
  2/2, `PrimeiroUsuarioAdminIT` 4/4...) e `CadastroE2E` (23) e `MatrizDeAutorizacaoE2E`. Nenhum outro teste ficou vermelho (as `*IT` antigas
  seguem verdes sem edição). **Nenhum teste foi alterado** desde `cc49e38`.

- **Mutantes na implementação real** (licença «No confronto» do `qa-tester.md`; um de cada vez, só em arquivo de `arquivos:`; o teste
  que devia matar rodou por `task test:filtro -- <Classe>`, que também roda `*IT`/`*E2E` por `-Dtest`; `sha256sum` conferido por
  `sha256sum -c` contra a linha de base tirada antes do primeiro mutante: **igual depois de cada restauração**, com o incidente
  declarado abaixo). Os de concorrência morreram em **2 rodadas**.

  | # | Arquivo | Mutante | Resultado · quem matou |
  |---|---|---|---|
  | M5 | `RegisterUserService` | sem `travarCadastro()` (trava da corrida do primeiro `ADMIN`) | **morto** em 2 de 2 rodadas · `PrimeiroUsuarioAdminIT.deve_gerar_um_unico_admin...` («rodada 1: exatamente um 201») |
  | M6 | `UserStoreJdbc` | `existeAlgumUsuario` só conta `deleted_at is null` | morto · `PrimeiroUsuarioAdminIT.deve_continuar_fechado_quando_o_unico_usuario_foi_apagado...` |
  | M8 | `UserStoreJdbc` | `DuplicateKeyException` relançada (não vira 409) | **morto** em 2 de 2 rodadas · `CadastroConcorrenteIT.deve_aceitar_um_so_cadastro...` (19 vezes 500) |
  | M14 | `RegisterUserService` | primeiro usuário só `ADMIN` | morto · `PrimeiroUsuarioAdminIT.deve_tornar_o_primeiro_cadastro_admin...` |
  | M15 | `RegisterUserService` | primeiro vira `ADMIN` também em `OPEN` | morto · `CadastroAbertoEmBancoVazioIT` |
  | M21 | `RegisterUserService` | `AccessDeniedException` do Spring no lugar da exceção do kernel | morto · `PrimeiroUsuarioAdminIT` (4 de 4, dá 401) |
  | M3 | `RegisterUserService` | evento publicado dentro da transação (antes do commit) | morto · `CadastroE2E.deve_publicar_user_registered_uma_vez_e_so_depois_do_commit...` |
  | M2 | `RegisterUserService` | `toLowerCase()` sem `Locale.ROOT` | morto · `CadastroE2E.deve_gravar_o_email_em_minusculas_sem_depender_do_locale...` |
  | M4 | `RegisterUserService` | versão da política literal `"v1"` | morto · `CadastroE2E.deve_gravar_os_dois_consentimentos_com_a_versao_da_configuracao...` |
  | M12 | `RegisterUserService` | nome no `details` da auditoria | morto · `CadastroE2E.deve_auditar_o_cadastro...` |
  | M20 | `RegisterUserService` | `UUID.randomUUID()` no lugar do v7 | morto · `CadastroE2E.deve_responder_201...` («UUID v7») |
  | extra A | `RegisterUserService` | só o primeiro consentimento é gravado | morto · `CadastroE2E.deve_gravar_os_dois_consentimentos...` |
  | extra B | `RegisterUserService` | sem a linha da trilha de auditoria | morto · `CadastroE2E.deve_auditar_o_cadastro...` |
  | M1 | `Argon2PasswordHasher` | iterações 2 → 1 | morto · `Argon2PasswordHasherTest.deve_gerar_argon2id_com_os_parametros_do_adr...` (PHC) |
  | M7 | `CadastroController` | IP vindo de `X-Forwarded-For` | morto · `CadastroWebTest.deve_passar_ao_caso_de_uso_exatamente...` |
  | M16 | `CadastroController` | 200 no lugar de 201 | morto · `CadastroWebTest` (12 falhas) |
  | M31 | `CadastroController` | `ip` nulo | morto · `CadastroWebTest` (1) e `CadastroE2E.deve_auditar_o_cadastro...` (1) |
  | M10 | `SecurityConfig` | `permitAll` em `/api/v1/auth/**` (qualquer método) | morto · `CadastroWebTest.deve_responder_401_unauthenticated_quando_um_get...` (veio 405) |
  | M11 | `ConsentimentosObrigatoriosValidator` | `containsAll` → `!isEmpty()` | morto · `CadastroWebTest` (2 casos) |
  | M17 | `CadastroRequest` | senha com mínimo 11 | morto · `CadastroWebTest` (limite 11/12) |
  | cfg | `UsersConfig` | modo inválido cai em `OPEN` (não derruba a partida) | morto · `ConfiguracaoDeCadastroInvalidaIT` (4 de 8) |
  | M9 | `V3` | índice único sem `WHERE deleted_at is null` | morto · `IndicesERestricoesIT` (2 casos) |
  | M24 | `V3` | `ON DELETE CASCADE` | morto · `IndicesERestricoesIT.deve_ter_on_delete_restrict...` |
  | M26 | `V3` | `email` como `text` | morto · `IndicesERestricoesIT` (2 casos) |
  | M25 | `V3` | sem o `CHECK` de `status` | morto · `IndicesERestricoesIT.deve_recusar_status_e_papeis...` |
  | grant | `V3` | `grant all on users to fintrack_app` (TRUNCATE) | morto · `CadastroComPapelRestritoIT` (2 casos: «sem grant na migration» e «TRUNCATE em users») |
  | openapi | `OpenApiConfig` | customizer de exemplos de erro desligado | morto · `OpenApiCompletudeIT.deve_trazer_exemplo_de_pedido_de_sucesso_e_de_cada_erro...` e `OpenApiSnapshotIT` |
  | 403 | `ManipuladorDeProblemas` | `AcessoProibidoException` mapeada para 401 | morto · `ProblemasDeDominioWebTest.deve_responder_403_forbidden...` |
  | **M13** | `RegisterUserCommand` | `toString()` com a senha | **NÃO APLICADO: o hook `check-secrets.py` recusou o `Edit`** («segredo literal: return "RegisterUserCommand[password=" ...»). Registrei a recusa e não contornei. O caso fica sem prova de mordida nesta rodada; o teste que o cobre é `ContratoDoCadastroTest` (a ficha o registra como morto na cópia descartável). |

  28 mutantes aplicados, **28 mortos**, 0 sobreviventes, 1 recusado por hook (M13). Não apliquei os demais da tabela da ficha
  (M5b, que não existe nesta implementação porque há uma só conferência depois da trava; M12/M20 acima cobrem a auditoria e o UUID).

  **Restauração.** `sha256sum` de 12 arquivos de produção tirado antes (10 em `users`/`auth`/`security`/`V3` e 2 em `shared`) e
  conferido depois de cada restauração: todos iguais no fim. **Incidente declarado:** no mutante `grant`, o `Edit` inverso devolveu o
  `V3` **sem o `\n` final** e o `sha256sum` não bateu. Parei os mutantes, repus o `\n` com outro `Edit` (o mesmo arquivo, o mesmo
  texto), e o `sha256sum` voltou ao de antes; só então segui. Os quatro `Edit` do `V3` anteriores tinham restaurado exatos.
  `git status --short` no fim é **idêntico** ao do início (diff vazio); nenhum mutante entrou em commit.

- **O diff faz o O quê? Só isso?** Faz. Lido contra «O quê», «Como», «Contrato das classes», «Decisões do gate» (P1 a P10) e «Pronto quando»:
  - Rota, corpo, regras de campo e ordem 400 → 403 → 409: conforme (`CadastroRequest`, `ConsentimentosObrigatoriosValidator`, `RegisterUserService.gravar`: trava e `exists` antes do Argon2, então o 403 vem antes do hash e antes do 409).
  - Trava do primeiro `ADMIN`: `pg_advisory_xact_lock` só em `FIRST_USER_ONLY`; `USER`+`ADMIN`; toda linha de `users` conta (P1, P2, P3).
  - 409 pela UK: `DuplicateKeyException` do `INSERT` vira `ConflitoException`, sem `SELECT` prévio, sem e-mail nem id no corpo (P9).
  - `UserRegistered` publicado depois do `TransactionTemplate`; `Clock` lido uma vez por cadastro; `UUID` v7 do instante; `toLowerCase(Locale.ROOT)`.
  - Auditoria na transação, `ip` = `getRemoteAddr()`, `details` só com `roles`; evento só com `userId` e `occurredAt`.
  - `UsersConfig` derruba a partida com modo inválido ou versão em branco (mensagens ASCII que citam a variável); no perfil `openapi` o `RegisterUser` lança `UnsupportedOperationException`.
  - Camadas: `users` não importa `auth` (grep vazio); o controller só fala com a porta `RegisterUser`.
  - **Trechos restritos:** `pom.xml` só ganha `bcprov-jdk18on` 1.84 (6 linhas); `SecurityConfig` só ganha o import de `HttpMethod` e o `permitAll(POST, /api/v1/auth/register)`; `docs/artifacts/README.md` só no parágrafo «Estado» (5 linhas); a **V3 não tem `GRANT` nem `REVOKE`** (as duas linhas que o `grep` acha são a coluna `granted_at`); nenhum literal de segredo em `users`/`auth` (grep); `.claude/**`, `Taskfile.yml`, `docker-compose.yml` e `.env.example` não mudaram.
  - **`resolve-schema-properties` e o customizer:** o `springdoc.api-docs.resolve-schema-properties: true` é o que faz as chaves `openapi.*` dos `@Schema(description=...)` virarem texto (B20); no `api.yml` só mudaram as descrições do que a ficha pediu. O customizer de `OpenApiConfig` só acrescenta exemplo a resposta `application/problem+json` que não trouxe o seu, montado pela `FabricaDeProblemas`; o desligar quebra `OpenApiCompletudeIT` e `OpenApiSnapshotIT` (mutante `openapi`). Efeito global em rotas futuras: toda resposta de erro documentada com o `Problema` ganha o exemplo sozinha (é o que o ADR-0004 §4 pede), e toda `description` com chave de bundle passa a ser resolvida.
  - `artefatos:` (`api.yml`, `schema.yml`): ambos mudaram no mesmo diff (`versao_do_esquema: 3`, `users`, `consents`, a rota e o esquema `Problema` único com `pattern` e sem `enum`); `task api:check` e `EsquemaDocumentadoTest` verdes. `regras: [2, 5, 7]`: o `Taskfile` foi a única porta de comando (usei `task test:filtro` para a seleção, sem comando improvisado); nenhum teste alterado; sem segredo literal e sem sessão em storage.

- **O que entrou a mais ou ficou de fora (não bloqueia):**
  1. **Defeito latente em `OpenApiConfig.CODIGO_POR_STATUS`:** mapeia `502 → provider-unavailable`, e o catálogo (ADR-0001 §2, ADR-0004 linha 69) fixa `provider-unavailable` em **503**. Hoje nenhuma operação documenta esse erro, então nada acusa; no dia em que uma rota o documentar, o exemplo sai com `status: 502`. Nenhum teste o cobre (`OpenApiCompletudeIT` só varre as operações que existem).
  2. **`RegisterUserService.register`:** se um ouvinte de `UserRegistered` lançar depois do commit, o cliente recebe 500 com o usuário já gravado. É consequência de P6 (evento em memória, sem outbox); não há consumidor hoje.
  3. **Argon2 dentro da transação:** a conexão do pool e, em `FIRST_USER_ONLY`, a trava consultiva ficam presas durante o hash (~80 a 100 ms). Em `OPEN` com pool de 10 e rajada acima disso o cadastro enfileira; sem rate limit até a M-0010 (P8, já aceito).
  4. **Estilo do `pom.xml`:** o BouncyCastle usa versão inline (`1.84`) enquanto as demais bibliotecas usam `<x.version>` em `<properties>`. Está dentro do que a ficha permite («SÓ a dependência»); só inconsistência de convenção.
  5. **Margem do tempo de `task test`:** 52 s na rodada limpa, mas **1 min 25 s** quando a compilação é toda refeita logo antes (host com Docker e Maven carregando): o limite é 90 s (`Pronto quando`). A folga é de 5 s no pior caso medido. Não é culpa da implementação (o Argon2 de 19 MiB/t=2 é o da P5), mas o limite está mais perto do que o «45 a 55 s» da ficha sugeria.
  6. **O que continua sem prova:** o buraco declarado da ficha segue valendo (smoke do cadastro na M-0007; rate limit na M-0010; `docs/security.md` na M-0017; `UserRegistered` em rollback; IDN e senha em bytes). M13 sem mutante aplicado (hook).

- **Veredito atual: CONFORME** (rodada 2, ver «Reconfronto»; sem pendência). **Veredito da rodada 1: CONFORME** (com seis observações acima, nenhuma exige mudança para fechar a M-0006). Para o Arthur decidir, sem bloquear: (a) corrigir
  `502 → 503` em `OpenApiConfig` na primeira ficha que tocar `shared/openapi/**` e pedir ao `qa-tester` um caso que a guarde; (b) olhar a folga de 90 s
  do `task test`.
- **Causa** (propostas; só as observações com consequência):
  - Observação 1 (`502` no lugar de `503`): `I`, de baixo risco. Evidência: `OpenApiConfig.java`, `Map.of(..., 502, "provider-unavailable")` contra ADR-0004 linha 69 (`provider-unavailable | 503`). Parte `R`/`E`: nenhum teste da ficha a cobria porque nenhuma operação documenta o erro; a ficha não pediu o customizer, que foi escolha da implementação.
  - Observação 5 (margem de tempo): `?`. Não sei se o 1 min 25 s é ruído do host; vale medir de novo antes de mexer em limite.
  - M13 recusado: `R` esperado (o hook `check-secrets.py` barra a palavra `password=` entre aspas, até em mutante); não é defeito, só limita o que o confronto prova por mutação nesse caso.
- Commits: `cc49e38` (test(users), expectativa), `41b6690` (test(openapi), ajuste pós-confronto 502 → 503, causa `I`) e `eb2e7e0` (feat(users), implementação). `task check` verde (417/0) no fechamento. Fechada em 2026-12-21.

### Ajuste pós-confronto: 502 → 503 (decisão do Arthur, 2026-12-21)

- **Casos novos** (`backend/src/test/java/com/fintrack/shared/openapi/ExemplosDeErroTest.java`, 2 testes de unidade, sem Docker; rodam o `OpenApiCustomizer` de `OpenApiConfig` sobre uma operação com resposta `application/problem+json` em todo status de 400 a 599 e um `FabricaDeProblemas` com o bundle real):
  - `deve_dar_a_cada_status_do_adr_o_exemplo_com_o_codigo_e_o_status_do_catalogo...` · prova: os status 400, 401, 403, 404, 409, 429 e 503 ganham exemplo, com `type` e `status` do catálogo do ADR-0004 §2 · mata: status do ADR sem exemplo; status ligado ao código errado (o `502` no lugar do `503`).
  - `deve_gerar_so_exemplo_cujo_codigo_e_status_batem_com_o_catalogo...` · prova: todo exemplo gerado, de qualquer status 4xx/5xx, traz um código que existe no catálogo e cujo status no catálogo é o do próprio exemplo · mata: **qualquer** entrada de `CODIGO_POR_STATUS` que divirja do ADR (status trocado, código inexistente), não só o 503.
- **Vermelho medido** (`task test:filtro -- ExemplosDeErroTest`, antes da correção em produção): 2 testes, **2 falhas**, motivo certo:

  ```
  [status 4xx/5xx que ganharam exemplo]
  Expecting KeySet:   [400, 401, 403, 404, 409, 429, 502]
  to contain:         [400, 401, 429, 403, 404, 503, 409]
  but could not find the following element(s): [503]

  [status do código provider-unavailable no catálogo]
  expected: 502   but was: 503
  ```
- **Causa proposta: `I`**, com parte `E`/`R`. `I`: `OpenApiConfig.java`, `Map.of(..., 502, "provider-unavailable")`, contra o ADR-0004 §2 (linha 69: `provider-unavailable | 503`) e o ADR-0001 §2. `E`: a ficha não pediu o customizer (escolha da implementação) e o `OpenApiCompletudeIT` só varre operações que existem, nenhuma documentava esse erro; por isso nenhum teste da expectativa o cobria. `R`: nada confrontava a tabela status → código do customizer com o catálogo; este teste passa a ser esse guarda.
- Fica para o loop principal trocar `502` por `503` em `OpenApiConfig`; depois disso os dois casos devem ficar verdes.

### Reconfronto (rodada 2, 2026-12-21)

- **Mudança de produção desde a rodada 1:** só `OpenApiConfig.java:28`, `502` → `503` em `provider-unavailable`, conforme o ADR-0004 §2 (linha 69). `CODIGO_POR_STATUS` agora é `400 validation, 401 unauthenticated, 403 forbidden, 404 not-found, 409 conflict, 429 rate-limited, 503 provider-unavailable`: cada par bate com o catálogo. Único arquivo novo desde a rodada 1: `ExemplosDeErroTest.java` (teste). O `git status --short` só difere do da rodada 1 por esse diretório de teste.
- **Suíte:** `task test` **417/0** (1 min 14 s); `task test:it` **114/0**; `task test:e2e` **45/0**. Lint e `api:check` foram medidos no loop principal (exit 0) e não repeti.
- **Mutantes** (`sha256sum` de `OpenApiConfig.java` antes `b3af1ef562ae7cea…`, igual depois de cada restauração):
  - `503` → `502`: **morto** · `ExemplosDeErroTest` 2 de 2 (`could not find [503]`, `expected: 502`).
  - `409, "conflict"` → `409, "not-found"`: **morto** · `ExemplosDeErroTest` 2 de 2 (`expected: urn:fintrack:problem:conflict but was ...not-found`; `status do código not-found no catálogo expected: 409`).
  - `git status --short` ao fim idêntico ao do início desta rodada; nenhum outro arquivo mudou; nenhum mutante em commit.
- **Veredito: CONFORME** — a observação 1 está corrigida e guardada por teste que morde; as observações 2 a 6 da rodada 1 seguem como registradas (sem causa nova; a margem de tempo do `task test` ficou em 1 min 14 s nesta rodada).
