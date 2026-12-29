# ADR-0004 — O `type` do `ProblemDetail` vem de um catálogo fechado: um código por status de protocolo, um genérico para o resto

- **Status:** aceito (pelo Arthur em 2026-12-20, com P1 a P4 como recomendadas)
- **Data:** 2026-12-20
- **Origem:** ficha [M-0004](../mudancas/M-0004-fundacao-http-do-kernel.md), causa `D` confirmada pelo Arthur em 2026-12-20
  («o ADR-0001 não tem código de erro para 405, 415 e 406»); complementa o [ADR-0001](0001-fintrack-stack-e-arquitetura.md)
  seção 2 («Convenções transversais», item «Erro») sem superá-lo
- **Depende de resposta do Arthur:** não — aceito em 2026-12-20 com P1 a P4 como recomendadas. Bloqueia a M-0024 (proposta em
  [`docs/fases/fase-1.md`](../fases/fase-1.md)), que precisa fechar antes da M-0006.

## Contexto

O ADR-0001 §2 fixa o formato do erro (`type = urn:fintrack:problem:<codigo>`, `title`, `status`, `detail`, `instance`,
`correlationId`, `errors[]` em validação) e lista oito **códigos mínimos**: `validation` 400, `unauthenticated` 401,
`token-reused` 401, `forbidden` 403, `not-found` 404, `conflict` 409, `rate-limited` 429, `provider-unavailable` 503. A M-0004
acrescentou `internal` (500) na decisão 2 do gate, sem ADR.

O que o Spring MVC gera sozinho ficou sem código. Em `ManipuladorDeProblemas.codigoDe` (M-0004), todo 4xx que não é 404
nem 409 sai como `validation`: um `POST` numa rota só de `GET` responde 405 com `title` «Requisição inválida» e `detail`
«Os dados enviados não são válidos. Corrija os campos indicados e tente de novo.», sem `errors[]` e sem campo nenhum para
corrigir. O mesmo vale para 415 (corpo `text/plain` numa rota JSON), 406 (`Accept: application/xml`) e 413 (multipart
acima do limite, que o `DispatcherServlet` já resolve hoje em qualquer rota). O implementador não podia fazer melhor: o
teste `backend/src/test/java/com/fintrack/shared/I18nCompletude.java` recusa chave `problem.<codigo>.*` fora da lista fixa
de nove códigos, e a ficha só exigia o prefixo `urn:fintrack:problem:` para 405 e 415.

Por que decidir agora e por que é caro mudar depois: a M-0006 expõe o primeiro controller de produto e faz nascer o
`OpenApiCompletudeIT` (ADR-0002 B7); a partir dali o front gera tipos do `api.yml` e passa a decidir o que mostrar pelo
`type`. Código publicado vira contrato: trocar `validation` por `method-not-allowed` depois é mudança de comportamento
visível ao cliente, e com o front no ar (M-0018 em diante) custa uma ficha em cada lado.

As forças:

- **O `type` existe para o cliente decidir sem ler texto.** Um código que cobre «campo inválido» e «método errado» obriga
  o cliente a olhar o `status` ou o `detail`, que é exatamente o que o `type` deveria poupar.
- **O catálogo precisa ser fechado e testável.** O `I18nCompletude` é o guarda que impede código digitado errado; abrir a
  lista (qualquer `[a-z-]+` vale) perde esse guarda.
- **O Spring gera mais 4xx do que os três citados** (cabeçalho, cookie ou parte de multipart ausentes, condição de
  parâmetro não satisfeita, `ResponseStatusException` com qualquer status). Listar código para cada um vira um catálogo de
  trinta entradas que ninguém usa; deixar todos em `validation` repete o defeito.
- **O ADR-0001 diz «mínimos»**: acrescentar códigos não o contradiz; o que falta é a regra para acrescentar.

## Decisão

### 1. Regras do catálogo

Cada regra abaixo é verificável por teste; o `qa-tester` transforma cada uma em caso.

| # | Regra |
|---|---|
| C1 | Toda resposta ≥ 400 de `/api/v1` tem `type = urn:fintrack:problem:<codigo>` com `<codigo>` do catálogo da seção 2, e `title`/`detail` iguais a `problem.<codigo>.title`/`.detail` do bundle pt-BR. |
| C2 | Status de **protocolo** que o framework emite tem código próprio, com o nome da *reason phrase* da RFC 9110 em kebab-case, em inglês (`method-not-allowed`, `not-acceptable`, `content-too-large`, `unsupported-media-type`). |
| C3 | `validation` só sai com status 400 **e** `errors[]` não vazio, cada item com `field` e `message`. Um 400 sem campo para apontar não é `validation`. |
| C4 | Todo 4xx que não tem linha na tabela da seção 3 sai com `request-rejected`, mantendo o status original. Todo 5xx sem linha sai com `internal`, mantendo o status original. Nenhum erro sai com `title`/`detail` de outro caso. |
| C5 | Código novo entra pela ficha que passa a emiti-lo, desde que siga C2 a C4: a ficha acrescenta o código à lista do `I18nCompletude`, as duas chaves nos dois bundles e uma linha na tabela da seção 3 deste catálogo, registrada na própria ficha. Não precisa de ADR novo. Mudar o **significado** de um código existente, o status dele ou as regras C1 a C7 precisa. |
| C6 | Cabeçalhos obrigatórios por status: 405 com `Allow` listando os métodos que a rota aceita (não vazio, nunca `*`; exceção no `TRACE`, ver nota de 2026-12-29); 415 com `Accept` listando os tipos de mídia aceitos (e `Accept-Patch` quando o método é `PATCH`); 429 com `Retry-After` (já no ADR-0001). 406 e 413 não têm cabeçalho obrigatório. |
| C7 | O corpo de todo erro é `application/problem+json`, **inclusive no 406**: um pedido com `Accept: application/xml` recebe 406 com corpo JSON (a RFC 9110 §12.1 permite responder fora do `Accept`). |

**Nota de 2026-12-29 (Arthur; origem: [M-0032](../mudancas/M-0032-erro-fora-do-dispatcher-no-catalogo.md), P1).** Exceção
da C6: no `TRACE`, o `Allow` do 405 é a lista do servidor, não a da rota. Quem recusa é o próprio Tomcat, antes da
aplicação, com uma lista fixa, igual para toda rota e sem o `PATCH` (medido no Tomcat 11.0.30: `HEAD, DELETE, POST, GET,
OPTIONS, PUT`). Nenhum cliente nosso usa `TRACE`. O código dele é `method-not-allowed`, e o `Allow` segue não vazio,
nunca `*` e sem `TRACE`. Alternativas recusadas: calcular os métodos da rota; responder `request-rejected`.

### 2. Catálogo depois deste ADR (14 códigos)

| Código | Status | Origem | Texto pt-BR proposto (`title` · `detail`) |
|---|---|---|---|
| `validation` | 400 | ADR-0001 | inalterado |
| `unauthenticated` | 401 | ADR-0001 | inalterado |
| `token-reused` | 401 | ADR-0001 | inalterado |
| `forbidden` | 403 | ADR-0001 | inalterado |
| `not-found` | 404 | ADR-0001 | inalterado |
| `conflict` | 409 | ADR-0001 | inalterado |
| `rate-limited` | 429 | ADR-0001 | inalterado |
| `provider-unavailable` | 503 | ADR-0001 | inalterado |
| `internal` | 500 e todo 5xx sem linha própria | M-0004 (gate), **ratificado aqui** | inalterado |
| `method-not-allowed` | 405 | **novo** | «Método não permitido» · «Este endereço não aceita o método usado. Os métodos aceitos estão no cabeçalho Allow.» |
| `not-acceptable` | 406 | **novo** | «Formato de resposta indisponível» · «Este endereço não responde em nenhum dos formatos pedidos no cabeçalho Accept.» |
| `content-too-large` | 413 | **novo** | «Conteúdo grande demais» · «O corpo da requisição passa do tamanho aceito por este endereço.» |
| `unsupported-media-type` | 415 | **novo** | «Formato do corpo não suportado» · «Este endereço não aceita o formato do corpo enviado. Os formatos aceitos estão no cabeçalho Accept.» |
| `request-rejected` | todo 4xx sem linha própria | **novo** | «Requisição recusada» · «A requisição não pôde ser atendida como foi enviada. Confira o endereço, o método e os cabeçalhos.» |

Os textos são proposta; a redação final é da ficha, desde que o `detail` não descreva caso diferente do código.

### 3. Mapeamento das exceções do Spring MVC

Para o `implementador` (em `ManipuladorDeProblemas`) e o `qa-tester` (um caso por linha):

| Exceção | Status | Código | Extra |
|---|---|---|---|
| `HttpRequestMethodNotSupportedException` | 405 | `method-not-allowed` | `Allow` (C6) |
| `HttpMediaTypeNotAcceptableException` | 406 | `not-acceptable` | corpo `problem+json` (C7) |
| `MaxUploadSizeExceededException` | 413 | `content-too-large` | — |
| `HttpMediaTypeNotSupportedException` | 415 | `unsupported-media-type` | `Accept` (C6) |
| `MissingRequestHeaderException` | 400 | `validation` | `errors[{field: <nome do cabeçalho>}]` |
| `MissingRequestCookieException` | 400 | `validation` | `errors[{field: <nome do cookie>}]` |
| `MissingServletRequestPartException` | 400 | `validation` | `errors[{field: <nome da parte>}]` |
| `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `HttpMessageNotReadableException`, `MissingServletRequestParameterException`, `TypeMismatchException`, `PaginacaoInvalidaException` | 400 | `validation` | como na M-0004 (inalterado) |
| `NoHandlerFoundException`, `NoResourceFoundException`, `RecursoNaoEncontradoException` | 404 | `not-found` | inalterado |
| `ConflitoException`, lock otimista (Spring e JPA) | 409 | `conflict` | inalterado |
| `LimiteExcedidoException` | 429 | `rate-limited` | `Retry-After`, inalterado |
| qualquer outra que chegue ao advice com status 4xx (`ResponseStatusException`, `ErrorResponseException`, `UnsatisfiedServletRequestParameterException`, `ServletRequestBindingException` genérica…) | o da exceção | `request-rejected` | — |
| qualquer outra 5xx, inclusive `Exception` não tratada | o da exceção (500 se não houver) | `internal` | texto da exceção só no log |

Nota para a M-0008: o refresh sem o cookie `fintrack_rt` é falta de credencial, não campo inválido. A rota declara o cookie
como não obrigatório e responde `unauthenticated` por conta própria; a linha `MissingRequestCookieException` acima vale para
cookie que é dado, não credencial.

### 4. OpenAPI (`docs/artifacts/api.yml`)

- O esquema do erro nasce na M-0006, com a primeira operação, como **um** `components.schemas` reutilizado por toda
  resposta ≥ 400. O campo `type` é `string` com `pattern: '^urn:fintrack:problem:[a-z]+(-[a-z]+)*$'`, **sem `enum`**: código
  novo pela regra C5 não pode virar quebra no `oasdiff` nem regenerar o client do front.
- Cada operação documenta as respostas de erro que a **lógica dela** produz (400 `validation` se tem corpo ou parâmetro,
  401 se é protegida, 403 se exige papel, 404 se tem id na rota, 409, 429). É isso que o `OpenApiCompletudeIT` (B7) cobra.
- 405, 406, 413 (fora de rota de upload ou webhook), 415 e `request-rejected` **não** se repetem por operação: são do
  protocolo, iguais em toda rota, e o springdoc não os gera. O catálogo de referência é a seção 2 deste ADR. Rota que tem
  limite de corpo próprio (anexo na Fase 2, webhook na Fase 3) documenta o 413 dela.
- A M-0024 não muda o `api.yml` (não há rota de produto; o `OpenApiSnapshotIT` continua verde).

### 5. Quem executa

Uma ficha nova e pequena, **M-0024**, antes da M-0006, proposta em [`docs/fases/fase-1.md`](../fases/fase-1.md) com dono,
escopo, regras e critério de pronto. Não se embute na M-0006 (ver «Alternativas rejeitadas»).

## Consequências

- **Passa a ser verdade:** o cliente distingue «corrija os campos» (`validation`, sempre com `errors[]`) de «método,
  formato ou tamanho errado» pelo `type`, sem ler texto; todo 4xx tem destino no catálogo; 405 e 415 dizem o que aceitam
  nos cabeçalhos; o catálogo cresce por ficha (C5) sem ADR, e o `I18nCompletude` continua o guarda dele.
- **Passa a ser proibido:** `validation` sem `errors[]`; código fora do catálogo; `enum` no `type` do OpenAPI; usar
  `title`/`detail` de um código para outro caso.
- **Fica mais caro:** cada exceção nova do Spring que chega ao advice precisa ser classificada (código próprio, `validation`
  com campo, ou `request-rejected`); a M-0024 é mais um ciclo de ficha antes da M-0006.
- **Fica em aberto (buraco a declarar na M-0024):** erro que não passa pelo `DispatcherServlet` — rejeição do conector do
  Tomcat (linha de requisição grande demais, cabeçalho grande demais) e exceção lançada dentro de filtro — vai para `/error`
  (liberado no `SecurityConfig`), atendido pelo `BasicErrorController` do Spring Boot, que não usa este catálogo. A regra C1
  vale para essas respostas também, mas a M-0024 só **mede** o que sai hoje (ver P3).
- **`implementador`:** reescreve `ManipuladorDeProblemas.codigoDe` e acrescenta os tratadores da seção 3, só em
  `shared/problem/**` e nos bundles; não abre o catálogo para `[a-z-]+`; preserva os cabeçalhos que o Spring já põe em
  `ex.getHeaders()` (`Allow`, `Accept`, `Accept-Patch`).
- **`qa-tester`:** cada linha das seções 1 e 3 é um caso; a lista `I18nCompletude.CODIGOS` passa a ser a da seção 2 (os 14
  códigos), escrita de forma independente da lista que estiver em `src/main` (o oráculo não lê o código de produção).
- **`docs-writer`:** na M-0017, `README.md`/`docs/security.md` citam este catálogo como a lista de `type` possíveis.
- **Ajustes em `.claude/**` pedidos (aplica o loop principal, com `causa: M-0004 D`):**
  - `agents/qa-tester.md` (parágrafo «Teste o contrato de erro»): a linha «Códigos:» lista só os oito do ADR-0001;
    passa a listar os 14 da seção 2 (ou a remeter a ela), com `Allow` no 405 e `Accept` no 415, e a regra C3
    (`validation` só com `errors[]`).

## Alternativas rejeitadas

- **Manter `validation` com texto genérico para todo 4xx do Spring** — custo zero hoje, mas o `type` deixa de distinguir o
  único caso em que o usuário pode agir (corrigir campos) dos casos em que o defeito é do cliente HTTP; e o texto «corrija
  os campos indicados» sem `errors[]` é falso.
- **Um código genérico só (`bad-request` ou `http-protocol`) para 405, 406, 413 e 415** — menos códigos, mas os quatro têm
  remédios diferentes (trocar método, trocar `Accept`, encolher o corpo, trocar `Content-Type`) e cabeçalhos diferentes; o
  cliente voltaria a ler `status`. O genérico existe, mas como **resto** (`request-rejected`, C4), não como regra.
- **Um código por exceção do Spring** (`missing-header`, `missing-cookie`, `unsatisfied-parameter`…) — catálogo grande sem
  consumidor; cabeçalho, cookie e parte ausentes já cabem em `validation` com `errors[].field`.
- **Catálogo aberto: o `I18nCompletude` aceita qualquer `problem.[a-z-]+.*` que tenha título e detalhe** — perde o guarda
  contra código digitado errado (`not-fonud` passaria) e faz o catálogo existir só no código.
- **Emenda ao ADR-0001 (reescrever a lista do §2)** — o ADR-0001 está aceito, e a convenção de `0000-modelo.md` só permite
  editar a linha de `Status`. A decisão também não muda nada do ADR-0001 (a lista lá é de «mínimos»): é complemento, como o
  ADR-0002 e o ADR-0003. Por isso o ADR-0001 não ganha linha nova; o índice registra a relação.
- **`enum` no `type` do OpenAPI** — daria autocompletar no front, mas todo código novo (C5) viraria mudança no client
  gerado e alerta de quebra no `oasdiff` (valor de enum em resposta); o `pattern` documenta o formato sem esse custo.
- **`Accept-Post` no 415** — vem da especificação LDP do W3C, não da RFC 9110; o `Accept` cobre o caso e é o que o Spring já
  emite.
- **Nunca responder 406 (ignorar o `Accept` e mandar JSON com 200)** — a RFC permite, mas esconde erro do cliente e exige
  configurar a negociação de conteúdo do Spring contra o padrão dele; com C7 o 406 já sai legível.
- **`payload-too-large` (nome da RFC 7231)** — a RFC 9110, que a substitui, chama o 413 de *Content Too Large*; o Spring 6.1+
  também (`HttpStatus.CONTENT_TOO_LARGE`).
- **Embutir na M-0006** — a M-0006 já é M (cadastro, V3, Argon2, primeiro controller, matriz, `OpenApiCompletudeIT`);
  misturar o kernel de erro no confronto dela torna o veredito mais difícil de ler e põe `shared/problem/**` no escopo de
  uma ficha de produto. A M-0024 é P, com escopo disjunto da M-0005, e pode correr junto dela.

## Perguntas para o Arthur

| # | Pergunta | Recomendação |
|---|---|---|
| P1 | Aceita o catálogo de 14 códigos (quatro novos de protocolo mais o resto `request-rejected`) e as regras C1 a C7? | Sim. |
| P2 | `content-too-large` entra já na M-0024 ou só na primeira ficha com upload ou webhook (Fase 2/3)? | Já: o `DispatcherServlet` resolve multipart em qualquer rota, então um 413 pode sair hoje, e hoje ele sai como `validation`. (Premissa revista na nota de 2026-12-29, M-0041, abaixo.) |
| P3 | O `/error` (conector do Tomcat, exceção em filtro) fica fora da M-0024, só medido e declarado como buraco, ou entra no escopo dela? | Fora, só medido: provocar erro de conector exige teste com socket cru, e nenhuma rota de produto existe ainda. Se a medição mostrar corpo que não é `ProblemDetail`, vira ficha própria antes da M-0017. |
| P4 | Ficha nova M-0024 antes da M-0006 (em paralelo com a M-0005), ou embutida na M-0006? | M-0024, como em `docs/fases/fase-1.md`. |

**Nota de 2026-12-29 (Arthur; origem: [M-0041](../mudancas/M-0041-multipart-nao-lido.md), D2).** A premissa da P2 deixa de
valer: o multipart fica desligado (`spring.servlet.multipart.enabled: false`) até existir rota que receba arquivo, e o
`DispatcherServlet` não o analisa mais em rota nenhuma. Ligado, um corpo truncado ou malformado, mesmo de anônimo, virava 500
`internal`. Sem ele, o pedido multipart recebe a resposta da rota (415 na que só aceita JSON), e nenhum 413 sai por esse
caminho. O código `content-too-large`, o status dele, as regras C1 a C7 e as tabelas das seções 2 e 3 não mudam. Quem criar a
rota de upload religa o multipart e trata a `MultipartException` (400 `request-rejected`), mantendo o 413 da
`MaxUploadSizeExceededException`. Alternativa recusada: manter o multipart ligado e só tratar a exceção, o que deixaria um
anônimo fazer a aplicação analisar e gravar corpo de até 10 MB.
