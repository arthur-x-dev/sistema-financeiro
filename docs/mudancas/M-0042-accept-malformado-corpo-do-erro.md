---
id: M-0042
titulo: Escrever o corpo do erro mesmo quando o cabeçalho Accept é ilegível
origem: TODO.md, item «`Accept` malformado deixa o erro sem corpo» (achado no confronto da M-0041)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: c284add
ultimo_commit: 86ea9ec
arquivos:
  - backend/src/main/java/com/fintrack/shared/problem/ManipuladorDeProblemas.java
fora_do_escopo:
  - "`security/**`, `ControladorDeErro`, `ValvulaDeErro` e `ErroForaDoMvc`: já escrevem o corpo sem ler o `Accept`"
  - "Negociação de conteúdo (`ContentNegotiationStrategy`, filtro que reescreve o `Accept`, `application.yml`)"
  - "O status do pedido que daria certo com `Accept` ilegível ou fora do que a rota sabe escrever: segue 406 (D1)"
  - "O efeito que acontece antes do 406 (conta criada, sessão emitida): anterior à ficha, vai para o `TODO.md` (D2)"
  - "Catálogo, bundles, `I18nCompletude` e `docs/artifacts/api.yml`"
  - "`/error` da porta de gestão"
testes:
  - backend/src/test/java/com/fintrack/shared/web/AcceptMalformadoWebTest.java
  - backend/src/test/java/com/fintrack/shared/AcceptMalformadoIT.java
artefatos: []                  # api.yml inalterado: nenhum status, código ou cabeçalho documentado muda
regras: []
---

## O quê
Todo erro que o `ManipuladorDeProblemas` devolve sai com o corpo `application/problem+json`, mesmo quando o `Accept` do
pedido é ilegível. Status, código e cabeçalhos (`Allow`, `Accept`, `Accept-Patch`, `Retry-After`) não mudam.

## Por quê
Contraria a C1 e a C7 do ADR-0004. O `AbstractMessageConverterMethodProcessor` do Spring (webmvc 7.1.1), ao escrever uma
resposta sem `Content-Type` definido, lê o `Accept`; se não consegue e o status é 4xx ou 5xx, descarta o corpo em
silêncio (só um log em `DEBUG`). Com `Content-Type` concreto já na resposta, ele nem lê o `Accept`. Nenhum dos pontos do
`ManipuladorDeProblemas` que montam erro o define (`resposta`, as duas `validacao`, `limite`, `handleExceptionInternal`).

**Medição de 2026-12-29** (sonda por socket cru, contexto completo, Tomcat real; descartada depois).

| `Accept` | Hoje, numa rota com erro |
|---|---|
| `;;;`, `a`, `*/json`, `é`, `text/html;q=2`, `application/json;q=abc`, `a/b;q="`, `application/json;charset=nao-existe`, `;;;, application/json`, mais de 50 tipos, segunda linha `Accept: ;;;` | status certo, **corpo vazio**, sem `Content-Type` |
| vazio, ausente, repetido com duas linhas válidas, `application/xml` | normal |
| 10 mil caracteres | 400 `request-rejected` do Tomcat, com corpo (a válvula escreve sem negociar) |

| Quem responde | Com `Accept: ;;;` |
|---|---|
| `ManipuladorDeProblemas`: 400, 401 (`/auth/login`, `/auth/refresh`), 404, 405, 406, 409, 415, 429; porta de gestão (`/actuator/*`, 405 e 406); `/v3/api-docs` | **sem corpo**; os cabeçalhos saem |
| Segurança (401 e 403), `GET /error`, `TRACE`, firewall (`;`), válvula do Tomcat | com corpo |

Os 500 e 503 passam pelos mesmos pontos; medidos na fatia (500), não por socket. O 413 também, só na fatia.

**Log:** nada no `ERROR`. Nas rotas que não casam com nada, o `WelcomePageHandlerMapping` do Spring Boot escreve em
`WARN` «Received invalid Accept header. Assuming all media types are accepted», sem o valor recebido. Fica como está.

**Pelo mesmo buraco, mas fora do corpo do erro:** um pedido que daria certo responde 406 **depois** de a rota executar.
Com `Accept: ;;;`, o `POST /auth/register` cria a conta e o `POST /auth/login` emite o `Set-Cookie` da sessão. O mesmo vale
hoje para um `Accept` válido e não atendido (`application/xml`), então não é desta ficha (D2). A rota com `produces`
(`/api/v1/admin/users`) recusa antes de executar.

## Como
No `ManipuladorDeProblemas`, toda resposta de erro sai já com `Content-Type: application/problem+json`, por um ponto só
(um auxiliar que devolve o `ResponseEntity.BodyBuilder` com o status e o tipo, usado pelos cinco lugares). No
`handleExceptionInternal`, os cabeçalhos da exceção continuam, e o tipo é definido depois deles.

O erro deixa de depender do que o cliente mandou no `Accept`, que é o que o `EscritorDeProblema` e o `ErroForaDoMvc` já
fazem. O pedido que daria certo continua 406, agora com corpo, porque a segunda escrita (a do tratador) já vai com o tipo
definido.

**Referência de implementação:** houve, num clone fora da árvore, para confirmar que o `Content-Type` definido basta nos
cinco pontos e no 406 do caminho de sucesso. Com ela: `AcceptMalformadoWebTest` 23, `AcceptMalformadoIT` 6,
`ContratoDeErroWebTest` 43, `ErroForaDoDispatcherIT` 52, `MultipartIT` 26, `PaginacaoWebTest` 13 e
`ProblemasDeDominioWebTest` 8, sem falha. Não entra no commit.

**Gate de mutação:** `shared.problem` não está nos pacotes do `task mutation:diff`; o gate não vê esta mudança. A
cobertura é da fatia `*Test`, e os mutantes abaixo se aplicam no confronto.

## Testes
Vermelhos em 2026-12-29, sem a implementação: 27 de 29 falham, todos em `Content-Type`
(`Expecting actual not to be null`), com o status já certo. Os 2 verdes são as guardas.

`AcceptMalformadoWebTest` (fatia; 23 casos)

- `deve_responder_o_problem_detail_quando_o_accept_e_ilegivel` (403, 404 de domínio, 409, 500, 400 de paginação, 400 de
  corpo, 404 de rota, 413, 418) · prova: C1 e C7 em cada ponto que monta erro · mata: qualquer um dos pontos sem o
  `Content-Type`.
- `deve_responder_429_com_corpo_e_retry_after_…` · prova: 429 inteiro · mata: esquecer o `limite`; perder o `Retry-After`.
- `deve_responder_405_com_corpo_e_allow_…` e `deve_responder_415_com_corpo_e_accept_patch_…` · prova: C6 junto com C7 ·
  mata: recuperar o corpo numa resposta nova que perde os cabeçalhos da exceção.
- `deve_responder_o_problem_detail_em_qualquer_forma_de_accept_invalido` (8 formas) e
  `…_quando_a_segunda_linha_de_accept_e_ilegivel` · mata: filtro que reconhece literais ou só olha o primeiro cabeçalho.
- `deve_responder_406_com_problem_detail_quando_o_pedido_daria_certo_…` · prova: D1 · mata: ignorar o `Accept` ilegível
  e responder 200.
- `deve_continuar_200_em_json_quando_o_accept_e_vazio` · **fixa o comportamento atual** · mata: tratar vazio como
  inválido; definir `problem+json` também no sucesso.

`AcceptMalformadoIT` (contexto completo; 6 casos)

- `deve_responder_401_e_429_com_problem_detail_no_login_…` · mata: corrigir só o `handleExceptionInternal`.
- `deve_responder_409_e_400_com_problem_detail_no_cadastro_…` · mata: `resposta` ou `validacao` sem o tipo.
- `deve_responder_406_…_na_porta_de_gestao_…` (health e prometheus) e `deve_responder_406_…_no_openapi_…` · mata: correção
  registrada só no contexto principal ou só nas rotas `/api/v1`.
- `deve_continuar_com_corpo_quando_quem_responde_e_a_seguranca_ou_o_despacho_de_erro` · **fixa o comportamento atual** ·
  mata: filtro novo que recuse o `Accept` antes da segurança.

## Decisões (recomendada → alternativa)

**Gate de 2026-12-29:** seguiram as recomendadas, sob a autorização geral do Arthur.

- **D1.** Pedido que daria certo, com `Accept` ilegível: **segue 406, agora com corpo** → ignorar o cabeçalho e responder
  200. A alternativa contraria a linha 406 da seção 3 do ADR-0004 no espírito da alternativa que ele recusou («nunca
  responder 406») e pediria nota no ADR; a recomendada não mexe em ADR.
- **D2.** 406 depois de a rota executar (conta criada, sessão emitida, refresh rotacionado): **fora desta ficha, item no
  `TODO.md`** → recusar antes de executar (`produces` nas rotas de produto) já aqui. A alternativa amplia o escopo para
  os controllers e precisa conferir o `api.yml`. Não mexe em ADR.
- **D3.** Onde corrigir: **no `ManipuladorDeProblemas`, definindo o `Content-Type`** → estratégia de negociação ou filtro
  que troque o `Accept` ilegível por `*/*`. A alternativa muda o status do pedido que daria certo (é a D1 pela outra
  porta) e precisa alcançar também o contexto de gestão. Não mexe em ADR.

## Pronto quando
- [ ] `AcceptMalformadoWebTest` e `AcceptMalformadoIT` passam (27 casos vermelhos em `expectativa_commit`)
- [ ] `ContratoDeErroWebTest` e `ErroForaDoDispatcherIT` continuam verdes
- [ ] Com `Accept: ;;;`, a senha errada em `/api/v1/auth/login` responde 401 com o `ProblemDetail`
- [ ] Item do `TODO.md` marcado; D2 anotada lá

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito: CONFORME** (2026-12-29), com um caso de teste acrescentado no confronto.

**Diff:** só o `ManipuladorDeProblemas`, como em **Como**: o auxiliar `erro(status)` nos quatro pontos diretos e o
`contentType` depois de `headers` no `handleExceptionInternal`. Nada além do pedido.

**Suíte:** `task cover` (1196 de unidade, 581 de integração e ponta a ponta, sem falha; gate do JaCoCo atendido),
`task lint` e `task api:check` (sem mudança no contrato) verdes.

**Mutantes** (um por vez, `AcceptMalformadoWebTest`, código restaurado e conferido por sha256): 6 de 6 mortos.

| Mutante | Casos que falharam |
|---|---|
| `limite` sem o tipo | 1 (429) |
| `resposta` sem o tipo | 4 (`Content-Type`) |
| `validacao(HttpServletRequest)` sem o tipo | 1 (400 de paginação) |
| `validacao(WebRequest)` sem o tipo | 1 (400 de corpo) |
| `handleExceptionInternal` sem o tipo | 16, entre eles o caso novo |
| `handleExceptionInternal` sem os cabeçalhos da exceção | 2 (`Allow` no 405, `Accept` no 415) |

**Antes e depois** (sondas descartadas: 18 valores de `Accept` em rotas com erro na fatia, 3 deles no servidor real,
com `HEAD` e porta de gestão). `Allow`, `Accept`, `Accept-Patch` e `Retry-After` iguais; o 406 com `Accept` válido sem
JSON, igual; `HEAD` sai com `Content-Type` e sem corpo. As únicas diferenças, além dos casos da ficha:

- `application/problem+json;charset=ISO-8859-1`, que é um `Accept` legível, também deixava o erro sem corpo (na fatia,
  o 429 lançava `ServletException`; na porta de gestão, o `POST /actuator/health` respondia 406 em vez de 405). Ficou
  certo. É o único caso em que o status mudou, e para o que a rota já deveria responder.
- `application/problem+json;v=2` deixa de ser ecoado no `Content-Type` do erro, que agora é sempre
  `application/problem+json`. O `charset=UTF-8` das respostas escritas fora do tratador não mudou.

**Buraco de teste fechado:** o valor com `charset=ISO-8859-1` entrou em
`deve_responder_o_problem_detail_em_qualquer_forma_de_accept_invalido` (a fatia passa a ter 24 casos, verdes). Ele
mata a correção que só tratasse o `Accept` que não se lê.

**Pendente para o fechamento:** no `TODO.md`, o item ainda não está marcado e a D2 não está anotada (último item de
**Pronto quando**).

**Fora da ficha, anterior a ela (candidato a `TODO.md`):** o `handleExceptionInternal` sobrescrito não confere se a
resposta já começou, como faz a classe do Spring; uma falha no meio de um JSON grande anexa o `ProblemDetail` ao corpo
parcial de um 200. Visto só na fatia (MockMvc), igual antes e depois.
