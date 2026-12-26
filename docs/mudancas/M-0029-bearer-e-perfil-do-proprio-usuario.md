---
id: M-0029
titulo: Validar o bearer na cadeia de segurança e abrir a primeira rota USER (GET /api/v1/users/me)
origem: docs/fases/fase-1.md, seção «M-0029» (corte da M-0007 aprovado pelo Arthur em 2026-12-22); ADR-0001 (seções 2 e 4); ADR-0002 (4.2); ADR-0004; TODO.md (nome novo do starter)
status: expectativa
expectativa_commit:
arquivos:
  - backend/src/main/java/com/fintrack/auth/**
  - backend/src/main/java/com/fintrack/users/**
  - backend/src/main/java/com/fintrack/security/**
  - backend/src/main/java/com/fintrack/shared/openapi/OpenApiConfig.java
  - backend/src/main/resources/messages*.properties
  - backend/pom.xml            # SÓ o nome do starter do resource server (e o comentário dele)
  - docs/artifacts/api.yml
  - docs/artifacts/README.md   # SÓ o parágrafo «Estado»
fora_do_escopo:
  - "Logout, revogação por `jti` e «access token após logout» da 4.2 (M-0009). Nenhuma tabela, porta ou consulta de revogação."
  - "`PATCH /users/me`, troca de senha (M-0012), consentimentos (M-0013), exportação, exclusão, `/admin/users` (M-0016)."
  - "`users.version` e o `stillValid` do login (observação da M-0011): nada muda; quem decide o que sobe a versão é a M-0012."
  - "Claims novas na emissão (`iss`, `aud`, `typ`, `nbf`): o `issue` continua assinando `sub`, `roles`, `jti`, `iat`, `exp`."
  - "`application*.yml`, `.env.example`, compose, `Taskfile.yml`, CI, `Dockerfile`, migrations e `schema.yml`: nada muda (nenhuma variável nova)."
  - "`shared/problem/**`, `shared/audit/**`: nada muda; nenhum código de erro novo; autenticação recusada não vai à trilha."
  - "Erro do firewall e do conector em `/error` (item aberto no TODO.md)."
  - "Limite de taxa na rota autenticada."
testes:
  - backend/src/test/java/com/fintrack/auth/infrastructure/Es256AccessTokenVerifierTest.java
  - backend/src/test/java/com/fintrack/auth/application/AuthenticateServiceTest.java
  - backend/src/test/java/com/fintrack/security/BearerWebTest.java
  - backend/src/test/java/com/fintrack/security/JwtAdulteradoE2E.java
  - backend/src/test/java/com/fintrack/users/api/MeWebTest.java
  - backend/src/test/java/com/fintrack/users/MeE2E.java
  - backend/src/test/java/com/fintrack/users/application/VerifyCredentialsServiceTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoTest.java
  - backend/src/test/java/com/fintrack/security/MatrizDeAutorizacaoE2E.java
  - backend/src/test/java/com/fintrack/contract/OpenApiCompletudeIT.java
  - backend/src/test/java/com/fintrack/auth/LoginNoPerfilOpenApiIT.java
  - backend/src/test/java/com/fintrack/build/PomGatesTest.java
  - backend/src/test/java/com/fintrack/architecture/FintrackArchRules.java
  - backend/src/test/java/com/fintrack/architecture/FintrackArchRulesTest.java
  - backend/src/test/java/com/fintrack/architecture/ArchitectureRulesTest.java
  - backend/src/test/java/com/fintrack/testsupport/FundacaoHttpDoSlice.java
  - backend/src/test/java/com/fintrack/testsupport/JwtForge.java
  - backend/src/test/java/com/fintrack/testsupport/JwtForgeTest.java
  - backend/src/test/java/exemplo/fundacaohttp/ControladorDeIdentidade.java
  - backend/src/test/java/exemplo/plantadas/security/SegurancaLimpa.java
  - backend/src/test/java/exemplo/plantadas/security/SegurancaUsaPortaDeSaida.java
  - backend/src/test/java/exemplo/plantadas/security/SegurancaUsaOutroModulo.java
  - backend/src/test/java/exemplo/plantadas/accounts/application/ModuloUsaSeguranca.java
  - backend/src/test/java/exemplo/plantadas/auth/application/port/in/AuthQuery.java
  - backend/src/test/java/exemplo/plantadas/auth/application/port/out/VerificadorPlantado.java
  - tests/smoke/smoke.sh
artefatos:
  - docs/artifacts/api.yml
  - docs/artifacts/README.md
regras: [2, 4]
---

## O quê

Com o access token do login em `Authorization: Bearer`, `GET /api/v1/users/me` devolve `id`, `email`, `displayName`,
`roles`, `locale` e `timezone` de quem o token diz ser, e de mais ninguém. Token ausente, adulterado, vencido ou de usuário
bloqueado, em exclusão ou excluído é o mesmo 401 `unauthenticated` em `problem+json`. As rotas públicas ignoram o
cabeçalho.

## Por quê

A M-0007 emite o access token e nada o aceita: `SecurityConfig.java` só tem `permitAll` e `anyRequest().authenticated()`
sem mecanismo de autenticação. A M-0009, a M-0012, a M-0013 e a M-0016 dependem de uma rota autenticada.

## Como

### Portas e nomes que os testes usam

- `auth.application.port.in`: `interface Authenticate { Optional<AuthenticatedUser> authenticate(String accessToken); }` e
  `record AuthenticatedUser(UUID id, List<String> roles)` (o nome do ADR-0001 seção 2).
- `auth.application.port.out`: `interface AccessTokenVerifier { Optional<VerifiedAccessToken> verify(String token); }` e
  `record VerifiedAccessToken(UUID sub, UUID jti)`.
- `auth.application.AuthenticateService(AccessTokenVerifier, FindActiveUser) implements Authenticate`: confere o token e só
  então chama `findActive(sub)`, uma vez; os papéis são os do banco.
- `auth.infrastructure.Es256AccessTokenVerifier(String chaveEmBase64, String kid, Clock clock)`: a **mesma**
  `FINTRACK_JWT_PRIVATE_KEY` da emissão; a chave pública é derivada dela (o BouncyCastle já está no `pom.xml`), porque o
  PEM gerado pelo JDK não a traz. Bean em `AuthConfig.ComBanco`; em `SemBanco`, um `Authenticate` que lança.
- `users.application.port.in`: `interface FindProfile { Optional<UserProfile> find(UUID id); }` e
  `record UserProfile(UUID id, String email, String displayName, List<String> roles, String locale, String timezone)`, com
  `toString` sem e-mail e nome. `users.application.port.out.UserStore`: `Optional<UserProfile> buscarPerfil(UUID id)` (só
  `ACTIVE` e não apagado). Bean em `UsersConfig`, inclusive no perfil `openapi`.
- `users.api.MeController`: `GET /api/v1/users/me`. O id vem de `Principal.getName()`; perfil vazio é
  `NaoAutenticadoException`. `users` não importa nada de `auth` nem de `security`.

### A cadeia (`com.fintrack.security`)

- Contrato do contexto: `Authentication.getName()` é o id do usuário em texto, e as autoridades são `ROLE_<papel>`.
- As rotas públicas de hoje (método e rota) e as de infraestrutura **não olham** o `Authorization`. Declare a lista uma vez
  e use-a no `permitAll` e no filtro.
- Só `Bearer <um token>` no cabeçalho, sem olhar a caixa do esquema. Query, cookie e corpo não são lidos.
- Recusa: 401 `unauthenticated` pelo `EscritorDeProblema`, com `WWW-Authenticate: Bearer error="invalid_token"`. Sem
  credencial: o `NaoAutenticadoEntryPoint`, com `WWW-Authenticate: Bearer`.
- Falha ao autenticar (banco fora): 500 `internal` em `problem+json`, sem `/error`. O log não leva o token.
- O filtro entra depois do CORS e não é bean de servlet (rodaria duas vezes). Continua `STATELESS`.

### O que o validador confere

| Item | Regra |
|---|---|
| Tamanho e forma | até 4096 caracteres; exatamente três partes base64url não vazias (JWE e lixo viram recusa, nunca exceção) |
| Cabeçalho | `alg` = `ES256` e `kid` igual ao configurado; `typ` ausente ou `JWT`; `crit` desconhecido recusa |
| Chave | só a configurada; `jwk`, `jku`, `x5c` do cabeçalho nunca escolhem chave |
| Assinatura | R\|\|S do JWS; DER, zerada e vazia recusadas |
| `sub`, `jti` | obrigatórios, texto, UUID de 36 caracteres |
| `exp` | obrigatório, número; vale enquanto `agora < exp`, sem tolerância |
| `iat` | obrigatório, número; até 30 s no futuro |
| `nbf` | opcional (a emissão não põe); se vier, número, até 30 s no futuro |
| `iss`, `aud` | não exigidos nem lidos: a emissão não os põe |
| `roles` | não lido |

Tempo só pelo `Clock` (R9).

### Contrato (`api.yml`)

`components.securitySchemes.bearer` (`type: http`, `scheme: bearer`, `bearerFormat: JWT`) declarado por operação, só nas
não `PUBLICO`; nada de `security` global. `GET /users/me`: respostas 200 e 401, sem parâmetro nem corpo, e-mail de exemplo
`@exemplo.com`. Textos por chave `openapi.*` nos dois bundles. `task api:export` sem banco e sem chave.

### M-0009

O `jti` sai em `VerifiedAccessToken`, e a consulta de revogação cabe no `AuthenticateService`, entre a conferência e o
`findActive`. Nada dela é construído aqui.

### Para o implementador

`auth.infrastructure` tem gate de 95% de linhas: `catch` inalcançável numa linha só. O `Es256AccessTokenIssuer` já lê o
PEM; reuse essa leitura no verificador em vez de copiar.

## Decisões

**Aprovadas pelo Arthur em 2026-12-26**, as dez como recomendadas (coluna «Adotada»), sem cortar a ficha.
**D1, D2, D3 e D4 são as dele**; as demais são técnicas.

| # | Pergunta | Adotada | Alternativa | Consequência |
|---|---|---|---|---|
| D1 | «Uma leitura por requisição»: e o perfil do `/users/me`? | A checagem é uma leitura por PK em todo pedido autenticado; `/users/me` faz **mais uma**, a do perfil (2 no total) | Uma só: a autenticação lê o perfil e o leva no principal | A alternativa carrega e-mail e nome em todo pedido autenticado e faz `auth` transportar dado de `users`; a adotada custa uma consulta por PK a mais só nesta rota. Muda `MeE2E`, `MeWebTest` e as portas |
| D2 | Bearer ruim numa rota pública | Ignorado: nada é conferido nem lido | 401 também nas públicas | Com 401, o front que manda o token vencido no refresh ou no login não se recupera sozinho. Adotada: um token forjado passa calado nessas rotas, que não usam identidade |
| D3 | De onde saem os papéis | Do banco, na leitura que já se faz | Da claim `roles` | Banco: tirar o `ADMIN` de alguém vale no pedido seguinte. Claim: até 15 min de atraso, sem economia (a leitura existe de qualquer jeito) |
| D4 | Campos do `/users/me` | `id`, `email`, `displayName`, `roles`, `locale`, `timezone` | Só os quatro da resposta do cadastro | `locale` e `timezone` são o que a M-0012 edita; sem eles o front não os mostra. Ficam fora `status`, `version`, datas e `emailVerifiedAt` |
| D5 | `iss` e `aud` | Não exigidos | Emitir e exigir | A alternativa acrescenta claims ao que o ADR-0001 lista (decisão do `tech-lead`). Adotada: se outro serviço um dia usar a mesma chave, os tokens se cruzam |
| D6 | Tolerância de relógio | 0 no `exp`; 30 s no `iat` e no `nbf` | 0 em tudo; ou 60 s em tudo (padrão do Spring) | 0 em tudo recusa token recém-emitido entre instâncias com relógios tortos; 60 s no `exp` estica a sessão |
| D7 | `WWW-Authenticate` | `Bearer` sem credencial; `Bearer error="invalid_token"` com token recusado; sem `error_description` | Sempre `Bearer`, ou nenhum | RFC 6750 seção 3.1; diz só que o token não serve, nunca por quê |
| D8 | Banco fora durante a autenticação | 500 `internal` | 401; ou 503 | 401 faria o front jogar fora uma sessão boa. O 503 do catálogo é de provedor externo; a M-0009 decide o caso «Redis e Postgres fora» |
| D9 | `typ` | Ausente ou `JWT`; outro valor recusa | Não olhar | Barato, e separa o access token de um futuro token de outro tipo assinado com a mesma chave |
| D10 | Teto de tamanho | 4096 caracteres | Só o limite de cabeçalho do Tomcat (8 KB) | O token emitido tem uns 350; o teto corta o trabalho antes de decodificar |

## Tamanho

**M que passa do limite**: cerca de **22 arquivos de produção** (11 novos, 11 alterados, contando bundles e `pom.xml`) e
27 de teste. Na implementação de referência, `FiltroDoBearer` e o verificador são o grosso; o resto é porta e fiação.
**Recomendo não cortar:** separar o `/users/me` da validação deixaria a validação sem rota que a prove (o mesmo motivo que
juntou as duas no corte da M-0007), e a troca do starter é uma linha.

## Riscos declarados

- O access token já emitido segue valendo até 15 min depois de logout ou redefinição de senha (D8 da fase; a M-0009 fecha
  o logout). Bloqueio e exclusão passam a valer no pedido seguinte.
- Sem limite de taxa na rota autenticada; um token forjado custa uma verificação ECDSA, sem consulta.
- Banco fora: uma linha `ERROR` por pedido autenticado.
- A chave pública é derivada da privada no processo que valida. Separar quem valida de quem assina pede
  `FINTRACK_JWT_PUBLIC_KEY` e rotação de `kid` (fora da Fase 1).
- O `JwtAdulteradoE2E` adianta o `TestClock` em 15 min num contexto compartilhado; o relógio só anda para a frente.
- O `ControladorDeIdentidade` é de teste: a autoridade `ROLE_ADMIN` só ganha rota de produto na M-0016.

## Varredura do raio

Comandos, na raiz (`G='grep -rnI --exclude-dir=target --exclude-dir=.git --exclude-dir=node_modules'`):

| Comando | Achado | Destino |
|---|---|---|
| `$G 'SecurityConfig\|@WebMvcTest\|FundacaoHttpDoSlice' backend/src/test` | 10 fatias importam a fundação, que varre `com.fintrack.security`: sem um `Authenticate` todas param de subir | `FundacaoHttpDoSlice` ganha um bean que recusa tudo; as fatias não mudam |
| `$G 'implements UserStore' backend/src/test` | a classe falsa do `VerifyCredentialsServiceTest` | em `testes:` (método `buscarPerfil` somado) |
| `$G 'M-0029' backend` | javadoc do `SecurityConfig` («ainda não entraram») e comentário do `pom.xml` | em `arquivos:` |
| `$G -i 'oauth2\|resource-server' backend/src/main backend/pom.xml .trivyignore` | só o `pom.xml` | em `arquivos:` |
| `$G 'WWW-Authenticate' backend/src tests` | nada antes desta ficha | os testes novos |
| quem lista rotas (`LINHAS`, `permitAll`, `LoginNoPerfilOpenApiIT`) | `MatrizDeAutorizacao*`, `LoginNoPerfilOpenApiIT`, `OpenApiCompletudeIT` | em `testes:` |
| `$G 'users/me' docs/artifacts README.md` | nada | `api.yml` e o «Estado» do `docs/artifacts/README.md` em `arquivos:` |
| testes que esperam 401 sem cabeçalho (`MatrizDeAutorizacaoE2E`, `CabecalhosDeSegurancaIT`, `CadastroE2E`) | nenhum compara o conjunto de cabeçalhos | não mudam |

## Vermelho e conferência dos casos

No repositório o vermelho é de compilação (2026-12-26): `task test:filtro -- PomGatesTest` sai com `COMPILATION ERROR`,
e todos os erros são de símbolos que esta ficha cria:

```
AuthenticateServiceTest.java:[5,45] cannot find symbol        class AuthenticatedUser
AuthenticateServiceTest.java:[6,46] cannot find symbol        class AccessTokenVerifier
Es256AccessTokenVerifierTest.java:[41,19] cannot find symbol  class Es256AccessTokenVerifier
BearerWebTest.java:[17,45] cannot find symbol                 (Authenticate)
VerifyCredentialsServiceTest.java:[57,9] method does not override or implement a method from a supertype
```

O motivo de cada caso foi conferido num clone descartável **com stubs** (portas e classes vazias, `SecurityConfig` e
`pom.xml` como estão):

```
Tests run: 776, Failures: 25, Errors: 0   (unidade)
  BearerWebTest ...401:97 Status expected:<200> but was:<401>
  BearerWebTest ...401:106 Response header 'WWW-Authenticate' expected:<Bearer> but was:<null>
  MeWebTest ...:69 Status expected:<200> but was:<401>
  Es256AccessTokenVerifierTest.deve_aceitar_quando_a_diferenca_e_permitida:143 [typ JWT]
  PomGatesTest.deve_usar_o_nome_novo_do_starter_do_resource_server...:79
Tests run: 29, Failures: 8, Errors: 7     (MeE2E, JwtAdulteradoE2E, MatrizDeAutorizacaoE2E, OpenApiCompletudeIT,
                                           LoginNoPerfilOpenApiIT)
  JwtAdulteradoE2E:66 [controle: o forjado sem adulteração vale]
  MatrizDeAutorizacaoE2E:41 [cada rota precisa de uma linha na matriz, e cada linha de uma rota]
  MeE2E » OpenApiValidation   (a rota não está no api.yml)
```

**Passam já com o stub** (guardas, mordem contra regressão ou só com a rota pronta): as recusas do
`Es256AccessTokenVerifierTest`, os 401 de formato do `BearerWebTest`, o bearer ignorado na rota pública, a R13 sobre o
código real e, no `MeE2E`, «não consultar o banco quando a rota é pública».

Com uma **implementação de referência** (só no clone, não está no repositório):

- `task api:export` e `task cover`: verde, 776 de unidade e 291 de `*IT`/`*E2E`, gates do JaCoCo cumpridos;
- `task mutation`: 77% (218 de 282; força dos testes 96%);
- `task lint` (depois de uma correção na referência: o SpotBugs acusa `instanceof Number` repetido no `nbf`),
  `task api:check` (sem quebra no oasdiff) e `task secrets` (sobre um commit descartável): verdes;
- o passo novo do `smoke.sh`, rodado só contra um servidor de mentira: 3 `ok`, e 2 `FALHA` com o token trocado.

**Não conferido:** `task smoke` contra o compose e `task scan` (a referência não construiu a imagem).

## Pronto quando

- [ ] `task test`, `task test:it` e `task test:e2e` verdes, com os testes de `testes:` (vermelhos no `expectativa_commit`)
- [ ] `task cover` verde (gate PACKAGE de `com.fintrack.auth*`, 95% e 85%)
- [ ] `task mutation` com 70% ou mais
- [ ] `task lint`, `task api:check`, `task db:check` (nenhuma migration) e `task secrets` verdes
- [ ] `task smoke` verde, com o passo `/users/me` (200 com o token do login, 401 sem ele)
- [ ] `task scan` verde (a dependência muda de nome)
- [ ] `docs/artifacts/api.yml` com a rota e o esquema `bearer`, e o «Estado» do `docs/artifacts/README.md`, no mesmo commit
- [ ] `git diff <expectativa_commit> -- backend/src/test tests` vazio no diff da implementação

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

- `task confrontar`: CONFORME | DIVERGE (colar o relatório)
- Suíte: `<comando>` → verde? o que ficou vermelho?
- O diff faz o **O quê**? Só isso? O que entrou a mais, o que ficou de fora:
- **Veredito: CONFORME | DIVERGE**
- **Causa** (`E`/`I`/`R`/`D`/`?`, com evidência):
- Commits:
