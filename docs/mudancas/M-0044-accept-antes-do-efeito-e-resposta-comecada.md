---
id: M-0044
titulo: Recusar o Accept não atendido antes de qualquer efeito e não anexar erro a resposta já começada
origem: TODO.md, itens «`Accept` que a rota não atende só é recusado depois de gravar» e «Falha no meio do JSON anexa o `ProblemDetail` ao corpo parcial» (achados na M-0042)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: ba5623d
ultimo_commit: e5da781
arquivos:
  - backend/src/main/java/com/fintrack/shared/web/**   # a recusa do Accept e o ajuste do Jackson (D1, D5)
  - backend/src/main/java/com/fintrack/shared/problem/ManipuladorDeProblemas.java
fora_do_escopo:
  - "Os controllers e o `docs/artifacts/api.yml`: com a D1 nenhuma anotação de rota muda"
  - "`security/**`, `ControladorDeErro`, `ValvulaDeErro`, `ErroForaDoMvc`: a ordem 401/403 antes do 406 já é a certa"
  - "Actuator e springdoc: só leitura, já respondem 406 com o `ProblemDetail`; a recusa nova vale só para handlers de `com.fintrack`"
  - "Rotas sem corpo na resposta (202 e 204): seguem atendendo com qualquer `Accept` (D2)"
  - "Catálogo de erro, bundles e ADR-0004: o status e o código são os da linha `HttpMediaTypeNotAcceptableException`"
  - "`backend/src/main/resources/application.yml`, `pom.xml`, `Taskfile.yml`, `TODO.md`"
testes:
  - backend/src/test/java/com/fintrack/shared/web/AcceptNaoAtendidoWebTest.java
  - backend/src/test/java/com/fintrack/shared/AcceptNaoAtendidoIT.java
  - backend/src/test/java/com/fintrack/shared/RespostaComecadaTest.java
  - backend/src/test/java/com/fintrack/shared/AcceptMalformadoIT.java   # dois casos da M-0042 mudam de rota
artefatos: []                  # api.yml inalterado, medido com o `task api:export` (também na alternativa da D1)
regras: []
---

## O quê
1. Numa rota que responde com corpo, o `Accept` que ela não sabe atender é 406 **antes** de o handler rodar: nenhuma conta,
   sessão, rotação, trilha, e-mail, cota, tentativa contada ou exportação.
2. Falha depois de a resposta começar a sair não anexa o `ProblemDetail` ao corpo, e o cliente não consegue tomar o pedaço
   por uma resposta inteira.

## Por quê
O Spring negocia o tipo da resposta só na hora de escrevê-la, com o handler já executado. Com `application/xml` ou `;;;`,
o cadastro cria a conta, o login emite o cookie, o refresh rotaciona (e o cliente, sem o cookie novo, cai como reuso no
uso seguinte) e o pedido de exportação é gravado, todos com 406 na volta.

**O `produces` sozinho não basta** (medido em 2026-12-29, Tomcat real): com `Accept: application/json;charset=ISO-8859-1`,
a rota com `produces` casa, o handler roda e a escrita falha com **500**. É o que o `GET /api/v1/admin/users` faz hoje,
depois de gravar a trilha. `charset=UTF-16` também passa da negociação e dá 406 depois do handler.

**O item 2 se reproduz em servidor real** (não é só do MockMvc). Quando a falha vem depois de ~8 KB, a resposta já saiu
como 200 em blocos; o `ProblemDetail` é concatenado e a transferência termina normalmente. O Jackson ainda fecha os
colchetes abertos antes (`…},{}]{"detail":…`). Daí duas armadilhas medidas:

- só `return null` no tratador deixa um 200 com **JSON válido e truncado**, pior que hoje;
- relançar no `@ExceptionHandler` não derruba a conexão: o `DefaultHandlerExceptionResolver` engole a exceção
  («response committed already») e o bloco final é enviado do mesmo jeito.

Só `handleExceptionInternal` não basta: o `inesperado` (`@ExceptionHandler(Exception.class)`) também anexa, quando o
handler escreve e depois lança.

## Como
- **Recusa (D1):** um `HandlerInterceptor` em `shared/web`, registrado por `WebMvcConfigurer`, só para handlers de
  `com.fintrack` cujo retorno tem corpo (não é `void` nem `ResponseEntity<Void>`). Lê o `Accept` como o Spring e, se o tipo
  que ele escolheria não se escreve (nada compatível com `application/json` ou `application/*+json`, ou charset diferente de
  UTF-8), lança `HttpMediaTypeNotAcceptableException`. O `ManipuladorDeProblemas` já responde o 406 e o `;;;`.
  Rota nova já nasce coberta, sem anotação.
- **Só JSON (D6, emenda do 1º confronto):** o `RespostaHttpConfig` retira o conversor de YAML, que vem com o springdoc e que
  nenhuma rota pediu. Sem ele, o que a recusa confere é tudo o que a API escreve.
- **Resposta começada (D5):** no `handleExceptionInternal` e no `inesperado`, com a resposta já começada, só o log: nada é
  escrito. Um `JsonMapperBuilderCustomizer` desliga `StreamWriteFeature.AUTO_CLOSE_CONTENT`, para o pedaço não fechar como
  JSON válido.

**Contrato:** o `api.yml` não muda, nem com o interceptor nem com `produces` nas rotas (medido nos dois): todo
`@ApiResponse` já declara o seu tipo. Não há o que o `oasdiff` comparar.

**Referência de implementação:** houve, num clone fora da árvore (risco: negociação e escrita do Spring, que a leitura não
mostra). Foi ela que mostrou o UTF-16 e o JSON truncado válido. Não entra no commit.

**Gate de mutação:** o `task mutation:diff` mede `shared.problem` (o `ManipuladorDeProblemas`, coberto pelo
`RespostaComecadaTest`) e **não** mede `shared.web`: a recusa e o ajuste do Jackson só têm os mutantes do confronto.

**Merge da M-0043 (que traz a M-0034):** feito antes do código. O `POST` da exportação passou para
`PedidoDeExportacaoController`, com corpo JSON e `consumes`. Os testes foram atualizados: no `AcceptNaoAtendidoWebTest`, a
linha da rota ganhou `currentPassword`, o controller entrou na fatia e o dublê passou a ser o `RequestOwnDataExport`; no
`AcceptNaoAtendidoIT`, o pedido de exportação manda a senha atual (sem corpo, o `consumes` responderia 415 antes do 406).
O `CadastroRequest` mudou na M-0043, e o corpo de cadastro dos testes continua válido.

**Varredura (3a):**
- `grep -rln "ManipuladorDeProblemas" backend/src`: `ErroForaDoMvcConfig` (só o menciona), `AcceptMalformadoWebTest`,
  `NegadoSemCredencialTest` e o teste novo.
- `grep -rnE "406|not-acceptable" backend/src/test` (fora dos `Accept*`): `ContratoDeErroWebTest` usa o `/ok` de teste
  (continua 406), e o resto é catálogo e OpenAPI. Nada a mudar.
- `grep -rnE "HttpHeaders.ACCEPT|\.accept\(|\"Accept\"" backend/src/test`: só o `AcceptMalformadoIT` manda `Accept` ruim a
  rota de produto. Os controllers de `exemplo.fundacaohttp` ficam fora da recusa (pacote), então o
  `AcceptMalformadoWebTest` não muda; se a recusa valesse para todo handler, os casos 403 e 400 dele virariam 406.
- Docs: só o ADR-0004 e o `docs/fases/fase-1.md` citam o 406, e nenhum diz que ele vem depois do efeito.

## Testes
Cada caso tem a linha `prova: … · mata: …`. Vermelhos em 2026-12-29 sem a implementação: **53** de 152, medidos num clone
depois do merge da M-0043 (os mesmos números de antes dele).

| Classe | Casos | Vermelhos | Motivo |
|---|---|---|---|
| `AcceptNaoAtendidoWebTest` (fatia, todos os controllers) | 139 | 47 | o handler roda (500 do dublê, 401, 400, ou 406 depois da chamada) |
| `RespostaComecadaTest` (Tomcat real, sem contêiner) | 3 | 2 | `ProblemDetail` anexado ao corpo |
| `AcceptNaoAtendidoIT` (aplicação inteira) | 4 | 4 | conta gravada, exportação gravada, cookie emitido, 401 em vez de 406 |
| `AcceptMalformadoIT` | 6 | 0 | guardas |

Com a referência, antes do merge: `task cover` verde (1435 de unidade e 622 de integração e ponta a ponta, sem falha; gate do JaCoCo
atendido).

A completude do `AcceptNaoAtendidoWebTest` reprova rota sem linha na tabela e controller em `*.api.*` fora da fatia.

**`AcceptMalformadoIT` (da M-0042):** os casos «401 e 429 no login» e «409 e 400 no cadastro» com `;;;` deixam de valer,
porque essas rotas passam a responder 406. No lugar, o mesmo objetivo (erro de rota de produto com corpo) em rotas sem
corpo: 400 e 429 na exclusão da conta, 409 e 400 na revogação de consentimento. Com isso, a linha do **Pronto quando** da
M-0042 («com `Accept: ;;;`, a senha errada no login responde 401») fica revogada por esta ficha.

## Decisões (recomendada → alternativa)

**Gate de 2026-12-29:** seguiram as recomendadas, sob a autorização geral do Arthur.

- **D1. Como recusar:** um interceptor central para os handlers de produto com corpo → `produces` em cada rota, mais uma
  conferência de charset. A alternativa depende de lembrar em cada rota, ainda precisa de código para o charset, passa a
  recusar `application/problem+json` e `application/*+json` (hoje atendidos) e mexe nos controllers, que a M-0034 também
  muda (o `api.yml` não muda em nenhuma das duas). Os testes medem comportamento: com a alternativa, os casos «continua atendendo» desses dois tipos teriam de sair.
- **D2. Rotas 202 e 204 sem corpo:** seguem atendendo com qualquer `Accept` (hoje já é assim; não há o que negociar) →
  recusar também nelas. A alternativa quebra cliente que funciona, sem efeito a proteger.
- **D3. O 406 passa à frente do erro do handler:** com `Accept` ruim, login e refresh respondem 406 e não 401, e o cadastro
  406 e não 400, 403, 409 ou 429 → responder o erro quando houver. A alternativa exige executar o handler, que é o defeito.
  401 e 403 da segurança continuam antes.
- **D4. O que se atende:** o que hoje recebe JSON (ausente, `*/*`, `application/*`, `application/json`,
  `application/problem+json`, `application/*+json`, sem charset ou com UTF-8, listas com `q`) → só `application/json`.
  Corrigido pelo confronto: não é «tudo», porque `application/json;charset=US-ASCII` recebia 200 e passa a 406.
- **D5. Resposta começada:** não escrever nada e não deixar o Jackson fechar o JSON; a transferência termina, mas o corpo
  não se lê → derrubar a conexão sem o bloco final. A alternativa é o sinal mais forte, também para resposta que não é
  JSON, mas exige filtro fora do Spring MVC. Os testes aceitam as duas.
- **D6. YAML (emenda):** retirar o conversor → a recusa considerar também o que ele escreve. O contrato só declara JSON, e a
  alternativa manteria um formato que ninguém pediu. `Accept: application/yaml` passa de 200 para 406. Mesma autorização.

Nenhuma muda ADR.

## Pronto quando
- [ ] `AcceptNaoAtendidoWebTest`, `AcceptNaoAtendidoIT`, `RespostaComecadaTest` e `AcceptMalformadoIT` passam
- [ ] `task cover`, `task lint` e `task api:check` verdes, com o `api.yml` inalterado
- [ ] `POST /api/v1/auth/register` com `Accept: application/xml` responde 406 e a conta não existe
- [ ] `GET /api/v1/admin/users` com `charset=ISO-8859-1` responde 406, e não 500

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito (2026-12-29): DIVERGE** — resta um `Accept` que roda o handler e só depois dá 406. Causa proposta: **`E`**.

A expectativa é o `45c6304`, ajustada no `ba5623d` ao merge da M-0034 e da M-0043, antes do código.

**Divergência**

- `Accept: application/yaml;charset=ISO-8859-1, application/json` (ou `…, */*`), no login e em toda rota com corpo sem
  `produces` (todas menos a de admin): a recusa olha só os tipos de JSON e deixa passar; o Spring escolhe o YAML, não
  consegue escrevê-lo e responde 406 **depois** do caso de uso. A aplicação tem um conversor de YAML (Jackson 2, que vem
  com o springdoc) que ficha, testes e código não consideraram. Contraria o item 1 de **O quê**. Já era assim antes do diff.
- Por que `E`: o código faz o que o **Como** manda («nada compatível com `application/json` ou `application/*+json`»); a
  premissa é que está errada.
- Dois casos novos em `deve_dar_200_ou_406_sem_efeito_qualquer_que_seja_o_accept`, **vermelhos** com a implementação
  atual («casos de uso chamados antes do 406»). Caminhos a decidir: tirar o conversor de YAML, ou a recusa considerar o
  que ele escreve.

**O que confere.** Fora o caso acima, o diff faz o pedido e só o pedido. Numa sonda em Tomcat real, com cerca de 55 formas
de `Accept` (listas, `q`, parâmetros, dois cabeçalhos, vazio), na rota com e sem `produces`, não apareceu outro 406 ou 500
depois do handler. Login recusado não confere senha nem gasta cota. A recusa não alcança `/error`, actuator nem springdoc
(só `HandlerMethod` de `com.fintrack`). Nenhum uso do `JsonMapper` achado depende do `AUTO_CLOSE_CONTENT`. O corpo parcial
sai sem `ProblemDetail` e não se lê como JSON; o 5xx e o erro inesperado continuam no log.

**Mudanças de comportamento para o Arthur saber** (200 ou 304 antes, 406 agora):

- `application/yaml`, sozinho ou preferido a um JSON com charset recusado, devolvia YAML. O contrato só declara JSON.
  Listas como `application/yaml, application/json` continuam recebendo YAML.
- `application/json;charset=US-ASCII`. Segue o **Como** («charset diferente de UTF-8»), mas corrige a D4: nem «tudo o que
  hoje recebe JSON» continua atendido.
- `GET /users/me` com `Accept` ruim e `If-None-Match` atual respondia 304.

**Limites, sem caso hoje.** `ResponseEntity` com corpo nulo passa a recusar (nenhuma rota de produto); rota nova que
devolva `String` ou `byte[]` sem `produces` seria recusada, o que ressalva o «rota nova já nasce coberta»; os tratadores das
exceções do FinTrack não conferem resposta começada (só alcançável por handler que escreve à mão e lança).

**Mutantes** (8, todos sobre a versão final do código, depois do ajuste do SpotBugs; um por vez, com sha256 conferido):

| # | Mutante | Quem matou |
|---|---|---|
| 1 | `AUTO_CLOSE_CONTENT` ligado | `RespostaComecadaTest`, JSON no meio |
| 2 | `handleExceptionInternal` sem conferir resposta começada | idem |
| 3 | `inesperado` sem conferir `isCommitted` | `RespostaComecadaTest`, escrita manual |
| 4 | recusa também na rota sem corpo | `deve_atender_a_rota_sem_corpo…` (10) |
| 5 | charset não conferido | charset que não se escreve (11) e fronteira (3) |
| 6 | sem `sortBySpecificity` | **sobreviveu, equivalente**: o leitor de `Accept` do Spring já entrega a lista ordenada |
| 7 | só `application/json`, sem `*+json` | `deve_continuar_atendendo…` (2) |
| 8 | sem o filtro de pacote | `AcceptMalformadoWebTest` (3) |

**Suíte, antes dos dois casos novos:** `task cover` (1509 e 637), `task lint` e `task mutation:diff` (127 de 131; nenhum
sobrevivente nas linhas novas) verdes. Com os casos novos, `task test` e `task cover` ficam vermelhos.

**`task api:check`: vermelho** no `oasdiff` contra a `main`, por `request-body-added-required` no `POST
/users/me/data-exports`. Vem da M-0043, ainda fora da `main`; esta ficha não toca o `api.yml`. A linha do **Pronto quando**
só fecha depois disso. (A rodada é anterior ao ajuste do SpotBugs, que não mexe em contrato.)

### 2º confronto (2026-12-29, depois da D6)

**Veredito: CONFORME**, com uma linha do **Pronto quando** pendente por causa alheia à ficha (`task api:check`, abaixo).

- **A divergência fechou.** Sem o conversor de YAML, os dois casos que estavam vermelhos passam. Na sonda,
  `application/yaml` sozinho é 406 antes do handler, e `application/yaml;charset=ISO-8859-1` com `application/json` ou `*/*`
  é 200 em JSON. Os demais que passaram de 200 ou 304 a 406 são os do 1º confronto (`US-ASCII` e o 304), mais o YAML
  sozinho ou seguido só de JSON com charset recusado.
- **Outros conversores.** Na aplicação inteira não há CBOR nem Smile. O de XML (JAXB) continua registrado, mas não escreve
  o corpo de nenhuma rota de produto: para todas, só o `JacksonJsonHttpMessageConverter`.
- **Contrato.** `/v3/api-docs.yaml` segue 200 em `application/vnd.oai.openapi` (sai como `byte[]`, sem o conversor
  retirado). Pedido com `Accept: application/yaml`, é 406, porque a rota nunca declarou esse tipo. Na leitura do corpo nada
  muda: as rotas com corpo de requisição só consomem JSON.
- **Casos acrescentados:** `application/yaml` na lista dos recusados (11 rotas) e
  `deve_responder_json_quando_o_accept_prefere_yaml_e_admite_json`.
- **Mutante 9, sem o `removeIf`:** morto pelo caso novo de JSON e pelos dois de fronteira. O YAML sozinho **não** o mata:
  a recusa já o barrava; esses 11 casos só guardam a D6. Com o código restaurado, as três classes passam (180).
- **Suíte:** `task test:filtro` (223), `task lint` e `task cover` (1523 e 637, gate do JaCoCo atendido) verdes. O
  `mutation:diff` não foi repetido: nada mudou no que ele mede.
- **`task api:check`:** o snapshot é igual ao gerado; o `oasdiff` segue vermelho pelo `request-body-added-required` da
  M-0043, ainda fora da `main`.
