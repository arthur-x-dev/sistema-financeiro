---
id: M-0038
titulo: Repete o download do Maven que falha e cacheia o Maven no docker build
origem: pedido do Arthur em 2026-12-29 (três dívidas do TODO.md sobre download do Maven)
status: fechada
expectativa_commit: cfc2a5a
ultimo_commit: afa5050
arquivos:
  - .mvn/maven.config
  - .mvn/aquecer.sh
  - Taskfile.yml
  - backend/Dockerfile
  - .github/workflows/ci.yml
  - .github/workflows/noturno.yml
  - TODO.md
fora_do_escopo:
  - "mvnw, mvnw.cmd, .mvn/wrapper/maven-wrapper.properties: o wrapper é arquivo gerado; versão 3.9.11 e `only-script` ficam."
  - ".dockerignore: já inclui `.mvn` inteiro (`!.mvn`). backend/.dockerignore: não vale no build pela raiz."
  - "docker-compose.yml: usa o mesmo backend/Dockerfile, sem mudança. docker/**, backend/pom.xml, backend/src/main/**: nada."
  - "tests/taskfile/*.sh e os testes de tests/smoke: não mudam (a imagem final é a mesma)."
  - "README.md, ADR-0001/0002/0003, .claude/**: nada a ajustar; nenhuma decisão de ADR muda."
  - "Reduzir o tempo do `task test`: ficha própria."
testes:
  - backend/src/test/java/com/fintrack/build/MavenNovaTentativaIT.java
  - backend/src/test/java/com/fintrack/build/AquecerWrapperTest.java
  - backend/src/test/java/com/fintrack/build/DockerfileEstaticoTest.java
  - backend/src/test/java/com/fintrack/build/WorkflowsCacheDoWrapperTest.java
artefatos: []
regras: [1]
---

## O quê

1. Download de artefato ou plugin que receber 429, 500, 502, 503 ou 504, ou cuja conexão cair sem resposta, é repetido
   até 5 vezes (6 pedidos ao todo). 404 não é repetido.
2. Download da distribuição do Maven pelo wrapper é tentado até 5 vezes, com 10 s entre elas, no CI (todo job com
   `setup-java`, antes do alvo do estágio) e dentro do `docker build`.
3. O `RUN` do Maven no `backend/Dockerfile` usa `--mount=type=cache,target=/root/.m2,sharing=locked`. A imagem final não
   muda: distroless, não-root, sem `.m2`.

## Por quê

Cada falha de download pede um `gh run rerun` do Arthur. Os logs da 1ª tentativa (lidos com
`gh api repos/{owner}/{repo}/actions/jobs/<job>/logs`) mostram o que falhou de fato:

| Execução (job) | Falha |
|---|---|
| 50580326853 (`propriedades`), 50666544813 (`test`) | `wget: Failed to fetch …/apache-maven-3.9.11-bin.zip` |
| 50705277840 (`scan`), 50658502851 e 50706062361 (`smoke`), 51592775135 (`scan` noturno) | o mesmo, dentro do `docker build` (`-bin.tar.gz`) |
| 50676530657 (`test-it`) | `Could not find artifact org.apache.maven.surefire:surefire-api:jar:3.6.1 in central`, isto é, um **404** |

Ou seja: a maioria é o **wrapper**, que propriedade do Maven não alcança. O caso do plugin foi 404, que nova tentativa de
transporte não cobre (ver D4).

## Como

- `.mvn/maven.config`, um argumento por linha:
  ```
  -Daether.connector.http.retryHandler.count=5
  -Daether.connector.http.retryHandler.serviceUnavailable=429,500,502,503,504
  ```
  O script `mvn` acha o `.mvn/` subindo a partir do `-f backend/pom.xml`, então vale para todos os alvos do `task` e, pelo
  `COPY .mvn`, dentro do `docker build`. Não fixar `interval` (padrão 5 s, multiplicado pelo número da tentativa; o
  `Retry-After` vence quando vier).
- `.mvn/aquecer.sh` (POSIX `sh`): na raiz do repositório, `./mvnw -B -v` (nenhum goal) até 5 vezes, `sleep 10` só entre
  tentativas, saída diferente de zero se a quinta falhar.
- `Taskfile.yml`: alvo `wrapper:aquecer` com `sh .mvn/aquecer.sh`. Os outros alvos não passam a depender dele.
- `ci.yml` e `noturno.yml`: em cada job com `setup-java`, `- run: task wrapper:aquecer` depois do `setup-task` e antes do
  `run:` do estágio.
- `backend/Dockerfile`: `RUN --mount=type=cache,target=/root/.m2,sharing=locked sh .mvn/aquecer.sh && ./mvnw … && cp …`
  (o aquecimento no mesmo `RUN`, para o wrapper cair no cache). Sem linha `# syntax=` (seria mais um download).

### Fonte dos nomes (Maven 3.9.11, resolver 1.9.24)

- Artefato baixado pelo wrapper: `lib/maven-resolver-api-1.9.24.jar`, `org.eclipse.aether.ConfigurationProperties`
  (`javap -constants`), e o `HttpTransporter` de `maven-resolver-transport-http-1.9.24.jar`.
- Documentação: <https://maven.apache.org/resolver-archives/resolver-1.9.24/configuration.html> (`count` padrão 3,
  `serviceUnavailable` padrão `429,503`).
- Efeito medido em 2026-12-29 com o `mvnw` do repositório contra um servidor local:

| Resposta ao POM | Padrão | Com a configuração |
|---|---|---|
| 429, 503 (2 vezes) | repete, passa | repete, passa |
| 500, 502, 504 (2 vezes) | **1 pedido, falha** | repete, passa |
| conexão fechada ou reset (4 vezes) | **4 pedidos, falha** | 5 pedidos, passa |
| 503 sempre | 4 pedidos | 6 pedidos, falha |
| 404 | 1 pedido, falha | 1 pedido, falha |
| resposta lenta além do `requestTimeout` | não medido | 1 pedido, falha |
| checksum SHA-1 errado | o POM é pedido 2 vezes, só **avisa** e o build passa | igual |
| `-Dmaven.wagon.http.retryHandler.count=5` (sugestão do TODO) | 500: 1 pedido, **ignorada em silêncio** | |
| `-Daether.transport.http.…` (nomes do resolver 2) | 500: 1 pedido, **ignorada em silêncio** | |

**Não é repetido em artefato:** 404 e demais 4xx (salvo 429); checksum errado (além da segunda leitura própria do
resolver); tempo esgotado; conexão recusada, DNS e erro de TLS (excluídos pelo `DefaultHttpRequestRetryHandler` do
httpclient 4.5.14; a recusa foi exercitada e falhou, mas sem servidor não há pedido a contar). **No wrapper é diferente:**
o script repete qualquer falha, inclusive 404, porque o `mvnw` só devolve «falhou»; o teto é de 5 tentativas.

### O que o cache do BuildKit resolve

- **Local:** resolve. Um `docker build` depois de mudar `.java` não baixa de novo o Maven nem as dependências.
- **CI:** não resolve. O runner é descartável e o GitHub não preserva cache mount entre execuções, nem com `type=gha`
  (<https://docs.docker.com/build/ci/github-actions/cache/>, «Cache mounts»). Nos jobs `image`, `scan` e `smoke` o ganho
  vem do aquecimento com nova tentativa e do `maven.config`, que entram na imagem de build. O tempo desses jobs não muda.

## Decisões (seguir a recomendada, aval de 2026-12-29)

No gate de 2026-12-29, D1 a D7 seguiram as recomendadas, sob o aval geral do Arthur.

| | Recomendada | Alternativa |
|---|---|---|
| D1 | retry em `.mvn/maven.config` (vale também no Docker) | na variável `MVN` do Taskfile (não alcança o Dockerfile) |
| D2 | `count=5`, códigos `429,500,502,503,504`, intervalo padrão (repositório fora: até 75 s por arquivo antes de falhar) | `count=3` e só somar os códigos |
| D3 | script `.mvn/aquecer.sh` + alvo `wrapper:aquecer` | editar o `mvnw` (perdido na próxima geração do wrapper) |
| D4 | o 404 de plugin fica sem cobertura: visto uma vez, e o `cache: maven` cobre enquanto o `pom.xml` não muda | passo `dependency:go-offline` com nova tentativa (lento, mais um plugin e não cobre tudo o que o surefire resolve na hora) |
| D5 | cache mount só para o local; CI sem cache de Docker | camada própria de dependências no Dockerfile com `buildx` e `cache-to: type=gha` nos 3 jobs (muda `task image` e os workflows); ou a action de terceiro `buildkit-cache-dance` |
| D6 | checksum errado continua só avisando | `--strict-checksums` no `maven.config` (falha o build) |
| D7 | não mexer no `maven-wrapper.properties`, que hoje **não** tem `distributionSha256Sum` | acrescentar o SHA-256 da distribuição (endurecimento à parte; os dois formatos, zip e tar.gz, têm hashes diferentes) |

## Casos que a ficha não pede

- **Aquecer fora da raiz:** o CI e o Dockerfile rodam na raiz; o script deve fazer `cd` para a própria raiz, sem caso próprio.
- **Download pela metade no wrapper:** o `mvnw` baixa em diretório temporário e só move no sucesso; não há caso.
- **`mvnw.cmd` (Windows):** não ganha o aquecimento; o `maven.config` vale lá também.
- **`aquecer.sh` e `maven.config` dentro do contexto do Docker:** sem caso de unidade; o job `image` falha se faltarem.
- **Conexão recusada, timeout, DNS:** declarados acima como não repetidos em artefato.
- **Checksum:** medido, sem caso (a ficha não muda o comportamento, D6).
- **Gate de mutação:** não vê esta mudança (nenhum `.java` de produção).

## Testes

Nenhum precisa de Docker. São `*Test`, menos o do efeito das propriedades, que é `*IT` (failsafe: `task test:it` e `cover`)
para não somar ao `task test`, já acima dos 90 s. O efeito das propriedades **fica na suíte** (`MavenNovaTentativaIT`): 4 execuções reais do
Maven com repositório temporário e servidor em `127.0.0.1`, sem rede; custam cerca de 9 s no `task test:it` e usam a
distribuição que o wrapper já baixou.

| Caso | prova · mata | Antes da implementação |
|---|---|---|
| `MavenNovaTentativaIT` 429 e 5xx | 500, 502, 503, 504, 429 e passa no 6º pedido · código fora da lista, count < 5, nome errado | vermelho |
| `MavenNovaTentativaIT` conexão fechada | 4 quedas, passa no 5º · count ausente ou com nome errado | vermelho |
| `MavenNovaTentativaIT` 503 sempre | 6 pedidos e falha · count exagerado | vermelho (hoje 4) |
| `MavenNovaTentativaIT` 404 | 1 pedido · 404 na lista | verde (guarda) |
| `AquecerWrapperTest` sucesso | 1 chamada sem goal, sem pausa · repetir no sucesso, aquecer com goal | vermelho |
| `AquecerWrapperTest` falha 2 vezes | 3 chamadas, pausas de 10 · sem laço ou sem pausa | vermelho |
| `AquecerWrapperTest` falha sempre | 5 chamadas, 4 pausas, erro · laço sem fim, falha engolida | vermelho |
| `AquecerWrapperTest` alvo | `task --dry wrapper:aquecer` roda o script · alvo ausente | vermelho |
| `DockerfileEstaticoTest` (caso novo) | cache mount travado e aquecer antes do `./mvnw` · sem mount, sem trava, sem aquecer, `.m2` copiado | vermelho |
| `WorkflowsCacheDoWrapperTest` (caso novo) | 1º `run:` dos 9 jobs é `task wrapper:aquecer` · job esquecido, ordem trocada | vermelho |

## Pronto quando

- [ ] Os casos acima passam; os vermelhos estavam vermelhos em `expectativa_commit`.
- [ ] `task test`, `task test:it` (inclui o `MavenNovaTentativaIT`) e `task lint` verdes.
- [ ] `task image` e `task image:test` verdes; um segundo `task image` depois de mudar um `.java` termina sem baixar o Maven
      (comparar o tempo; não há alvo que meça isso).
- [ ] As três dívidas saem do `TODO.md`; o 404 de plugin fica registrado lá como o que sobrou (D4).
- [ ] **Só o CI confirma, depois do push:** os 9 jobs com Java passam com o passo `task wrapper:aquecer`; `image`, `scan` e
      `smoke` constroem com o `--mount` no runner. Que uma falha real de download seja absorvida só se vê quando ocorrer.

## Confronto

Feito em 2026-12-29 pelo `qa-tester`, sobre `cfc2a5a` mais a implementação ainda sem commit.

**Mecânico** (`task confrontar -- M-0038`, rodado pelo loop principal): CONFORME, 7 arquivos dentro do escopo.

**Suíte.** `task test` (1109 testes, 0 falhas) e `task lint` (Checkstyle 0, SpotBugs 0), rodados no confronto. As 4 classes da
ficha por `task test:filtro` (23 testes, 0 falhas), `task image` e `task image:test`, rodados pelo loop principal. O `task test:it`
**inteiro não foi rodado** por nenhum dos dois: o item do «Pronto quando» fica em aberto. Nenhum teste mudou desde `cfc2a5a`.

**Diff × ficha.** Faz o pedido e só o pedido. Os 9 jobs com Java (7 no `ci.yml`, `mutation` e `propriedades` no `noturno.yml`)
ganharam o passo entre o `setup-task` e o alvo; nenhum outro job mudou. Saíram do `TODO.md` as três dívidas resolvidas (a do
download no `docker build` só no local, e o resto dela voltou como item do CI); os 4 itens novos batem com a ficha.

**Ataques**

- `aquecer.sh` com `dash` e `busybox sh`, chamado de outra pasta, de dentro de `.mvn` e em caminho com espaço: passa; falha
  permanente sai com 1 depois de 5 chamadas. Dentro do `docker build` sem rede e sem cache, repetiu 5 vezes o mesmo
  `wget: Failed to fetch` dos logs do CI e derrubou o build (o `&&` propaga); pelo `task`, sai com 201.
- `maven.config` é lido da raiz e de `backend/`, com `-f` ou não (uma opção inválida plantada quebra os dois). Só tem
  propriedades de transporte do resolver; nada muda além do download.
- Cache mount: depois de mudar um `.java` num clone, o build com `--network=none` terminou verde (o `RUN` do Maven levou
  18,4 s): nem Maven nem dependências foram baixados. A imagem segue `nonroot`, sem `.m2` nem `wrapper/dists`.

**Mutantes** (clone, um por vez, sha256 igual depois de cada restauração): 10 aplicados, 10 mortos.

| Mutante | Quem matou |
|---|---|
| M1 500 fora da lista | `MavenNovaTentativaIT`, 429 e 5xx |
| M2 404 na lista | `MavenNovaTentativaIT`, 404 |
| M3 `count` com o nome do wagon | `MavenNovaTentativaIT`, 3 casos |
| M4 `aquecer.sh` sai 0 ao desistir | `AquecerWrapperTest`, falha sempre |
| M5 `sleep 1` | `AquecerWrapperTest`, 2 casos |
| M6 aquecer depois do alvo no job `propriedades` | `WorkflowsCacheDoWrapperTest` |
| M7 sem `sharing=locked` | `DockerfileEstaticoTest` |
| M8 `RUN` sem aquecer | `DockerfileEstaticoTest` |
| M9 aquecer com o goal `validate` | `AquecerWrapperTest`, sucesso |
| M10 alvo `wrapper:aquecer` sem o script | `AquecerWrapperTest`, alvo |

Fora da tabela, o `RUN` sem o cache mount foi morto também na prática (o build sem rede falhou no download do Maven).

**Riscos que ficam**

- Falha que não é de download (ex.: `JAVA_HOME` errado) também é repetida: 41 s a mais e a mensagem final «o Maven não baixou»,
  que engana; a causa real aparece acima dela e o código continua diferente de zero. Cabe no que a ficha declarou.
- Repositório fora do ar: cada arquivo pode levar até 75 s para falhar (D2).
- «Conexão recusada, DNS e TLS não são repetidos» não foi medido de novo aqui.

**Só o CI confirma:** os 9 jobs passam com o passo novo; `image`, `scan` e `smoke` aceitam o `--mount` no runner; uma falha
real de download é absorvida.

**Veredito: CONFORME.**

**Depois do confronto (loop principal, 2026-12-29).** Com a `main` já mesclada, o `task test:it` inteiro passou: 258 testes, 0 falhas.
