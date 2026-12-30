# Armadilhas de rota, exceção de domínio e contrato OpenAPI

Vale para toda ficha que criar rota, exceção de domínio ou exemplo de OpenAPI (M-0007 em diante). Origem: M-0006, que
levou várias rodadas para descobrir cada item (`docs/mudancas/M-0006-cadastro-de-usuario-com-consentimento.md`, seções
«Prova de que os testes mordem» e `## Confronto`).

## 1. `AccessDeniedException` anônima vira 401, não 403

O `ManipuladorDeProblemas` devolve a `AccessDeniedException` ao filtro de segurança quando o chamador é anônimo, e o filtro
responde **401**. Para recusar com **403** uma rota pública (o cadastro fechado em `FIRST_USER_ONLY`), lance
`com.fintrack.shared.problem.AcessoProibidoException`, mapeada no `ManipuladorDeProblemas` para 403 `forbidden`.
Uso de referência: `backend/src/main/java/com/fintrack/users/application/RegisterUserService.java`. Exceção de domínio nova
sem mapeamento no `ManipuladorDeProblemas` dá 500: a prova fica em `ProblemasDeDominioWebTest`.

## 2. O validador de contrato dos `*E2E` valida também o pedido

`ApiClient.comContrato` (`backend/src/test/java/com/fintrack/testsupport/ApiClient.java`) instala o
`OpenApiValidationFilter` (swagger-request-validator) contra `docs/artifacts/api.yml`. Ele valida resposta **e pedido**:
recusa e-mail com TLD `.test`, corpo inválido e campo extra, no próprio cliente, antes de o servidor ser medido.

- Os e-mails da suíte usam `@exemplo.com`, nunca `.test`.
- Pedido propositalmente inválido sai por `ApiClient.semContrato(porta)` (mesma classe), que não instala o filtro; é o
  servidor que se quer medir. Exemplo: `backend/src/test/java/com/fintrack/users/CadastroE2E.java`.
- Rota nova precisa estar no `api.yml` (`task api:export`) antes de qualquer `*E2E` dela passar.

## 3. Mensagem de falha de partida em ASCII; descrição do OpenAPI vira chave

`backend/src/test/java/com/fintrack/shared/SemMensagemSoltaTest.java` barra literal acentuado em código de produção,
inclusive em `IllegalStateException` de falha de partida. Duas saídas:

- mensagem de falha de partida **sem acento** (ASCII);
- texto que o usuário lê por chave de `messages.properties` e `messages_pt_BR.properties`, as duas com as mesmas chaves.
  As descrições do OpenAPI são chaves `openapi.*` (ex.: `openapi.problema`) nos dois bundles, resolvidas porque
  `springdoc.api-docs.resolve-schema-properties` está ligado.

## 4. Exemplos de erro do OpenAPI: customizer com tabela status → código

`backend/src/main/java/com/fintrack/shared/openapi/OpenApiConfig.java` tem um `OpenApiCustomizer` que acrescenta exemplo a
toda resposta `application/problem+json` sem exemplo, montado pela `FabricaDeProblemas`. A tabela `CODIGO_POR_STATUS` tem de
bater com o catálogo do ADR-0004 §2. Até a M-0006 ela trazia 502 no lugar de 503 para `provider-unavailable`; nenhuma
operação o documentava, então nada acusou. O guarda agora é
`backend/src/test/java/com/fintrack/shared/openapi/ExemplosDeErroTest.java`: código novo no catálogo pede entrada na tabela.

## 5. SpotBugs quebra o `task lint` em dois padrões

- `record` com `List`/`Set` (`EI_EXPOSE_REP`): cópia defensiva no construtor compacto (`List.copyOf`, `Set.copyOf`).
  Exemplo: `users/application/port/in/RegisteredUser.java`.
- Serviço cujo construtor lança (`CT_CONSTRUCTOR_THROW`): a classe tem de ser `final`
  (`RegisterUserService` é `final`).

## 6. O hook de segredos recusa até mutante de confronto

`.claude/hooks/check-secrets.py` recusa um `Edit` que ponha senha em literal de `toString()` (ex.:
`"RegisterUserCommand[password=" ...`), mesmo como mutante. Esse mutante fica **sem prova** de mordida e isso é declarado no
confronto; o hook não se contorna. A cobertura do caso fica no teste de unidade (`ContratoDoCadastroTest`).

## 7. Rodar um `*IT` ou `*E2E` sozinho

Não há alvo de IT por classe. Use `task test:filtro -- <Classe>` (`Taskfile.yml`): o alvo repassa `-Dtest=<Classe>`, por isso
serve para unidade e também para `*IT` e `*E2E`.

## 8. O cliente com contrato não manda parâmetro de consulta vazio

Nos E2E, o validador do `ApiClient` dá `?q=` ou `?tag=` como ausente e recusa o pedido antes de ele sair, com «Parameter
'tag' is required but is missing», mesmo com `required: false` e com `allowEmptyValue: true`. Nenhum `api.yml` resolve. O
caso de valor vazio ou em branco sai por `ApiClient.semContrato` (M-0050 e M-0053).
