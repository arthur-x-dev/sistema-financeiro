---
id: M-0002
titulo: Subir a infraestrutura local, a imagem, o CI e os scans do FinTrack (Fase 0, frentes C e D)
origem: ADR-0001 (seção 7, Fase 0: compose, Dockerfile não-root com healthcheck, CI), ADR-0002 (seção 10, itens de compose, CI, imagem, smoke, secrets e scan) e pedido do Arthur em 2026-12-10 (docs/references/pedido-fintrack.md). Segunda metade da Fase 0, dividida no gate de 2026-12-13. **Depende da M-0001 (roda depois dela, com a M-0001 fechada).**
status: expectativa
expectativa_commit: 9e23dc6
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
fora_do_escopo:
  - Frentes A, B e E → M-0001 (já fechada quando esta começa): backend/pom.xml, backend/src/main/**, backend/config/**, Maven Wrapper, os alvos de build/teste/qualidade, docs/artifacts/**, ajustes em `.claude/**` e `CLAUDE.md`. Se o compose ou o CI exigirem mudar algo nesses arquivos, **pare e reporte**: quem amplia `arquivos:` é a ficha, não o implementador.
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
- `backend/Dockerfile`: multi-stage; runtime **distroless** (`gcr.io/distroless/java21-debian12:nonroot`); `USER` não-root;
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

- **`/actuator/env` etc. no perfil `prod` de verdade:** `ActuatorIT` roda no `test`; o `smoke.sh` confere contra o que o compose roda. O ADR-0002 4.2 fala de `prod`: o compose deveria subir o app com um perfil que reproduza a configuração de `prod` (a confirmar).
- **Noturno «só roda se houve commit na `main`» e a hora do `cron`:** só verificável em execução real agendada (verificação manual 6). `WorkflowsCiTest` prova `schedule`, o `cron` e `workflow_dispatch`.
- **`task scan` (Trivy) e a validade ≤ 90 dias do `.trivyignore`:** sem teste de mordida (CVE plantada) nem verificador de validade; o arquivo nasce vazio.
- **`tests/secrets/gitleaks.sh`** não roda no CI (precisa de Docker e não é o `task secrets` do ADR-0002); roda à mão no fecho da fase.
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

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
