---
id: M-0032
titulo: Fazer o erro do /error e do conector do Tomcat seguir o catálogo
origem: ADR-0004 (P3, «vira ficha própria antes da M-0017») e TODO.md, item «`/error` fora do catálogo»
status: fechada
expectativa_commit: 6c579e5
ultimo_commit: e1e3e0a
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
- [ ] `task test:filtro -- ErroForaDoDispatcherIT` passa: 52 casos (48 da expectativa, que em 6c579e5 eram 43 vermelhos e 5
  guardas verdes; 4 da emenda do confronto, sobre o `correlationId` sem UUID do cliente)
- [ ] `task test:filtro -- 'ConteudoGrandeIT,OpenApiSnapshotIT,OpenApiCompletudeIT,MatrizDeAutorizacao*'` verde
- [ ] `task test`, `task test:it`, `task test:e2e` e `task lint` verdes; `docs/artifacts/api.yml` sem diff
- [ ] `GET /api/v1/users/me;x=1` responde 400 `request-rejected`, e `GET /api/v1/%zz` também, sem HTML

## Confronto

Feito em 2026-12-29 por um `qa-tester` que não escreveu a expectativa nem o código, sobre a árvore sem commit em cima de
6c579e5 (`expectativa_commit`).

**Veredito: DIVERGE**, por um item de documentação; o comportamento do código confere com a ficha.

| # | O que precisa mudar | Causa proposta | Evidência |
|---|---|---|---|
| 1 | O ADR-0004 ganhou, além da exceção da C6, duas notas «em execução»/«segue aberto» (seção das consequências e linha P3 da tabela). Tirá-las, ou o Arthur ampliar o comentário de `arquivos:`. Ficando, envelhecem no fechamento. | `I` | `arquivos:` diz «só a exceção da C6 para o `TRACE`»; dois hunks do diff do ADR estão fora disso |

A nota da C6 em si diz o decidido em P1; a frase «Nenhum cliente nosso usa `TRACE`» é justificativa que a P1 não traz.

**Já rodado** (implementador, nesta árvore): `task confrontar` CONFORME, 7 arquivos no escopo; `task cover` com 1149 e 488
testes, 0 falhas, `ErroForaDoDispatcherIT` 48/48; `task lint` e `task api:check` verdes. Neste confronto: a suíte inteira
não foi repetida; `git diff 6c579e5` não mostra teste alterado; `api.yml` sem diff; `artefatos:` e `regras:` vazios conferem.

**Diff contra a ficha:** faz o «O quê» e o «Como». Nenhuma rota de produto lia formulário em `PUT`, `PATCH` ou `DELETE`
(todo corpo é `consumes` JSON). O `/error` fica fora do contrato, e a matriz já o ignorava.

**Mutantes** (clone, um por vez, só `ErroForaDoDispatcherIT`, `sha256sum` de volta ao de antes em todos). 10 aplicados,
8 mortos.

| # | Mutante | Resultado |
|---|---|---|
| M1 | 405 sai `request-rejected` | morto (1): o caso do `TRACE` |
| M2 | `instance` sem cortar no `;` | morto (4): firewall e `Accept` |
| M3 | a válvula usa o caminho cru como `instance` | morto (8): casos do conector |
| M4 | pedido direto a `/error` assume 500 | morto (4) |
| M5 | `idPara` aceita qualquer texto | morto (2): id que não é UUID |
| M6 | `FormContentFilter` ligado | morto (3): formulário quebrado |
| M7 | sem instalar a válvula | morto (21) |
| M8 | 5xx sai `request-rejected` | morto (5) |
| M9 | ignora o id já posto na resposta e recalcula do pedido | **sobreviveu** |
| M10 | sem `setErrorReportValveClass` | **sobreviveu**; provável equivalente hoje |

- **M9 é buraco da expectativa** (`E` proposta): a regra «o que já está no cabeçalho da resposta» não tem caso. Sem id do
  cliente, ou com um que não é UUID, o mutante troca o id que o `CorrelationIdFilter` pôs no MDC, e o corpo deixa de casar
  com o log. Nenhum caso compara os dois. O código está certo.
- **M10:** inferido, não provado: o host não acrescenta a válvula padrão porque o Spring Boot já pôs uma dessa classe.

**Medido neste confronto** (sondas descartáveis, antes em 6c579e5 e depois com o diff):

- **Porta de gestão (8081), antes não medida: igual antes e depois.** O controlador e a válvula não valem lá. Continuam o
  JSON `{timestamp,…}` (firewall, `TRACE`), o `GET /error` com 200 e `"status":999` e o HTML do Tomcat no `%zz`.
  O Actuator não mudou. Fora do «O quê», que fala da porta da aplicação; candidato a item no `TODO.md`.
- `HEAD`: sem corpo, com o `Content-Length` do `GET`. 408 por corpo lento: `request-rejected` em `problem+json`; por
  cabeçalho lento o Tomcat só fecha, como antes. `Accept-Language` em inglês ou malformado: corpo normal.
- Conexão reusada: depois de `TRACE` e de `/error` direto, o pedido seguinte recebe a resposta certa; o conector fecha a
  conexão nos 400, e no 417 não há segunda resposta, como antes.
- Falha dentro da válvula (`RuntimeException` e `Error`): mesmo status e corpo vazio, sem a página do Tomcat.
- **Resposta já começada:** o corpo parcial ganha um `ProblemDetail` no fim, com `"status":200` e `request-rejected`.
  Antes já se anexava o JSON do `BasicErrorController`: não é regressão. Com `getWriter` já usado, nada se anexa e saem
  linhas `ERROR` a mais.
- `instance`: caractere cru inválido cai no conector (`/`); o codificado sai codificado. `%3b` não é cortado (não é
  parâmetro de caminho).
- **Log:** a primeira recusa do conector sai em `INFO` pelo Tomcat com o alvo e a consulta; `token=` saiu mascarado, e o
  `Authorization` não apareceu. É a linha do Tomcat, fora do escopo; consulta com outro nome de parâmetro não foi medida.
- **Para o Arthur:** pelo «Como», um `sendError` 401, 403, 409, 413, 415 ou 429 sai `request-rejected`, e um 503,
  `internal`; a C4 do ADR reserva esses dois códigos aos status **sem** linha na tabela. Nenhum código da aplicação chama
  `sendError` hoje.

### Segundo confronto (2026-12-29)

**Veredito: CONFORME.**

- **Item 1:** resolvido. O diff do ADR-0004 ficou só com a célula da C6 e a nota dela.
- **M9:** caso novo, `deve_manter_o_correlation_id_do_filtro_quando_o_cliente_nao_manda_uuid` (4 variações: firewall e
  filtro que estoura, sem id e com id que não é UUID), que compara o cabeçalho e o corpo com o id visto no MDC. Passa com
  o código atual; com o M9 reaplicado num clone, 4 falhas, todas nele, e `sha256sum` de volta ao de antes. A emenda é do
  mesmo `qa-tester` que confronta, e só acrescenta linhas ao teste.
- **Rodadas:** `task test:filtro -- 'ErroForaDoDispatcherIT,ArchitectureRulesTest'` com 68 casos (52 e 16), 0 falhas;
  `task lint` verde; `task confrontar -- M-0032` CONFORME, 7 arquivos no escopo. `task cover` não foi repetido depois da
  emenda.
- **Ficam:** M10 como inferência; a porta 8081 e a diferença entre o `sendError` e a C4 vão para o `TODO.md`, pelo loop
  principal, e não são desvio desta ficha.
