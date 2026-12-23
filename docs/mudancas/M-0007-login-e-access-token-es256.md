---
id: M-0007
titulo: Fazer login e emitir o access token ES256 com o refresh em cookie (POST /api/v1/auth/login, V4 refresh_tokens)
origem: pedido do Arthur em 2026-12-22 («abre a M-0007»); docs/fases/fase-1.md, seção «M-0007»; D7 aprovada em 2026-12-20; ADR-0001 (seções 2, 3 e 4); ADR-0002 (4.2, S1, seção 5); ADR-0004 seção 4
status: expectativa
expectativa_commit:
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
  - README.md                  # SÓ o parágrafo de Configuração (a chave passa a ser obrigatória)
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
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/schema.yml
  - docs/artifacts/README.md
regras: [2, 4]
---

## O quê

Quem se cadastrou faz `POST /api/v1/auth/login` e recebe no corpo um access token JWT ES256 de 15 minutos e, no cookie
`fintrack_rt`, um refresh opaco de 14 dias, do qual o banco guarda só o SHA-256. Toda recusa (e-mail inexistente, senha
errada, usuário `LOCKED`, `PENDING_DELETION` ou excluído) é o mesmo 401 `unauthenticated`.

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
  `LoginResponse(String accessToken, String tokenType, long expiresIn)`. `LoginRequest` com `@NotBlank`, e-mail até 254,
  senha até 128, **sem mínimo** (o login não aplica a política do cadastro). Resposta 200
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

- [ ] `task test`, `task test:it` e `task test:e2e` verdes, com os testes de `testes:` (vermelhos no `expectativa_commit`)
- [ ] `task cover` verde (o gate PACKAGE de `com.fintrack.auth*`, 95% e 85%)
- [ ] `task mutation` com 70% ou mais
- [ ] `task lint`, `task db:check`, `task api:check` e `task secrets` verdes
- [ ] `docs/artifacts/api.yml`, `schema.yml` e o «Estado» do `docs/artifacts/README.md` no mesmo commit
- [ ] `task smoke` verde, com «cadastro: 201», «login: 200» e o cookie `fintrack_rt`
- [ ] `git diff <expectativa_commit> -- backend/src/test tests` vazio no diff da implementação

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

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
