---
id: M-0040
titulo: Completa o cache do Maven no CI, repete o download que falha e desiste da transferência travada
origem: pedido do Arthur em 2026-12-29 (job `test-it` do PR #26, execução 52556708905)
status: fechada
expectativa_commit: a06b467
ultimo_commit: a0800ad
arquivos:
  - .mvn/baixar.sh
  - .mvn/maven.config
  - Taskfile.yml             # conflito previsto com a M-0037, em paralelo
  - .github/workflows/ci.yml
  - .github/workflows/noturno.yml
  - TODO.md
fora_do_escopo:
  - "backend/pom.xml: nenhuma mudança (a M-0037 mexe nele). Sem plugin novo declarado, sem repositório ou espelho, sem afrouxar checksum."
  - ".mvn/aquecer.sh, backend/Dockerfile, mvnw e .mvn/wrapper/**: nada. Jobs `image`, `scan` e `smoke`: ver D6."
  - "Testes existentes (`WorkflowsCacheDoWrapperTest` exige `cache: maven` e o `wrapper:aquecer` como 1º `run:`): continuam como estão."
testes:
  - backend/src/test/java/com/fintrack/build/BaixarDependenciasTest.java
  - backend/src/test/java/com/fintrack/build/WorkflowsBaixarDependenciasTest.java
  - backend/src/test/java/com/fintrack/build/MavenTransferenciaTravadaIT.java
artefatos: []
regras: [1]
---

## O quê

1. Com o cache do Maven restaurado, nenhum job com `setup-java` baixa nada do Maven Central.
2. Sem o cache, o que os jobs usam é baixado por `task deps:baixar`, e o comando que falhar é repetido até 5 vezes.
3. Uma transferência parada por 30 s é abandonada (hoje: 30 minutos).

## Por quê

**O cache está incompleto, por construção.** A chave do `setup-java` é a mesma nos 9 jobs, e só quem não a encontrou grava. O
primeiro a terminar é o `lint` (todos os outros têm `needs` até ele), que roda `compile checkstyle:check spotbugs:check`.
Execução 51973281604: `lint | Cache saved with the key: setup-java-Linux-x64-maven-081c35f3…`; os demais jobs, `Cache hit
occurred on the primary key …, not saving cache`. O mesmo em 51972183807. Na execução **verde** 52563998297, todos com acerto:

| Job | Arquivos baixados do Central (linhas `Downloading from`) |
|---|---|
| `lint`, `mutation-diff` (sai sem Maven) | 0 |
| `test`, `test-it`, `test-e2e`, `api-check` | 39 cada (27 de surefire e junit-platform; o resto, dependências deles) |
| `cover` | 120 (os mesmos, mais `jar`, `repackage` e `shade`) |

**O que falhou no PR #26.** O log não traz o motivo. O medido aponta para **429 ou 503 com o padrão do resolver**, e não
para tempo esgotado:

- o commit testado (`ac991507`, base `f6e918a`) **não tinha** `.mvn/maven.config`: a M-0038 entrou na `main` depois
  (`git cat-file -e ac991507b7:.mvn/maven.config` falha);
- os 5 POMs falharam com 30,42, 30,06, 30,06, 30,07 e 30,07 s; o padrão contra 429 ou 503 faz 4 pedidos com 5 + 10 + 15 = 30 s;
- leitura travada sem configuração espera 30 min; conexão que não abre espera 10 s **por endereço**, e o
  `repo.maven.apache.org` tem 2 IPv4 (daria 20 s). Esta última hipótese não se exclui só pelo log.

Com a M-0038, o mesmo erro teria hoje 6 pedidos e 75 s por arquivo. O que resta: pedir de 39 a 120 arquivos por job, em toda
execução, a um repositório que (pela leitura acima) já recusou um desses pedidos.

### Medido em 2026-12-29 (`mvnw` do repositório, 3.9.11, contra servidor local; tempos com cerca de 2 s de JVM)

| Servidor | Configuração | Pedidos | Tempo |
|---|---|---|---|
| 503 sempre / 429 sempre | padrão | 4 | 32 s / 31 s |
| 503 sempre | `maven.config` atual | 6 | 78 s |
| aceita e não responde | `requestTimeout=3000`, com ou sem o `maven.config` | **1** | 6 s |
| para no meio do corpo | `maven.config` + `requestTimeout=3000` | **1** | 5 s |
| SYN sem resposta | `maven.config` (conexão: padrão 10 s) | 0 (1 tentativa) | 12 s |
| reset | padrão / `maven.config` | 4 / 6 | 2 s |
| corpo truncado | `maven.config` | **1** | 2 s |
| travado, `retryHandler.requestSentEnabled=true` | | **1** | 4 s |
| travado, transporte `wagon`, `count=2`, `rto=3000` | | 3 | 12 s |
| 404, ou reset e depois outra execução no mesmo repositório | `maven.config` | a 2ª execução **pede de novo** | |
| surefire 3.6.1 com seleção que não casa teste (`-Dtest=Nenhum`) | | resolve o `surefire-api`, **não** o provedor | |

No transporte padrão, nenhuma opção encontrada repete tempo esgotado (o `requestTimeout` só o limita). Repetir a execução
inteira cobre isso, e também conexão, DNS, TLS, corpo truncado e o 404 passageiro que a M-0038 deixou de fora.

## Como

1. `.mvn/baixar.sh` (POSIX `sh`, mesmo laço do `aquecer.sh`: até 5 vezes, `sleep 10` só entre tentativas, sai diferente de zero
   e não segue se a quinta falhar), na raiz, **todo** comando com `./mvnw -B -f backend/pom.xml`:
   - `dependency:go-offline` (plugins e dependências declaradas);
   - `compile spotbugs:spotbugs` (o `findsecbugs-plugin` só é resolvido quando o SpotBugs analisa; sem o `check`, para um
     achado do lint não virar cinco repetições);
   - `verify -Dtest=<C> -Dit.test=<C> -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false
     -Djacoco.haltOnFailure=false`, com `<C>` uma classe `*Test` rápida e sem contêiner: é o que resolve os provedores, o
     `jar`, o `repackage` e o relatório do JaCoCo.

   **A prova sem rede, na implementação, achou dois pontos:** o `task lint` falhava sem o
   `com.h3xstream.findsecbugs:findsecbugs-plugin:1.14.0` (daí o segundo comando), e a suíte inteira reprovou o
   `Thread.sleep` do `MavenTransferenciaTravadaIT` (R10), trocado por uma resposta agendada.
2. `Taskfile.yml`: alvo `deps:baixar` com `sh .mvn/baixar.sh`; nenhum outro alvo passa a depender dele.
3. `ci.yml` e `noturno.yml`, nos 9 jobs com Java: `id:` no `setup-java`; `cache-dependency-path` com `backend/pom.xml` e
   `.mvn/baixar.sh` (chave nova: a atual daria acerto exato no cache incompleto); depois do `wrapper:aquecer`,
   `- run: task deps:baixar` com `if: steps.<id>.outputs.cache-hit != 'true'`.
4. `.mvn/maven.config`: `-Daether.connector.requestTimeout=30000` (tempo **sem receber nada**, não o total; vale também no
   `docker build`).
5. `TODO.md`: saem o 404 passageiro e a parte de conexão e tempo esgotado nos jobs com Java; fica o que a D6 não cobre.

### Custo

- Cache presente (o normal): passo pulado, **0 s**, e menos os downloads atuais (1,4 s no `test`; mais no `cover`).
- Cache ausente (mudou o `pom.xml` ou o script, ou o GitHub o descartou): **não medido**. Estimativa sem base de medição
  própria: de 1 a 2 min no primeiro job (`lint`), que grava para os demais. O log do `test-it` mostra cerca de 10 s para
  compilar fontes e testes no runner; o resto é download e o `repackage`.
- Tamanho do cache: hoje 195 MB; o acréscimo não foi medido.

## Decisões

| | Recomendada | Alternativa |
|---|---|---|
| D1 | completar o cache: ataca a causa (dezenas de pedidos por job) | só confiar na M-0038, que já daria 75 s ao erro visto, e acrescentar só o `requestTimeout` (ficha bem menor; os downloads por job continuam) |
| D2 | baixar só sem acerto de cache | baixar sempre (cobre cache incompleto, ao custo de compilar duas vezes em todo job) |
| D3 | um passo por job | job `deps` único em E0 com `needs` de todos (menos repetição no YAML; soma um elo ao caminho crítico, e o noturno precisa do seu) |
| D4 | `requestTimeout=30000` | 60000 (mais folga para repositório lento; o IT teria de esperar mais de 60 s) |
| D5 | repetir a execução no script | transporte `wagon`, que repete tempo esgotado dentro do Maven, mas troca o transporte e invalida as propriedades `aether.connector.http.*` da M-0038 |
| D6 | `image`, `scan` e `smoke` ficam como estão | levar o repositório do runner para o `docker build` (`--build-context`) e cacheá-lo: ficha própria |

**Gate de 2026-12-29:** D1 a D6 seguiram as recomendadas, sob a autorização geral do Arthur.

## O que a ficha não cobre

- **`docker build`** (`image`, `scan`, `smoke` e o `scan` noturno): sem cache no CI, baixa **tudo** a cada execução. É a maior
  exposição que sobra; ali valem só o `maven.config` (nova tentativa e, agora, o limite de 30 s), sem repetir o build.
- **Completude do conjunto:** nenhum teste da suíte prova, porque exige rede. Vale o item do «Pronto quando». O que só o PIT
  resolva ao executar aparece só na prova sem rede (o `task mutation` rodou nela).
- Erro de compilação com cache ausente é repetido 5 vezes antes de falhar (o script não distingue), com mensagem de download.
- Descarte do cache pelo GitHub (limite de 10 GB; hoje 3,6 GB, 20 entradas): o passo volta a rodar, por desenho.
- Objetivo novo chamado só pela linha de comando (no `Taskfile.yml`, sem mudar `pom.xml` nem o script) não troca a chave: o
  que ele pedir volta a ser baixado a cada execução.
- Gate de mutação: não vê a mudança (nenhum `.java` de produção).

## Raio

`grep -rnE "setup-java|wrapper:aquecer|aquecer\.sh|maven\.config|cache: maven|ci\.yml|noturno\.yml" .` (fora `.git`, `target`,
`docs/mudancas`): os dois workflows, `Taskfile.yml`, `backend/Dockerfile`, `README.md`, `TODO.md`, ADR-0003, `fase-1.md` e os
testes `AquecerWrapperTest`, `DockerfileEstaticoTest`, `MavenNovaTentativaIT`, `WorkflowsCacheDoWrapperTest` e
`WorkflowsCiTest`. Nenhum desses testes precisa mudar: o passo novo é `task …` (`WorkflowsCiTest`) e vem depois do aquecimento.
O `maven.config` passa a limitar também os quatro casos do `MavenNovaTentativaIT`, sem efeito (respondem na hora).

## Testes

| Caso | prova · mata | Antes |
|---|---|---|
| `BaixarDependenciasTest` sucesso | `-f` em tudo, `go-offline`, sem repetição · repetir no sucesso, faltar o go-offline | vermelho |
| idem, SpotBugs | `compile spotbugs:spotbugs`, nenhum `:check` · só o go-offline, analisar sem compilar, `spotbugs:check` | vermelho sem a linha (emenda) |
| idem, provedores | `verify` com `-Dtest`/`-Dit.test` de classe `*Test` existente · skipTests, seleção vazia, `*IT` | vermelho |
| idem, falha 2 vezes (1º comando) e (`verify`) | repete igual, pausa 10 · sem laço, laço só no primeiro | vermelho |
| idem, falha sempre | 5 chamadas, 4 pausas, erro, não segue · falha engolida | vermelho |
| idem, alvo | `task --dry deps:baixar` · alvo ausente ou sem o script | vermelho |
| `WorkflowsBaixarDependenciasTest` passo | 9 jobs, depois de aquecer · job esquecido, ordem trocada | vermelho |
| idem, `if` | só sem acerto · sem `if`, condição invertida, id errado | vermelho |
| idem, chave | `pom.xml` e script · chave antiga, job com chave própria | vermelho |
| `MavenTransferenciaTravadaIT` travado | desiste em menos de 60 s · sem limite, nome errado, minutos | vermelho |
| idem, demora 12 s | passa · limite de 10 s ou menos | verde (guarda) |

O IT soma 45 s ao `task test:it`, medido com uma implementação de referência num clone (33 casos verdes, contando os testes de
`build/` vizinhos): 30 s do limite e 12 s da resposta lenta, mais a JVM.

## Pronto quando

- [ ] Os casos acima passam; os vermelhos estavam vermelhos em `expectativa_commit`.
- [ ] `task test`, `task test:it` e `task lint` verdes.
- [ ] Completude, uma vez, com rede, `R` sendo uma pasta vazia **em disco**:
      `MAVEN_ARGS="-Dmaven.repo.local=$R" task deps:baixar` e depois `MAVEN_ARGS="-o -Dmaven.repo.local=$R"` com `task lint`,
      `task test`, `task cover` e `task mutation`: os quatro terminam sem artefato faltando.
- [ ] **Só o CI confirma:** na 1ª execução, o `lint` roda o passo e grava a chave nova; numa **segunda** execução do mesmo
      commit (o rerun é do Arthur), o passo aparece pulado nos 9 jobs e
      `gh run view <id> --log | grep -c 'Downloading from central'` dá `0`.

## Confronto

**CONFORME** em 2026-12-29, 1º confronto: faz o pedido e só o pedido; o item 1 do «O quê» (nada baixado com o cache) depende do CI.

- `task confrontar`: CONFORME, 6 arquivos no escopo. Testes da ficha e `ArchitectureRulesTest`: 28, 0 falhas.
- Sem rede, a partir de um repositório que começou vazio: `task lint`, `task mutation` e `task cover` (1159 de unidade e 443 de
  integração e E2E, gates atendidos) passaram sem download. O `task test` sem rede não foi repetido depois da emenda (a rodada
  anterior só reprovou na R10); o `cover` roda os mesmos testes. O repositório não foi esvaziado depois de o script ganhar o
  `compile spotbugs:spotbugs`: a segunda execução baixou só o `findsecbugs-plugin`.
- `Como` 1 a 5 conferem. O passo está nos 9 jobs com Java (7 do `ci`, 2 do noturno), depois do aquecimento; os demais jobs não
  mudaram. Os dois itens retirados do `TODO.md` ficam resolvidos nos jobs com Java (o item 1 ainda depende do CI); o que sobra
  do `docker build` continua anotado.
- `baixar.sh` com `mvnw` falso, em `dash` e `busybox sh`: três comandos no sucesso; na falha, 5 tentativas, código 1, e o comando
  seguinte não roda.

**Mutantes** (um por vez, num clone; o sha256 voltou ao de antes), todos mortos:

| Mutante | Quem matou |
|---|---|
| `verify` fora do laço | `deve_repetir_o_verify_…` |
| desistência engolida (`return 0`) | `deve_desistir_na_quinta_tentativa_…` |
| `spotbugs:check` no lugar de `spotbugs:spotbugs` | `deve_rodar_a_analise_do_spotbugs_…` |
| `-Dit.test` numa classe `*IT` | `deve_executar_um_teste_no_surefire_e_no_failsafe_…` |
| `lint` sem o passo | `deve_baixar_as_dependencias_…` e `deve_pular_o_download_…` |
| condição invertida num job do noturno | `deve_pular_o_download_…` |
| chave sem o `baixar.sh` num job do noturno | `deve_trocar_a_chave_do_cache_…` |
| nome errado do `requestTimeout` | `deve_desistir_em_menos_de_um_minuto_…` |

**Cache** (código do `setup-java@v4` e lista de caches do repositório, só leitura):

- Sem `restore-keys`: não há acerto parcial, e `cache-hit` só é `'true'` na chave exata.
- Só grava o job que termina com sucesso. Se o `lint` falha, nada é gravado, os outros jobs com Java não rodam e o passo se
  repete na execução seguinte.
- `ci` e noturno calculam a mesma chave. Um PR lê o cache da própria referência e o da `main`; a `main` não lê o do PR. Logo, a
  primeira execução na `main` depois do merge baixa e grava de novo (esperado).

**Ressalvas, sem efeito no veredito:**

- Com cache ausente, erro de compilação repete o comando 5 vezes: 40 s de pausas, mais cinco compilações (cerca de 2 min ao todo,
  estimado, não medido). O erro do Maven aparece em cada tentativa, seguido de `baixar: tentativa N falhou`.
- O limite de 30 s vale também na máquina local e no `docker build`, onde tempo esgotado não é repetido: um servidor que passe
  30 s sem mandar nada passa a derrubar o build (D4).
- `verify` deixa em `backend/target` classes, `.exec` e relatórios. Nenhum alvo seguinte lê resto dele: o JaCoCo usa
  `append=false`, e o failsafe regrava o resumo.

**Só o CI confirma:** o passo rodar no `lint` e gravar a chave nova; na segunda execução do mesmo commit, o passo pulado nos 9
jobs e nenhum `Downloading from central`. A contagem zero não fala de `image`, `scan` e `smoke`: ali o Maven roda com `-q` e
baixa sem imprimir.
