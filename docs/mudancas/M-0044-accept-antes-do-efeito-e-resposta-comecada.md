---
id: M-0044
titulo: Recusar o Accept não atendido antes de qualquer efeito e não anexar erro a resposta já começada
origem: TODO.md, itens «`Accept` que a rota não atende só é recusado depois de gravar» e «Falha no meio do JSON anexa o `ProblemDetail` ao corpo parcial» (achados na M-0042)
status: expectativa
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit:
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
- **D4. O que se atende:** tudo o que hoje recebe JSON (ausente, `*/*`, `application/*`, `application/json`,
  `application/problem+json`, `application/*+json`, charset UTF-8, listas com `q`) → só `application/json`.
- **D5. Resposta começada:** não escrever nada e não deixar o Jackson fechar o JSON; a transferência termina, mas o corpo
  não se lê → derrubar a conexão sem o bloco final. A alternativa é o sinal mais forte, também para resposta que não é
  JSON, mas exige filtro fora do Spring MVC. Os testes aceitam as duas.

Nenhuma muda ADR.

## Pronto quando
- [ ] `AcceptNaoAtendidoWebTest`, `AcceptNaoAtendidoIT`, `RespostaComecadaTest` e `AcceptMalformadoIT` passam
- [ ] `task cover`, `task lint` e `task api:check` verdes, com o `api.yml` inalterado
- [ ] `POST /api/v1/auth/register` com `Accept: application/xml` responde 406 e a conta não existe
- [ ] `GET /api/v1/admin/users` com `charset=ISO-8859-1` responde 406, e não 500

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
