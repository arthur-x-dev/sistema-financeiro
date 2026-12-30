# sistema-financeiro (FinTrack)

Sistema financeiro pessoal. Backend em Java 21 e Spring Boot 4 (monólito modular, pacote `com.fintrack`),
construído pelo loop de `claude-backprop` (ver `CLAUDE.md`). As decisões estão em `docs/adr/` e cada mudança
em `docs/mudancas/`.

Como o backend cuida de senhas, sessões, limites e dados pessoais está em [docs/security.md](docs/security.md).

## Pré-requisitos

- JDK 21 (Temurin) no `PATH`.
- [Task](https://taskfile.dev) 3.x: o `Taskfile.yml` é a única porta de comando.
- Docker com o plugin Compose, para o `task up`, para os testes de integração e E2E (Testcontainers), para um teste do `task test` que lê o
  `docker compose config` (só a CLI, sem contêiner), para o `oasdiff` do `task api:check` e para o gitleaks do `task secrets` (que o `task check` roda).
- `openssl`, para o `task up` gerar a chave do JWT e a do cofre das credenciais.
- `curl` para o roteiro abaixo, e `python3` para o `task hooks:test`, o `task confrontar` e o `task smoke`.
- O Maven vem do wrapper na raiz (`./mvnw`); não precisa instalar.

## Cadastro e login em 5 minutos

Suba tudo. O comando gera o `.env` se ele não existir e só termina quando os serviços estão saudáveis. Na primeira vez ele
também baixa e constrói imagens, e pode demorar mais.

```bash
task up
```

Depois crie uma conta, entre com ela e leia o próprio perfil. O bloco pode ser colado inteiro num terminal `bash`. Cada
execução usa um e-mail novo. A senha é só de exemplo. Se você mudou o `APP_PORT` no `.env`, exporte o mesmo valor no
terminal.

```bash
BASE="http://localhost:${APP_PORT:-8080}"
EMAIL="ana+$(date +%s)$RANDOM@exemplo.com"
SENHA="exemplo-senha-longa-123"

# 1. cadastro (os dois consentimentos são obrigatórios)
curl -fsS "$BASE/api/v1/auth/register" \
  -H 'Content-Type: application/json' \
  -d "{\"email\": \"$EMAIL\", \"password\": \"$SENHA\", \"displayName\": \"Ana\", \"consents\": [\"TERMS\", \"DATA_PROCESSING\"]}"
echo

# 2. login: o access token vem no corpo da resposta
RESPOSTA="$(curl -fsS "$BASE/api/v1/auth/login" \
  -H 'Content-Type: application/json' \
  -d "{\"email\": \"$EMAIL\", \"password\": \"$SENHA\"}")"
TOKEN="$(printf '%s' "$RESPOSTA" | sed -n 's/.*"accessToken" *: *"\([^"]*\)".*/\1/p')"

# 3. o próprio perfil
curl -fsS "$BASE/api/v1/users/me" -H "Authorization: Bearer $TOKEN"
echo
```

O último comando mostra o JSON da conta, com `email` e `roles`. O access token vale 15 minutos. O roteiro pede o cadastro
aberto, que é o padrão do compose, e cada IP pode fazer 10 cadastros por hora.

A conta de exemplo é criada no modo aberto, e nenhuma conta desse modo é administradora. O banco em que o roteiro rodou
fica sem administrador. Para ter um é preciso um banco ainda sem contas; a ordem está em
[Compose, imagem, CI e scans](#compose-imagem-ci-e-scans).

## Contas, lançamentos e comprovantes

Com o token do roteiro, a pessoa cria contas, lança e categoriza transações, transfere entre as próprias contas e anexa
comprovantes. As rotas e os corpos estão no contrato, em `docs/artifacts/api.yml`.

- O saldo parte do saldo de abertura e acompanha os lançamentos efetivados. O lançamento com data futura só entra no dia.
- Um lançamento pode ser dividido em parcelas mensais.
- A recorrência (semanal, mensal ou anual) é lançada pelo próprio sistema, no dia dela.
- Os comprovantes ficam no volume `attachments-data`. Não há antivírus nem cópia de segurança desse volume.

As regras, os limites e o que a exportação e a exclusão da conta fazem com esses dados estão em
[docs/security.md](docs/security.md#dinheiro-e-saldo).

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
| `task deps:baixar` | Baixa as dependências e os plugins que os alvos usam, com nova tentativa. A CI o roda quando o cache não veio. |
| `task wrapper:aquecer` | Baixa o Maven do wrapper, com nova tentativa se o download falhar. A CI o roda antes dos jobs com Java. |
| `task cover` | Unidade + IT + E2E mesclados, com o gate de cobertura do JaCoCo; o relatório fica em `backend/target/site/jacoco/index.html`. |
| `task verify` | Verificação completa do backend (os gates de cobertura incluídos). |
| `task lint` | Checkstyle (regras proibidas) e SpotBugs com find-sec-bugs. |
| `task mutation` | Teste de mutação (PIT) em `auth`, `users`, `accounts`, `categories`, `transactions`, `integrations` e partes de `shared`; relatório em `backend/target/pit-reports/index.html`. |
| `task mutation:diff` | Mutação só nas classes críticas alteradas. |
| `task db:check` | Recusa migration já aplicada alterada, apagada ou renomeada (compara com `origin/main`). |
| `task db:migrate` | Aplica as migrations no banco de `SPRING_DATASOURCE_URL`. Nunca faz `clean`. |
| `task api:export` | Regrava `docs/artifacts/api.yml` a partir da aplicação. |
| `task api:check` | O OpenAPI gerado é igual ao snapshot e não quebra o da `main` (`oasdiff`). |
| `task check` | Verificação antes do commit: `hooks:test`, `lint`, `test`, `db:check` e `secrets` (precisa de Docker). |
| `task hooks:test` | Testa os guardrails de `.claude/hooks/` contra amostras que devem passar e que devem ser barradas. |
| `task confrontar` | Parte mecânica da conferência entre a ficha de uma mudança e o diff: `task confrontar -- <id>`. |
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

Os comprovantes das transações são gravados na pasta `FINTRACK_ATTACHMENTS_DIR` (fora do contêiner, o padrão é
`target/anexos`). No compose ela é um volume nomeado (`attachments-data`), que o `task down` preserva como o do Postgres.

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
| `task up:simulado` | O mesmo que o `task up`, com o agregador bancário simulado ligado. |
| `task down` | Derruba o compose, o simulador incluído, preservando os volumes: o dado do Postgres fica. |
| `task image` | Constrói `fintrack-backend:local` (multi-stage, runtime distroless, usuário não-root, HEALTHCHECK em forma exec). |
| `task image:test` | Confere a imagem: não-root, HEALTHCHECK exec, sem `.env` nem classes de teste. |
| `task smoke` | Sobe o compose com o simulador e confere que tudo responde. |
| `task secrets` | gitleaks na história do repositório, com a `.gitleaks.toml`. |
| `task secrets:test` | Prova que o `task secrets` e a `.gitleaks.toml` acusam credencial e liberam os prefixos de exemplo (repositório descartável; roda no job `secrets` da CI). |
| `task scan` | Trivy na imagem; HIGH e CRITICAL corrigíveis quebram. Exceções só no `.trivyignore`, com justificativa e validade. |

Portas no host (sobrescrevíveis por variável): app 8080, gestão 8081 (`/actuator/health`), Prometheus 9090,
Grafana 3000, Mailpit 8025. Todas são publicadas só em `127.0.0.1`: outra máquina da rede não as alcança (com Docker
Engine 28.0 ou mais novo; os anteriores deixam uma brecha para o mesmo segmento de rede). O app sobe com o perfil `prod`.

Para ligar o agregador simulado, rode `task up:simulado`. Ele sobe um contêiner WireMock, sem porta no host. Os dados que
ele devolve são fictícios. Para voltar, rode `task up`: o app sobe sem agregador. O contêiner do simulador fica de pé, sem
uso, até o `task down`. Uma conexão começa em
`POST /api/v1/bank-connections`, com o consentimento `BANK_SHARING`; trazer contas e transações ainda não existe.

O `task up` gera no `.env` a chave do cofre (`FINTRACK_CRYPTO_KEYS`), que cifra as credenciais de conexão. **Não apague nem
troque essa chave**: o que foi gravado com ela deixa de abrir.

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

Antes de abrir o app para a rede, siga esta ordem. Sem o primeiro passo, qualquer pessoa da rede se cadastra. Sem criar a
sua conta antes de abrir, quem chegar primeiro vira administrador.

1. Ponha `FINTRACK_SIGNUP_MODE=FIRST_USER_ONLY` no `.env`. Se o arquivo ainda não existe, rode `task up` uma vez para
   criá-lo.
2. Rode `task up`.
3. Com a porta ainda só em `127.0.0.1`, crie a sua conta: é o cadastro do roteiro, com o seu e-mail e a sua senha.
4. Só então crie o override e rode `task up` de novo.

A conta só vira administradora nesse modo e com o banco vazio. Se já existe alguma conta (a do roteiro, por exemplo), o
cadastro fica fechado, e hoje não há comando para promover uma conta. Nesse modo o `task smoke`, que cadastra um usuário,
falha.
O cookie de refresh é `Secure`: por HTTP, fora do `localhost`, a sessão não se renova.

A CI (`.github/workflows/ci.yml`) roda no PR e na `main` os estágios E0 (`lint`, `secrets`, `db:check`), E1 (`test`),
E2 (`test:it`, `test:e2e`, `api:check`, `cover`, `mutation:diff`) e E3 (`image`, `image:test`, `scan`, `smoke`);
todo passo é `task <alvo>`. O esqueleto do noturno (`noturno.yml`, 03h BRT e `workflow_dispatch`) só roda se houve
commit na `main` desde a última execução bem-sucedida.
