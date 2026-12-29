# sistema-financeiro (FinTrack)

Sistema financeiro pessoal. Backend em Java 21 e Spring Boot 4 (monólito modular, pacote `com.fintrack`),
construído pelo loop de `claude-backprop` (ver `CLAUDE.md`). As decisões estão em `docs/adr/` e cada mudança
em `docs/mudancas/`.

## Pré-requisitos

- JDK 21 (Temurin) no `PATH`.
- [Task](https://taskfile.dev) 3.x: o `Taskfile.yml` é a única porta de comando.
- Docker com o plugin Compose, para os testes de integração e E2E (Testcontainers), para um teste do `task test` que lê o
  `docker compose config` (só a CLI, sem contêiner), para o `oasdiff` do `task api:check` e para o gitleaks do `task secrets` (que o `task check` roda).
- `openssl`, para o `task up` gerar a chave do JWT.
- O Maven vem do wrapper na raiz (`./mvnw`); não precisa instalar.

## Build e testes

Todos os comandos rodam na raiz do repositório.

| Comando | O que faz |
|---|---|
| `task build` | Compila e empacota o backend, sem testes. |
| `task test` | Testes de unidade (`*Test`), sem contêiner. Imprime a semente da ordem aleatória; `task test SEED=<n>` a repete. |
| `task test:it` | Testes de integração (`*IT`) com Postgres, Redis e RabbitMQ reais (Testcontainers). |
| `task test:e2e` | Testes E2E (`*E2E`), também com Testcontainers. |
| `task test:tag -- <tag>` | Testes de unidade de uma tag. |
| `task test:filtro -- <Classe>` | Testes de unidade de uma classe. |
| `task test:noturno` | Propriedades com 10 000 tentativas e a quarentena. |
| `task cover` | Unidade + IT + E2E mesclados, com o gate de cobertura do JaCoCo; o relatório fica em `backend/target/site/jacoco/index.html`. |
| `task verify` | Verificação completa do backend (os gates de cobertura incluídos). |
| `task lint` | Checkstyle (regras proibidas) e SpotBugs com find-sec-bugs. |
| `task mutation` | Teste de mutação (PIT); relatório em `backend/target/pit-reports/index.html`. |
| `task mutation:diff` | Mutação só nas classes críticas alteradas. |
| `task db:check` | Recusa migration já aplicada alterada, apagada ou renomeada (compara com `origin/main`). |
| `task db:migrate` | Aplica as migrations no banco de `SPRING_DATASOURCE_URL`. Nunca faz `clean`. |
| `task api:export` | Regrava `docs/artifacts/api.yml` a partir da aplicação. |
| `task api:check` | O OpenAPI gerado é igual ao snapshot e não quebra o da `main` (`oasdiff`). |
| `task check` | Verificação antes do commit: `hooks:test`, `lint`, `test`, `db:check` e `secrets` (precisa de Docker). |
| `task dev` | Sobe o backend com o perfil `dev` (precisa de Postgres, Redis e RabbitMQ locais). |

Os testes rodam de propósito num ambiente hostil (fuso `Asia/Kathmandu`, locale `tr_TR`, ordem aleatória).

## Configuração

Credenciais e endereços vêm das variáveis de ambiente padrão do Spring (`SPRING_DATASOURCE_*`,
`SPRING_DATA_REDIS_*`, `SPRING_RABBITMQ_*`, `SPRING_MAIL_*`). Nenhum segredo mora no repositório. A aplicação
escuta na porta 8080 e o Actuator (`health`, `prometheus`, `info`) só na porta de gestão (8081 por padrão).

Dois papéis no Postgres (decisão D5): o dono (`POSTGRES_USER`/`POSTGRES_PASSWORD`) roda o Flyway
(`SPRING_FLYWAY_URL`, `SPRING_FLYWAY_USER`, `SPRING_FLYWAY_PASSWORD`, que o compose preenche e que o `task db:migrate`
também lê) e a aplicação conecta como `fintrack_app` (`POSTGRES_APP_PASSWORD`), sem `UPDATE`, `DELETE` nem `TRUNCATE`
em `audit_log`. O script de `docker/postgres/` cria o papel; o `task up` o aplica sozinho num volume antigo e gera as
senhas que faltarem no `.env`. `FINTRACK_AUDIT_IP_HMAC_KEY` (mínimo 32 caracteres, sem valor padrão) é a chave do HMAC
do IP da trilha: sem ela a aplicação não sobe.

O access token é um JWT ES256. `FINTRACK_JWT_PRIVATE_KEY` (o PEM PKCS#8 inteiro, em base64, de uma chave EC P-256) e
`FINTRACK_JWT_KEY_ID` (o `kid` do cabeçalho) não têm valor padrão: sem eles a aplicação não sobe, inclusive no
`task dev`. O `task up` gera os dois no `.env` (usa o `openssl`) e nunca os regrava. No compose o cadastro fica aberto
(`FINTRACK_SIGNUP_MODE=OPEN`, sobrescrevível).

Cada IP pode fazer 30 logins por minuto (`FINTRACK_LOGIN_LIMIT_PER_IP`) e 10 cadastros por hora
(`FINTRACK_SIGNUP_LIMIT_PER_IP`); acima disso a resposta é 429 com `Retry-After`, e zero ou negativo impede a partida.
Cinco senhas erradas bloqueiam o e-mail por 1 minuto, dobrando a cada nova falha até 15; esses números são fixos. O
estado vive no Redis e, com ele fora, na memória da instância (métrica `fintrack_ratelimit_fallback_total`).

«Esqueci minha senha» manda por e-mail (`SPRING_MAIL_*`, remetente `FINTRACK_MAIL_FROM`) um link que vale 30 minutos,
montado com `FINTRACK_APP_BASE_URL`: em produção ela e `SPRING_MAIL_HOST` não têm valor padrão, e sem elas a aplicação
não sobe. São 10 pedidos por hora por IP (`FINTRACK_FORGOT_LIMIT_PER_IP`) e 3 por e-mail (fixo). O envio não tem fila
durável: se o servidor de e-mail estiver fora, o pedido se perde, a trilha guarda `PASSWORD_RESET_EMAIL_FAILED` e a
pessoa pede de novo. No compose, o e-mail aparece no Mailpit.

## Compose, imagem, CI e scans

| Comando | O que faz |
|---|---|
| `task up` | Sobe o compose (app, Postgres, Redis, RabbitMQ, Prometheus, Grafana, Mailpit) e espera ficar saudável. Gera o `.env` com valores aleatórios, sem imprimir, se ele não existir; o `.env` não é versionado (`.env.example` lista só os nomes). |
| `task down` | Derruba o compose preservando os volumes: o dado do Postgres fica. |
| `task image` | Constrói `fintrack-backend:local` (multi-stage, runtime distroless, usuário não-root, HEALTHCHECK em forma exec). |
| `task image:test` | Confere a imagem: não-root, HEALTHCHECK exec, sem `.env` nem classes de teste. |
| `task smoke` | Sobe o compose e confere que tudo responde. |
| `task secrets` | gitleaks na história do repositório, com a `.gitleaks.toml`. |
| `task secrets:test` | Prova que o `task secrets` e a `.gitleaks.toml` acusam credencial e liberam os prefixos de exemplo (repositório descartável; roda no job `secrets` da CI). |
| `task scan` | Trivy na imagem; HIGH e CRITICAL corrigíveis quebram. Exceções só no `.trivyignore`, com justificativa e validade. |

Portas no host (sobrescrevíveis por variável): app 8080, gestão 8081 (`/actuator/health`), Prometheus 9090,
Grafana 3000, Mailpit 8025. Todas são publicadas só em `127.0.0.1`: outra máquina da rede não as alcança (com Docker
Engine 28.0 ou mais novo; os anteriores deixam uma brecha para o mesmo segmento de rede). O app sobe com o perfil `prod`.

Para abrir uma porta na sua máquina, crie um `docker-compose.override.yml` na raiz: o git o ignora e o compose o lê
sozinho. O `!override` pede Docker Compose 2.24.4 ou mais novo; sem ele, as listas de portas se somam e a mesma porta é
disputada.

```yaml
services:
  app:
    ports: !override
      - "0.0.0.0:${APP_PORT:-8080}:8080"
      - "127.0.0.1:${MGMT_PORT:-8081}:8081"
```

Antes de abrir o app, crie a sua conta e ponha `FINTRACK_SIGNUP_MODE=FIRST_USER_ONLY` no `.env`: sem isso qualquer pessoa da
rede se cadastra, e com o banco vazio a primeira vira administradora. O `.env` e o override só valem depois de um novo
`task up`, e nesse modo o `task smoke`, que cadastra um usuário, falha.
O cookie de refresh é `Secure`: por HTTP, fora do `localhost`, a sessão não se renova.

A CI (`.github/workflows/ci.yml`) roda no PR e na `main` os estágios E0 (`lint`, `secrets`, `db:check`), E1 (`test`),
E2 (`test:it`, `test:e2e`, `api:check`, `cover`, `mutation:diff`) e E3 (`image`, `image:test`, `scan`, `smoke`);
todo passo é `task <alvo>`. O esqueleto do noturno (`noturno.yml`, 03h BRT e `workflow_dispatch`) só roda se houve
commit na `main` desde a última execução bem-sucedida.
