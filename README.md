# sistema-financeiro (FinTrack)

Sistema financeiro pessoal. Backend em Java 21 e Spring Boot 4 (monólito modular, pacote `com.fintrack`),
construído pelo loop de `claude-backprop` (ver `CLAUDE.md`). As decisões estão em `docs/adr/` e cada mudança
em `docs/mudancas/`.

## Pré-requisitos

- JDK 21 (Temurin) no `PATH`.
- [Task](https://taskfile.dev) 3.x: o `Taskfile.yml` é a única porta de comando.
- Docker, para os testes de integração e E2E (Testcontainers) e para o `oasdiff` do `task api:check`.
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
| `task check` | Verificação antes do commit: `hooks:test`, `lint`, `test` e `db:check`. |
| `task dev` | Sobe o backend com o perfil `dev` (precisa de Postgres, Redis e RabbitMQ locais). |

Os testes rodam de propósito num ambiente hostil (fuso `Asia/Kathmandu`, locale `tr_TR`, ordem aleatória).

## Configuração

Credenciais e endereços vêm das variáveis de ambiente padrão do Spring (`SPRING_DATASOURCE_*`,
`SPRING_DATA_REDIS_*`, `SPRING_RABBITMQ_*`, `SPRING_MAIL_*`). Nenhum segredo mora no repositório. A aplicação
escuta na porta 8080 e o Actuator (`health`, `prometheus`, `info`) só na porta de gestão (8081 por padrão).

O compose local, a imagem, o smoke e a CI chegam com a M-0002.
