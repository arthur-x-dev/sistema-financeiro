---
id: M-0029
titulo: Validar o bearer na cadeia de segurança e abrir a primeira rota USER (GET /api/v1/users/me)
origem: docs/fases/fase-1.md, seção «M-0029» (corte da M-0007 aprovado pelo Arthur em 2026-12-22); ADR-0001 (seções 2 e 4); ADR-0002 (4.2); ADR-0004; TODO.md (nome novo do starter)
status: fechada
expectativa_commit: 7e761db
ultimo_commit: 720b135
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

- [x] `task test`, `task test:it` e `task test:e2e` verdes, com os testes de `testes:` (vermelhos no `expectativa_commit`)
- [x] `task cover` verde (gate PACKAGE de `com.fintrack.auth*`, 95% e 85%)
- [x] `task mutation` com 70% ou mais
- [x] `task lint`, `task api:check`, `task db:check` (nenhuma migration) e `task secrets` verdes
- [x] `task smoke` verde, com o passo `/users/me` (200 com o token do login, 401 sem ele)
- [x] `task scan` verde (a dependência muda de nome)
- [x] `docs/artifacts/api.yml` com a rota e o esquema `bearer`, e o «Estado» do `docs/artifacts/README.md`, no mesmo commit
- [x] Os commits de implementação não tocam `backend/src/test` nem `tests` (teste só muda em commit do `qa-tester`: a
      expectativa e a emenda)

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

Sobre o HEAD `b77265d` (expectativa `7e761db`), em 2026-12-26.

**Veredito: DIVERGE** — um cabeçalho JOSE `null`, sem chave nenhuma, vira 500 e linha `ERROR`, onde a ficha pede 401.

### O que diverge

`Authorization: Bearer bnVsbA.e30.AA` (o cabeçalho decodifica para o JSON `null`; ` null ` faz o mesmo):

- `Es256AccessTokenVerifier.verify` **lança** `NullPointerException` (`com.nimbusds.jose.util.JSONObjectUtils.getGeneric`), que o
  `catch (ParseException | JOSEException | IllegalArgumentException)` não pega;
- contra a aplicação real: **500** `internal`, sem `WWW-Authenticate`, com `ERROR` e a pilha no log (cerca de 10 mil
  caracteres por pedido). O token não vai ao log. O pedido não exige conta nem chave: a leitura é anterior à assinatura;
- contraria «JWE e lixo viram recusa, nunca exceção», «token adulterado é o mesmo 401» (**O quê**) e o javadoc da própria
  porta («texto malformado é recusa, não exceção»). O D8 reserva o 500 para falha da nossa infraestrutura.

Nenhum teste da suíte cobre o caso: a lacuna é da expectativa, a regra estava escrita.

### Relatório mecânico e suíte

- `task confrontar -- M-0029`: `CONFORME (mecânico)`, 25 arquivos, todos em `arquivos:`.
- `git diff 7e761db..b77265d -- backend/src/test tests`: vazio.
- `task cover` (clone no HEAD): 776 de unidade e 291 de `*IT`/`*E2E`, 0 falhas, gates do JaCoCo cumpridos.
- `task mutation` (clone): 77% (215 de 281; força dos testes 96%). `task lint` (clone): 0 violações, 0 do SpotBugs.
- `task db:check` e `task secrets` (repositório principal): verdes.
- Os itens marcados no **Pronto quando** valem para `b77265d`: a correção pede rodá-los de novo.
- `task smoke`, `task scan` e `task api:check`: logs do implementador, lidos e não repetidos. Smoke com os três `ok` de
  `/users/me` e «tudo respondeu»; scan com 0 vulnerabilidades; oasdiff sem quebra.

### O diff contra o pedido

Faz o pedido e só o pedido: portas, cadeia, `/users/me`, `bearer` no `api.yml`, «Estado» do README, starter renomeado.
Nada de logout, revogação, claim nova, migration ou configuração. `artefatos:` confere (os dois mudaram no commit) e nada em
`regras:` 2 e 4 foi contrariado. Escolhas que a ficha não fixava:

- `ChaveEs256` e a pública derivada: emissão e validação combinam nos dois formatos de PEM (testes e E2E). Aceito.
- `catch` de `IllegalArgumentException`: necessário (sem ele, 6 erros). Estreito demais para o que o Nimbus lança.
- `PUBLICAS` único: cumpre «declare a lista uma vez».
- Bearer malformado como «sem credencial» (`WWW-Authenticate: Bearer`): coerente com «só `Bearer <um token>`».
- `LOG.error` com a pilha: sem token no log, inclusive no 500 acima.

Observações, que não mudam o veredito:

- com dois cabeçalhos `Authorization`, vale o primeiro;
- o 401 da corrida (conta bloqueada entre a autenticação e a leitura do perfil, `MeController`) sai sem `WWW-Authenticate`;
- `iat`/`nbf` gigantes (`9223372036854775807`) estouram e são aceitos; só quem tem a chave privada produz um.

### Sondas (descartáveis, só no clone)

Cabeçalhos e claims hostis (aninhamento fundo, `jwk` com privada, `b64`, `crit`, `x5*`, números gigantes e fracionários,
claims repetidas) e 300 mil cabeçalhos mutados ao acaso: fora o `null`, só recusa ou aceite correto. Na aplicação real:
`;` 400; barra final, caixa e `%xx` não abrem rota; rota pública ignora o token; HEAD exige o bearer; preflight 200; 1500
pedidos intercalados em 16 threads sem contexto vazando (500×200, 1000×401).

### Mutantes (um por vez, no clone; sha256 conferido depois de cada restauração)

Unidade: `Es256AccessTokenVerifierTest`, `AuthenticateServiceTest`, `BearerWebTest`, `MeWebTest`. Banco: `MeE2E`,
`JwtAdulteradoE2E`. Originais: verificador `53d2f325b7f8`, filtro `309991d84a22`, `SecurityConfig` `fca845259b33`, entry
point `c1860826328c`, serviço `bbedd8150f4e`, `UserStoreJdbc` `6ecb18d4a0da`.

| Mutante | sha mutado | Quem matou |
|---|---|---|
| sem conferir `alg` | `1e454adae54a` | **sobreviveu**, equivalente: o `ECDSAVerifier` de P-256 só aceita ES256 |
| sem conferir `kid` | `59cac193833f` | `[kid desconhecido]`, `[sem kid]` |
| sem conferir `typ` | `b1cffd4191b5` | `[typ de outro tipo de token]` |
| chave do `jwk` do cabeçalho | `7a5ba0dc2279` | `[jwk do intruso no cabeçalho]` |
| assinatura ignorada | `7983325848b4` | 9 casos (DER, zerada, um bit, outra chave…) |
| claims lidas antes da assinatura | `e4e3dda4d469` | **sobreviveu**, sem comportamento observável; a ordem do código está certa por leitura |
| sem a regex das três partes | `6abee5201722` | **sobreviveu, falta teste**: o Nimbus verifica o token com `=`, `~`, espaço ou `\n` |
| teto `>` → `>=` | `d34b2abb2717` | **sobreviveu, falta teste** da fronteira |
| sem teto | `fb9337a97ef6` | `deve_recusar_quando_o_token_passa_de_4096...` |
| `exp` aceito em `agora == exp` | `202d07cafab5` | `[exp igual a agora]` |
| tolerância 31 s | `88d903884853` | `[iat 31 s]`, `[nbf 31 s]` |
| tolerância 29 s | `77bee83c6b3c` | `[iat 30 s]`, `[nbf 30 s]` |
| UUID abreviado aceito | `348e72158ab8` | `[sub UUID abreviado]` |
| sem `catch` de `IllegalArgumentException` | `a57b76b75414` | 6 erros |
| filtro confere rota pública | `7df2bb4e214e` | `deve_ignorar_o_authorization_na_rota_publica` |
| desafio sem `invalid_token` | `d9c39813e322` | `BearerWebTest:117` |
| entry point sem `WWW-Authenticate` | `3ee010577e36` | `BearerWebTest:106` |
| banco fora vira 401 | `9dfe5caae285` | `deve_responder_500_internal...` |
| sem `ROLE_` | `2bb2522d3e80` | papel `ADMIN` e contexto |
| esquema sensível à caixa | `d394475c0a06` | `...bearer_minusculo` |
| filtro antes do CORS | `f6998498c999` | `...cabecalhos_de_cors_no_401` |
| rotas públicas em qualquer método | `be32af41fc8c` | `...quando_o_metodo_da_rota_publica_e_outro` |
| papéis fixos, não os do banco | `2f12cb920c42` | `AuthenticateServiceTest:47` |
| duas leituras na autenticação | `24427f2c4b3e` | `AuthenticateServiceTest:48` e `:75` |
| `BUSCA_ATIVO` sem status e `deleted_at` | `ba92bbf28cd1` | `MeE2E...usuario_deixa_de_valer` (3) |
| `BUSCA_PERFIL` sem status e `deleted_at` | `ac9f40115c0b` | **sobreviveu, falta teste** |

### Testes que faltam (do `qa-tester`, antes da correção)

1. `Es256AccessTokenVerifierTest`: cabeçalho `null` e ` null ` devolvem vazio; `JwtAdulteradoE2E`: o mesmo token é 401
   `invalid_token`.
2. `Es256AccessTokenVerifierTest`: token bom com `=`, `~` ou espaço na assinatura é recusado.
3. `Es256AccessTokenVerifierTest`: 4096 caracteres é aceito, 4097 é recusado (bem assinados).
4. `buscarPerfil` de usuário bloqueado, em exclusão ou apagado devolve vazio (IT ou `MeE2E`).

### Causa proposta (quem confirma é o Arthur)

- **`I`**: a regra estava escrita na ficha; o `catch` do verificador não cobre o `NullPointerException` do parser.
- **`E`** (secundária): a lista de «lixo» dos testes não tinha o JSON `null`, nem os casos 2 a 4; a suíte ficou verde com o
  defeito.

Commits: `7e761db` (expectativa), `b77265d` (implementação). O confronto não commitou nada.

### 2ª rodada (HEAD `720b135`, em 2026-12-26)

**Veredito: CONFORME** — o defeito fechou, os casos 1 a 4 da emenda estão verdes e nenhum outro apareceu.

- **Correção** (`720b135`, um arquivo): o `catch` de `verify` passa de `IllegalArgumentException` a `RuntimeException`.
- **Testes:** `dfd16ea` tem as mesmas linhas do patch da emenda; `b77265d` e `720b135` não tocam `backend/src/test` nem
  `tests`.
- **`task confrontar -- M-0029`:** `CONFORME (mecânico)`, 25 arquivos, de `7e761db` a `720b135`.
- **Rodados aqui:** `task cover` (clone) com 788 de unidade e 296 de `*IT`/`*E2E`, 0 falhas, gates cumpridos; `task lint`
  (clone) com 0 violações e 0 do SpotBugs; `task db:check` e `task secrets` (principal) verdes.
- **Logs do implementador, lidos:** `task mutation` 77% (216 de 281; força 96%); `task smoke` com os três `ok` de
  `/users/me` e «tudo respondeu»; `task api:check` sem quebra; `task scan` com 0 vulnerabilidades.
- **Mutante** (clone): o `catch` de volta ao anterior morre em `...cabecalho_jose_nao_e_um_objeto_json` (`null` e
  ` null `). sha `53ea2e0b6034` → `86750ca171e6` → `53ea2e0b6034`. Os outros 26 não foram repetidos.

**O que o `catch` largo pode esconder.** Dentro do `try` só há leitura do texto, conferência de assinatura, claims e o
`Clock`. Banco e rede ficam fora: a falha deles continua 500 com `ERROR` no filtro. Um erro de programação ali (um `kid` ou
`Clock` nulo, um defeito novo na leitura) viraria 401 **sem linha de log**. Não passa calado na suíte, que exige token bom
aceito, e a configuração recusa `kid` e chave em branco na subida. Aceito.

**`Throwable` que um cliente sem chave provoque.** Nenhum encontrado. Aninhamento de `[` e de `{` até o teto de 4096, no
cabeçalho e em `jwk`, `crit` e `x5c`, é recusado mesmo numa thread com 128 KiB de pilha (o leitor JSON limita a
profundidade). 450 mil cabeçalhos mutados ao acaso não lançaram nada.

**Sondas repetidas** (descartáveis, no clone): cabeçalhos, corpos e `exp` hostis são recusados. Na aplicação real, `null`,
aninhados e bearer de até 7600 caracteres dão 401 `invalid_token`, sem `ERROR` no log; acima do limite de cabeçalho do
Tomcat, 400 (anterior a esta mudança, item de `/error` no `TODO.md`); rotas, HEAD, OPTIONS, preflight e os dois cabeçalhos
`Authorization` como na 1ª rodada; 1500 pedidos concorrentes sem contexto vazando (500×200, 1000×401); token fora do log.

**Ficam como observação**, sem mudar o veredito: as três da 1ª rodada (primeiro `Authorization` vale; 401 da corrida sem
`WWW-Authenticate`; `iat`/`nbf` gigantes aceitos só com a chave privada). Os itens do **Pronto quando** foram reconfirmados
em `720b135`.

**Causa da 1ª rodada** (`I`, com `E` secundária): segue proposta, à espera do Arthur.

Commits: `dfd16ea` (testes da emenda), `720b135` (correção). O confronto não commitou nada.

## Emenda (casos do 1º confronto)

**Testes escritos e provados num clone em `0d51097`** pelo `qa-tester` e aplicados aqui, sem alteração, num commit próprio
antes da correção. A ficha voltou a `expectativa` para isso, como na Emenda 1 da M-0010: reaberta como `em-execucao`, o
hook de escopo os recusava, com razão. Nenhum arquivo de teste novo.

| Caso | Teste | Situação contra o código atual |
|---|---|---|
| 1. cabeçalho JOSE que não é objeto | `Es256AccessTokenVerifierTest.deve_recusar_sem_lancar_quando_o_cabecalho_jose_nao_e_um_objeto_json` e `JwtAdulteradoE2E.deve_responder_401_e_nunca_500_quando_o_cabecalho_jose_e_null` | **vermelho** em `null` e ` null `; `[]`, `1`, `"test"` e `true` já são recusados (guardas) |
| 2. caractere de fora na assinatura boa | `...deve_recusar_quando_a_assinatura_boa_leva_um_caractere_que_nao_e_base64url` | verde |
| 3. fronteira do teto | `...deve_aceitar_4096_caracteres_e_recusar_4097_quando_os_dois_sao_bem_assinados` | verde |
| 4. perfil de quem deixou de valer | `MeE2E.deve_nao_achar_o_perfil_quando_o_usuario_deixa_de_valer` (pela porta `FindProfile`) | verde |

Saída vermelha do caso 1:

```
Es256AccessTokenVerifierTest...nao_e_um_objeto_json:249 » NullPointer Cannot invoke "java.util.Map.get(Object)" because "o" is null   (2x)
Tests run: 66, Failures: 0, Errors: 2
JwtAdulteradoE2E.deve_responder_401_e_nunca_500...:102  status 500 "urn:fintrack:problem:internal", expected: 401                    (2x)
Tests run: 16, Failures: 2, Errors: 0   (JwtAdulteradoE2E e MeE2E)
```

Mutantes dos casos 2 a 4 (no clone, um por vez, sha256 restaurado):

| Mutante | sha original → mutado | Quem matou |
|---|---|---|
| sem a regex das três partes | `53d2f325b7f8` → `6abee5201722` | caso 2, 5 de 5 |
| teto `>` → `>=` | `53d2f325b7f8` → `d34b2abb2717` | caso 3 |
| `BUSCA_PERFIL` sem status e `deleted_at` | `6ecb18d4a0da` → `ac9f40115c0b` | caso 4, 3 de 3 |

Commits: `7e761db` (expectativa), `b77265d` (implementação), `dfd16ea` (testes da emenda), `720b135` (correção).
