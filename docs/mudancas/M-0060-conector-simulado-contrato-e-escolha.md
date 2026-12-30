---
id: M-0060
titulo: Criar o conector simulado, a suíte de contrato do conector e a escolha por configuração
origem: docs/fases/fase-3.md, seção «M-0060», com a decisão D1 (aprovada pelo Arthur em 2026-12-30) e docs/integrations.md
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 3c1483d
ultimo_commit: 64e608c
arquivos:
  - backend/src/main/java/com/fintrack/integrations/infrastructure/aggregator/**
  - backend/src/main/java/com/fintrack/integrations/infrastructure/IntegrationsConfig.java
  - backend/src/main/resources/application.yml   # só `fintrack.integrations.aggregator` e o segredo do webhook
  - backend/pom.xml                              # só as dependências do Resilience4j e a versão delas
fora_do_escopo:
  - "Portas e tipos de `integrations.domain` (M-0059), cofre, migration, rota, `api.yml`, `messages*.properties`"
  - "`docker-compose.yml`, `.env.example`, `task up:simulado`, `smoke.sh` e `README.md`: M-0063. Os stubs já nascem aqui, na pasta que o compose vai montar"
  - "`GET /integrations/providers` e `simulated: true`: M-0064. Rota do webhook, limite de 256 KiB e cota por IP: M-0068"
  - "`docs/integrations.md`: o contrato é do `tech-lead` e não muda; `docs/security.md`: M-0074"
  - "Exigir `https` de provedor real: não há outro provedor para exercitar a regra (decisão 10)"
testes:
  - backend/src/test/java/com/fintrack/integrations/contrato/AgregadorDeTeste.java
  - backend/src/test/java/com/fintrack/integrations/contrato/LogsCapturados.java
  - backend/src/test/java/com/fintrack/integrations/contrato/BankConnectorContrato.java
  - backend/src/test/java/com/fintrack/integrations/contrato/WebhookVerifierContrato.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/aggregator/simulado/SimuladoConnectorContratoTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/aggregator/simulado/SimuladoWebhookVerifierContratoTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/aggregator/simulado/StubsDaDemonstracaoTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/aggregator/ConectorResilienciaIT.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/EscolhaDoConectorTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/EscolhaDoConectorIT.java
  - backend/src/test/java/com/fintrack/build/SimuladoForaDoPadraoTest.java
  - backend/src/test/java/com/fintrack/architecture/AssinaturaEmTempoConstanteTest.java
  - backend/src/test/resources/wiremock/aggregator/mappings/accounts.json
  - backend/src/test/resources/wiremock/aggregator/mappings/connections-criar.json
  - backend/src/test/resources/wiremock/aggregator/mappings/connections-estado.json
  - backend/src/test/resources/wiremock/aggregator/mappings/connections-revogar.json
  - backend/src/test/resources/wiremock/aggregator/mappings/token.json
  - backend/src/test/resources/wiremock/aggregator/mappings/transactions-pagina-1.json
  - backend/src/test/resources/wiremock/aggregator/mappings/transactions-pagina-2.json
artefatos: []
regras: [7]
---

## O quê
Com `FINTRACK_AGGREGATOR_PROVIDER=simulado`, a aplicação publica um `BankConnector` e um `WebhookVerifier` que falam HTTP com o
contrato de `docs/integrations.md`, com prazo, teto, circuit breaker e limite de chamadas; sem a variável, sobe como hoje.

## Por quê
Só há as portas (M-0059). Prazo, autenticação, circuito e tradução de erro têm de estar provados antes do conector real (D1), e o
simulado não pode subir em produção sem querer (Fase 3, seções 3.3 e 3.4).

## Como
- `aggregator.http`: cliente comum (2 s para conectar, 10 s para a resposta **inteira**, 5 MiB contados no que se lê, sem seguir
  redirecionamento, circuit breaker e limite por provedor). `aggregator.simulado`: rotas, token, tradução e webhook, com a
  própria `@Configuration`. A escolha e as recusas de partida em `IntegrationsConfig`, fora do perfil `openapi`.
- Resilience4j **sem starter**: `resilience4j-circuitbreaker`, `-ratelimiter` e `-timelimiter` 2.4.0. O BOM do Boot 4.2.1 não o
  gerencia, e o Spring Framework 7 não traz circuit breaker. Não muda o ADR-0001.
- O `HttpRequest.timeout` do JDK só vai até os cabeçalhos: o prazo do total é por fora, e cancela a troca.
- Do contexto, o adaptador recebe só o `Clock` e o `JsonMapper` do Boot, que recusa campo desconhecido (o adaptador tem de
  ignorar). O circuito usa esse `Clock`. A porta só lança os quatro erros, sem causa.
- `application.yml`: cada variável da seção 3.3 com padrão vazio (`ALLOW_SIMULATED`, `false`). O nome das propriedades é livre.
- O `Cursor` guarda o número da página e o cursor do provedor.
- A suíte de contrato só conhece as portas; o conector real herda as duas classes e diz como montar cada cenário.

**Referência de implementação:** houve, num clone descartado: cliente HTTP, prazo total, token concorrente e circuito são risco que o vermelho
não mostra. Com ela, os 192 casos novos e o `ArchitectureRulesTest` passam (em duas rodadas, depois de corrigir dois defeitos dos
testes e um da própria referência). Os módulos núcleo do Resilience4j 2.4.0 sobem com o Boot 4.2.1, e o circuito aceita o `Clock`.

## Decisões para o gate
| # | Decisão | Recomendada (é a que os testes fixam) | Alternativa |
|---|---|---|---|
| 1 | Como usar o Resilience4j | módulos núcleo 2.4.0, fiação em código | `resilience4j-spring-boot4` 2.4.0: traz autoconfiguração e anotações que a fronteira do adaptador não precisa; não foi medido |
| 2 | Quando o circuito avalia | com a janela cheia: 20 chamadas | a partir de 10 |
| 3 | O que não é falha no circuito | consentimento e payload inválido; a chamada sem vez no nosso limite também não | contar a recusa local |
| 4 | `Retry-After` do 429 e do 5xx | só dígitos; acima de 3600 vira 1 h; negativo, data ou ilegível, sem espera | repassar o número; descartar o enorme |
| 5 | `url` do `handoff` | só `http` ou `https` absoluto, porque o front redireciona para ela | repassar o que vier |
| 6 | `ALLOW_SIMULATED` | só `true` permite; `1`, `yes` e `sim` não | a conversão de booleano do Spring |
| 7 | Perfil `openapi` | não monta agregador nem valida variável | validar também |
| 8 | Provedor escolhido sem chave do cofre | derruba a partida, com o nome da variável | subir, e a M-0064 responde 503 |
| 9 | Forma do endereço | `http(s)` com host, sem caminho, credencial, consulta nem fragmento | aceitar caminho |
| 10 | `https` obrigatório em `prod` para provedor real | fica para a ficha do conector real e o guia (M-0073): hoje o ramo seria inalcançável | escrever já, sem teste que o alcance |
| 11 | Casos lentos (prazo de 10 s) em `*Test` | ficam: o gate de mutação só conta `*Test`, e a fase previa `*ContratoIT`. A suíte de unidade ganha perto de 50 s | `excludedGroups` `lento` no PIT, ou a suíte do simulado em `*IT`, fora do gate |

Não é decisão, o contrato já diz: o 429 conta no circuito (`docs/integrations.md`, seção 4); descrição acima de 100 caracteres é
item inválido no `simulado` (seção 3.4), e o corte da M-0066 vale para quem entregar mais.

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur. A 10 está anotada para a M-0073 na seção 8 da fase.

## Pronto quando
- [x] os testes de `testes:` passam
- [x] `task test`, `task test:it` e `task lint` verdes
- [x] `task mutation:diff` passa dos 70% em `integrations`; `task scan` sem HIGH nem CRITICAL nas dependências novas
- [x] com o simulado em `prod` sem `FINTRACK_AGGREGATOR_ALLOW_SIMULATED=true`, a partida falha; sem variável nenhuma, sobe

### O que fica sem cobertura
- O prazo de **2 s para conectar**: não há como simular no teste um host que não responde ao SYN de forma estável.
- Comparação em tempo constante: só conferida por estrutura (`MessageDigest.isEqual` é chamado), não por tempo.
- Que o cliente não guarde o corpo antes de medir só é visto pelo fluxo sem fim, em `ConectorResilienciaIT`, fora do PIT.
- `WebhookVerifier` com provedor desconhecido (404) é da rota, na M-0068.

### Vermelho
`task test:filtro` com as classes novas, sem código de produção: os testes compilam (só conhecem as portas) e falham 186 de 192.

```
159  NoSuchBeanDefinitionException: BankConnector (140) e WebhookVerifier (19)  contrato, webhook, stubs, resiliência, partida
 24  EscolhaDoConectorTest: partida que devia falhar não falha, ou conector não publicado
  1  AssinaturaEmTempoConstanteTest: nenhum `Mac.doFinal` no adaptador
  1  SimuladoForaDoPadraoTest: `application.yml` sem as variáveis
  1  EscolhaDoConectorIT: `prod` com o simulado sobe sem permissão
```

Os 6 que já passam são guardas do que não pode mudar: subir sem agregador (4 casos, um deles na aplicação inteira) e nada no
repositório ligar o simulado (2).

### Varredura do raio
| Comando (na raiz) | Achou |
|---|---|
| `grep -rniE "aggregator\|resilience4j\|FINTRACK_WEBHOOK\|simulado"` em `backend/src/main`, `pom.xml`, `Taskfile.yml`, compose, `.env.example`, `README.md`, `.github`, `backend/config` | só o valor `AGGREGATOR` de origem de transação (`V12`, `Transaction.Origin`), que não muda |
| o mesmo em `docs` e `backend/src/test/java` | ADRs, fase e pedido (descrevem o que se faz); `FintrackArchRules` e `PitAlcanceTest` já cobrem `aggregator`; `ContasE2E` usa «simulado» em outro sentido |
| Varreduras que alcançam classe nova | R14 passa a ter produção para olhar; `PitAlcanceTest` já exclui `*Config*`; `PedidosSemSegredoNoTextoTest` monta todo `record` com nome de segredo: o DTO de token do adaptador tem de esconder o segredo no `toString` |

Nenhuma mensagem, código de erro ou log existente muda.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### Confronto, 2026-12-30 (`3c1483d`..`ad069e1`): **DIVERGE**, causa proposta `I`

**O que diverge: a espera pelo token não tem prazo.** `SimuladoTokens` pede o `/token` segurando um `ReentrantLock` sem prazo.
Com o `/token` pendurado, cada chamada espera a anterior e depois faz a própria tentativa: com três threads, a terceira levou
**30,0 s** (10, 20, 30). Pela mesma conta, a enésima leva n × 10 s. O circuito não corta: quem entrou com ele fechado já tem a
permissão e ainda vai ao `/token` depois de aberto. A seção 5 do contrato diz que a chamada sem vez em 10 s sai como
`ProviderUnavailableException` sem ir ao provedor. Caso vermelho, na suíte de contrato:
`deve_nao_enfileirar_as_chamadas_atras_do_token_pendurado` (teto de 25 s: 10 s pela vez e 10 s da troca). A expectativa só
cobria a concorrência com `/token` que responde; a ficha apontava o risco e nenhum caso o media.

**Conferido**
- Diff dentro de `arquivos:`, sem teste alterado pela implementação; `application.yml` e `pom.xml` só com o que a ficha diz.
- Com os casos deste confronto, contrato do simulado, `ConectorResilienciaIT` e `ArchitectureRulesTest`: 157 casos, só o do
  token vermelho. Partida (unidade e IT), webhook, stubs e as duas guardas passaram na primeira rodada.
- Segredo: nenhum log em TRACE, exceção ou `toString` com token, credencial, endereço ou corpo; as recusas de partida dizem só o
  nome da variável e não têm causa. A suíte de contrato não cita o simulado.
- Mutantes, um por vez: morreram sem a trava do token, recusa local contada no circuito, circuito sem o `Clock`, sem o prazo do
  total, página 200 recusada, cabeçalho repetido aceito, corpo lido antes da assinatura, adaptador usando classe de fora (R14
  agora morde em produção), 404 sem `code` como revogação e qualquer texto como permissão em `prod`.
- **Um sobreviveu:** concatenar a referência sem conferir. O 404 do caminho desviado também vira payload inválido; o caso agora
  exige que nenhum pedido saia, e o mutante morre.
- Caso novo em `ConectorResilienciaIT`: a troca abandonada no prazo fecha a conexão, e o contexto fechado não deixa thread do
  cliente HTTP. Morde sem o `shutdownNow`.

**Lacunas, sem defeito contra o que está escrito**
- Os demais `mata:` declarados não foram aplicados.
- Não há prazo por operação: são até quatro pedidos, cada um com até 10 s de vez e 10 s de troca (cerca de 80 s).
- Thread interrompida durante a troca vira `ProviderUnavailableException` e conta no circuito; visto só na leitura do código.
- Meia-abertura fica no padrão do Resilience4j (10 chamadas de prova antes de reabrir), não medido; o ADR não fixa o número.
- 429 ou 401 sem o `code` (um intermediário, por exemplo) vira payload inválido: é o que a tabela diz; se não for a intenção, é
  do `tech-lead`.
- Descrição, nome e estabelecimento aceitam caractere de controle, inclusive `\u0000`, que o Postgres recusa: levar ao gate da
  M-0066 (ou ao contrato) antes de gravar.
- Página com mais de 100 transações é aceita; o contrato dá o número e não diz que é inválida.

### Segundo confronto, 2026-12-30 (conserto `64e608c`): **CONFORME**

**Conferido**
- O caso do token pendurado passa. Medido por sonda descartada: com 3, 10 e 60 chamadas juntas, cada uma leva 10,0 s e sai um só
  pedido ao `/token`; com chegadas a cada 1,5 s (até 16), nenhuma passa de 10,0 s.
- Falha compartilhada: quem esperava sai sem novo pedido, e quem chega depois tenta de novo. O token guardado é olhado antes da
  falha, então um sucesso não é desfeito por ela.
- Interrupção na troca, na vez do limitador e na espera pela trava: erro da porta, marca religada e nada no circuito. A recusa
  local em meia-abertura devolve a permissão. Pela leitura, `RecusaLocalException` só nasce dentro de `Circuito.executar`, que a troca.
- Casos novos: falha só para quem esperava, interrupção (troca e espera), permissão na meia-abertura e o prazo da vez, este direto
  em `UmPorVez`: sem ele, a trava sem prazo passava, porque a falha repassada já solta a fila.
- Mutantes, um por vez, todos mortos: trava sem prazo, falha não repassada, repassada também a quem chega depois, interrupção
  contada no circuito (na troca e na espera), marca não religada (nos dois lugares) e permissão não devolvida.
- Contrato do simulado, `ConectorResilienciaIT` e `ArchitectureRulesTest`: 162 casos verdes.

**Lacunas, sem defeito contra o que está escrito**
- Quem só esperava recebe `ProviderUnavailableException` sem a espera do `Retry-After`, também quando o pedido da frente deu 429 ou
  resposta inválida. Aceitável (não fez pedido, e repetir é o lado seguro), mas o mesmo `/token` inválido dá erros diferentes.
- No circuito só conta quem pediu o token. Com o `/token` pendurado, são 20 pedidos em série até abrir, perto de 200 s (conta, não
  medido); nesse tempo, sai um pedido por vez ao provedor.
- Da lista do primeiro bloco, a interrupção está resolvida; as outras continuam.

**Suíte completa, loop principal (2026-12-30), já com a M-0061 e a Fase 2 juntas:** `task lint`, `task cover` (3141 testes de unidade e 1114
de integração e E2E) e `task api:check` verdes; `task mutation:diff` com 829 de 907 (91%). O `task scan` roda no CI do PR.
