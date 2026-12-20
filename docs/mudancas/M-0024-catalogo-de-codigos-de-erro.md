---
id: M-0024
titulo: Aplicar o catálogo de 14 códigos de erro do ADR-0004 ao advice (405, 406, 413, 415, request-rejected, internal)
origem: ADR-0004 (aceito em 2026-12-20, P1 a P4 como recomendadas); docs/fases/fase-1.md, seção «M-0024»; causa M-0004 D
status: expectativa
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit:
arquivos:                      # globs do que a implementação PODE tocar; o hook recusa o resto
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/resources/messages*.properties
fora_do_escopo:
  - docs/artifacts/api.yml: sem rota de produto o snapshot não muda (ADR-0004 seção 4); `task api:check` fica verde com o arquivo inalterado. O esquema do erro com `pattern` e sem `enum` nasce na M-0006.
  - backend/src/main/java/com/fintrack/security/**, application*.yml: o 401 e o 403 do filtro de segurança já usam `FabricaDeProblemas` com `unauthenticated` e `forbidden` e não mudam. Nenhum limite de multipart é alterado (o 413 sai com o padrão do Spring, 1 MB por arquivo).
  - O `/error` (conector do Tomcat, firewall do Spring Security, exceção em filtro): só medido e declarado em «Buraco declarado» (P3 do ADR-0004). Nenhum código de produção para ele.
  - O handler de `token-reused` (M-0008), o de `provider-unavailable` (Fase 2) e a regra do cookie `fintrack_rt` ausente (nota da M-0008 no ADR-0004 seção 3): aqui só os 14 códigos no bundle.
  - backend/src/test/**: da suíte, não da implementação (a implementação não edita os testes desta ficha).
  - .claude/**: o ajuste do `qa-tester.md` pedido pelo ADR-0004 já está na `main` (commit 46014f8).
testes:
  - backend/src/test/java/com/fintrack/shared/web/ContratoDeErroWebTest.java
  - backend/src/test/java/com/fintrack/shared/I18nCompletudeTest.java
  - backend/src/test/java/com/fintrack/shared/I18nCompletudeMordeTest.java
  - backend/src/test/java/com/fintrack/testsupport/ProblemaMatchersMordeTest.java
  - backend/src/test/java/com/fintrack/shared/ConteudoGrandeIT.java
  - backend/src/test/java/com/fintrack/shared/ErroForaDoDispatcherMedicaoIT.java
artefatos: []                  # api.yml inalterado
regras: [2]
---

## Particularidade

Os apoios de teste desta ficha moram na árvore de teste e não são do implementador: `shared/I18nCompletude.java` (o oráculo
dos 14 códigos, escrito à mão, sem ler `src/main`), `testsupport/ProblemaMatchers.java` (agora exige `errors[]` em
`validation`) e `exemplo/fundacaohttp/ControladorDeContrato.java` (rotas novas de teste). Entram no mesmo commit de teste.

## O quê

Todo erro de `/api/v1` sai com um dos 14 códigos do catálogo do ADR-0004 seção 2: 405 `method-not-allowed` com `Allow`,
406 `not-acceptable` em `problem+json`, 413 `content-too-large`, 415 `unsupported-media-type` com `Accept` (e `Accept-Patch`
no PATCH), cabeçalho, cookie ou parte de multipart ausentes como 400 `validation` com `errors[].field`, todo outro 4xx como
`request-rejected` e todo outro 5xx como `internal`, sempre com o status original; `validation` nunca sem `errors[]`.

## Por quê

- `ManipuladorDeProblemas.codigoDe` (`shared/problem/ManipuladorDeProblemas.java:187-195`) devolve `validation` para todo 4xx
  que não é 404 nem 409: 405, 406, 413, 415 e qualquer `ResponseStatusException` saem com «Requisição inválida … Corrija os
  campos indicados», sem `errors[]` e sem campo nenhum para corrigir (causa `M-0004 D`, ADR-0004 Contexto).
- O `I18nCompletude` recusa chave `problem.<codigo>.*` fora da lista de nove; os cinco códigos novos precisam de chave nos dois
  bundles (C5).
- Fecha antes da M-0006: ela cria o esquema de erro do OpenAPI e o primeiro controller de produto.

## Como

Dentro do ADR-0004 (nenhuma decisão nova). Reescrever `codigoDe` e acrescentar os tratadores da seção 3 em
`ManipuladorDeProblemas`/`FabricaDeProblemas`; acrescentar as 10 chaves (`problem.<codigo>.title|detail` dos cinco códigos
novos) em `messages.properties` e `messages_pt_BR.properties`, com os textos propostos na seção 2 do ADR (redação final da
ficha, desde que o `detail` não descreva caso diferente do código e nenhum `title`/`detail` repita o de outro código). Cabeçalhos
que o Spring já põe em `ex.getHeaders()` (`Allow`, `Accept`, `Accept-Patch`) não se perdem. Nenhum `[a-z-]+` livre: o código
vem de uma lista fechada. O texto da exceção não vai ao corpo, só ao log.

## Testes (prova · mata)

`ContratoDeErroWebTest` (fatia `@WebMvcTest`, segurança e fundação reais; `ControladorDeContrato` ganhou rotas para cada
exceção). Os 13 métodos vermelhos novos ou endurecidos (15 execuções, contando as parametrizadas):

- `deve_responder_405_method_not_allowed_com_allow_quando_o_metodo_nao_e_permitido` (endurece o antigo «problem_json») ·
  prova: POST numa rota de GET → `type method-not-allowed`, `problem+json`, `Allow` não vazio, sem `*`, contém `GET`, sem
  `errors` · mata: manter `validation`; 405 sem `Allow` (cabeçalho perdido); `Allow: *`.
- `deve_listar_no_allow_so_os_metodos_da_rota_quando_ela_e_so_de_post` · prova: DELETE em rota só de POST → `Allow` contém
  `POST` e não `GET` · mata: `Allow` fixo/copiado de outra rota.
- `deve_responder_415_unsupported_media_type_com_accept_quando_o_content_type_nao_e_suportado` (endurece o antigo) · prova:
  `text/plain` numa rota JSON → `unsupported-media-type`, `Accept` contém `application/json`, sem `Accept-Patch` · mata:
  `validation`; `Accept` perdido; `Accept-Patch` no POST.
- `deve_trazer_accept_patch_no_415_quando_o_metodo_e_patch` · prova: PATCH `text/plain` → `Accept` e `Accept-Patch` com
  `application/json` · mata: tratador que reconstrói os cabeçalhos e esquece o `Accept-Patch`.
- `deve_responder_406_not_acceptable_em_problem_json_quando_o_accept_pede_so_xml` · prova: `Accept: application/xml` → 406,
  `Content-Type: application/problem+json`, `not-acceptable`, contrato inteiro (C7), sem `errors` · mata: `validation`; 406
  com corpo vazio ou XML; devolver 200 em JSON. **Medido: a parte do `Content-Type` já passa hoje no Spring Boot 4.2 (a falha é
  só o `type`), então o risco do 406 do `fase-1.md` não se realizou; nenhum caso foi afrouxado.**
- `deve_responder_413_content_too_large_quando_o_corpo_passa_do_limite` · prova: `MaxUploadSizeExceededException` → 413
  `content-too-large` · mata: `validation` com status 413; 413 virando 400/500.
- `deve_responder_400_validation_com_o_nome_do_cabecalho_quando_o_cabecalho_obrigatorio_falta`, `…_do_cookie_…`,
  `…_da_parte_quando_a_parte_do_multipart_falta` · prova: 400 `validation` com `errors[].field` exatamente o nome do
  cabeçalho (`X-Exemplo-Cabecalho`), do cookie (`exemplo_cookie`) e da parte (`exemplo_parte`) · mata: 400 sem `errors[]`
  (hoje); `field` genérico («parametro», «body»); virar `request-rejected`.
- `deve_responder_200_quando_cabecalho_cookie_e_parte_vem_no_pedido` (verde hoje, guarda) · prova: com os três presentes a
  rota responde · mata: tratador que recusa tudo.
- `deve_responder_request_rejected_com_o_status_original_quando_o_controller_lanca_outro_4xx` (400, 410, 418) · prova:
  `ResponseStatusException` → `request-rejected` com o mesmo status, sem o texto da exceção e sem `errors`; o caso 400 prova
  que 400 sem campo não é `validation` (C3) · mata: `validation` como padrão do 4xx; status fixo 400; texto da exceção no
  corpo.
- `deve_responder_request_rejected_403_e_nao_forbidden_quando_o_controller_lanca_response_status_exception_403` · prova:
  `ResponseStatusException(403)` → 403 com `request-rejected`, não `forbidden` · mata: mapear por status em vez de por
  exceção (403 → `forbidden`, 401 → `unauthenticated`). **Decisão do gate (Arthur, 2026-12-20):** vale o ADR-0004 seção 3
  como está (toda `ResponseStatusException` 4xx sem linha própria é `request-rejected`, mantendo o status); `forbidden` é só
  do `AccessDeniedException`.
- `deve_responder_request_rejected_400_sem_errors_quando_a_condicao_de_parametro_nao_e_satisfeita` · prova:
  `UnsatisfiedServletRequestParameterException` → 400 `request-rejected` sem `errors` · mata: tratar toda
  `ServletRequestBindingException` como `validation`.
- `deve_usar_o_texto_do_bundle_quando_o_error_response_exception_traz_problem_detail_proprio` · prova: `ErrorResponseException`
  422 com título e detalhe próprios → 422 `request-rejected`, texto do bundle, nada de `interno-da-excecao` no corpo · mata:
  devolver o `ProblemDetail` da exceção; `title`/`detail` de outro caso (C4).
- `deve_responder_internal_com_o_status_original_quando_o_controller_lanca_um_5xx` (500, 501, 502, 504; **verde hoje, guarda**
  porque `codigoDe` já devolve `internal` para todo 5xx) · prova: 5xx mantém o status e não vaza o texto · mata: a
  reescrita do `codigoDe` que troque 5xx por 500 fixo ou por `request-rejected`.

`I18nCompletudeTest` (arquivos reais): `deve_nao_ter_divergencia_quando_os_bundles_reais_sao_comparados` · prova: a lista
`CODIGOS` agora tem os 14 (escrita à mão) e cada código tem `title` e `detail` nos dois bundles, com texto **único por código**
(C4) · mata: bundle sem os cinco códigos novos; `detail` copiado de `validation` para `request-rejected`.

`I18nCompletudeMordeTest` (verde hoje, prova o verificador): `deve_ter_os_14_codigos_do_catalogo_quando_o_oraculo_e_lido`,
`deve_acusar_codigo_novo_sem_chave_quando_o_bundle_nao_tem_os_5_codigos_do_adr_0004`,
`deve_acusar_texto_repetido_quando_dois_codigos_tem_o_mesmo_detail` e `…_o_mesmo_title` · prova: o oráculo mantém 14 códigos
sem duplicata e cada defeito plantado é acusado · mata: oráculo reduzido a nove; verificação de texto repetido removida.
O laço sobre `CODIGOS` acompanha sozinho; nenhum caso antigo dependia da contagem de nove.

`ProblemaMatchersMordeTest` (7 casos; 5 verdes hoje porque o `ProblemaMatchers` é do `qa-tester`, 1 vermelho até o bundle
ganhar `request-rejected`): prova que o matcher reprova `validation` sem `errors`, com `errors` vazio, item sem `field`, item
com `message` em branco e status ≠ 400, e aceita `request-rejected` 400 sem `errors` · mata: afrouxar o matcher de volta ao
estado anterior (que deixaria `validation` sem campo passar em todos os casos).

`ConteudoGrandeIT` (`task test:it`, Tomcat e segurança reais): `deve_responder_413_content_too_large_em_problem_json_quando_o_multipart_passa_do_limite`
· prova: multipart de 2 MB (o limite padrão é 1 MB) → 413 `problem+json`, `content-too-large`, texto do bundle,
`correlationId`; o pedido vai para `/error` porque ainda não há rota pública de produto e o `DispatcherServlet` resolve
multipart antes de achar a rota · mata: 413 saindo como `validation` ou fora do contrato com o servidor de verdade. Hoje
falha por `type` (`validation`).

`ErroForaDoDispatcherMedicaoIT` (**medição**, verde por construção; ver «Buraco declarado»).

## Buraco declarado

**O `/error` não segue o catálogo** (P3 do ADR-0004, fora do escopo, só medido). Medição em 2026-12-20 com socket cru contra
o contexto completo (`task test:it`, `ErroForaDoDispatcherMedicaoIT`):

| Caso | Status | `Content-Type` | Corpo | `X-Correlation-Id` |
|---|---|---|---|---|
| linha de requisição de 20 mil caracteres | 400 | `text/html;charset=utf-8` | página HTML do Tomcat («HTTP Status 400 – Bad Request») | não |
| `%zz` na URL | 400 | `text/html;charset=utf-8` | página HTML do Tomcat | não |
| cabeçalho de 20 mil caracteres | 400 | `text/html;charset=utf-8` | página HTML do Tomcat | não |
| `;` na URL (firewall do Spring Security) | 400 | `application/json` | `{"timestamp","status":400,"error":"Bad Request","path"}` (`BasicErrorController`) | não |
| `//` na URL (firewall do Spring Security) | 400 | `application/json` | o mesmo formato | não |

Nenhuma dessas respostas é `ProblemDetail`: sem `type`, `title`, `detail`, `instance` nem `correlationId`, e três são HTML. A
regra C1 do ADR-0004 vale para elas e hoje não é cumprida; conforme a recomendação da P3, **vira ficha própria antes da M-0017**
(proposta: `ErrorController` do FinTrack que devolve `ProblemDetail` com `request-rejected`, mais teste de exceção em filtro).
A medição não prende o comportamento: só afirma «4xx e a conexão fecha».

Outros buracos desta ficha:

- **Cabeçalhos do 405 e do 415 só em `MockMvc`.** Com o Tomcat real há o 413 (IT acima), mas `Allow`, `Accept`,
  `Accept-Patch` e o 406 com `Accept: application/xml` não têm teste ponta a ponta: não há rota pública para pedir. A M-0006
  (primeira rota pública, `POST /auth/register`) é o lugar de repetir 405 e 415 em IT.
- **Exceção sem teste:** `HttpMediaTypeNotAcceptableException` por `produces` incompatível em rota com `produces` explícito
  (o caso coberto é o de `Accept` fora do que o conversor sabe escrever); `NoHandlerFoundException`/`NoResourceFoundException`
  continuam cobertos pelo 404 da M-0004.
- **Mutação (PIT)** no pacote `shared.problem` não está no gate (buraco da M-0004, `TODO.md`); o `ProblemaMatchersMordeTest`
  e os casos de `request-rejected` fazem o papel enquanto isso.

## Pronto quando

- [ ] `task test` verde: os 13 métodos novos/endurecidos de `ContratoDeErroWebTest`, o `I18nCompletudeTest` com 14 códigos e o
  `ProblemaMatchersMordeTest` (estavam vermelhos em `expectativa_commit`)
- [ ] `task test:it` verde, com o `ConteudoGrandeIT` (estava vermelho em `expectativa_commit`)
- [ ] `task api:check` verde, com `docs/artifacts/api.yml` inalterado
- [ ] `task lint` verde
- [ ] `task confrontar -- M-0024` sem arquivo fora de `arquivos:`, e `git diff <expectativa_commit> -- backend/src/test` vazio
  no diff da implementação
- [ ] 405 e 415 respondem `Allow`/`Accept` não vazios, o 406 responde `problem+json` e nenhum `validation` sai sem `errors[]`

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

- `task confrontar`: CONFORME | DIVERGE (colar o relatório)
- Suíte: `<comando>` → verde? o que ficou vermelho?
- O diff faz o **O quê**? Só isso? O que entrou a mais, o que ficou de fora:
- **Veredito: CONFORME | DIVERGE** — se DIVERGE, a lista do que precisa mudar (no código ou na ficha)
- **Causa** (uma por item da lista, com a EVIDÊNCIA; sem evidência, `?`):
  - `E` expectativa — a ficha era ambígua/errada → cite a linha da ficha
  - `I` implementação — o diff desviou do que a ficha dizia → cite o hunk do diff
  - `R` regra/hook/skill — o erro era previsível e nada barrou → cite a regra/hook que deveria existir
  - `D` decisão — dependia de escolha que ninguém tinha feito → cite a pergunta sem ADR
  - `?` não sei — é resposta válida; forçar categoria é o que produz classificação inventada
  _A causa é PROPOSTA pelo qa-tester e CONFIRMADA por pessoa na sessão de manutenção; o que é
  mecânico já vem classificado pelo `task confrontar` (fora do escopo → I; teste declarado ausente → E;
  artefato parado → R)._
- Commits: `<hash>` …
