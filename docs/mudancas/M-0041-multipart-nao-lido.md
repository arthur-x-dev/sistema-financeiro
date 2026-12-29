---
id: M-0041
titulo: Parar de ler multipart enquanto nenhuma rota recebe upload, para o corpo ruim não virar 500
origem: TODO.md, item «Multipart truncado dá 500 `internal`» (achado no 2º confronto da M-0016)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: b1511e1
ultimo_commit: c7654d3
arquivos:
  - backend/src/main/resources/application.yml
  - docs/adr/0004-*.md   # só a nota datada sobre a premissa da P2, pelo tech-lead (D2)
fora_do_escopo:
  - "`shared/problem/**`: nenhum tratador novo; a linha `MaxUploadSizeExceededException` → 413 fica para a rota de upload"
  - "`security/**` e `docs/artifacts/api.yml`"
  - "O catálogo, os bundles de mensagem e o `I18nCompletude`: `content-too-large` continua no catálogo"
  - "Limite de tamanho do corpo JSON e `server.tomcat.max-swallow-size`"
  - "Rota de upload (`/api/v1/imports`, Fase 3): a ficha dela religa o multipart e trata o corpo ruim"
testes:
  - backend/src/test/java/com/fintrack/shared/MultipartIT.java
artefatos: []                  # api.yml inalterado
regras: []
---

## O quê
A aplicação deixa de ler corpo `multipart/*`: o pedido é respondido como qualquer outro de formato não aceito (415
`unsupported-media-type` na rota JSON, 404 no que não existe, 405 no método errado, 401 sem token), esteja o corpo
inteiro, truncado, malformado ou grande, e nunca 500.

## Por quê
O `DispatcherServlet` resolve o multipart antes de achar a rota (`checkMultipart`), em qualquer método e URL que passe
pela segurança. A `MultipartException` não tem tratador próprio e cai no `@ExceptionHandler(Exception.class)` do
`ManipuladorDeProblemas`: 500 `internal` e uma linha `ERROR` com a pilha, a pedido de um anônimo, o que contraria a C1
e o sentido da C4 do ADR-0004. Nenhuma rota de produto recebe multipart (todas as que têm corpo declaram
`consumes = application/json`).

**Medição de 2026-12-29** (sonda por socket cru, contexto completo, Tomcat 11.0.30; descartada depois).

| Corpo `multipart/*` | Hoje |
|---|---|
| truncado (no corpo ou no cabeçalho da parte), sem `boundary`, `boundary` vazio ou de 5 mil, parte sem cabeçalho, `multipart/mixed` truncado, tipo em maiúsculas, `multipart/` | 500 `internal`, `ERROR` |
| `filename` com NUL, `filename*` inválido, `filename` em RFC 2047 inválido | 500 `internal`, `ERROR` |
| arquivo de 2 MB, campo de 3 MB, 60 partes, cabeçalho de parte de 2 mil | 413 `content-too-large` |
| bem formado; vazio; texto solto; parte sem `name`; linha de cabeçalho sem `:` | a resposta da rota (415, 404, 405) |

Os 500 saem iguais em rota pública (`/api/v1/auth/register`, `/error`, `/actuator/x`), autenticada (`GET`, `PATCH`,
`PUT`, `DELETE` de `/api/v1/users/me…`), inexistente e com método errado. Sem token, a rota protegida dá 401 antes.

**Fora do multipart não apareceu 500 do mesmo tipo:**

| Caso | Hoje |
|---|---|
| conexão fechada no meio do corpo ou `chunked` quebrado, em JSON ou multipart, quando o corpo é lido | 400 `request-rejected`, sem log |
| o mesmo quando o corpo não é lido (formulário, `text/plain`, rota inexistente) | a resposta da rota |
| `charset` inválido em JSON, `Content-Type` `///` | 415 |
| multipart bem formado com consulta `%zz` | 415 |

## Como
`spring.servlet.multipart.enabled: false` no `application.yml`, com o comentário do porquê. Sem o resolvedor, o corpo
não é analisado: somem os 500 e também o trabalho de gravar em disco as partes mandadas por anônimo. Mesmo caminho da
M-0032 com o `FormContentFilter` («a API só fala JSON»).

**Muda no ADR-0004:** a P2 pôs o `content-too-large` já na M-0024 porque o `DispatcherServlet` resolvia multipart em
qualquer rota. Com esta ficha, nenhum pedido produz esse 413 até existir rota de upload ou webhook. O código, o status,
as regras C1 a C7 e a tabela ficam como estão; o mapeamento segue coberto na fatia
(`ContratoDeErroWebTest.deve_responder_413_content_too_large_quando_o_corpo_passa_do_limite`).

**Teste que sai:** `ConteudoGrandeIT` afirmava que multipart acima do limite dá 413 em qualquer rota, que é o
comportamento que esta ficha retira. O pedido grande passa a ser os casos `grandes` do `MultipartIT`. O commit leva essa
justificativa.

**Quando o upload vier:** religado o multipart, os casos do `MultipartIT` voltam a ficar vermelhos (500 e 413). A ficha
do upload precisa de um tratador de `MultipartException` (400 `request-rejected`, mantido o 413 do
`MaxUploadSizeExceededException`) e atualizar esses casos.

**Referência de implementação:** houve, num clone fora da árvore (a propriedade, nada mais), porque o vermelho não mostra
se sem o resolvedor o Tomcat responde mesmo como a rota. `MultipartIT` 25/25; na mesma rodada, antes do 25º caso,
`ContratoDeErroWebTest` 43, `ErroForaDoDispatcherIT` 52, `OpenApiSnapshotIT` 3, `OpenApiCompletudeIT` 20,
`ArchitectureRulesTest` 16 e `I18nCompletudeTest` 2, sem falha. Não entra no commit.

## Decisões (recomendada → alternativa)

**Gate de 2026-12-29:** o Arthur aprovou a nota no ADR-0004 (D2) e apagar o `ConteudoGrandeIT` (D3), e com elas a D1.

- **D1, o mecanismo:** desligar o multipart. → tratar `MultipartException` no `ManipuladorDeProblemas` como 400
  `request-rejected`, mantendo o multipart ligado, o 413 e o `ConteudoGrandeIT`; aí anônimo segue fazendo a aplicação
  analisar e gravar corpo de até 10 MB, e os casos do `MultipartIT` mudam de 415/404/405 para 400 (e `arquivos:` vira
  `shared/problem/**`).
- **D2, a premissa da P2:** nota datada no ADR-0004, pelo `tech-lead`. → não tocar no ADR e deixar o registro só nesta
  ficha (sai a segunda linha de `arquivos:`).
- **D3, o teste do 413:** apagar o `ConteudoGrandeIT`. → mantê-lo com uma propriedade que religue o multipart só nele,
  provando o 413 de ponta a ponta numa configuração que a produção não usa.

## Testes

`MultipartIT` (IT, socket cru), 25 casos: 22 vermelhos (18 de 500, 3 de 413 e 1 de 400 na conexão cortada) e 3 guardas
do comportamento atual, verdes antes e depois (multipart bem formado, 401 sem token e JSON cortado).

Saída antes da implementação (`task test:filtro -- MultipartIT`):

```
Tests run: 25, Failures: 22, Errors: 0, Skipped: 0
..._multipart_ilegivel_...           expected: 415  (500 "type":"urn:fintrack:problem:internal")          12 casos
..._multipart_grande_...             expected: 415  (413 "type":"urn:fintrack:problem:content-too-large")  3 casos
..._como_a_rota_... e _accept_patch_ expected: 405/404/415  (500 internal)                                 5 casos
..._numa_rota_com_parametro          expected: 200  (500 internal, "instance":"/api/v1/admin/users")       1 caso
..._conexao_cai_no_meio_do_multipart expected: 415  (400 "type":"urn:fintrack:problem:request-rejected")   1 caso
```

## Raio

- `grep -rniE 'multipart|content-too-large|MaxUploadSize' backend/src tests infra .github Taskfile.yml docs/artifacts`:
  - produção: `ManipuladorDeProblemas` (mapeamento do 413, fica) e os dois bundles (ficam). Nada no `api.yml`, no
    `application.yml`, na infraestrutura nem no CI;
  - testes: `ContratoDeErroWebTest` (fatia, chama a exceção direto e usa o `multipart()` do MockMvc; atualizado só um
    comentário), `ControladorDeContrato`, `I18nCompletude`, `I18nCompletudeMordeTest`, `ExemplosDeErroTest`: nenhum
    depende do multipart ligado.
- `grep -rn ConteudoGrande .`: só as fichas fechadas M-0024, M-0027 e M-0032, que são histórico.
- `grep -rniE 'multipart|content-too-large|upload|413' docs/adr docs/fases TODO.md`: ADR-0001 (`/imports`, Fase 3, e o
  413 do webhook, que lê corpo cru e não passa por multipart), ADR-0002 (casos de upload e webhook, futuros), ADR-0004
  (contexto e P2) e `TODO.md` (o item desta ficha). `docs/fases/fase-1.md` descreve a M-0024, já fechada.
- Não há `frontend/` ainda.

**`resolve-lazily: true` no lugar de desligar não serve**, medido no clone: 24 casos passam e o
`deve_responder_200_quando_o_multipart_truncado_chega_numa_rota_com_parametro` falha com 500, porque o `@RequestParam`
procura o nome entre as partes e analisa o corpo.

## O que a ficha não cobre, e por quê

- **Gate de mutação:** a mudança é uma propriedade e as provas são IT; o `mutation:diff` não a vê.
- **Corpo acima do `max-swallow-size` (2 MB)** que ninguém lê: o Tomcat fecha a conexão depois de responder, e um cliente
  que ainda escreve pode não receber a resposta. Já vale hoje para `text/plain`; o teste grande usa 1,5 MB.
- **Porta de gestão (8081):** não medida com multipart.
- **Log do `WARN`** do 405 (`PageNotFound`) é o de sempre.

## Pronto quando
- [ ] `task test:filtro -- MultipartIT` passa: 25 casos
- [ ] `task test:filtro -- 'ContratoDeErroWebTest,ErroForaDoDispatcherIT,OpenApiSnapshotIT'` verde
- [ ] `task test`, `task test:it`, `task test:e2e` e `task lint` verdes; `docs/artifacts/api.yml` sem diff
- [ ] `POST /api/v1/auth/register` com multipart truncado responde 415 `unsupported-media-type`, sem linha `ERROR`
- [ ] o loop principal risca o item do `TODO.md` e anota lá o que a ficha do upload precisa fazer

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito: CONFORME.** O diff faz o pedido e só o pedido: a propriedade, o comentário dela e a nota no ADR-0004, que é
verdade no código. Nenhum desvio, nenhuma causa a propor. Confronto de 2026-12-29 sobre `b1511e1` mais a árvore sem commit.

**Suíte** (rodada pelo loop principal, antes do 26º caso): `task cover` verde (1163 de unidade, 572 de IT e E2E, com
`MultipartIT` 25/25, `ContratoDeErroWebTest` 43/43 e o gate de cobertura), `task lint` e `task api:check` verdes;
`api.yml` sem diff. `MultipartIT` com o 26º caso: 26/26, num clone.

**Caso acrescentado neste confronto** (porta de gestão, que a ficha declarava não medida):
`deve_responder_200_quando_o_multipart_truncado_chega_na_saude_da_porta_de_gestao`. Com o multipart ligado, a porta de
gestão respondia 500 `internal`, com `ERROR`, a todo multipart que passasse pela segurança, inclusive bem formado num
`GET /actuator/health`; agora responde a rota (200, 404, 405 ou 401). `MultipartIT` passa a ter 26 casos.

| Mutante no `application.yml` | Resultado |
|---|---|
| `spring.servlet.multipart.enabled: true` | morre: 23 de 26 falham (sobram as 3 guardas) |
| `resolve-lazily: true` no lugar de `enabled: false` | morre: 2 falham (rota com parâmetro e porta de gestão) |
| chave errada (`enable: false`) | morre: a aplicação não sobe (`MultipartProperties` recusa campo desconhecido) |

**Ataques, sem achado contra a ficha** (sondas descartadas):
- 500 anônimo da mesma família: nenhum 500 nem `ERROR` na varredura de `Content-Type` malformado, `charset` inválido,
  formulário quebrado e `chunked` inválido em rota pública, protegida e inexistente. `Transfer-Encoding` desconhecido
  (`xpto`, `identity`) dá 501 `internal` do conector, sem `ERROR`, como a C4 manda.
- Corpo grande que ninguém lê (1 a 100 MB): sem arquivo temporário e sem crescimento relevante do heap; acima de 2 MB o
  Tomcat responde e fecha, como em `text/plain`. Com o multipart ligado, um upload anônimo parado no meio gravava 512 KB
  em disco e não recebia resposta.
- `ConteudoGrandeIT`: fora o 413 de multipart, que deixou de existir, as garantias (problem+json, `type`, textos do
  bundle, `correlationId`) seguem na fatia e no `ErroForaDoDispatcherIT`.

**Fora da ficha, anterior a ela, para o `TODO.md`:** com `Accept` malformado (`;;;`, `a`), o erro de rota sai **sem corpo**
(400 e 415 no `register`; o JSON se comporta igual com o multipart ligado), contra a C1 e a C7 do ADR-0004.

**Pendente (loop principal):** riscar o item do `TODO.md`, anotar lá o que a ficha do upload precisa fazer e o item acima.
