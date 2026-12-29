---
id: M-0032
titulo: Fazer o erro do /error e do conector do Tomcat seguir o catálogo
origem: ADR-0004 (P3, «vira ficha própria antes da M-0017») e TODO.md, item «`/error` fora do catálogo»
status: expectativa
expectativa_commit:
arquivos:
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/java/com/fintrack/shared/web/CorrelationIdFilter.java
  - backend/src/main/resources/application.yml
  - docs/adr/0004-*.md   # só a exceção da C6 para o TRACE, pelo tech-lead (P1)
fora_do_escopo:
  - "`security/**`: o StrictHttpFirewall não muda e o `/error` continua público"
  - "`docs/artifacts/api.yml`, bundles de mensagem e `I18nCompletude`: nenhum código novo no catálogo"
  - "O status que o firewall e o conector já dão a cada recusa (400, 405, 414, 417, 501, 505)"
  - "Cabeçalhos de segurança nas respostas de erro e a linha de log do Tomcat"
  - "`sort=` vazio, U+0000 em texto e exemplos do OpenAPI (M-0033 e M-0035)"
testes:
  - backend/src/test/java/com/fintrack/shared/ErroForaDoDispatcherIT.java
artefatos: []                  # api.yml inalterado (OpenApiSnapshotIT verde na referência)
regras: []
---

## O quê
Todo erro da porta da aplicação que hoje sai pelo `BasicErrorController` ou pela página HTML do Tomcat passa a sair em
`application/problem+json`, com código do catálogo do ADR-0004, `correlationId` igual ao cabeçalho `X-Correlation-Id` e o
mesmo status de antes. Duas mudanças de status: o pedido direto a `/error` passa de 500 a 404, e o formulário quebrado em
`PUT`/`PATCH`/`DELETE` sem token passa de 500 a 401.

## Por quê
A regra C1 do ADR-0004 vale para essas respostas e não é cumprida. Medição de 2026-12-29 (socket cru, contexto completo,
Tomcat 11.0.30); a tabela da M-0024 envelheceu, porque o firewall hoje já devolve `X-Correlation-Id`.

**Chega à aplicação** (`/error`, atendido pelo `BasicErrorController`, JSON `{timestamp,status,error,path}`):

| Caso | Hoje | `X-Correlation-Id` |
|---|---|---|
| `;`, `//`, `%2e`, `%2e%2e`, `..`, `%25`, `%0d%0a`, método `FOO` (firewall) | 400 | sim |
| `TRACE` | 405, `Allow: HEAD, DELETE, POST, GET, OPTIONS, PUT` | não |
| exceção ou `Error` em filtro (filtro de teste) | 500 | sim |
| `PUT`/`PATCH`/`DELETE` com formulário `a=%zz`, sem token (`FormContentFilter`) | 500 e log `ERROR` | sim |
| `GET`/`POST /error`, com ou sem `Authorization` | 500, `"status":999,"error":"None"` | sim |
| `GET /error` com `Accept: text/html` | página «Whitelabel» | sim |

**Só o conector vê** (página HTML do Tomcat, sem `X-Correlation-Id`):

| Caso | Hoje |
|---|---|
| `%2f`, `%5c`, `\` crua, `%00`, `%zz`, `/../x` | 400 |
| cabeçalho de 20 mil, 200 cabeçalhos, linha sem alvo ou com espaço, método que não é token | 400 |
| sem `Host`, `Host` inválido, dois `Host`, `Content-Length` não numérico, caractere de controle em cabeçalho | 400 |
| linha de requisição de 20 mil | 414 |
| `Expect` desconhecido | 417 |
| `Transfer-Encoding` desconhecido, `CONNECT` | 501 |
| `HTTP/9.9` | 505 |

Já certos e que ficam: `/actuator/env` 404 `not-found`; rota protegida, rota desconhecida e `/error/x` sem token, 401;
413 de multipart em `/error` (`ConteudoGrandeIT`). `OPTIONS *` responde 200 e não é erro.

## Como
A aplicação alcança os dois grupos.
- **Despacho de erro:** um `ErrorController` próprio em `shared/problem`, no lugar do `BasicErrorController`, escondido do
  OpenAPI, que escreve o `ProblemDetail` direto na resposta (sem negociar `Accept`). Status do atributo do contêiner; sem
  atributo (pedido direto), 404.
- **Conector:** uma `ErrorReportValve` própria no lugar da padrão do Tomcat, instalada por customizador do Tomcat.
- **Código:** 405 é `method-not-allowed`; 404 é `not-found`; o resto dos 4xx, `request-rejected`; os 5xx, `internal` (C4).
- **`correlationId`:** o que já está no cabeçalho da resposta; senão o do cliente, se for UUID; senão um novo. A validação
  do UUID é a do `CorrelationIdFilter`, exposta por ele.
- **`instance`:** no despacho, o caminho original sem query e cortado no primeiro `;`; no conector, `/`.
- **Formulário:** desligar o `FormContentFilter` (`spring.mvc.formcontent.filter.enabled: false`): a API só fala JSON.

**Referência de implementação:** houve, num clone fora da árvore (três classes em `shared/problem`, o método exposto no
`CorrelationIdFilter` e a propriedade); os 48 casos passaram, com `OpenApiSnapshotIT`, `OpenApiCompletudeIT`,
`ConteudoGrandeIT`, matriz e ArchUnit verdes. Não entra no commit.

## Decisões (recomendada → alternativa)

- **P1, decidida pelo Arthur em 2026-12-29: a recomendada. `Allow` do `TRACE`.** A regra C6 pede no 405 «os métodos que a rota aceita». No `TRACE` quem
  recusa é o Tomcat, e a lista dele é a mesma para toda rota e não tem `PATCH`. → manter a lista do servidor, como exceção
  declarada da C6. → alternativa: calcular os métodos da rota no `ErrorController`; ou responder `request-rejected`, que
  muda a tabela do ADR-0004. O teste só exige `Allow` não vazio, sem `*` e sem `TRACE`, e serve às duas primeiras.
- **Gate de 2026-12-29:** D1 a D5 seguiram as recomendadas, sob o aval geral do Arthur.
- **D1:** pedido direto a `/error` responde 404 `not-found`. → `request-rejected`; ou 401, contra a M-0001.
- **D2:** `instance` como no «Como». → `/` em todo erro de fora do `DispatcherServlet` (mais fechado, menos útil); ou o
  caminho cru (leva `;jsessionid=` para o corpo).
- **D3:** tratar o conector com válvula própria. → só o `/error`, e declarar o HTML do conector como dívida.
- **D4:** desligar o `FormContentFilter`. → mantê-lo: o 500 sai `internal` em `problem+json`, e qualquer anônimo segue
  provocando 500 com log `ERROR`. Os casos do formulário sairiam da suíte.
- **D5:** 501 e 505 saem `internal`, como a C4 manda, embora a causa seja do cliente. → mudar a C4 (ADR).

## O que a ficha não cobre, e por quê

- **Cabeçalhos de segurança:** as respostas do firewall, do `TRACE` e do 500 de filtro saem hoje sem `X-Content-Type-Options`,
  `X-Frame-Options` e `Cache-Control`, e as do conector também. Não é o catálogo; fica sem teste.
- **Log:** a linha `ERROR` do Tomcat para exceção em filtro sai sem `correlationId` (medido em 6 de 6 linhas), então o
  suporte não a acha pelo código do corpo. Candidato a item no `TODO.md`.
- **Porta de gestão (8081):** não medida; não se sabe se o controller e a válvula valem lá.
- **Não medidos:** `HEAD`, 408 por cliente lento, erro depois da resposta começada, `Accept-Language` diferente de pt-BR.
- **Gate de mutação:** `shared.problem` e `shared.web` não estão no `mutation:diff` (`Taskfile.yml`), e as provas são
  todas de IT: o PIT não vê esta mudança.
- **Nginx (ADR-0003):** ainda não existe; o que ele recusar antes da aplicação não passa por aqui.

## Pronto quando
- [ ] `task test:filtro -- ErroForaDoDispatcherIT` passa: 48 casos (hoje 43 vermelhos e 5 guardas verdes)
- [ ] `task test:filtro -- 'ConteudoGrandeIT,OpenApiSnapshotIT,OpenApiCompletudeIT,MatrizDeAutorizacao*'` verde
- [ ] `task test`, `task test:it`, `task test:e2e` e `task lint` verdes; `docs/artifacts/api.yml` sem diff
- [ ] `GET /api/v1/users/me;x=1` responde 400 `request-rejected`, e `GET /api/v1/%zz` também, sem HTML

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
