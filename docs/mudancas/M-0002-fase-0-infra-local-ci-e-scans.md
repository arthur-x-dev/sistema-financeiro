---
id: M-0002
titulo: Subir a infraestrutura local, a imagem, o CI e os scans do FinTrack (Fase 0, frentes C e D)
origem: ADR-0001 (seção 7, Fase 0: compose, Dockerfile não-root com healthcheck, CI), ADR-0002 (seção 10, itens de compose, CI, imagem, smoke, secrets e scan) e pedido do Arthur em 2026-12-10 (docs/references/pedido-fintrack.md). Segunda metade da Fase 0, dividida no gate de 2026-12-13. **Depende da M-0001 (roda depois dela, com a M-0001 fechada).**
status: fechada
expectativa_commit: 9e23dc6
inicio_commit: 6fc43a0      # a M-0001 commitou entre a expectativa e a implementação
ultimo_commit: 3a84a2d
arquivos:
  - backend/Dockerfile
  - backend/.dockerignore
  - docker-compose.yml
  - docker/**
  - .env.example
  - .dockerignore
  - .github/workflows/*.yml
  - .gitignore                   # criado na M-0001; aqui só acrescenta `.env` (gerado pelo `task up`)
  - Taskfile.yml                 # criado na M-0001; aqui acrescenta up, down, image, image:test, smoke, secrets e scan
  - README.md                    # criado na M-0001; aqui acrescenta compose, imagem, CI e scans
  - backend/pom.xml              # emenda de 2026-12-20: SÓ remove as 5 linhas <exclude> dos testes da M-0002 no surefire
fora_do_escopo:
  - Frentes A, B e E → M-0001 (já fechada quando esta começa): backend/pom.xml (salvo a emenda de 2026-12-20), backend/src/main/**, backend/config/**, Maven Wrapper, os alvos de build/teste/qualidade, docs/artifacts/**, ajustes em `.claude/**` e `CLAUDE.md`. Se o compose ou o CI exigirem mudar algo nesses arquivos, **pare e reporte**: quem amplia `arquivos:` é a ficha, não o implementador.
  - Workflow semanal e job de publicação no GHCR na tag `v*` (decisão 4 do gate); jobs do noturno que dependem de ferramenta das fases 3 e 5 (zap, load, lighthouse, visual).
  - frontend/**, docker-compose.e2e.yml (M12) e os alvos task test:web*, web:api (fim da Fase 1).
  - Alvos das fases 3 e 5 — zap, load, load:stress, load:soak, lighthouse, test:web:visual, backup:test.
  - Verificador de validade (≤ 90 dias) do `.trivyignore` e teste de mordida do `task scan` com CVE plantada.
  - A implementação NÃO edita backend/src/test/**, tests/**, .gitleaks.toml e .trivyignore (são a expectativa, do qa-tester; regra 5 do checklist).
testes:
  - backend/src/test/java/com/fintrack/build/ComposeEstaticoTest.java  # prova: compose com 7 serviços, Mailpit, volume do Postgres, tags exatas, sem segredo literal · mata: mailhog, senha literal, latest
  - backend/src/test/java/com/fintrack/build/DockerfileEstaticoTest.java  # prova: multi-stage, distroless, não-root, HEALTHCHECK exec · mata: USER root, CMD-SHELL, COPY . . no estágio final
  - backend/src/test/java/com/fintrack/build/WorkflowsCiTest.java  # prova: estágios E0 a E3 do PR, CI só chama task, Java 21, noturno às 03h BRT · mata: ./mvnw direto no CI, E3 sem needs
  - backend/src/test/java/com/fintrack/build/ScriptsDeComposeTest.java  # prova: roda no task test o script tests/taskfile/alvos-infra.sh · mata: script que ninguém executa
  - backend/src/test/java/com/fintrack/testsupport/ImagensSincronizadasTest.java  # prova: tag do Testcontainers = tag do compose · mata: tag divergente
  - tests/taskfile/alvos-infra.sh  # prova: Taskfile com up, down, image, image:test, smoke, secrets e scan; up com --wait; down sem -v; smoke e image:test chamam seus scripts · mata: alvo ausente, down -v, up sem --wait
  - tests/smoke/smoke.sh  # prova: o compose sobe e responde (S1 do ADR-0002) · mata: serviço faltando, actuator na porta do app
  - tests/smoke/imagem.sh  # prova: imagem não-root, HEALTHCHECK exec, sem .env nem classes de teste (S2) · mata: USER root, COPY . .
  - tests/secrets/gitleaks.sh  # prova: task secrets e .gitleaks.toml mordem e liberam prefixo test (S3) · mata: allowlist larga ou estreita
  - .gitleaks.toml  # configuração do gitleaks (S3); provada por tests/secrets/gitleaks.sh · mata (via o script): sem `useDefault`, allowlist larga ou estreita
  - .trivyignore  # vazio por desenho (nenhuma exceção de CVE na Fase 0); lido por `task scan`
artefatos: []
regras: [1, 2, 3, 7]
---

## O quê

`task up` sobe o FinTrack inteiro no compose local (app, Postgres, Redis, RabbitMQ, Prometheus, Grafana, Mailpit) com `/actuator/health` = `UP` na porta de gestão; `task image` constrói uma imagem distroless não-root e `task image:test`, `task smoke`, `task secrets` e `task scan` ficam verdes; e o PR no GitHub roda os estágios E0 a E3 chamando só `task`. O esqueleto do noturno existe e roda por `workflow_dispatch`.

## Por quê

- **ADR-0001, seção 7, Fase 0:** «compose completo, … CI, `Dockerfile` não-root com healthcheck»; critério: `task up` sobe tudo e `/actuator/health` = UP, CI verde no PR.
- **ADR-0002, seção 10:** itens de compose, imagem, smoke (S1, S2), secrets (S3), scan e CI; cada linha tem um comando que se roda.
- **Corte (gate de 2026-12-13):** esta é a segunda metade da Fase 0 (frentes C e D da ficha original), aprovada pelo Arthur junto com a M-0001.

## Dependências

- **Depende da M-0001**, que precisa estar `fechada`: o `Dockerfile` constrói o jar com o Maven Wrapper da raiz e o `pom.xml` da M-0001; o compose sobe o app com os perfis e as variáveis `SPRING_*` que a M-0001 definiu; o CI chama os alvos `lint`, `db:check`, `test`, `test:it`, `test:e2e`, `api:check`, `cover` e `mutation:diff` da M-0001; o `smoke.sh` confere a V1 do Flyway e o actuator que a M-0001 entrega.
- Esta ficha **não** edita `backend/src/main/**` nem `backend/pom.xml`. Se o compose exigir configuração que a M-0001 não deixou por variável de ambiente, é achado do confronto (causa `E` na M-0001 ou `D`), não licença para editar.

## Verificações (feitas em 2026-12-12, projeto descartável fora do repositório)

Imagens verificadas no registro: `postgres:16.16-alpine`, `redis:7.4.12-alpine`, `rabbitmq:3.13.7-management-alpine`, `axllent/mailpit:v1.27.11` (verificado: `GET /api/v1/info` = 200), `ghcr.io/gitleaks/gitleaks:v8.30.1` (verificado contra a `.gitleaks.toml` desta ficha). Prometheus e Grafana: o implementador fixa a tag exata e prova com `task smoke`. Testes que repetem a verificação: `ImagensSincronizadasTest`, `tests/smoke/smoke.sh`, `tests/secrets/gitleaks.sh`.
A suíte desta ficha rodou verde contra arquivos estáticos equivalentes (compose, Dockerfile e workflows descartáveis) na contraprova da ficha original; mutantes de senha literal no compose, `mailhog`, tag do Redis divergente, `USER root`, `./mvnw` direto no CI e `down -v` foram mortos pelos testes desta ficha.

## Como

**C. Infraestrutura local (`docker-compose.yml`, `backend/Dockerfile`, `docker/**`).**
- Serviços: `app`, `postgres`, `redis`, `rabbitmq`, `prometheus`, `grafana`, `mailpit` (M10: Mailpit, não MailHog), todos com tag exata, os
  quatro primeiros com `healthcheck`; volume nomeado para o Postgres; segredos só por `${VAR}` (`.env` gerado por `task up`, ignorado pelo
  git; `.env.example` só com nomes). Portas no host (sobrescrevíveis por variável): app **8080**, gestão **8081**, Prometheus **9090**,
  Grafana **3000**, Mailpit **8025**. O Prometheus raspa a gestão do app com o job chamado **`app`**; o Grafana provisiona o datasource.
- `backend/Dockerfile`: multi-stage; runtime **distroless** (`gcr.io/distroless/java21-debian13:nonroot` (emenda de 2026-12-20; era `debian12`)); `USER` não-root;
  `HEALTHCHECK` em forma exec; estágio final só com `COPY --from=`; sem `ARG`/`ENV` de segredo. `task image` constrói **`fintrack-backend:local`**.

**D. CI e cadeia de entrega (`.github/workflows/*.yml`).**
- Workflow do PR (`pull_request` + `push` na `main`): E0 (`lint`, `secrets`, `db:check`) → E1 (`test`) → E2 (`test:it`, `test:e2e`,
  `api:check`, `cover`, `mutation:diff`) e E3 (`image`, `image:test`, `scan`, `smoke`), com `needs` refletindo isso; Java 21; `go-task/setup-task`;
  **todo passo `run:` é `task <alvo>`** (regra 1).
- Esqueleto do noturno (P2 = sim): `schedule` `0 6 * * *` (03h BRT) e `workflow_dispatch`, rodando `mutation`, `test:noturno` e `scan`;
  só executa se houve commit na `main` desde a última execução bem-sucedida. Os demais jobs da seção 9 (zap, load, lighthouse, visual) entram com a fase que cria a ferramenta.
- `.gitleaks.toml` e `.trivyignore` (vazio) já estão na expectativa.
- **Alvos do Taskfile desta ficha** (todos com `desc`): `up` (gera `.env` com valores aleatórios **sem imprimir**, se ausente, e roda `docker compose up -d --wait`; `.env` entra no `.gitignore`), `down` (**sem `-v`**), `image` (constrói `fintrack-backend:local`), `image:test` (roda `tests/smoke/imagem.sh`), `smoke` (sobe o compose com `--wait` e roda `tests/smoke/smoke.sh`), `secrets` (gitleaks, `ghcr.io/gitleaks/gitleaks:v8.30.1` com a `.gitleaks.toml`), `scan` (Trivy, lendo o `.trivyignore`). Nenhum caminho usa `down -v`.
- O compose deveria subir o app com um perfil que reproduza a configuração de `prod` (ver «Buracos»; a confirmar no confronto).

## Testes (prova · mata)

Convenções do ADR-0002 seção 7: classe em inglês, método em pt-BR ASCII `deve_<resultado>_quando_<condicao>`, `// dado // quando // então`, sem `Thread.sleep`.

**Configuração estática** (`com.fintrack.build`, rodam em `task test`, sem Docker)
- `ComposeEstaticoTest` (7) · 7 serviços exatos, Mailpit e nenhum `mailhog`, tag exata sem `latest`, `app` com `build` do backend, volume **nomeado** do Postgres, `healthcheck` em app/postgres/redis/rabbitmq, variáveis sensíveis só `${…}` · mata: senha literal (verificado), `mailhog` (verificado), `latest`.
- `DockerfileEstaticoTest` (7) · ≥ 2 estágios, bases com tag, runtime distroless, `USER` não-root no estágio final, um `HEALTHCHECK` em forma exec, `COPY --from=` sem `src/test`/`.env`, sem `ADD`, sem segredo em `ENV`/`ARG` · mata: `USER root` (verificado), `CMD-SHELL`.
- `WorkflowsCiTest` (6) · PR com `pull_request` e `push`; as 13 tarefas E0 a E3 presentes; cada tarefa só depois das suas precedentes (`needs`); **todo `run:` começa por `task`** (verificado); Java 21 e `setup-task`; noturno `0 6 * * *` com `workflow_dispatch` · mata: `./mvnw` direto no CI (verificado), E3 sem `needs`.
- `ImagensSincronizadasTest` (2, em `com.fintrack.testsupport`) · `Imagens.POSTGRES/REDIS/RABBITMQ` = imagens do `docker-compose.yml`; tags exatas, sem `latest` · mata: tag divergente.
- `ScriptsDeComposeTest` (1, **classe nova** criada na divisão) · executa `tests/taskfile/alvos-infra.sh` no `task test` · mata: script que ninguém roda.

**Scripts de sistema** (`tests/`; cada cabeçalho diz o que prova e que mutante mata)
- `tests/taskfile/alvos-infra.sh` (**arquivo novo**, saído de `tests/taskfile/alvos.sh` na divisão) · 7 alvos presentes e com `desc`; `up` com `--wait`; `down`, `up` e `smoke` sem `-v`/`--volumes` no que roda; `smoke` sobe o compose com `--wait` e chama `tests/smoke/smoke.sh`; `image:test` chama `tests/smoke/imagem.sh` · mata: alvo removido, `down -v`, `up` sem `--wait`.
- `tests/smoke/smoke.sh` (S1) · 7 serviços declarados e rodando, `app` `healthy`, `health` UP só na gestão, `env`/`heapdump`/`threaddump` 404 nas duas portas, Flyway com tantas migrations quantos `V*.sql`, alvo `app` UP no Prometheus, Grafana `database: ok`, Mailpit `/api/v1/info` 200 · mata: serviço faltando, actuator na porta do app, migration não aplicada, job do Prometheus apontando errado.
- `tests/smoke/imagem.sh` (S2) · `Config.User` ≠ vazio/root/0, `HEALTHCHECK` com `CMD` (sem shell), nada de `.env`/chave/`.git`/`src/test` no sistema de arquivos, nenhum jar com `testsupport`/JUnit/Mockito · mata: `COPY . .`, `USER root`.
- `tests/secrets/gitleaks.sh` (S3, precisa de Docker) · repositório limpo passa; credencial gerada em tempo de execução é achado; `api_key = "test-…"` é liberado · mata: `.gitleaks.toml` sem `useDefault`, allowlist larga ou estreita. **Não roda no CI da Fase 0** (declarado em «Buracos»).

## Pronto quando

Todos os comandos na raiz do repositório, nesta ordem. **A M-0001 está `fechada`** e **o Docker precisa estar de pé** (compose, Trivy, gitleaks).

- [ ] `task test` continua verde em ≤ 90 s, sem Docker, e agora também lista `ComposeEstaticoTest`, `DockerfileEstaticoTest`, `WorkflowsCiTest`, `ImagensSincronizadasTest` e `ScriptsDeComposeTest`
- [ ] `task up` sobe tudo e `GET http://localhost:8081/actuator/health` = `UP`; `task down` derruba **sem** apagar o volume do Postgres (conferir com `docker volume ls` antes e depois); o `.env` gerado não aparece em `git status`
- [ ] `task image` constrói `fintrack-backend:local` e `task image:test` verde; `task smoke` verde
- [ ] `task secrets` e `task scan` verdes; `bash tests/secrets/gitleaks.sh` verde (verificação manual 5, uma vez)
- [ ] `task verify` e `task check` continuam verdes (nada da M-0001 regrediu)
- [ ] CI verde no PR da Fase 0 (E0 a E3); o noturno roda verde por `workflow_dispatch` e, na primeira execução agendada sem commit novo na `main`, termina sem rodar os jobs (verificação manual 6)
- [ ] `.env.example` só com nomes; nenhum segredo literal no compose, no Dockerfile ou nos workflows
- [ ] nenhum arquivo de `backend/src/test/**`, `tests/**`, `.gitleaks.toml` e `.trivyignore` alterado pela implementação (confronto lê o diff)

## Vermelho (o que a expectativa mostra hoje, antes do código)

Hoje não existem `docker-compose.yml`, `backend/Dockerfile`, `.github/workflows` nem os alvos `up`, `down`, `image`, `image:test`, `smoke`, `secrets` e `scan`.

| Teste | Resultado | Motivo (certo: falta a implementação) |
|---|---|---|
| `ComposeEstaticoTest` | vermelho | `docker-compose.yml` inexistente |
| `DockerfileEstaticoTest` | vermelho | `backend/Dockerfile` inexistente |
| `WorkflowsCiTest` | vermelho | `.github/workflows` inexistente |
| `ImagensSincronizadasTest` | 1 vermelho de 2 | compose inexistente; o outro caso (tags exatas) passa, é só sobre as constantes de `Imagens` |
| `ScriptsDeComposeTest` / `tests/taskfile/alvos-infra.sh` | vermelho | «alvo ausente: task up»… (falta o Taskfile e, antes dele, a M-0001) |
| `tests/smoke/smoke.sh`, `tests/smoke/imagem.sh` | vermelhos | compose e imagem inexistentes |
| `tests/secrets/gitleaks.sh` | vermelho | `task secrets` não existe |

**Nota:** `ScriptsDeComposeTest` só compila e roda com o módulo de teste montado (`pom.xml` da M-0001); até lá o vermelho dela é o da M-0001.

## Varredura do raio

- `ls .github docker-compose.yml backend/Dockerfile .env.example .dockerignore` → **nenhum existe**.
- `grep -rln "docker-compose\|Dockerfile\|\.github" . --exclude-dir=.git` fora de `docs/` e dos testes desta ficha → só menções em `.claude/hooks/config.json` e no guarda de comandos (`docker compose .*down.*(-v|--volumes)`), que a M-0001 (frente E) ajusta.
- **Comportamento antigo afetado:** nenhum; o repositório não tem compose, imagem nem CI.

## Buracos declarados (sem cobertura, e por quê)

- ~~**`/actuator/env` etc. no perfil `prod` de verdade:**~~ **Fechado no confronto (2026-12-20):** o compose sobe o app com o perfil `prod` e o `smoke.sh` passa contra ele. Texto original: `ActuatorIT` roda no `test`; o `smoke.sh` confere contra o que o compose roda. O ADR-0002 4.2 fala de `prod`: o compose deveria subir o app com um perfil que reproduza a configuração de `prod` (a confirmar).
- **Noturno «só roda se houve commit na `main`» e a hora do `cron`:** só verificável em execução real agendada (verificação manual 6). `WorkflowsCiTest` prova `schedule`, o `cron` e `workflow_dispatch`.
- **`task scan` (Trivy) e a validade ≤ 90 dias do `.trivyignore`:** sem teste de mordida (CVE plantada) nem verificador de validade; o arquivo nasce vazio.
- **`tests/secrets/gitleaks.sh`** não roda no CI (precisa de Docker e não é o `task secrets` do ADR-0002); roda à mão no fecho da fase.
- **`task secrets` só examina commits** (decisão do Arthur, 2026-12-20, causa `D` confirmada): o gitleaks roda em modo `git` para não acusar o `.env` gerado. No local, segredo ainda não commitado fica de fora; o hook `check-secrets.py` barra segredo na escrita e o CI examina tudo o que foi commitado.
- **`task scan` com `--ignore-unfixed`** (decisão do Arthur, 2026-12-20): CVE HIGH/CRITICAL **sem correção publicada** não quebra o scan, porque não há o que atualizar; travar o PR por ela só empurraria exceções para o `.trivyignore`. CVE com correção continua quebrando.
- **Propagação do `.env` gerado:** `task up` gera o `.env` com valores aleatórios; só se confere que ele não vai para o git (`git status`), não que os valores são fortes.

## Decisões do gate (2026-12-13, aprovado pelo Arthur no gate)

O Arthur aprovou a expectativa, **o corte em duas fichas** (M-0001 = frentes A + B + E; M-0002 = frentes C + D) e as propostas como foram apresentadas:

1. **Boot 4.2.0**; springdoc fixado em **3.1.1** (achado do validador de contrato); **`spring-boot-starter-rabbitmq`** (não `-amqp`). → M-0001
2. **UUID v7** com `com.github.f4b6a3:uuid-creator` **6.1.1** (id gerado no domínio, com o instante do `Clock`). → M-0001
3. **WireMock embutido** (`wiremock-standalone` 3.13.2), não o contêiner. → M-0001
4. **P2 (noturno):** só o **esqueleto** do noturno; o workflow semanal e a publicação no GHCR ficam fora da Fase 0. → M-0002
5. **`.env` gerado pelo `task up`** com valores aleatórios, ignorado pelo git (cai na ficha que tiver o `task up`). → M-0002
6. **`Mascaramento.mascarar(String)`**; **R6 estrita** e **R7 em todo `com.fintrack.shared..`**; **NOT NULL** em `outbox_events`; `schema.yml` em formato livre. → M-0001
7. **`/actuator/**` e `/error` públicos na porta do app** (404 em vez de 401); matriz de autorização com as 4 rotas do springdoc. → M-0001
8. **Portas do host** (8080/8081/9090/3000/8025), job `app` no Prometheus, imagem `fintrack-backend:local`, `backend/Dockerfile` → M-0002; **Maven Wrapper na raiz** → M-0001.
9. **PIT com `com.fintrack.shared.logging` no alvo** na Fase 0; **`JwtForge` na Fase 0**. → M-0001

## Emenda (2026-12-20, aprovada pelo Arthur)

O `backend/pom.xml` da M-0001 exclui do surefire os 5 testes Java desta ficha (`ComposeEstaticoTest`, `DockerfileEstaticoTest`, `WorkflowsCiTest`, `ScriptsDeComposeTest`, `ImagensSincronizadasTest`), com o comentário «A M-0002 remove estas linhas». Sem removê-las, o item «`task test` … lista» do «Pronto quando» é inatingível. `backend/pom.xml` entra em `arquivos:` **só** para remover essas 5 linhas e o comentário; qualquer outra mudança no pom é DIVERGE.

**Segunda emenda (2026-12-20, aprovada pelo Arthur):** a base de runtime passa de `java21-debian12:nonroot` para `java21-debian13:nonroot`. Com a `debian12`, o `task scan` dava 18 CVEs (17 HIGH, 1 CRITICAL), todas em pacotes Debian 12 da base e todas com correção publicada. Uma cópia temporária com a `debian13` deu 0 achados. Os ADRs exigem só «distroless», então a troca não pede ADR novo. O `.trivyignore` continua vazio.

## Confronto

_Preenchido pelo `qa-tester` em 2026-12-20, sem ter implementado nada desta ficha._

### Relatório mecânico e a janela

- **Primeira execução** (`task confrontar -- M-0002`, janela aberta em `expectativa_commit` 9e23dc6): 14 ✓ dentro do escopo e **24 ✗ fora**, todos de `d4976d4..6fc43a0`, os commits da M-0001 (mvnw, `backend/src/main/**`, `application*.yml`, V1, `CLAUDE.md`, `docs/artifacts/**`, `PomGatesTest`…) → DIVERGE (mecânico). Conferido por conta própria: `git log 9e23dc6..HEAD` lista só os 5 commits da M-0001 e nenhum da M-0002; `git status --short` mostra exatamente os 14 arquivos, mais a ficha. A M-0002 não tem commit; os 24 ✗ vêm de a expectativa dela (9e23dc6) ter sido commitada antes da M-0001 e de o `confrontar.py` só fechar o fim da janela (`--ate`), não o início. **Achado, causa proposta `R`** (a regra «janela = expectativa → HEAD» não vale quando uma ficha anterior commita entre a expectativa e a implementação). Não é defeito do diff da M-0002; o fix (`--desde`/`inicio_commit`) foi feito pelo loop principal em `.claude/**`, fora do meu escopo.
- **Relatório a valer** (`task confrontar -- M-0002 --desde 6fc43a0`): **14 ✓, 0 ✗ → CONFORME (mecânico)**. Dentro de `arquivos:`: `.dockerignore`, `.env.example`, `.github/workflows/ci.yml` e `noturno.yml`, `.gitignore`, `README.md`, `Taskfile.yml`, `backend/.dockerignore`, `backend/Dockerfile`, `backend/pom.xml`, `docker-compose.yml`, `docker/grafana/provisioning/datasources/prometheus.yml`, `docker/healthcheck/Healthcheck.java`, `docker/prometheus/prometheus.yml`.
- Os arquivos de `.claude/**` e `docs/mudancas/README.md` que aparecem no `git status` são do fix do confrontar, não da implementação; não os julguei aqui.
- `backend/pom.xml`: o diff é só a remoção das 5 linhas `<exclude>` e do comentário (−6 linhas, nada mais), como a primeira emenda permite.

### Suíte

| Comando | Resultado |
|---|---|
| `task test` | verde, 143 testes, 14 s (≤ 90 s, sem Docker). Lista `ComposeEstaticoTest` (7), `DockerfileEstaticoTest` (7), `WorkflowsCiTest` (6), `ScriptsDeComposeTest` (1), `ImagensSincronizadasTest` (2) e também `ScriptsDeInfraTest` (2, da M-0001) |
| `task check` | verde (exit 0; `db:check` avisa que `origin/main` não existe aqui e passa) |
| `task image` / `task image:test` | verdes (usuário `nonroot`, HEALTHCHECK exec, sem `.env`/`.git`/`src/test`, nenhum jar com classes de teste) |
| `task secrets` | verde (11 commits, nenhum vazamento) |
| `bash tests/secrets/gitleaks.sh` | verde nas 3 provas (limpo passa, credencial aleatória é achado, `test-…` é liberado) |
| `task scan` | verde: Trivy 0.77.0, `debian 13.8` 0 vulnerabilidades, `app.jar` 0 (a segunda emenda resolveu os 18 CVEs) |
| `task smoke` (sobe via `task up`) | verde, 16 verificações: 7 serviços, `app` healthy, health UP só na 8081, `env`/`heapdump`/`threaddump` 404 nas duas portas, Flyway 1 migration, alvo `app` UP no Prometheus, Grafana ok, Mailpit 200 |
| `curl localhost:8081/actuator/health` | `{"groups":["liveness","readiness"],"status":"UP"}` |
| `task down` | contêineres e rede removidos; o volume nomeado `fintrack_postgres-data` continua em `docker volume ls` |
| `.env` | ignorado (`.gitignore:3`), fora do `git status`; não li o conteúdo |

Os testes de `testes:` estavam vermelhos em 9e23dc6 (NoSuchFile no compose, no Dockerfile e nos workflows; «alvo ausente: task up…») e agora estão todos verdes; nenhum outro ficou vermelho.

**Testes e fixtures alterados?** `git diff 9e23dc6 -- backend/src/test tests .gitleaks.toml .trivyignore` mostra só `PomGatesTest.java` (+14/−1), que é do commit `d4976d4` da M-0001; não há mudança não commitada em `backend/src/test/**`, `tests/**`, `.gitleaks.toml` nem `.trivyignore` (este continua só com comentários). Item do «Pronto quando» cumprido.

### Mutantes (um de cada vez, em arquivo de `arquivos:`; rodei `task test`)

sha256 antes e depois da restauração, iguais em todos: `docker-compose.yml` 762bb7ea…, `backend/Dockerfile` 4573bcf4…, `.github/workflows/ci.yml` 91979b43…, `Taskfile.yml` 601c5743…. No fim o `git status --short` é o mesmo do início (conferido por diff) e nenhum mutante foi commitado.

| # | Mutante | Quem matou |
|---|---|---|
| 1 | `POSTGRES_PASSWORD: ${POSTGRES_PASSWORD}` → literal no compose | MORTO: `ComposeEstaticoTest.deve_receber_segredo_so_por_interpolacao_ou_arquivo…` (`postgres.POSTGRES_PASSWORD`) |
| 2 | `axllent/mailpit` → `mailhog/mailhog:v1.0.1` | MORTO: `ComposeEstaticoTest.deve_usar_mailpit_e_nao_mailhog…` |
| 3 | Redis `7.4.12` → `7.4.11` no compose | MORTO: `ImagensSincronizadasTest.deve_usar_a_mesma_tag_do_compose…` |
| 4 | `grafana/grafana:12.2.0` → `:latest` | MORTO: `ComposeEstaticoTest.deve_fixar_tag_exata_e_nunca_latest…` |
| 5 | `USER nonroot` → `USER root` | MORTO: `DockerfileEstaticoTest.deve_rodar_como_nao_root…` (o `imagem.sh` não rodei sobre este mutante; ele só é provado pelo estático) |
| 6 | `HEALTHCHECK … CMD ["…"]` → `CMD-SHELL …` | MORTO: `DockerfileEstaticoTest.deve_declarar_healthcheck_em_forma_exec…` |
| 7 | `run: task cover` → `run: ./mvnw -f backend/pom.xml verify` | MORTO: `WorkflowsCiTest.deve_chamar_so_o_taskfile…` e `…deve_rodar_os_estagios_e0_a_e3…` |
| 8 | job `smoke` sem `needs: [test]` | MORTO: `WorkflowsCiTest.deve_respeitar_a_ordem_dos_estagios…` |
| 9 | `task down` → `docker compose down -v` | MORTO: `ScriptsDeComposeTest` (`task down executa 'down -v/--volumes'`) e `ScriptsDeInfraTest` |

Nenhum hook recusou mutante; nenhum sobreviveu. Não apliquei «`up` sem `--wait`» nem «COPY . . no estágio final» (a ficha os cita nos scripts, mas não estavam na lista pedida).

### Análise: o diff faz o pedido, e só o pedido?

Faz. Os sete serviços, as portas, o job `app` do Prometheus, o datasource do Grafana, a imagem `fintrack-backend:local`, os sete alvos do Taskfile, o CI com E0 a E3 e o esqueleto do noturno estão lá; o `README` e o `.gitignore` acrescentam só o que a ficha manda. Nada em `backend/src/main/**`, `backend/config/**` ou nos testes. Pontos julgados:

- **(a) `task secrets` em modo `git`:** confirmado, só olha commits (a saída diz «11 commits scanned»); segredo ainda não commitado fica de fora no local. É coerente com o desenho (o `tests/secrets/gitleaks.sh` commita antes de rodar o `task secrets`, e no CI o checkout é só de commits), então não é DIVERGE. Mas é um buraco que a ficha não declara em «Buracos»: hoje, por exemplo, os 14 arquivos desta ficha só são escaneados depois do commit. O hook de segredos na escrita cobre a ponta local. Registrado como **achado `D`** (a ficha podia dizer isso).
- **(b) contexto de build na raiz:** confirmado, `-f backend/Dockerfile .` usa o `.dockerignore` da raiz (lista branca: `mvnw`, `.mvn`, `backend/pom.xml`, `backend/config`, `backend/src/main`, `docker/healthcheck`); o `backend/.dockerignore` não tem efeito neste fluxo, só se alguém construir com o contexto `backend/`. É arquivo vivo só por hipótese; está em `arquivos:` e o comentário dele diz isso com honestidade. Inofensivo, **não é DIVERGE**; a proteção que vale (sem `.env`, sem `src/test`) é a do `.dockerignore` da raiz, provada por `imagem.sh`.
- **(c) `actions/github-script` no noturno:** a regra «todo `run:` é `task`» continua respeitada, porque aquele passo é `uses:`, não `run:`; os `run:` do `noturno.yml` são `task mutation`, `task test:noturno` e `task scan`, e o `WorkflowsCiTest` passa. A decisão «só roda se houve commit na `main`» mora em JavaScript dentro do YAML, fora do Taskfile, mas a ficha pede a regra e não há `task` que a dê; o comentário do arquivo explica. Aceito. Não verificável aqui (precisa do GitHub).
- **(d) perfil `prod` no compose:** o compose define `SPRING_PROFILES_ACTIVE: prod`; o log do app confirma «The following 1 profile is active: "prod"», e o `smoke.sh` (`env`/`heapdump`/`threaddump` 404, health só na 8081) passou contra esse perfil. Isso **fecha o «a confirmar»** da seção Como e o primeiro item de «Buracos» (o `ActuatorIT` roda em `test`, o smoke roda em `prod`). A ficha em si não foi atualizada para dizer isso; fica para o Arthur, no fecho.
- **(e) `Healthcheck.java`:** está em `docker/**`, dentro do escopo; é um utilitário de infraestrutura, sem dependência do produto, compilado no estágio de build, que consulta a gestão e exige 200 com `"status":"UP"`. A imagem distroless não tem shell, então é o jeito de ter HEALTHCHECK em forma exec; o `app` chegou a `healthy` no compose. Aceito.
- **`--ignore-unfixed` no `task scan`:** não está na ficha («HIGH e CRITICAL quebram»). Deixa passar CVE HIGH/CRITICAL sem correção publicada; o README documenta «corrigíveis». É decisão de política de segurança que ninguém pediu; não muda o verde de hoje (0 achados). **Achado `D`/`?`, para o Arthur decidir**: manter e declarar na ficha, ou tirar a flag.
- **Volumes anônimos:** cada ciclo `task up`/`task down` deixa 3 volumes anônimos (imagens de Redis, RabbitMQ e Grafana declaram `VOLUME`); `down` sem `-v` não os apaga, por desenho. Sem consequência para o dado do Postgres (volume nomeado). Só observação.
- `artefatos: []` (vazio): confere, nada em `docs/artifacts/**` mudou. `regras: [1, 2, 3, 7]`: (1) todo `run:` é `task` e os alvos novos têm `desc`; (2)/(3) os arquivos tocados estão em `arquivos:` e o `Taskfile.yml` é a porta; (7) nenhum segredo literal no compose, no Dockerfile nem nos workflows (`ComposeEstaticoTest`, `gitleaks` e o mutante 1 provam), `.env.example` só com nomes.

### Sem verificação possível aqui

O CI no GitHub (E0 a E3 de verdade num PR) e o noturno, por `workflow_dispatch` e na primeira execução agendada sem commit (verificação manual 6), exigem push; não rodei e não declaro verdes. As duas caixas correspondentes do «Pronto quando» continuam abertas. Também não verifiquei que `go-task/setup-task@v1`, `actions/*@v4` e o `ubuntu-latest` se comportam como o YAML supõe; o `WorkflowsCiTest` só lê a estrutura.

### Sem cobertura, e por quê

`task secrets` sobre arquivos não commitados (acima); `task scan` sem teste de mordida com CVE plantada e sem verificador de validade do `.trivyignore` (já declarados na ficha); a força dos valores do `.env` gerado (declarado); o texto da ficha sobre o perfil `prod` está desatualizado em relação ao que foi feito.

### Veredito

**CONFORME** — o diff real da M-0002 faz o pedido e só o pedido; suíte, scans, imagem e smoke verdes; 9 de 9 mutantes mortos; nenhum teste alterado. Pendências que **não** tornam o veredito DIVERGE:

1. **Achado R (framework, não do diff):** a janela do `confrontar.py` não abre o início; já corrigida pelo loop principal com `--desde`/`inicio_commit`. Falta gravar `inicio_commit: 6fc43a0` no frontmatter da ficha: eu não o escrevi, porque a minha licença cobre só `## Confronto` e `status:`; quem edita o frontmatter é o loop principal/Arthur.
2. **Achado D:** documentar na ficha o buraco do `task secrets` em modo `git` (não olha o não commitado) e a decisão do `--ignore-unfixed` (manter ou tirar), e atualizar o texto dos «Buracos» sobre o perfil `prod` (fechado pelo `smoke`).
3. **Fora da minha mão:** CI e noturno no GitHub (verificação manual 6) antes de marcar essas caixas do «Pronto quando».

### Causas confirmadas pelo Arthur (2026-12-20)

- **`R`, a janela do `confrontar.py`:** confirmada. Corrigida com `--desde`/`inicio_commit` (commit `fix(framework):` próprio).
- **`D`, o `task secrets` só examina commits:** confirmada; aceita e declarada em «Buracos».
- **A base `debian12` fixada no texto da ficha** (segunda emenda): o loop principal a apresentou ao Arthur como `R` proposta pelo `qa-tester`, o que não é verdade: o confronto não propôs causa para ela. A causa que o loop principal propõe é `E` (a expectativa fixou uma base que tinha CVEs com correção publicada; a verificação de 2026-12-12 conferiu as imagens do compose, não a base do runtime). **`E` confirmada pelo Arthur em 2026-12-20.**

## Commits

- `9e23dc6` test(fase-0): a expectativa da infra local, CI e scans, vermelha
- `2a5fbdd` fix(framework): o confrontar abre a janela com --desde (causa: M-0002 R)
- `3a84a2d` feat(infra): compose, imagem distroless, CI e scans da Fase 0
- Fechada em 2026-12-20, CONFORME no primeiro confronto. Verificações manuais 5 e 6 (CI e noturno no GitHub) ficam abertas no `TODO.md`: exigem push.

