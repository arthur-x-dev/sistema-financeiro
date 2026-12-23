---
id: M-0007
titulo: Fazer login e emitir o access token ES256 com o refresh em cookie (POST /api/v1/auth/login, V4 refresh_tokens)
origem: pedido do Arthur em 2026-12-22 («abre a M-0007»); docs/fases/fase-1.md, seção «M-0007»; D7 aprovada em 2026-12-20; ADR-0001 (seções 2, 3 e 4); ADR-0002 (4.2, S1, seção 5); ADR-0004 seção 4
status: fechada
expectativa_commit: f345488
inicio_commit: e39220e
ultimo_commit: 096f306
arquivos:
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/java/com/fintrack/security/SecurityConfig.java
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/resources/db/migration/V4__*.sql
  - backend/src/main/resources/application.yml
  - backend/src/main/resources/messages*.properties
  - backend/pom.xml            # SÓ a dependência spring-boot-starter-oauth2-resource-server
  - Taskfile.yml               # SÓ o alvo `up` (chave e kid no .env)
  - docker-compose.yml         # SÓ as variáveis novas do serviço app
  - .env.example
  - README.md                  # SÓ o parágrafo de Configuração (a chave passa a ser obrigatória) e o `openssl` em «Pré-requisitos» (emenda)
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md   # SÓ o parágrafo «Estado»
fora_do_escopo:
  - Validação do bearer, `GET /api/v1/users/me`, checagem de usuário bloqueado ou excluído por requisição, JWT adulterado (ADR-0002 4.2), papel por rota e a regra ArchUnit de `com.fintrack.security`. Vão para a M-0029 (corte pelo tamanho).
  - Refresh e rotação (M-0008), logout e revogação do `jti` (M-0009), rate limit e bloqueio por tentativas (M-0010). Até a M-0010 o login NÃO tem limite de taxa.
  - Rotação de `kid` (uma chave ativa na Fase 1) e TTL configurável (15 min e 14 dias são constantes; a M-0021 decide se o e2e precisa encurtar).
  - "`REQUIRES_NEW` na trilha: `shared/audit/**` não muda (ver «P3 da M-0005»)."
  - Evento `UserLoggedIn` (ADR-0001 seção 2): sem consumidor; nasce com o primeiro.
  - "`backend/Dockerfile`, `.github/workflows/*`, `docker/**`, `application-{dev,test,prod,openapi}.yml`: nada muda."
  - "`docs/security.md` (M-0017)."
testes:
  - backend/src/test/java/com/fintrack/users/application/VerifyCredentialsServiceTest.java
  - backend/src/test/java/com/fintrack/auth/application/LoginServiceTest.java
  - backend/src/test/java/com/fintrack/auth/infrastructure/Es256AccessTokenIssuerTest.java
  - backend/src/test/java/com/fintrack/auth/api/LoginWebTest.java
  - backend/src/test/java/com/fintrack/auth/LoginE2E.java
  - backend/src/test/java/com/fintrack/auth/ChaveDoJwtInvalidaIT.java
  - backend/src/test/java/com/fintrack/auth/LoginComPapelRestritoIT.java
  - backend/src/test/java/com/fintrack/auth/LoginNoPerfilOpenApiIT.java
  - backend/src/test/java/com/fintrack/build/LoginConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/build/EsquemaDocumentadoTest.java
  - backend/src/test/java/com/fintrack/migration/IndicesERestricoesIT.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/testsupport/ChaveJwtDeTeste.java
  - backend/src/test/java/com/fintrack/testsupport/ChaveJwtNoAmbiente.java
  - backend/src/test/resources/META-INF/spring.factories
  - tests/taskfile/alvos-infra.sh
  - tests/smoke/smoke.sh
  - backend/src/test/java/com/fintrack/auth/application/port/out/NovoRefreshTokenTest.java          # emenda
  - backend/src/test/java/com/fintrack/auth/infrastructure/AuthConfigTest.java                      # emenda
  - backend/src/test/java/com/fintrack/auth/api/ConsentimentosObrigatoriosValidatorTest.java        # emenda
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
regras: [2, 4]
---

## O quê

Quem se cadastrou faz `POST /api/v1/auth/login` e recebe no corpo um access token JWT ES256 de 15 minutos e, no cookie
`fintrack_rt`, um refresh opaco de 14 dias, do qual o banco guarda só o SHA-256. Toda recusa (e-mail inexistente, senha
errada, usuário `LOCKED`, `PENDING_DELETION` ou excluído) é o mesmo 401 `unauthenticated`. E-mail malformado (inclusive
com U+0000) é 400 `validation`, antes de chegar ao banco; toda senha que o cadastro aceita, inclusive só de espaços,
entra (emenda).

## Por quê

O cadastro da M-0006 não cria sessão: não há como entrar no sistema (`SecurityConfig.java`: só o cadastro é público e
nada autentica). A decomposição (`docs/fases/fase-1.md`, «M-0007») mandava cortar a primeira rota protegida para ficha
própria se a expectativa passasse de 15 arquivos de produção; passa (ver «Tamanho»).

## Como

**Módulo `users`** (dono de `password_hash`):

- `application.port.in`: `interface VerifyCredentials { Optional<VerifiedUser> verify(String email, String password); }`
  e `record VerifiedUser(UUID id, List<String> roles)`.
- `application.port.out`: `record CredencialArmazenada(UUID id, String passwordHash, String status, List<String> roles)`
  (`toString` sem o hash) e, em `UserStore`, `Optional<CredencialArmazenada> buscarPorEmail(String email)`.
- `UserStoreJdbc.buscarPorEmail`: só linhas com `deleted_at IS NULL`; a comparação é a do `citext` (sem
  `toLowerCase()` sem `Locale`).
- `application.VerifyCredentialsService(UserStore, PasswordHasher)`: chama `matches` **exatamente uma vez** em todo
  caminho; sem usuário, contra um hash isca produzido pelo próprio `PasswordHasher.hash` (na construção). Só `ACTIVE`
  entra, e o status é olhado depois do hash. Bean em `UsersConfig`, fora do perfil `openapi`.

**Módulo `auth`** (usa `users` só pela porta acima, R4):

- `application.port.in`: `interface Login { Optional<LoginResult> login(LoginCommand c); }`,
  `record LoginCommand(String email, String password, String ip)`,
  `record LoginResult(String accessToken, Duration accessTokenTtl, String refreshToken, Duration refreshTokenTtl)`;
  os dois com `toString` sem senha, e-mail e tokens (o mesmo para os DTOs da `api`).
- `application.port.out`: `interface RefreshTokenStore { void inserir(NovoRefreshToken t); }`,
  `record NovoRefreshToken(UUID id, UUID usuario, UUID familia, byte[] hash, Instant criadoEm, Instant expiraEm)` (com
  cópia defensiva do `byte[]`, por causa do SpotBugs) e
  `interface AccessTokenIssuer { String issue(UUID sub, List<String> roles, UUID jti, Instant issuedAt, Instant expiresAt); }`.
- `application.LoginService(VerifyCredentials, RefreshTokenStore, AccessTokenIssuer, TrilhaDeAuditoria, Clock, TransactionOperations)`:
  - recusa: registra `LOGIN_FAILED` (entidade `user`, ator e id da entidade nulos, IP, sem e-mail) e devolve vazio, **sem
    lançar e sem transação em volta**;
  - sucesso: refresh = 32 bytes de `SecureRandom` em base64url sem preenchimento; hash = SHA-256 do texto em UTF-8;
    família nova a cada login; `expiraEm = criadoEm + 14 dias`; `jti` único; `exp = iat + 15 min`, tudo pelo `Clock`;
    `inserir` e a linha `LOGIN_SUCCEEDED` (ator e entidade = o usuário) na mesma transação.
- `infrastructure.Es256AccessTokenIssuer(String chaveEmBase64, String kid)`: a chave é o **PEM PKCS#8 inteiro em
  base64**, EC P-256, com ou sem a chave pública embutida (o `openssl` embute, o JDK não). Recusa na construção
  (`IllegalArgumentException`, sem ecoar a chave) chave ausente, não base64, não PEM, de outro tipo ou curva, e `kid` em
  branco. Cabeçalho com `alg=ES256` e `kid`; claims exatamente `sub`, `roles`, `jti`, `iat`, `exp` (segundos). Assinar com
  o Nimbus que o starter traz (`SignedJWT` + `ECDSASigner`), sem escrever JWS à mão.
- `infrastructure.RefreshTokenStoreJdbc` e `AuthConfig` (fora do `openapi`; no `openapi`, um `Login` que lança, como o
  `UsersConfig.SemBanco`). Falha de partida com o nome da variável (`FINTRACK_JWT_PRIVATE_KEY` ou `FINTRACK_JWT_KEY_ID`),
  em ASCII.
- `api.LoginController`: `POST /api/v1/auth/login`; os DTOs `LoginRequest(String email, String password)` e
  `LoginResponse(String accessToken, String tokenType, long expiresIn)`. `LoginRequest` (emenda): e-mail
  `@NotBlank @Email @Size(min = 1, max = 254)`, como no `CadastroRequest`, com `format = "email"` no `@Schema`; senha
  `@NotNull @Size(min = 1, max = 128)`, **sem `@NotBlank` e sem a política do cadastro**, e entregue ao caso de uso como
  veio, sem aparar. O cadastro não muda. O `api.yml` passa a publicar `format: email` no `LoginRequest`: regenerar com
  `task api:export`. Resposta 200
  `{"accessToken", "tokenType": "Bearer", "expiresIn"}` (segundos) e
  `Set-Cookie: fintrack_rt=…; Path=/api/v1/auth; Max-Age=<do caso de uso>; Secure; HttpOnly; SameSite=Strict`, sem
  `Domain`. O IP é o `remoteAddr`. Recusa: 401 `unauthenticated` por exceção nova em `shared/problem`, mapeada no
  `ManipuladorDeProblemas` (sem mapeamento vira 500; `docs/references/armadilhas-de-rota-e-contrato.md`).
- Cobertura: `auth.infrastructure` é um pacote pequeno e o gate pede 95% de linhas; um `catch` impossível de alcançar
  em mais de uma linha já reprova. Escreva esses `catch` numa linha só.
- OpenAPI: documenta 200, 400 e 401, com exemplo de pedido e de resposta. **Todo valor de exemplo de senha ou token
  começa com `exemplo`** (gitleaks).

**Segurança:** acrescentar só `POST /api/v1/auth/login` ao `permitAll` por método e rota.

**V4** (`refresh_tokens`): `id uuid PK`, `user_id` (FK `users`, `ON DELETE RESTRICT`), `family_id`, `token_hash bytea`,
`parent_id` (FK para a própria tabela, `RESTRICT`), `created_at`, `expires_at`, `used_at`, `revoked_at`,
`revoked_reason` (`CHECK` em `LOGOUT`, `ROTATED`, `REUSE_DETECTED`). UK em `token_hash`; índices `(family_id)` e
`(user_id, expires_at)`. `created_at` não está no DER: é o que dá à M-0008 o teto de 30 dias por família (o da linha raiz).
Sem `GRANT` nem `REVOKE`: o DML vem do privilégio padrão.

**Configuração:** `application.yml` ganha `fintrack.jwt.private-key: ${FINTRACK_JWT_PRIVATE_KEY:}` e
`fintrack.jwt.key-id: ${FINTRACK_JWT_KEY_ID:}`. `task up` acrescenta ao `.env` só o que falta: a chave
(`openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256`, o PEM em base64 numa linha) e um `kid` aleatório;
nunca imprime nem regrava. O compose passa as duas por `${VAR}` e `FINTRACK_SIGNUP_MODE: ${FINTRACK_SIGNUP_MODE:-OPEN}`
(P10 da M-0006).

**P3 da M-0005 (auditoria de recusa):** fica `REQUIRED`. O login não lança ao recusar, então não há rollback que apague a
linha; `REQUIRES_NEW` pediria uma segunda conexão do pool com a primeira presa e mudaria o contrato da trilha para todos.

**Na suíte:** `ChaveJwtNoAmbiente` gera a chave em memória e a entrega a toda aplicação que os testes sobem (via
`META-INF/spring.factories`), sem editar os testes de contexto que já existem.

## Tamanho

Cerca de **32 arquivos de produção** (24 Java, V4, `application.yml`, 2 bundles, `pom.xml`, `Taskfile.yml`,
`.env.example`, compose), contando modificados, sem `README.md` e artefatos. Passa do limite de 15 da fase. O corte
previsto foi feito (a M-0029 leva a validação do bearer e `GET /users/me`), e esta metade continua acima dele.

**Como esta metade se prova sozinha:** a assinatura é conferida no teste com a chave pública, pelo JDK; o refresh, pela
linha no banco; a recusa, pelo contrato HTTP; o compose, pelo `task smoke` (cadastro → login). Nenhuma rota precisa
aceitar o token.

**M-0029 (sugerida), «bearer e primeira rota `USER`»:** `JwtDecoder` ES256 com a mesma chave e o `Clock`; porta em
`auth.application.port.in` para a cadeia; leitura de usuário bloqueado ou excluído por requisição; `GET /api/v1/users/me`;
os casos de JWT adulterado da 4.2 com o `JwtForge`; linha `USER` na matriz e os itens (a) e (b); ArchUnit
(`com.fintrack.security` só consome `auth.application.port.in`); passo `/users/me` no smoke. Prova-se pela rota nova.
M-0010, M-0013 e M-0016 dependem «da M-0007» no grafo: M-0013 e M-0016 passam a depender da M-0029.

## Varredura do raio

| Procurado | Achado | Destino |
|---|---|---|
| `@SpringBootTest`, `SpringApplicationBuilder`, `@E2ETest`, `@IntegrationTest` (sobem a aplicação, que passa a exigir a chave) | os `*IT` e `*E2E` existentes | cobertos pelo `spring.factories`; nenhum editado |
| `@WebMvcTest` | todos declaram `controllers =` | não enxergam o `LoginController` |
| `UserStore` implementado fora da produção (`grep -rn "UserStore" backend/src/test`) | nenhum antes desta ficha | o método novo não quebra teste antigo |
| lista de rotas públicas (`LINHAS`, `permitAll`, `containsExactly("POST /api/v1/auth/register")`) | `MatrizDeAutorizacao`, `MatrizDeAutorizacaoTest` | atualizados em `testes:` |
| «pública não documenta 401» | `OpenApiCompletudeIT.deve_documentar_so_os_erros…` | ganhou a exceção nomeada do login |
| `FINTRACK_AUDIT_IP_HMAC_KEY` (quem lista as variáveis obrigatórias) | compose, `.env.example`, `Taskfile.yml`, `README.md`, `alvos-infra.sh`, `DoisPapeisNoComposeTest` | os quatro primeiros em `arquivos:`; o script em `testes:`; o teste Java não muda |
| «cadastro fechado no compose» / `FIRST_USER_ONLY` | `CadastroConfiguracaoTest` (perfis, não o compose) | não muda |
| `401`, `SessionCreationPolicy`, `UserDetailsService` | o padrão de negar e o `STATELESS` continuam | nenhum teste antigo muda |
| `.gitleaks.toml`, `.trivyignore` | prefixos já liberados | não mudam |
| `segredos.sem_literal_em_lugar_nenhum` (`.claude/hooks/config.json`) | já traz `FINTRACK_JWT_PRIVATE_KEY` e `FINTRACK_JWT_KEY_ID` | nada a acrescentar |

## Vermelho e conferência dos casos

No repositório, o vermelho é de compilação (as classes não existem). Cada motivo foi conferido numa cópia descartável:

- **com stubs vazios:** unidade 469 testes, 34 falhas e 3 erros; `*IT`/`*E2E` filtrados, 44 testes, 9 falhas e 11 erros
  (os do `LoginE2E` caem no validador de contrato, por a rota não estar no `api.yml`);
- **com implementação mínima de referência** (descartada): `task api:export`; `task cover` verde (470 de unidade e 179 de
  `*IT`/`*E2E`, gates do JaCoCo cumpridos); `task mutation` com 76%. Os dois testes somados depois dos stubs
  (`LoginNoPerfilOpenApiIT` e o `toString` dos DTOs) foram vistos vermelhos numa terceira cópia.
- **Passam já com o stub** (guardas, mordem só com a rota pronta ou contra regressão): no `LoginWebTest`, a recusa 401, a
  senha curta ou de 128 e o `GET` 401; no `LoginConfiguracaoTest`, os 4 casos de perfil; o controle do
  `ChaveDoJwtInvalidaIT`.
- **Não conferido:** `task smoke` (o compose local não foi tocado; o passo 7 do `smoke.sh` foi rodado só contra um servidor
  de mentira); a assinatura com o Nimbus (a referência assinou pelo JDK, sem o starter no `pom.xml`).

## Pronto quando

- [x] `task test`, `task test:it` e `task test:e2e` verdes, com os testes de `testes:` (vermelhos no `expectativa_commit`)
- [x] `task cover` verde (o gate PACKAGE de `com.fintrack.auth*`, 95% e 85%)
- [x] `task mutation` com 70% ou mais
- [x] `task lint`, `task db:check`, `task api:check` e `task secrets` verdes (`secrets` sobre `f345488`; repetir depois do commit)
- [x] `docs/artifacts/api.yml`, `schema.yml` e o «Estado» do `docs/artifacts/README.md` no mesmo commit
- [x] `task smoke` verde, com «cadastro: 201», «login: 200» e o cookie `fintrack_rt`
- [x] (emenda) login com e-mail malformado ou com U+0000: 400 `validation` no campo `email`, sem linha na trilha
- [x] (emenda) cadastro com senha de 12 espaços e login com ela: 201 e 200
- [x] (emenda) `docs/artifacts/api.yml` com `format: email` no `LoginRequest.email`
- [x] (emenda) `openssl` em «Pré-requisitos» do `README.md`
- [x] `git diff <expectativa_commit> -- backend/src/test tests` vazio no diff da implementação

## Decisões do gate

Aprovadas pelo Arthur em 2026-12-22, todas como recomendadas:

1. Corte na M-0029 aceito, e a M-0007 com cerca de 32 arquivos de produção.
2. O smoke cadastro → login fica nesta ficha.
3. Auditoria da recusa em `REQUIRED`.
4. `LOGIN_FAILED` sem o id do usuário visado, na v1.
5. A recusa usa `unauthenticated`.
6. `created_at` em `refresh_tokens`, além do DER.
7. `task test` acima de 90 s aceito; ficha própria para reduzir, sem cortar teste.
8. O login documenta 401 sendo rota pública (exceção nomeada no `OpenApiCompletudeIT`).
9. Login sem limite de tentativas até a M-0010, que entra antes da M-0008.

## Emenda (2026-12-22, aprovada pelo Arthur)

**Motivo:** o confronto da primeira rodada (abaixo) deu DIVERGE. O Arthur aprovou a emenda e pediu, nas palavras dele:
«quero todos os mutantes resolvidos nesse pr, aprovo a ficha».

### O que muda na expectativa

1. `LoginRequest.email` ganha `@Email` (máximo de 254 mantido): o e-mail com U+0000 deixa de dar 500 e não chega ao
   banco. O `api.yml` muda (`format: email`).
2. `LoginRequest.password` troca `@NotBlank` por `@NotNull`: quem cadastrou senha só de espaços entra. O cadastro não
   muda.
3. Os quatro mutantes sobreviventes do confronto e os doze não mortos do PIT ganham teste.
4. A chave no formato do `openssl` (pública embutida) ganha teste na suíte, gerada em tempo de teste.
5. `openssl` entra em «Pré-requisitos» do `README.md` (`arquivos:` ampliado nesse item).

Ficam fora, por não terem sido decididos: o nome novo do starter do resource server, a 8080 do compose em todas as
interfaces e o U+0000 no `displayName` do cadastro (M-0006).

### Casos novos, vermelhos contra a implementação da primeira rodada

- `LoginWebTest`, «e-mail sem arroba», «e-mail com U+0000 antes da arroba» e «e-mail com U+0000 no domínio» · prova:
  400 no campo `email`, sem chamar o caso de uso · mata: `LoginRequest` sem `@Email`.
- `LoginWebTest.deve_entregar_a_senha_como_veio…`, «senha só de 12 espaços» · prova: chega ao caso de uso como veio ·
  mata: `@NotBlank` na senha.
- `LoginE2E.deve_responder_400_sem_chegar_ao_banco_quando_o_email_traz_u0000` · prova: 400 e nenhuma linha na trilha ·
  mata: `LoginRequest` sem `@Email`.
- `LoginE2E.deve_entrar_quando_a_senha_do_cadastro_e_so_de_espacos` · prova: 201 no cadastro e 200 no login · mata:
  `@NotBlank` na senha do login, ou `strip` em qualquer camada.

### Casos que guardam código já certo (nascem verdes)

- `LoginServiceTest.deve_auditar_a_recusa_sem_abrir_transacao…` · mata: recusa dentro de transação.
- `VerifyCredentialsServiceTest.deve_omitir_o_hash_no_toString…` · mata: `toString` padrão da `CredencialArmazenada`.
- `NovoRefreshTokenTest` (2 casos) · mata: sem cópia na entrada; sem cópia no acessor.
- `Es256AccessTokenIssuerTest`, a asserção do eco e os casos «texto longo que não é PEM» e «DER sem o PEM em volta» ·
  mata: chave ecoada, em base64 ou decodificada, no erro.
- `Es256AccessTokenIssuerTest.deve_assinar_quando_a_chave_vem_no_formato_do_openssl…` · mata: aceitar só o DER que o
  JDK gera.
- `AuthConfigTest` · mata: fábrica que devolve nulo; `kid` sem conferência (PIT, 7 mutantes sem cobertura).
- `ConsentimentosObrigatoriosValidatorTest` · mata: nulo tratado como inválido (PIT, código da M-0006).
- `LoginWebTest` e `LoginServiceTest`, os `toString` agora dizem o tipo · mata: `toString` vazio (PIT, 4 mutantes).
- `IndicesERestricoesIT.deve_aceitar_dois_tokens_na_mesma_familia…` · mata: `UNIQUE` em `family_id` ou em
  `(user_id, expires_at)`; índice parcial; `UNIQUE` do hash só entre as não revogadas.
- `LoginWebTest.deve_levar_ao_caso_de_uso_o_email_bem_formado_de_254_caracteres` e «senha com espaços nas pontas» ·
  mata: máximo de 253; senha aparada.

### Testes existentes que mudaram, e por quê

| Teste | Mudança | Por quê |
|---|---|---|
| `LoginWebTest`, caso «e-mail enorme» | vira «e-mail de 255», bem formado | com o `@Email`, o local de 250 caracteres cairia pelo formato e o caso deixaria de provar o `@Size` |
| `LoginWebTest`, caso «senha em branco» (`""`) | renomeado para «senha vazia»; somado «senha nula» | senha em branco passa a valer; só a vazia e a nula são recusadas |
| `LoginWebTest` e `LoginServiceTest`, casos de `toString` | exigem também o nome do tipo | o PIT mostrou que `toString` vazio passava |
| `Es256AccessTokenIssuerTest`, recusas | a asserção do eco deixa de pular chave curta e passa a olhar as causas e o texto decodificado | era frouxa (achado do confronto) |
| `LoginServiceTest`, dublê de transação | conta as transações abertas | para o caso da recusa |
| `ChaveJwtDeTeste` | ganha `emBase64ComPublicaEmbutida` | formato do `openssl` |

Nenhum teste foi apagado.

**Varredura do raio** (`grep` em `backend/src/test`, `tests/`, `docs/` por login com e-mail malformado, senha em branco,
`NotBlank`, `auth/login`): só o `LoginWebTest` fixava o comportamento antigo. `LoginE2E`, `LoginComPapelRestritoIT`
e o `smoke.sh` usam e-mails bem formados (a `MatrizDeAutorizacao` só lista a rota). As descrições `openapi.login.400` e `401` continuam
verdadeiras. Nenhum documento descreve 401 para e-mail malformado nem 400 para senha em branco.

**Janela do confronto:** `expectativa_commit:` passa a ser o commit desta emenda, e entra `inicio_commit: e39220e`.
Assim `task confrontar` mede a implementação desde `e39220e` e `git diff <expectativa_commit> -- backend/src/test tests`
não acusa os testes da emenda.

## Confronto
Confronto de 2026-12-22 pelo `qa-tester`, sobre o working tree (sem commit) contra a expectativa `e39220e`.

### Relatório mecânico

`task confrontar -- M-0007`: 35 arquivos, todos dentro do escopo; **CONFORME (mecânico)**.

### Suíte

| Alvo | Resultado |
|---|---|
| `task lint` | verde |
| `task test` | verde (470 de unidade) |
| `task cover` | verde (470 de unidade e 179 de `*IT`/`*E2E`, gates do JaCoCo cumpridos) |
| `task mutation` | 73% (32 de 44; 7 sem cobertura; força 86%) |
| `task api:check`, `db:check`, `secrets`, `scan` | verdes (`secrets` só lê commits) |
| `task smoke` | rodado pelo loop principal: cadastro 201, login 200, JWT no corpo, cookie HttpOnly |

`git diff e39220e -- backend/src/test tests` vazio e nenhum teste não versionado: **nenhum teste alterado**.

### Mutantes

Aplicados numa cópia descartável no scratchpad (sem `.env`), um de cada vez, com o sha256 do arquivo conferido igual
antes e depois de cada restauração. O `git status --short` do repositório é o mesmo do início. **57 mutantes, 53 mortos,
4 sobreviventes.**

| Mutante | Quem matou | sha256 antes = depois |
|---|---|---|
| isca vazia; retorno antes do `matches`; `matches` duas vezes; status ignorado; status antes do hash; `matches` ignorado | `VerifyCredentialsServiceTest` | `dadfcce70e3e` |
| refresh em claro; access 30 min; refresh 30 d; refresh de 16 bytes; família fixa; `jti` fixo; relógio do sistema; auditoria fora da transação; `insert` fora da transação; recusa sem auditoria; e-mail na auditoria | `LoginServiceTest` | `bcc50cb9b277` |
| `toString` de `LoginCommand`; de `LoginResult` | `LoginServiceTest` | `53ff5c420777`; `c375da9b52b3` |
| `toString` de `LoginRequest`; de `LoginResponse` | `LoginWebTest` | `68bd4005a94e`; `68a99c48ccf7` |
| cookie sem `HttpOnly`, sem `Secure`, `Lax`, `Path=/`, com `Domain`, `Max-Age` fixo; IP do `X-Forwarded-For` | `LoginWebTest` | `4f13c53fe80e` |
| senha com mínimo 12; senha sem máximo; e-mail sem máximo | `LoginWebTest` | `68bd4005a94e` |
| sem o mapeamento do 401; `permitAll` sem método | `LoginWebTest` | `a76e637414a7`; `edfdaa13aeaf` |
| `permitAll` em `POST /api/v1/auth/**` | `MatrizDeAutorizacaoE2E` (os `*IT` sozinhos não matam) | `edfdaa13aeaf` |
| sem `kid`; sem conferir a curva; aceitar `kid` em branco; claim a mais; `exp` em ms; chave ecoada no erro da curva | `Es256AccessTokenIssuerTest` | `f11833256913` |
| chave com padrão no `application.yml`; compose com `FIRST_USER_ONLY`; `.env.example` com valor | `LoginConfiguracaoTest` | `de82320c472a`; `a3502adfbfaa`; `88d79008818c` |
| `task up` sem a chave; que regrava; que imprime o valor | `tests/taskfile/alvos-infra.sh` | `692d66d484f1` |
| busca sem `deleted_at`; sem o cast do `citext`; refresh no log | `LoginE2E` | `11ca76f1d701`; `bcc50cb9b277` |
| V4 com `ON DELETE CASCADE` no usuário | `IndicesERestricoesIT` (suíte `*IT`) | `879a80676939` |
| V4 concedendo `TRUNCATE` | `LoginComPapelRestritoIT` | `879a80676939` |
| beans do login também no perfil `openapi` | `LoginNoPerfilOpenApiIT` | `12e697d9b795` |
| chave efêmera quando falta | `ChaveDoJwtInvalidaIT` | `12e697d9b795` |

Sobreviventes:

- **recusa dentro de transação:** nenhum teste fixa o «sem transação em volta» do **Como**. Hoje o efeito é o mesmo,
  porque nada lança.
- **`CredencialArmazenada.toString` com o hash:** pedido no **Como**, sem teste.
- **`NovoRefreshToken` sem cópia defensiva:** sem teste (o SpotBugs é a guarda).
- **chave ecoada no erro de «não é um PEM PKCS#8»:** o único caso que chega lá tem menos de 21 caracteres, e o teste pula
  a asserção para eles.

Ficaram de fora: `ON DELETE` do `parent_id`, `CHECK`, UK e índices da V4 (mesmo padrão do `IndicesERestricoesIT`);
exemplos e respostas do OpenAPI; CORS (o diff não toca).

### Análise

O diff faz o **Como** e só ele. `artefatos:` conferidos: `schema.yml` bate com a V4, `api.yml` passa no `api:check` sem
quebra, `README.md` dos artefatos atualizado. `regras: [2, 4]`: stack do ADR-0001, docs em pt-BR; o commit ainda não
existe.

Segurança, conferida por sonda na cópia: o starter de resource server registra as classes de autoconfiguração, mas
nenhum `JwtDecoder`; `Authorization: Bearer` em rota protegida dá o mesmo 401, sem `WWW-Authenticate`; não há senha
gerada no log. A chave no formato do `openssl` é aceita. Os caminhos de recusa fazem a mesma busca, um hash e uma linha
de trilha (o tempo não foi medido).

### Veredito

**DIVERGE**: dois casos de borda quebram o **O quê**, com a implementação fiel ao **Como**.

1. **E-mail com U+0000 no login responde 500 `internal`**, com stack trace em `ERROR` e sem `LOGIN_FAILED`
   (`DataIntegrityViolationException`: `invalid byte sequence for encoding "UTF8": 0x00`). O **O quê** promete o mesmo
   401 para e-mail inexistente. Não revela conta, mas a rota é pública. Na senha, dá 401. Mudar: recusar no
   `LoginRequest` (400 `validation`), com teste vermelho antes no `LoginWebTest`, e dizer isso no **Como**.
   **Causa proposta: `E`** (a ficha fixa `@NotBlank` e 254, sem formato; o `CadastroRequest` tem `@Email`, que já recusa
   o caso com 400). Há um `R` ao lado: não há regra para U+0000 em texto de entrada, e o `displayName` do cadastro
   também dá 500 (anterior a esta ficha, M-0006: registrar à parte).
2. **Senha só de espaços (12 ou mais) cadastra (201) e não entra (400 «não pode ficar em branco»).** Confirmado por
   sonda: `CadastroRequest.password` é `@NotNull @Size(min = 12, max = 128)`; `LoginRequest.password` é `@NotBlank`.
   Contraria «quem se cadastrou faz login» e «o login não aplica a política do cadastro». Decidir: (a) o login troca
   `@NotBlank` por `@NotNull` (o `@Size(min = 1)` já existe), recomendado, com emenda no **Como** e teste; ou (b) o
   cadastro passa a recusar senha em branco.
   **Causa proposta: `E`** (a linha do `LoginRequest` no **Como** contradiz o parêntese dela mesma); a escolha entre (a)
   e (b) é `D`.

Achados que não são divergência:

| Achado | Causa proposta e evidência |
|---|---|
| O starter `spring-boot-starter-oauth2-resource-server` está marcado como substituído por `spring-boot-starter-security-oauth2-resource-server` (POM 4.2.1) | `E`: a ficha (`arquivos:` e **Como**) e `fase-1.md` fixam o nome antigo. Trocar pede emenda |
| `openssl` é pré-requisito do `task up` e não está em «Pré-requisitos» do `README.md` | `E`: `arquivos:` limita o `README.md` ao parágrafo de Configuração |
| Os 4 mutantes sobreviventes | `E`: os testes da expectativa não os cobrem; o último é asserção frouxa do `Es256AccessTokenIssuerTest` |
| A chave no formato do `openssl` (pública embutida) não tem teste na suíte; só o `task smoke` e a sonda | `E`: o **Como** pede os dois formatos e o teste usa só o do JDK |
| O compose publica a 8080 em todas as interfaces e agora com cadastro `OPEN` | `D`: a P10 pede `OPEN`; o alcance na rede local não foi discutido |

`@Size(min = 1)` e `cast(? as citext)`: nada a mudar (o `api.yml` publica `minLength: 1`; sem o cast, o `LoginE2E`
falha).

### Segunda rodada (2026-12-23), depois da emenda

Confronto pelo `qa-tester` sobre o working tree (sem commit), contra `f345488`.

#### Relatório mecânico

`task confrontar -- M-0007`, desde `e39220e`: 35 arquivos, todos dentro do escopo; **CONFORME (mecânico)**.
`git diff f345488 -- backend/src/test tests` vazio e nenhum teste não versionado: **nenhum teste alterado**.

#### Suíte

| Alvo | Resultado |
|---|---|
| `task test` | verde (491 de unidade) |
| `task cover` | verde (491 de unidade e 182 de `*IT`/`*E2E`, gates do JaCoCo cumpridos) |
| `task mutation` (na cópia) | 44 de 44 mortos (100%), nenhum sem cobertura |
| `task lint`, `api:check`, `db:check`, `scan` | verdes (`api:check`: sem quebra) |
| `task secrets` | não rodado aqui; o loop principal o passou sobre `f345488`. Só lê commits: rodar de novo depois do commit |
| `task smoke` | rodado pelo loop principal: cadastro 201, login 200, JWT no corpo, cookie HttpOnly |

Os vermelhos da emenda estão verdes e nenhum outro teste ficou vermelho.

#### Mutantes

Numa cópia nova no scratchpad (sem `.env`), um de cada vez, com o sha256 do arquivo igual antes e depois. O
`git status --short` e os sha256 do repositório são os do início. **30 mutantes: 29 mortos e 1 equivalente; nenhum
sobrevivente a tratar.** A máquina ficou parada por cerca de 10 h no meio da rodada (os tempos de `recusa dentro de
transação` e de `UNIQUE` em `family_id` incluem a pausa); os dois morreram pela asserção esperada.

| Mutante | Quem matou | sha256 antes = depois |
|---|---|---|
| `LoginRequest`: sem `@Email`; `@NotBlank` de volta na senha; sem `@NotNull`; sem o `@Size` da senha; sem o do e-mail; sem `@NotBlank` no e-mail; e-mail máx. 253; senha mín. 12; `toString` com os dados | `LoginWebTest` | `68108c8cbf7b` |
| sobrevivente 1: recusa dentro de transação | `LoginServiceTest` | `bcc50cb9b277` |
| sobrevivente 2: hash no `toString` da `CredencialArmazenada` | `VerifyCredentialsServiceTest` | `52e1ec76fbb7` |
| sobrevivente 3: sem cópia na entrada; sem cópia no acessor do `NovoRefreshToken` | `NovoRefreshTokenTest` | `bac52d3a1035` |
| sobrevivente 4: chave ecoada no erro, em base64 e decodificada | `Es256AccessTokenIssuerTest` | `f11833256913` |
| só aceitar o DER do tamanho que o JDK gera | `Es256AccessTokenIssuerTest` | `f11833256913` |
| senha aparada no controller; no caso de uso | `LoginWebTest`; `LoginE2E` | `4f13c53fe80e`; `bcc50cb9b277` |
| V4: `UNIQUE` em `family_id`; em `(user_id, expires_at)`; índice de família parcial; de usuário parcial; hash único só entre as não revogadas | `IndicesERestricoesIT` | `879a80676939` |
| V4, o que a primeira rodada deixou de fora: `CASCADE` no `parent_id`; sem `CHECK`; `CHECK` com valor a mais; sem a UK do hash; sem o índice de família; sem o de usuário | `IndicesERestricoesIT` | `879a80676939` |

**Equivalente:** tirar `format = "email"` do `@Schema` não muda nada. O springdoc tira o formato do `@Email`, e o
`OpenApiSnapshotIT` passa com o contrato idêntico ao versionado. Nenhum teste distingue as duas formas. (O
`@Size(min = 1)` do e-mail, sob o `@NotBlank`, também é redundante e não foi contado.)

Os demais mutantes da primeira rodada continuam valendo: os sha256 dos arquivos deles são os registrados na tabela
acima. Só o `LoginRequest.java` mudou (`68bd4005a94e` para `68108c8cbf7b`), e os dele foram refeitos.

Os doze não mortos do PIT estão mortos (44 de 44, incluindo `AuthConfig`, o validador de consentimentos e os
`toString`).

#### Análise

Itens do DIVERGE:

1. **E-mail com U+0000:** corrigido. `@Email` no `LoginRequest`; `LoginWebTest` e `LoginE2E` provam 400 em `email`,
   sem linha na trilha.
2. **Senha só de espaços:** corrigido. `@NotNull` no lugar de `@NotBlank`; o `LoginE2E` prova 201 no cadastro e 200 no
   login.

`format: email` publicado no `api.yml` e `openssl` em «Pré-requisitos» do `README.md`, conferidos no diff. O diff faz o
pedido e só ele. `artefatos:` mudaram onde deviam; `regras: [2, 4]` atendidas até onde há o que ver (o commit ainda não
existe).

Sonda de borda na cópia, nove entradas estranhas no login: **nenhuma deu 500**. U+0000 entre aspas, substituto solto no
domínio, U+0001, quebra de linha e espaço no e-mail dão 400. Substituto solto na parte local, domínio sem ponto e
U+0000 ou substituto solto na senha dão 401. O substituto solto na parte local passa pelo `@Email` e chega à busca, sem
efeito visível além do 401; não é divergência.

Continuam abertos, fora da emenda por decisão dela e não reconferidos aqui: o nome antigo do starter do resource server
(`E`), a 8080 do compose em todas as interfaces (`D`) e o U+0000 no `displayName` do cadastro (`R`, M-0006).

#### Veredito

**CONFORME.** As causas propostas na primeira rodada (`E`, e a escolha `D` pela opção (a)) seguem para o Arthur
confirmar.
