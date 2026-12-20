---
id: M-0004
titulo: Dar a toda rota da Fase 1 o contrato HTTP transversal (erro, validação, cabeçalhos, CORS, i18n e paginação)
origem: docs/fases/fase-1.md, seção «M-0004» (e a seção 4, D1 a D13, aprovadas como recomendadas em 2026-12-20); ADR-0001 seção 2; ADR-0002 (B12, B20, mudanças M5 e M6); ADR-0003 (regra 6)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 8afcf4f
ultimo_commit: a241741
arquivos:                      # globs do que a implementação PODE tocar; o hook recusa o resto
  - backend/src/main/java/com/fintrack/shared/web/**
  - backend/src/main/java/com/fintrack/shared/problem/**
  - backend/src/main/java/com/fintrack/shared/paging/**
  - backend/src/main/java/com/fintrack/shared/i18n/**
  - backend/src/main/java/com/fintrack/shared/UserId.java
  - backend/src/main/java/com/fintrack/security/**
  - backend/src/main/resources/messages*.properties
  - backend/src/main/resources/application*.yml
  - Taskfile.yml
fora_do_escopo:
  - docs/artifacts/api.yml: a M-0004 não cria rota de produto. Medido com uma implementação de referência fora do repositório (advice + segurança + bundles): `task api:export` regenera um arquivo idêntico ao versionado e o `OpenApiSnapshotIT` passa. Se o `OpenApiSnapshotIT` ficar vermelho no diff real, pare e relate (quem amplia `arquivos:` é a ficha).
  - backend/pom.xml: as duas dependências de teste que a fatia exige (`spring-boot-starter-webmvc-test` e `spring-boot-starter-security-test`, escopo `test`) entram no commit da expectativa, pelo `qa-tester`. A implementação não mexe no `pom.xml`.
  - backend/src/test/**, tests/**: da suíte, não da implementação.
  - Rate limit de verdade (contador no Redis, bloqueio): é da M-0010. Aqui só existe a exceção `LimiteExcedidoException` e a resposta 429 com `Retry-After`.
  - Os handlers de `token-reused` (M-0008) e de `provider-unavailable` (Fase 2): aqui só as chaves de i18n dos dois, para a ficha seguinte acrescentar o handler sem tocar o bundle de novo.
  - JWT, login, papéis `USER`/`ADMIN` e a regra de URL para `ADMIN` (M-0007, M-0016): o 403 daqui sai de `AccessDeniedException`, venha do método ou do filtro.
  - `messages_en.properties`: pt-BR é o único idioma da Fase 1 (o `I18nCompletudeTest` já cobre o `messages_en` se alguém criar um).
  - CSP, `X-Forwarded-For` e nginx (ADR-0003, M-0021); `.env.example` e `docker-compose.yml` (a lista de CORS nasce vazia e nenhum ambiente do FinTrack a preenche).
  - Configuração de PIT e JaCoCo (`backend/pom.xml`): ver «Buraco declarado» sobre os pacotes novos.
  - `.claude/**`.
testes:
  - backend/src/test/java/com/fintrack/shared/web/ContratoDeErroWebTest.java
  - backend/src/test/java/com/fintrack/shared/web/CabecalhosDeApiWebTest.java
  - backend/src/test/java/com/fintrack/shared/web/CorsPorAmbienteWebTest.java
  - backend/src/test/java/com/fintrack/shared/web/HstsEmProdWebTest.java
  - backend/src/test/java/com/fintrack/shared/web/SemHstsForaDeProdWebTest.java
  - backend/src/test/java/com/fintrack/shared/problem/ProblemasDeDominioWebTest.java
  - backend/src/test/java/com/fintrack/shared/paging/PedidoDePaginaTest.java
  - backend/src/test/java/com/fintrack/shared/paging/PaginaTest.java
  - backend/src/test/java/com/fintrack/shared/paging/PaginacaoWebTest.java
  - backend/src/test/java/com/fintrack/shared/UserIdTest.java
  - backend/src/test/java/com/fintrack/shared/I18nCompletudeTest.java
  - backend/src/test/java/com/fintrack/shared/I18nCompletudeMordeTest.java
  - backend/src/test/java/com/fintrack/shared/SemMensagemSoltaTest.java
  - backend/src/test/java/com/fintrack/build/FundacaoHttpConfiguracaoTest.java
  - backend/src/test/java/com/fintrack/build/ApiExportFalhaCedoTest.java
  - backend/src/test/java/com/fintrack/security/CabecalhosDeSegurancaIT.java
  - backend/src/test/java/com/fintrack/security/CorsFechadoE2E.java
  - backend/src/test/java/com/fintrack/security/CorsFechadoEmDevE2E.java
artefatos: []                  # nenhuma rota de produto nasce (ver fora_do_escopo); env.yml não existe
regras: [1, 2]
---

## Particularidade

Os apoios de teste desta ficha moram na árvore de teste e não são do implementador: `exemplo/fundacaohttp/*` (controllers de
teste fora de `com.fintrack`), `com/fintrack/testsupport/{FundacaoHttpDoSlice,Mensagens,ProblemaMatchers}.java`,
`shared/I18nCompletude.java` (o verificador do B20) e `CorsFechadoContrato.java`. Eles entram no mesmo commit de teste.

## O quê

Toda resposta de erro de `/api/v1` é um `ProblemDetail` (RFC 7807, `application/problem+json`) do FinTrack, com texto vindo de
`messages_pt_BR.properties` e sem nenhum detalhe interno; toda resposta de `/api/v1` sai com `Cache-Control: no-store` e
cabeçalhos de segurança; campo desconhecido no corpo é 400; o CORS é fechado por padrão (e continua fechado em `dev`); existem
`UserId` e a resposta paginada com `sort` em lista branca; e `task api:export` falha de verdade quando o `curl` falha.

## Por quê

- ADR-0001 seção 2 («Convenções transversais») fixa o contrato de erro, a paginação e o correlation-id, mas hoje só o 401 existe,
  escrito à mão em `security/NaoAutenticadoEntryPoint.java:35-37` com texto solto («Não autenticado»), contra a regra 8 da fase 1
  (mensagem só por chave de `messages*.properties`, B20). Sem o resto, a M-0006 (primeiro controller de produto) nasceria
  decidindo erro e paginação no meio de uma feature.
- ADR-0002 M5 (campo desconhecido → 400 `validation`) e M6 (`Cache-Control: no-store`); 4.2 «Headers e CORS» (nosniff,
  `X-Frame-Options`, `Referrer-Policy`, HSTS só em `prod`; origem fora da lista → sem `Access-Control-Allow-Origin`) e
  «Entrada hostil» (`sort` fora da lista branca → 400).
- ADR-0003 regra 6: «CORS continua fechado em todos os perfis, `dev` inclusive» e a tabela «Onde cada parte nasce» põe o caso na
  M-0004. **Reconciliação com «CORS por env (lista vazia por padrão)» do `fase-1.md`: não há conflito.** O que a fase pede é o
  mecanismo (`fintrack.cors.allowed-origins`, vindo da variável `FINTRACK_CORS_ALLOWED_ORIGINS`); o ADR-0003 só proíbe preenchê-la
  para resolver problema de dev. Resultado: mecanismo por env existe, a lista é vazia em `application.yml` e em `dev`, `test` e
  `prod`, e nenhum arquivo do repositório cita `localhost:5173`.
- TODO.md, linha «`task api:export` sem `pipefail`» (confronto da M-0001): `curl … | awk > docs/artifacts/api.yml` termina com
  código 0, imprime «atualizado» e **deixa o snapshot vazio** quando o `curl` falha (reproduzido: `curl` falso com `exit 22` →
  exit 0, `api.yml` com 0 bytes). Toda ficha seguinte que mexe em rota usa esse alvo.

## Como

Dentro do ADR-0001; nada aqui é arquitetura nova. A implementação é livre quanto a estereótipos (`@RestControllerAdvice`,
`@Component`, `@Configuration`): a fatia de teste carrega **tudo** o que existir em `shared.{web,problem,paging,i18n}` e
`security`, por `@ComponentScan`. O que os testes fixam:

**1. Superfície de código** (assinaturas que os testes usam):
- `com.fintrack.shared.UserId`: record de um `UUID` (`valor()`); `UserId.de(UUID)` (nulo → `NullPointerException`),
  `UserId.de(String)` (texto que não é UUID → `IllegalArgumentException`, qualquer caixa); `toString()` é só o UUID; JSON é a
  string pura (`"uuid"`), nos dois sentidos.
- `com.fintrack.shared.paging.PedidoDePagina`: record `(int page, int size, String campo, Direcao direcao)` com
  `enum Direcao {ASC, DESC}` e `long offset()`; `static PedidoDePagina de(Integer page, Integer size, String sort,
  Set<String> camposPermitidos)`: padrão `page=0`, `size=20`, sem ordem (`campo == null`); `sort=campo[,asc|desc]`, direção em
  qualquer caixa, ausente = `ASC`, campo comparado **exato** com a lista branca; `size` fora de 1 a 100, `page < 0` e `sort`
  inválido lançam `RuntimeException` (qual, é da implementação).
- `com.fintrack.shared.paging.Pagina<T>`: record `(List<T> content, Metadados page)`; `Metadados(int number, int size, long
  totalElements, int totalPages)`; `static <T> Pagina<T> de(List<T> content, PedidoDePagina pedido, long totalElements)`
  (`totalPages` = teto da divisão, 0 se o total é 0; total negativo → `IllegalArgumentException`). JSON: exatamente
  `{content, page:{number,size,totalElements,totalPages}}`.
- `com.fintrack.shared.problem`: `RecursoNaoEncontradoException()` (→ 404), `ConflitoException()` (→ 409),
  `LimiteExcedidoException(Duration retryAfter)` (→ 429).

**2. Contrato de erro** (`ProblemDetail` global): campos `type = urn:fintrack:problem:<codigo>`, `title`, `status`, `detail`,
`instance` (o caminho da requisição), `correlationId` (igual ao header `X-Correlation-Id`); `title` e `detail` são o texto de
`problem.<codigo>.title|detail` do bundle pt-BR. Mapeamento: corpo inválido, campo desconhecido, JSON malformado, tipo errado,
restrição de `@RequestParam`, parâmetro obrigatório ausente, UUID de rota malformado, paginação inválida → 400 `validation`
com `errors[{field, message}]` (um item por campo; `field` = nome do campo ou do parâmetro); rota inexistente e
`RecursoNaoEncontradoException` → 404 `not-found`; `ObjectOptimisticLockingFailureException`, `OptimisticLockException` (JPA)
e `ConflitoException` → 409 `conflict`; `AccessDeniedException` → 403 `forbidden` (também pelo filtro de segurança); sem
credencial → 401 `unauthenticated` (o `NaoAutenticadoEntryPoint` deixa de ter texto solto); `LimiteExcedidoException` → 429
`rate-limited` com `Retry-After` em segundos inteiros, arredondado para cima, nunca menor que 1; qualquer outra exceção → 500
`internal` (código novo, ver «Dúvidas»), com o texto da exceção só no log. 405 e 415 (e o que o Spring gerar sozinho) também
saem `application/problem+json` com `type` `urn:fintrack:problem:*`. Nenhum corpo de erro contém nome de classe, SQL, texto de
parser ou pilha. `errors[].message` vem do bundle: `@NotBlank` é a chave `jakarta.validation.constraints.NotBlank.message` (o
`MessageSource` do Spring alimenta o Bean Validation), e o `{value}` de `@Min` chega interpolado.

**3. Campo desconhecido (M5)**: o Jackson passa a falhar em propriedade desconhecida (propriedade em `application.yml`),
traduzido para o 400 acima, com o nome do campo em `errors[].field`.

**4. Cabeçalhos**: toda resposta de `/api/v1`, de sucesso ou de erro, com um único `Cache-Control` que contém `no-store` (sem
`public` nem `max-age` positivo); `X-Content-Type-Options: nosniff`; `X-Frame-Options: DENY`; `Referrer-Policy:
no-referrer` (único valor de cada). HSTS (`max-age` ≥ 31536000, só em HTTPS) **somente** no perfil `prod`.

**5. CORS**: `fintrack.cors.allowed-origins` (lista separada por vírgula, padrão vazio em todos os perfis). Vazia: nenhuma origem
recebe `Access-Control-Allow-Origin`, `Access-Control-Allow-Credentials` nem `Allow-Methods`. Com origens: a origem **exata** da
lista recebe `Allow-Origin` igual a ela (nunca `*`), `Allow-Credentials: true`, `Vary: Origin`, métodos e cabeçalhos
`Authorization`, `Content-Type`, `X-Correlation-Id` permitidos e `X-Correlation-Id`/`Retry-After` expostos; prefixo ou sufixo
de origem permitida, `http` no lugar de `https` e `null` não passam.

**6. i18n**: `messages.properties` e `messages_pt_BR.properties` com as mesmas chaves e os mesmos valores de placeholder;
`problem.<codigo>.title` e `.detail` para os 8 códigos do ADR-0001 mais `internal`; `jakarta.validation.constraints.*.message`
das restrições usadas; `spring.messages.fallback-to-system-locale=false` (a suíte roda com `user.language=tr`),
`basename=messages`, UTF-8, pt-BR como locale padrão. Nenhum literal em português com acento em código de `src/main/java`.

**7. `task api:export`**: `set -o pipefail`, grava num arquivo temporário e só então move para `docs/artifacts/api.yml`; se o
`curl` ou o `awk` falhar, o alvo termina com código ≠ 0, não imprime «atualizado» e o `api.yml` anterior fica intacto. O
`defer` do `spring-boot:stop` continua rodando.

## Testes (prova · mata)

Fatias `@WebMvcTest` (`task test`), com a segurança e a fundação **reais** e um controller de teste fora de `com.fintrack`
(`exemplo/fundacaohttp/ControladorDeContrato`, só com tipos do Spring/JDK):

`ContratoDeErroWebTest` (21):
- `deve_responder_400_validation_com_um_erro_por_campo_…` · corpo com `nome` vazio e `quantidade` 0 → `errors` com exatamente `nome` e `quantidade`, cada um com `message` · mata: `errors` ausente, um erro só, campo sem nome.
- `deve_usar_a_mensagem_do_bundle_…` · `message` de `@NotBlank` = chave do bundle · mata: texto embutido do Hibernate Validator (que sob `tr` sairia em turco).
- `deve_interpolar_o_parametro_da_restricao_…` · sem `{value}` na mensagem · mata: bundle sem interpolação.
- `deve_responder_400_validation_apontando_o_campo_quando_o_corpo_traz_campo_desconhecido` · `roles` extra → 400, `errors[].field = roles` · mata: Jackson ignorando campo desconhecido (M5, o default do Boot).
- `…json_e_malformado` · 400 e nada de «unexpected/end-of-input» · mata: vazar a mensagem do parser.
- `…tipo_do_valor_nao_confere`, `…restricao_da_query_falha`, `…parametro_obrigatorio_falta`, `…id_da_rota_nao_e_uuid` · 400 com o `field` certo · mata: 500 ou 400 sem `errors`.
- `deve_responder_404_not_found_quando_a_rota_nao_existe` · mata: corpo vazio do Spring.
- `…lock_otimista_do_spring_falha` e `…da_jpa_falha` · 409 `conflict` · mata: 500 no `@Version` (a M-0012 depende disso).
- `deve_responder_403_forbidden_quando_o_papel_nao_basta` + `deve_responder_200_quando_o_papel_basta` · mata: 403 vazio, ou 403 para todos.
- `deve_responder_401_unauthenticated_quando_nao_ha_credencial` · title/detail do bundle · mata: o literal «Não autenticado».
- `deve_responder_500_internal_sem_detalhe_interno_…` · SQL, `password_hash` e nome de classe da exceção não aparecem · mata: `detail = ex.getMessage()`.
- `deve_responder_problem_json_quando_o_metodo_nao_e_permitido` / `…content_type_nao_e_suportado` · 405 e 415 também `problem+json` do FinTrack · mata: advice que só cobre o que declarou.
- `deve_devolver_o_correlation_id_enviado_…` · mata: `correlationId` fixo ou sem relação com o header.
- `deve_usar_o_texto_pt_br_quando_o_idioma_pedido_nao_existe_…` e `…nao_traz_idioma` · `fr-FR`, `tr-TR`, `pt-BR` e sem header dão o texto pt-BR · mata: fallback para o locale do sistema.

`CabecalhosDeApiWebTest` (4) · 200, 400, 404 e 401 de `/api/v1`: `no-store` sem `public`/`max-age`; `nosniff` e `DENY`; `Referrer-Policy: no-referrer`; um valor só por cabeçalho · mata: `headers.cacheControl(disable)`, filtro que soma um segundo `Cache-Control`, cabeçalho só nas respostas de sucesso.
`CorsPorAmbienteWebTest` (4) · lista com 2 origens: preflight da origem exata com credenciais, `Vary`, métodos e cabeçalhos; `Expose-Headers` com `X-Correlation-Id` e `Retry-After`; 6 origens parecidas negadas (`localhost:5173`, `null`, prefixo, sufixo, `http`); chamada simples negada · mata: `*`, `startsWith`/`contains` no lugar de igualdade, `Allow-Credentials` sem lista.
`HstsEmProdWebTest` (2) e `SemHstsForaDeProdWebTest` (1) · `prod` + HTTPS → HSTS ≥ 1 ano, também no erro; `dev` + HTTPS → sem HSTS · mata: HSTS sempre ligado (o default do Spring Security) ou sempre desligado.
`ProblemasDeDominioWebTest` (7) · `RecursoNaoEncontradoException` → 404 sem 403 nem id no `detail`; `ConflitoException` → 409; `LimiteExcedidoException` → 429 com `Retry-After` 30, 2 (de 1500 ms), 60 (de 59001 ms), mínimo 1 (de 0 s e 1 ms), `no-store`, e nenhum `Retry-After` fora do 429 · mata: arredondar para baixo, `Retry-After: 0`, `Math.round`.
`PaginacaoWebTest` (13) · JSON `{content, page}` de 45 itens (páginas 0 e 2, a última curta com 5); `sort=criadoEm,desc` chega ao controller; 9 entradas inválidas (`size` 101, 0, -5 e `abc`; `page` -1 e `um`; `sort` fora da lista, direção inválida, injeção) → 400 `validation` com `errors[].field` = o parâmetro; `<script>` do `sort` não volta no corpo · mata: clamp silencioso em 100, `sort` indo ao `ORDER BY`, eco da entrada.

Unidade pura (`task test`):
`PedidoDePaginaTest` (27) · padrões 0/20/sem ordem; `offset` em `long` (`Integer.MAX_VALUE` × 100); limites 1 e 100 aceitos; 6 tamanhos e 2 páginas inválidos; direção em qualquer caixa; campo da lista branca **exato** (`NOME`, `nome ` recusados); 11 `sort` hostis; lista branca vazia recusa tudo · mata: `offset` em `int`, `>` no lugar de `>=` no limite, `equalsIgnoreCase` no campo, `sort` sem lista branca.
`PaginaTest` (14) · `totalPages` para 10 combinações (0/20→0, 20/20→1, 21/20→2, 45/20→3, 101/100→2…); `size` e `number` do pedido, não do conteúdo; JSON com exatamente as chaves do ADR-0001; total negativo recusado; página além do fim vazia · mata: `total/size + 1`, `totalPages` por piso, `size = content.size()`.
`UserIdTest` (11) · igualdade por valor, texto em qualquer caixa, 5 textos inválidos → `IllegalArgumentException`, nulo → `NullPointerException`, `toString` é o UUID, JSON é a string pura nos dois sentidos · mata: igualdade por identidade, `toString` do record, JSON `{"valor":…}`.

i18n (B20) e configuração (`task test`):
`I18nCompletudeTest` (2) · os arquivos reais: existem `messages.properties` e `messages_pt_BR.properties`, sem divergência · mata: chave só num bundle, código de erro sem `title`/`detail`, valor vazio, igual à chave, em UTF-8 corrompido, placeholder diferente, `problem.not-fund.title`.
`I18nCompletudeMordeTest` (10) · o verificador acima morde: 10 defeitos plantados em bundles sintéticos, cada um acusado com a mensagem certa · mata: checagem do `I18nCompletude` que deixa de acusar (o teste do teste, no padrão do `MatrizDeAutorizacaoTest`).
`SemMensagemSoltaTest` (2) · nenhum literal com acento em `src/main/java` fora de comentário; o detector acusa o literal e ignora javadoc · mata: texto solto em advice, controller ou entry point. Limite declarado: mensagem sem acento passa; o resto é a leitura do diff no confronto.
`FundacaoHttpConfiguracaoTest` (13) · em `dev`, `test` e `prod`: `fintrack.cors.allowed-origins` vazio, nenhum `localhost:5173`/`*`/`allowed-origin-patterns` nos 4 `application*.yml`, `fallback-to-system-locale=false`, `basename=messages` e UTF-8 · mata: lista de CORS preenchida «para o dev» (ADR-0003), bundle caindo no locale do sistema.
`ApiExportFalhaCedoTest` (3) · roda `task api:export MVN=true` numa cópia do `Taskfile.yml` em diretório temporário, com `curl` falso no `PATH`: `curl` falha → exit ≠ 0, sem a linha «atualizado» e o `api.yml` anterior intacto; `curl` ok → grava sem o bloco `servers:`; o `spring-boot:stop` roda mesmo no erro · mata: tirar o `pipefail`, gravar direto no `api.yml`, falhar sempre.

Contexto real (Docker):
`CabecalhosDeSegurancaIT` (4, `task test:it`) · 401 de `/api/v1` com `nosniff`, `DENY`, `no-referrer`, `no-store`, um valor só; sem HSTS em HTTP; `/v3/api-docs` com `nosniff` · mata: cabeçalhos que só existem na fatia e somem com os filtros na ordem de produção.
`CorsFechadoE2E` e `CorsFechadoEmDevE2E` (7 cada, `task test:e2e`; o segundo com `@ActiveProfiles({"test","dev"})`) · preflight de `localhost:5173`, `localhost:8088`, `localhost:3000`, `evil.example` e `null`, e chamada simples: nenhum `Access-Control-Allow-*` · mata: origem de dev liberada em `application-dev.yml` (ADR-0003, regra 6).

## Raio (3a)

Comandos e achados:
- `grep -rn "NaoAutenticadoEntryPoint\|CorrelationIdFilter\|SecurityConfig" backend/src docs tests .claude Taskfile.yml README.md` → só `security/SecurityConfig.java` (usa o entry point) e o próprio `CorrelationIdFilter`. **Nenhum teste existente referencia os tipos que mudam**; os testes que veem o 401 (`CorrelationIdIT:101-103`, `MatrizDeAutorizacaoE2E:60-61`) comparam `type`, `status` e `Content-Type`, não o texto. `title` e `detail` passam a vir do bundle; nada quebra. Entram em `arquivos:` `security/**` (entry point sem literal, handler de acesso negado, CORS, cabeçalhos) e `shared/web/**` (o filtro de correlation-id continua lá).
- `grep -rnP '"[^"\n]*[áéíóúâêôãõç…][^"\n]*"' backend/src/main/java` fora de comentário → só `NaoAutenticadoEntryPoint.java:35` e `:37`. Cobertos pelo `SemMensagemSoltaTest`.
- `grep -rn "api:export"`: `tests/taskfile/alvos.sh:18` (só confere que o alvo existe), `README.md:34`, `docs/artifacts/README.md`, `.claude/**` (descrição), `backend/pom.xml:223` (`jmxPort`). Nenhum lê a saída do alvo ou o `curl`; só o `Taskfile.yml` muda (em `arquivos:`). `ScriptsNoAmbienteDeCiTest` exige `NO_COLOR=1` nos `task --dry` dos scripts, não no `Taskfile.yml`.
- `docs/artifacts/api.yml`: ver `fora_do_escopo` (medido: idêntico com a fundação de referência).
- Testes de arquitetura (`FintrackArchRules`): R4 (`shared` não acessa módulo), R7 (sem `double`/`float` em `shared..`) e R12 (produção não depende de `testsupport`) valem para o código novo; verificado com a implementação de referência (272 testes, ArchUnit verde). `shared.web|problem|paging|i18n` não pertencem a nenhum dos 9 módulos.
- `PerfisDeConfiguracaoTest` (ddl-auto, exposição do Actuator, segredo só por ambiente, Swagger) lê `application*.yml`: as chaves novas (`spring.messages.*`, `spring.jackson.*`, `spring.web.locale`, `fintrack.cors.*`) passam com a referência (18 casos).
- `MatrizDeAutorizacao(E2E|Test)`: o controller de teste não entra no `HandlerMapping` da aplicação (mora fora de `com.fintrack`, só as fatias o importam); `MatrizDeAutorizacaoE2E` passa com a referência. Nenhuma linha nova na matriz.
- `.claude/hooks/config.json` `artefatos`: só dispara em `*Controller.java` e `.sql`; nada a fazer. Docs que descrevem o comportamento antigo (mensagens, códigos): nenhuma (`grep` de «Não autenticado» e «É preciso se autenticar» fora do código e das fichas fechadas: vazio).
- `.env.example`, `docker-compose.yml`, `.github/**`: nenhuma variável nova obrigatória; `FINTRACK_CORS_ALLOWED_ORIGINS` é opcional e vazia.

## Pronto quando

- [ ] `task test` verde, com os 15 arquivos de teste de unidade desta ficha (todos vermelhos em `expectativa_commit`, exceto os verdes de nascença listados abaixo)
- [ ] `task test:it` verde (`CabecalhosDeSegurancaIT`: 2 casos vermelhos em `expectativa_commit`)
- [ ] `task test:e2e` verde (`CorsFechadoE2E` e `CorsFechadoEmDevE2E`, verdes de nascença; a matriz continua verde)
- [ ] `task lint` verde
- [ ] `task api:check` verde: o `api.yml` não muda
- [ ] `task api:export` com o `curl` falhando (o teste `ApiExportFalhaCedoTest` prova) sai com código ≠ 0 e preserva o `api.yml`
- [ ] nenhuma rota nova na `MatrizDeAutorizacao`; `git diff` em `backend/src/test/**`, `tests/**` e no `pom.xml`: vazio (é da suíte)

## Verdes de nascença (guardas, não vermelhos)

Passam hoje porque o Spring Security já dá o comportamento certo e a ficha o trava contra regressão: `no-store`, `nosniff` e
`DENY` (`CabecalhosDeApiWebTest`, 2 de 4 casos), o HSTS em `prod` (`HstsEmProdWebTest`), a negação de origem estranha no CORS
(`CorsPorAmbienteWebTest`, 2 de 4; `CorsFechadoE2E`, 14 casos), a lista de CORS vazia e as checagens de config (10 de 13 em
`FundacaoHttpConfiguracaoTest`), o 200 do papel certo, os 10 casos do `I18nCompletudeMordeTest`, a parte «detector» do
`SemMensagemSoltaTest` e 2 dos 3 do `ApiExportFalhaCedoTest`. Eles só mordem se a implementação os quebrar (um mutante em
`application-dev.yml`, por exemplo); o confronto prova isso com mutantes.

## Por que parte do vermelho é de compilação

`UserIdTest`, `PedidoDePaginaTest`, `PaginaTest`, `PaginacaoWebTest` e `ProblemasDeDominioWebTest` (e os dois controllers de
teste que eles importam) referenciam as classes de produção que a ficha cria (`UserId`, `PedidoDePagina`, `Pagina`, as três
exceções). Não há como testar um tipo que não existe sem a referência, e a alternativa por reflexão esconderia a assinatura que a
ficha precisa fixar. O custo: até a implementação existir, o `test-compile` inteiro falha. Para que isso não esconda o
comportamento dos demais, **todo o resto foi escrito sem nenhuma referência a classe de produção nova** (controller de teste só com
tipos do Spring/JDK, `@ComponentScan` em vez de nomes) e foi medido vermelho antes de os cinco arquivos acima entrarem.

## Buraco declarado

- O 403 por **regra de URL** (`hasRole('ADMIN')` no filtro de segurança) só tem caso quando existir rota `ADMIN` (M-0016, item (c)
  da matriz). Hoje o 403 é provado pelo `@PreAuthorize` com o `SecurityConfig` real na fatia: cobre o advice e/ou o
  `AccessDeniedHandler`, mas não distingue qual dos dois respondeu.
- Com `messages.properties` igual a `messages_pt_BR.properties` (um único idioma), nenhum teste distingue «escolheu pt-BR» de
  «caiu no bundle raiz». O caso do locale hostil (`tr`) guarda o pior defeito (texto em turco ou chave crua), não o resto.
- `SemMensagemSoltaTest` não pega mensagem sem acento.
- Os pacotes novos (`shared.problem`, `shared.paging`) **não** entram no PIT: mudar o alvo exige mexer em `backend/pom.xml` e no
  `PomGatesTest` (que fixa a lista). Proponho, depois da M-0004, uma ficha de configuração que ponha `shared.paging*` e
  `shared.problem*` no `task mutation` (lógica pura, onde mutante vale). Até lá, a cobertura por teste é a que existe aqui.
- O `Retry-After` de data HTTP (`Retry-After: <data>`) e o `Retry-After` por cabeçalho `RateLimit-*` não são cobertos: a Fase 1
  só emite segundos inteiros.
- O E2E de CORS com **origem permitida** no contexto real não existe (nenhum ambiente a preenche, ADR-0003); a lista com origens é
  provada na fatia (`CorsPorAmbienteWebTest`).

## Decisões do gate (Arthur, 2026-12-20)

Aprovadas como recomendadas, junto com a ficha:

1. `size` > 100 responde 400 `validation`; não se corta em 100 em silêncio.
2. O 500 usa o código `internal`, além dos mínimos do ADR-0001. Para 405 e 415 os testes só exigem o prefixo
   `urn:fintrack:problem:`.
3. Origem listada recebe `Access-Control-Allow-Credentials: true`. Hoje nenhum perfil lista origem.
4. As dependências `spring-boot-starter-webmvc-test` e `spring-boot-starter-security-test` no `backend/pom.xml`
   são da suíte e entram no commit da expectativa; não pedem ADR.
5. O vermelho por compilação de `UserId`, `PedidoDePagina`, `Pagina` e das três exceções de domínio é aceito.
6. Sem `messages_en` nesta ficha.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

- `task confrontar -- M-0004` (mecânico): CONFORME — 17 arquivos dentro do escopo (`Taskfile.yml`; `security/{AcessoNegadoHandler,
  EscritorDeProblema,NaoAutenticadoEntryPoint,SecurityConfig}`; `shared/UserId`; `shared/paging/{Pagina,PaginacaoInvalidaException,
  PedidoDePagina}`; `shared/problem/{ConflitoException,FabricaDeProblemas,LimiteExcedidoException,ManipuladorDeProblemas,
  RecursoNaoEncontradoException}`; `application.yml`, `messages.properties`, `messages_pt_BR.properties`); nenhum fora de `arquivos:`.
  `shared/web/**` e `shared/i18n/**` não foram tocados (o `spring.messages.*` bastou; não há classe em `shared.i18n`).
- Suíte (pelo Taskfile, na árvore da implementação):
  - `task test` → `Tests run: 283, Failures: 0, Errors: 0, Skipped: 0` · BUILD SUCCESS (repetido depois dos mutantes, para provar a restauração)
  - `task test:it` → `Tests run: 45, Failures: 0` · BUILD SUCCESS (`CabecalhosDeSegurancaIT` 4/4)
  - `task test:e2e` → `Tests run: 21, Failures: 0` · BUILD SUCCESS (`CorsFechadoE2E` 7, `CorsFechadoEmDevE2E` 7, `MatrizDeAutorizacaoE2E` 3)
  - `task lint` → BUILD SUCCESS · `task api:check` → `OpenApiSnapshotIT` 2/2, o `api.yml` não mudou
  - Os 18 arquivos de `testes:` estavam vermelhos/não compilavam em `8afcf4f` e agora estão verdes; nenhum outro ficou vermelho.
  - `git diff 8afcf4f -- backend/src/test tests backend/pom.xml` → **vazio** (nenhum teste alterado, nenhum pom tocado).
- Mutantes (um de cada vez; `sha256sum` antes e depois conferidos, 14 arquivos do conjunto original voltaram ao hash inicial; `git status --short`
  igual ao do início; nada commitado). O hook `auto-test-runner` rodou sozinho em alguns e mostrou o vermelho esperado; não recusou nenhum.

  | # | Arquivo · mutante | Quem matou | Resultado |
  |---|---|---|---|
  | 1 | `application.yml` · `fail-on-unknown-properties: false` | `ContratoDeErroWebTest.…campo_desconhecido` (201 em vez de 400) | morto |
  | 2 | `application.yml` · `fallback-to-system-locale: true` | `FundacaoHttpConfiguracaoTest.deve_nao_cair_no_locale_do_sistema…` (3 casos); `ContratoDeErroWebTest` **não** matou | morto (só pelo teste de config) |
  | 3 | `application-dev.yml` · `fintrack.cors.allowed-origins: http://localhost:5173` | `FundacaoHttpConfiguracaoTest` (2) + `CorsFechadoEmDevE2E` (3 casos); `CorsFechadoE2E` verde (perfil `test`, esperado) | morto |
  | 4 | `SecurityConfig` · `h.cacheControl(c -> c.disable())` (sem `no-store`) | `CabecalhosDeApiWebTest` (2) + `ProblemasDeDominioWebTest.…no_store…429` | morto |
  | 5 | `SecurityConfig` · HSTS sempre ligado (`if (true)`) | `SemHstsForaDeProdWebTest` | morto |
  | 6 | `SecurityConfig` · HSTS nunca (`if (false)`) | `HstsEmProdWebTest` (2) | morto |
  | 7 | `SecurityConfig` · `Referrer-Policy: same-origin` | `CabecalhosDeApiWebTest.…referrer_policy…` | morto |
  | 8 | `SecurityConfig` · CORS `setAllowedOriginPatterns("*")` | `CorsPorAmbienteWebTest` (2: chamada simples e preflight de `evil.example`) | morto |
  | 9 | `SecurityConfig` · `setAllowCredentials(false)` | `CorsPorAmbienteWebTest.…origem_exata…` | morto |
  | 10 | `LimiteExcedidoException` · arredondar para baixo | `ProblemasDeDominioWebTest.…arredondar_para_cima…` (esperava 2, veio 1) | morto |
  | 11 | `LimiteExcedidoException` · `Math.max(0, …)` | `ProblemasDeDominioWebTest.…pelo_menos_1…` | morto |
  | 12 | `Pagina` · `totalPages` por piso | `PaginaTest` (8) + `PaginacaoWebTest` (1) | morto |
  | 13 | `PedidoDePagina` · `offset()` em `int` | `PedidoDePaginaTest.…offset_em_long…` | morto |
  | 14 | `PedidoDePagina` · `size > 101` | `PedidoDePaginaTest.…tamanho_fora_de_1_a_100` | morto |
  | 15 | `PedidoDePagina` · campo da lista branca por `equalsIgnoreCase`+`strip` | `PedidoDePaginaTest.…sort_nao_e_campo_permitido…` (2) | morto |
  | 16 | `UserId` · sem `@JsonValue` | `UserIdTest.…string_pura…` | morto |
  | 17 | `Taskfile.yml` · sem `set -o pipefail` | `ApiExportFalhaCedoTest.…curl_nao_consegue_ler…` | morto |
  | 18 | `EscritorDeProblema` · `setTitle("Não autenticado")` (literal igual ao do bundle) | só `SemMensagemSoltaTest`; `ContratoDeErroWebTest` **não** matou | morto (só pelo detector) |
  | 18b | `EscritorDeProblema` · `setTitle("Sem credencial")` (literal diferente, sem acento) | `ContratoDeErroWebTest.…401…` (`$.title`); `SemMensagemSoltaTest` não pegou (limite declarado) | morto |
  | 19 | `ManipuladorDeProblemas` · 500 com `detail = ex.getMessage()+classe` | `ContratoDeErroWebTest.…500_internal_sem_detalhe_interno…` | morto |
  | 20 | `ManipuladorDeProblemas` · `AccessDeniedException` de anônimo sem relançar (`if (false)`) | **ninguém** (`ContratoDeErroWebTest`, `CabecalhosDeApiWebTest`, `ProblemasDeDominioWebTest` verdes) | **SOBREVIVEU** |
  | 21 | `messages_pt_BR.properties` · `Min.message` sem o `{value}` | **ninguém** (`I18nCompletudeTest` e `ContratoDeErroWebTest` verdes) | **SOBREVIVEU** |

  Hashes (início = fim, 16 primeiros dígitos): `application.yml` 83738d07…, `application-dev.yml` 6ee21c2a…, `SecurityConfig` 9ef71c59…,
  `LimiteExcedidoException` 523a5985…, `Pagina` 878fd383…, `PedidoDePagina` ff9f5fb5…, `UserId` 1d6d5bf2…, `Taskfile.yml` c94f3521…,
  `EscritorDeProblema` f5f73940…, `ManipuladorDeProblemas` c9f8ce17…, `messages_pt_BR.properties` 7895aa81…. Um deslize meu no mutante 4
  (o `Edit` inverso comeu a quebra de linha do `SecurityConfig`) foi percebido pelo `sha256sum` (`d1bdacf0…`) e corrigido antes de seguir; hash final igual ao inicial.
- O diff faz o **O quê**? Sim, ponto a ponto:
  - Erro `ProblemDetail` do FinTrack com texto só do bundle (`FabricaDeProblemas` + `ManipuladorDeProblemas` + `EscritorDeProblema` para os
    filtros); `NaoAutenticadoEntryPoint` sem literal; `AcessoNegadoHandler` para o 403 do filtro; M5 em `application.yml`; `no-store` e
    `nosniff`/`DENY` (default do Spring Security preservado), `Referrer-Policy`, HSTS só em `prod` (63 072 000 s, `includeSubDomains`); CORS por
    `fintrack.cors.allowed-origins` vazio em todos os perfis (nenhum `localhost:5173` em `src/main`); `UserId`, `PedidoDePagina`, `Pagina`, três exceções;
    bundles com as mesmas chaves, os 8 códigos + `internal`; `task api:export` com `pipefail`, temporário e `mv`.
  - **Só isso?** Entrou a mais, e dentro de `arquivos:`: `PaginacaoInvalidaException` (necessária para o `errors[].field` da paginação), `FabricaDeProblemas.comoMapa`
    (filtros escrevem fora do MVC), `maxAge` de CORS = 3600 s e `trap 'rm -f "$tmp"'` no Taskfile (higiene). `Pagina.content()` repete a cópia defensiva do construtor
    (redundante, inofensivo). `sort` em branco (`sort=` ou espaços) vira «sem ordem» em vez de 400: o teste não fixa; é leniência pequena, registrada abaixo.
  - **Faltou?** Nada de «Pronto quando»: os 7 itens se cumprem (a linha «`git diff` em `src/test`, `tests`, `pom.xml` vazio» foi conferida).
- Decisões do implementador, julgadas:
  - **405/415/406 e demais 4xx do Spring saem com `type` `…:validation`; 5xx como `…:internal`.** Não é DIVERGE: a ficha (linha 115 e decisão 2 do gate)
    exige só o prefixo `urn:fintrack:problem:` e o `I18nCompletude` recusa código fora dos 9. Mas o `title`/`detail` de um 405 passam a ser «Requisição inválida / Os dados enviados
    não são válidos. Corrija os campos indicados», que não descreve método não permitido. Isto é pergunta sem ADR (**D**): o ADR-0001 não tem código para 405/415/406. Fica
    como dívida declarada para o `tech-lead` decidir (código novo `method-not-allowed`/`unsupported-media-type`, ou aceitar `validation` com texto genérico), antes de a M-0006 expor
    o primeiro controller de produto. Nenhum teste da ficha o impede de mudar.
  - **`AccessDeniedException` de anônimo relançada** para o filtro responder 401: coerente com o «Como» (401 sem credencial). **Sem teste** (mutante 20 sobreviveu): hoje o
    `anyRequest().authenticated()` barra o anônimo antes do método, então o ramo só importaria numa rota `permitAll` com `@PreAuthorize`. Buraco declarado abaixo.
  - **CORS vazio → nenhum `CorsConfigurationSource` com configuração**: correto (um `CorsFilter` com fonte vazia não responde 403 em `Origin`); provado por `CorsFechadoE2E`/`EmDevE2E` e `CorsPorAmbienteWebTest`.
    (O bean `cors` existe sempre, só que sem registro quando a lista é vazia.)
  - **Chaves `validation.*`** (`corpo`, `desconhecido`, `tipo`, `obrigatorio`, `paginacao`): a ficha não as nomeia nem os testes as fixam por nome; existem nos dois bundles com valores
    iguais e passam no `I18nCompletudeTest`. Aceitável (dentro de `messages*.properties`); seria bom o `tech-lead`/ficha seguinte registrá-las.
  - **`UserId` com `@JsonValue`/`@JsonCreator` em `shared`**: coberto por `UserIdTest` (mutante 16); anotações `com.fasterxml.jackson.annotation` valem no Jackson 3; `ArchUnit` verde (`task test`). `shared` fica acoplado a anotação do Jackson: dentro do ADR-0001 (Jackson é da stack).
  - **`LimiteExcedidoException(null)` = zero → `Retry-After: 1`**: defensivo, coerente com «nunca menor que 1»; nenhum teste fixa o `null`. Aceito.
  - **`shared.i18n` sem classe**: aceito; `spring.messages.*` cumpre o item 6 (mutantes 2 e `FundacaoHttpConfiguracaoTest`).
- `artefatos: []`: nenhum `*Controller.java` nem `.sql` mudou; `api:check` verde, `api.yml` intacto. `regras: [1, 2]`: o Taskfile continuou a única porta (só `api:export` mudou, em `arquivos:`); docs/bundles em pt-BR com acento.
- Buracos que o confronto achou (para o `qa-tester`, não para a implementação — são `E`, nenhum é DIVERGE do código):
  1. **Mutante 20 sobreviveu**: o ramo «anônimo → relança → 401» do advice não tem teste. Falta um caso com rota `permitAll` + `@PreAuthorize` (ou ficha declarar o buraco, o que já cobre o caso hoje: «Buraco declarado» só cita o 403 de URL).
  2. **Mutante 21 sobreviveu**: `I18nCompletude.PLACEHOLDER` é `\{(\d+)}` (só `{0}`), e `deve_interpolar_o_parametro…` só exige a ausência de `{`/`}`. Logo: placeholder nomeado do Bean Validation (`{value}`, `{min}`, `{max}`) que sumiu do pt-BR passa. A ficha (linha 117, «o `{value}` de `@Min` chega interpolado», e a linha 174, «placeholder diferente») promete mais do que o teste prova.
  3. A promessa «mata: fallback para o locale do sistema» do `ContratoDeErroWebTest.deve_usar_o_texto_pt_br…` (linha 160) não se cumpre: com `messages.properties` == `_pt_BR`, só o `FundacaoHttpConfiguracaoTest` pega (mutante 2). A ficha já admite a metade disso em «Buraco declarado»; a linha 160 fica imprecisa.
  4. A promessa «mata: o literal «Não autenticado»» da linha 156 só vale para literal diferente do bundle (mutante 18b); o literal idêntico só cai no `SemMensagemSoltaTest` (mutante 18).
  5. `sort` em branco aceito sem ordem: nenhum teste decide (`sort=` → 200 ou 400?).
- **Veredito: CONFORME** — a implementação faz o pedido, só o pedido (extras pequenos e dentro de `arquivos:`), 283 + 45 + 21 + `api:check` + `lint` verdes, nenhum teste alterado, 19 de 21 mutantes mortos (os 2 sobreviventes são buraco de teste, não desvio do código).
- **Causa** dos itens abertos (propostas; quem confirma é pessoa):
  - 405/415/406 com código `validation` e texto de campo inválido — **D**: o ADR-0001 seção 2 lista 8 códigos e nenhum serve a método/mídia não suportados; a ficha (linha 115, decisão 2) adiou ao dizer «só o prefixo». Rota: `tech-lead`.
  - Mutantes 20 e 21 e as promessas das linhas 156, 160 e 117/174 — **E**: a ficha prometeu «mata:» além do que o teste fixa (evidência: linhas 117, 156, 160, 174 contra os mutantes 18, 2, 21). Rota: `qa-tester`, numa ficha de reforço (ou em linha de `TODO.md`); não bloqueia a M-0004.
  - `sort` em branco — **?**: sem evidência de que a ficha o quisesse 400 (a linha 96 diz «`sort` inválido lança»; vazio não está na lista de hostis).
- Commits: _(preenchido no `/session-end`)_

## Causas confirmadas (Arthur, 2026-12-20)

- **D** (`tech-lead`): o ADR-0001 não tem código de erro para 405, 415 e 406; hoje saem como `validation`, com texto que
  não descreve o caso. Decidir antes da M-0006, que expõe o primeiro controller de produto.
- **E** (`qa-tester`): reforço dos testes. Matar os 2 mutantes sobreviventes (o 401 de anônimo relançado pelo advice;
  o `{value}` do `@Min`, que o `PLACEHOLDER` de `I18nCompletude` não reconhece) e alinhar as promessas das linhas
  117, 156, 160 e 174 desta ficha ao que os testes cobrem. Não bloqueia o fechamento.
- **?**: `sort=` vazio ou em branco vira «sem ordem» em vez de 400; nem a ficha nem os testes decidem.

Fechada com a implementação em `a241741` (commit `feat(kernel):`), sobre a expectativa `8afcf4f`.
