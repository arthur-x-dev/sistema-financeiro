---
id: M-0035
titulo: Publicar no api.yml só exemplo de erro que a rota produz e marcar como required o que a resposta nunca omite
origem: TODO.md (achados dos confrontos da M-0013 e da M-0016); ADR-0001 (seção 2); ADR-0004 (seção 4)
status: expectativa
expectativa_commit:
arquivos:
  - backend/src/main/java/com/fintrack/shared/openapi/**
  - backend/src/main/java/com/fintrack/shared/paging/Pagina.java
  - backend/src/main/java/com/fintrack/auth/api/*Controller.java   # só a declaração local de exemplo
  - backend/src/main/java/com/fintrack/users/api/*Controller.java
  - backend/src/main/java/com/fintrack/users/api/admin/AdminUsersController.java
  - docs/artifacts/api.yml
fora_do_escopo:
  - "Comportamento em execução: nenhuma resposta, status, validação ou mensagem muda; só o documento publicado."
  - "Status de erro que a rota produz e o contrato não documenta."
  - "Textos novos ou alterados em `messages*.properties`."
  - "Os campos de pedido (`required` de `*Request`) e os exemplos de pedido e de sucesso."
  - "`Taskfile.yml`, `backend/pom.xml`, `TODO.md`, `frontend/**`."
testes:
  - backend/src/test/java/com/fintrack/contract/ContratoPublicadoTest.java
  - backend/src/test/java/com/fintrack/contract/ExemplosDeErroReaisE2E.java
artefatos:
  - docs/artifacts/api.yml
regras: [1]
---

## O quê
No `docs/artifacts/api.yml`, todo exemplo de erro é uma resposta que a própria rota dá (campo, mensagem, `instance`), e todo
campo de resposta que a API nunca omite está em `required`.

## Por quê
`shared/openapi/OpenApiConfig.java` monta o exemplo com `field: email` para toda rota que não seja uma das duas exceções
(`REDEFINICAO`, `LISTAGEM_DE_USUARIOS`), e passa o caminho com `{…}` à fábrica, que o troca por `/`. A `Pagina` e a
`Metadados` não declaram `requiredMode`.

### Lista medida (varredura do `api.yml` inteiro, 16 operações)

| Rota | Status | Hoje no exemplo | O que a rota devolve |
|---|---|---|---|
| `PUT /api/v1/users/me/password` | 400 | `email`, «deve ser um e-mail válido» | o corpo não tem e-mail (`currentPassword`, `newPassword`) |
| `POST /api/v1/users/me/consents` | 400 | idem | `purpose`, `policyVersion` |
| `DELETE /api/v1/users/me` | 400 | idem | `currentPassword` |
| `PATCH /api/v1/users/me` | 400 | idem | `displayName`, `locale`, `timezone`, `If-Match`, `body` |
| `GET /api/v1/users/me/data-exports/{id}` | 400 | idem, e `instance: /` | `id`, «O valor informado não tem o formato esperado.»; `instance` com o caminho |
| `GET /api/v1/users/me/data-exports/{id}` | 401, 404 | `instance: /` | o caminho pedido |
| `DELETE /api/v1/users/me/consents/{purpose}` | 400 | `email`, e `instance: /` | `purpose`, mesmo texto de formato; o caminho |
| `DELETE /api/v1/users/me/consents/{purpose}` | 401, 404, 409 | `instance: /` | o caminho pedido |

Certos, e não mudam: o 400 de `register`, `login`, `password/forgot` (`email`), `password/reset` (`token`) e
`GET /admin/users` (`size`); o `instance` de toda rota sem parâmetro de caminho; o `type` e o `status` de todos os exemplos
(conferidos pelo `OpenApiCompletudeIT` e, o código, por leitura dos `throw`); os dois 401 do `refresh`.

| Esquema de resposta | Campos sem `required` que sempre vêm |
|---|---|
| `Metadados` | `number`, `size`, `totalElements`, `totalPages` (primitivos) |
| `PaginaAdminUserResponse` | `content`, `page` |
| `Problema` | `correlationId` (posto pela `FabricaDeProblemas`; o `CorrelationIdFilter` roda antes de tudo) |

Opcionais de verdade, e continuam: `ConsentResponse.policyVersion|grantedAt|revokedAt` e
`DataExportResponse.completedAt|expiresAt|data` (`@JsonInclude(NON_NULL)`), e `Problema.errors`. Os demais esquemas de
resposta (`LoginResponse`, `CadastroResponse`, `MeResponse`, `AdminUserResponse`, `ConsentsResponse`, `ErroDeCampo`) já
estão completos.

## Como
Uma regra no customizer, a partir da própria operação (tipos do handler, via `OperationCustomizer` com `HandlerMethod`, ou
o que o executor achar equivalente). Somem `REDEFINICAO`, `LISTAGEM_DE_USUARIOS` e o `default -> "email"`.

Campo e mensagem do 400, na primeira que casar:
1. a rota declara, no próprio método do controller, o caso que quer mostrar (chave do bundle, nunca texto): `reset`
   (`token`, `validation.reset-token`) e `admin/users` (`size`, `validation.paginacao`);
2. corpo com `@Email`: o campo e a mensagem do `@Email`;
3. primeiro componente `@NotNull` ou `@NotBlank` do corpo: a mensagem da restrição (é o que sai com o campo ausente);
4. cabeçalho obrigatório: `validation.obrigatorio` (o `PATCH` cai aqui, com `If-Match`);
5. primeiro parâmetro tipado (UUID, enum, inteiro): `validation.tipo`;
6. sem nada disso: `body`, `validation.corpo` (o `ExemplosDeErroTest` chama o customizer com operação vazia e exige `errors[]`).

`instance`: o caminho com cada `{parâmetro}` preenchido. UUID fixo de exemplo; enum, o primeiro valor; no 400, o
parâmetro que é o `field` leva um valor inválido (`exemplo-invalido`). Onde o primeiro valor não serve ao status, a rota
declara no próprio método: o 404 de `consents/{purpose}` é de `BANK_SHARING` (com `TERMS` a resposta é 409).

`required`: `requiredMode = REQUIRED` em `Pagina`, `Metadados` e `Problema.correlationId`. Depois, `task api:export`.

## Decisões (recomendada → alternativa)

**Gate de 2026-12-29:** seguiram as recomendadas, sob a autorização geral do Arthur.
1. Regra derivada, com declaração local só onde a derivada perderia informação → derivar tudo, sem declaração: `reset` e
   `admin/users` trocariam exemplos hoje certos.
2. `correlationId` passa a `required` (o contrato de erro diz que todo erro o tem) → deixar opcional e acrescentá-lo a
   `OMITIVEIS`, se houver caminho sem o filtro.
3. `required` novo em resposta **não** conta como quebra: só aperta o que o servidor promete (no oasdiff,
   `response-property-became-required` é informativo, e o `--fail-on ERR` passa). **Não medido aqui**: o `task api:check`
   para no snapshot antes do oasdiff enquanto o `api.yml` não for regerado. → Se acusar, parar e perguntar.
4. O teste guarda a lista `OMITIVEIS` → derivar do Java por reflexão: mais código para os mesmos sete campos.

## Conflito previsto
A M-0033 e a M-0034 também mudam o `api.yml` (gerado). Quem entrar depois resolve regerando com `task api:export`, nunca à
mão, e roda o `ContratoPublicadoTest` e o `ExemplosDeErroReaisE2E`: rota ou campo novo delas cai nas mesmas regras.

## O que a ficha não cobre, e por quê
- 429 e 503 dos exemplos: o E2E não os reproduz; o código foi conferido por leitura.
- 401, 403 e 409 de rota sem parâmetro de caminho: `instance`, `type` e `status` conferidos pelo teste de contrato, sem
  executar a situação.
- Status que a rota produz e não documenta: não medido.
- `correlationId` em resposta de erro gerada fora da cadeia de filtros (despacho de erro do contêiner): não medido.
- O `ExemplosDeErroReaisE2E` supõe que o pedido de exemplo mais uma conta nova bastam. Rota futura com pré-condição (um
  recurso que precise existir para chegar à validação) vai reprová-lo, e o teste se estende então.
- `required` em esquema embutido (sem nome em `components`): hoje não há; a regra só percorre os nomeados.
- Gate de mutação: `shared/openapi` e `shared/paging` não estão nos pacotes do `mutation:diff`; ele não vê esta mudança.
- A regra de derivação não tem teste unitário próprio, para não fixar o mecanismo; quem a cobra são os dois testes, sobre o
  documento gerado.

## Pronto quando
- [ ] `task test:filtro -- ContratoPublicadoTest` passa (vermelho em `expectativa_commit`)
- [ ] `task test:filtro -- ExemplosDeErroReaisE2E` passa (vermelho em `expectativa_commit`; precisa do Docker)
- [ ] `task api:export` sem diferença depois do commit, e `task api:check` verde
- [ ] `task test` e `task lint` verdes
- [ ] em `OpenApiConfig`, `grep -nE 'REDEFINICAO|LISTAGEM_DE_USUARIOS'` não acha nada

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
