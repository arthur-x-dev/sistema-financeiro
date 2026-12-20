# ADR-0003 — A SPA é servida por um contêiner `nginx-unprivileged` que faz proxy de `/api` para o `app`, na mesma origem

- **Status:** aceito (pelo Arthur em 2026-12-20)
- **Data:** 2026-12-20
- **Origem:** decisão D12 da decomposição da Fase 1 ([`docs/fases/fase-1.md`](../fases/fase-1.md), seção 4),
  aprovada pelo Arthur em 2026-12-20 como recomendada; complementa o [ADR-0001](0001-fintrack-stack-e-arquitetura.md)
  (seções 1, 6 e 7) e o [ADR-0002](0002-estrategia-de-testes.md) (S1, S2, S4, F5–F7, estágios E3 e E4)
- **Depende de resposta do Arthur:** sim — aceitar este ADR (a M-0021 depende dele aceito). A borda TLS de produção
  continua na Q2 do ADR-0001 e não bloqueia a Fase 1.

## Contexto

O ADR-0001 põe o front em `frontend/` a partir do fim da Fase 1 (A4) e fixa o `docker-compose.yml` com 7 serviços
(`app`, `postgres`, `redis`, `rabbitmq`, `prometheus`, `grafana`, `mailpit`; seção 6, linha `task up`), mas não diz
como o build da SPA chega ao navegador nem de onde o navegador chama a `/api/v1`. O `ComposeEstaticoTest`
(`backend/src/test/java/com/fintrack/build/ComposeEstaticoTest.java`) prende hoje exatamente esses 7 serviços.

As forças em jogo:

- **Cookie do refresh.** `fintrack_rt` é `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth` (ADR-0001 §4). Com o
  front num domínio diferente do da API (CDN, `*.pages.dev`), o `Strict` não envia o cookie e o refresh quebra; com
  origens diferentes no mesmo site, o cookie vai, mas só com CORS com credenciais aberto e certo em cada ambiente.
- **CORS.** A M-0004 nasce com lista de origens vazia por padrão e deixou «CORS em dev depende de D12» em aberto.
  Cada origem a mais é configuração por ambiente e um caso a mais na lista 4.2 do ADR-0002.
- **CSP e cabeçalhos da SPA** são da Fase 5 (ADR-0001 §7; F7 e S6 do ADR-0002) e precisam de um lugar para morar,
  que sirva o `index.html`.
- **Imagem.** S2 exige não-root e `HEALTHCHECK` funcional; S4/`task scan` exige 0 HIGH/CRITICAL; a imagem do backend
  é distroless e não-root (`backend/Dockerfile`).
- **Fronteiras.** A trilha do front (M-0018 a M-0022) corre em paralelo com a do back (J3), com um agente por stack
  (D10). Acoplar o build do front ao jar do back destrói esse paralelismo.

É caro de mudar depois porque fixa a origem que o navegador conhece (o client gerado, o Playwright, o smoke e a CSP
partem dela) e o número de serviços do compose que testes estáticos, CI e scan cobrem.

## Decisão

### 1. Uma origem só, com o nginx na frente

1. Um serviço novo no compose, **`web`**, construído de `frontend/Dockerfile`, serve o build estático da SPA e faz
   proxy reverso de `/api/` para `http://app:8080`. O navegador só conhece a origem do `web`.
2. O proxy preserva o caminho: `/api/v1/...` no `web` chega como `/api/v1/...` no `app`. Só o prefixo `/api/` é
   repassado; **nenhuma** rota do nginx aponta para a porta de gestão `8081` (o Actuator não fica exposto pelo `web`).
3. Toda rota que não é arquivo nem `/api/` devolve o `index.html` (fallback de SPA: `/login`, `/cadastro` e
   `/recuperar-senha` abertos direto respondem 200 com o HTML da aplicação). Caminho desconhecido sob `/api/` vai ao
   `app` e volta como o `ProblemDetail` dele, nunca como o `index.html`.
4. Cache: `index.html` com `Cache-Control: no-cache`; arquivos com hash em `/assets/` com
   `Cache-Control: public, max-age=31536000, immutable`. Respostas de `/api/` passam com os cabeçalhos do `app`
   (o `Cache-Control: no-store` da M6 e os de segurança da M-0004); o nginx não os acrescenta nem os sobrescreve.
5. Cabeçalhos repassados ao `app`: `Host`, `X-Forwarded-For` (= `$remote_addr`, substituído, não anexado),
   `X-Forwarded-Proto` e o `X-Correlation-Id` que vier do navegador. `server_tokens off`.
6. **CORS continua fechado em todos os perfis**, `dev` inclusive: a lista de origens da M-0004 fica vazia por padrão e
   nenhum ambiente do FinTrack precisa preenchê-la. Origem fora da lista continua sem `Access-Control-Allow-Origin`.

### 2. O client do front fala com caminho relativo

7. O client gerado (`openapi-fetch`, M-0018) chama caminhos relativos que começam por `/api/v1`. Não existe
   variável de build com a URL da API (nada de `VITE_API_URL`) e o bundle não contém `http://` ou `https://` apontando
   para o backend.
8. **Em dev**, o servidor do Vite faz proxy de `/api` para o backend (`server.proxy` em `frontend/vite.config.ts`),
   com destino padrão `http://localhost:8080` e sobrescrita por `FINTRACK_API_PROXY`, lida só no `vite.config.ts`
   (sem prefixo `VITE_`, para não entrar no bundle). O navegador em dev também vê uma origem só.

### 3. A imagem do front

9. `frontend/Dockerfile` multi-stage: estágio de build `node:<x.y.z>-alpine` com pnpm via Corepack,
   `pnpm install --frozen-lockfile` e `pnpm build`; estágio final `nginxinc/nginx-unprivileged:<x.y.z>-alpine`.
   **Tag exata** nos dois estágios (nunca `latest`, `stable`, `alpine` ou `mainline` soltos); a M-0021 fixa a versão
   estável corrente.
10. Imagem local `fintrack-frontend:local`, ao lado de `fintrack-backend:local`.
11. Não-root: `USER 101` explícito no `Dockerfile` (o usuário `nginx` da imagem base); o nginx escuta na `8080`
    dentro do contêiner.
12. `HEALTHCHECK` em forma exec (`CMD`, sem shell), batendo em `GET /healthz`, uma `location` do próprio nginx que
    responde 200 sem depender do `app`; o binário usado (`wget` ou `curl`) é o que a tag fixada traz, e o
    `task image:test` prova que o contêiner fica `healthy`.
13. Contexto de build `frontend/`, com `frontend/.dockerignore`. Dentro da imagem não há `.env`, `node_modules`,
    código-fonte, testes (`src/tests/`, `e2e/`) nem source maps (`*.map`); só o `dist/` e a configuração do nginx.
14. A configuração do nginx é versionada em `frontend/nginx/` (por exemplo `frontend/nginx/default.conf`) e copiada
    para a imagem; não é montada por volume no compose.

### 4. O compose passa a ter 8 serviços

15. `docker-compose.yml` ganha o `web`: `build` de `frontend/Dockerfile`, `image: fintrack-frontend:local`,
    `ports: "${WEB_PORT:-8088}:8080"`, `depends_on: app: condition: service_healthy` e `healthcheck`. Não recebe
    segredo nenhum.
16. No compose local o `app` continua publicando `8080` e `8081` no host (o `task test:e2e`, o smoke e o proxy do
    Vite usam). Em produção só o `web` fica atrás da borda TLS; o `app` não publica porta. O arquivo de produção é da
    Fase 5 (Q2).
17. O `docker-compose.e2e.yml` (M12) sobrescreve só o `app` (TTL curto, limites de IP altos); o Playwright usa
    `baseURL = http://localhost:${WEB_PORT:-8088}`.

### 5. Produção e Fase 5

18. Em produção roda a mesma imagem `fintrack-frontend`, atrás do proxy TLS que a Q2 decidir (recomendação do
    ADR-0001: compose em VPS com proxy TLS). A publicação no GHCR em tag `v*` (Q9) passa a levar as duas imagens.
19. A **CSP mora no nginx**, no `index.html`, e entra na Fase 5 (sem `unsafe-inline`, ADR-0001 §7). Até lá, o nginx
    põe nas respostas estáticas `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` e
    `Referrer-Policy: strict-origin-when-cross-origin`; as respostas de `/api/` seguem com os cabeçalhos do `app`
    (regra 4), e o HSTS continua no perfil `prod` do backend até a Fase 5 decidir se sobe para a borda.

### 6. IP do cliente atrás do proxy

20. Com o `web` na frente, o `remoteAddr` que o `app` vê é o do nginx, e o rate limit por IP da M-0010 (D6) passaria
    a contar todos os usuários como um só. Por isso o `app` passa a ler o IP do cliente de `X-Forwarded-For` **só
    quando a requisição vem de proxy da rede interna** (`server.forward-headers-strategy: native`, com a lista de
    proxies internos padrão do Tomcat). Requisição direta ao `app` com `X-Forwarded-For` forjado, vinda de fora dessa
    lista, mantém o `remoteAddr`. Isso nasce na M-0021, junto com o `web`; a confiança na cadeia da borda TLS de
    produção é da Fase 5 (Q2).

## O que este ADR acrescenta ao ADR-0001

O ADR-0001 continua valendo; este ADR só preenche o que ele não disse.

| Ponto do ADR-0001 | O que muda |
|---|---|
| §6, linha `task up`: 7 serviços | **8 serviços**: os 7 de antes mais o `web`. Nada sai |
| §2, diagrama `SPA --> API` | O navegador fala com o `web`; o `web` repassa `/api/` ao `app` na rede do compose |
| §6, `task image`, `task image:test`, `task scan` | Cobrem as duas imagens (`fintrack-backend:local` e `fintrack-frontend:local`) |
| §7, Fase 5, «hardening (headers, CSP, CORS)» | A CSP da SPA é configurada no nginx; o CORS fica fechado (regra 6) e o que a Fase 5 verifica é que ele continua fechado |
| Q2 (produção) | Continua aberta; o que ela decidir fica na frente do `web`, não do `app` |

## Onde cada parte nasce

Toda fase abaixo é executada com o bloco de [`docs/references/subagent-checklist.md`](../references/subagent-checklist.md)
colado no prompt do agente. Regras que cada uma precisa respeitar além dele estão na própria linha.

| Ficha | Dono | O que nasce | Regras que a fase precisa respeitar | Pronto quando |
|---|---|---|---|---|
| M-0004 | `implementador` | Nada novo por causa deste ADR; a pendência «CORS em dev depende de D12» se fecha: lista vazia em todos os perfis | Não abrir origem para `localhost:5173` nem para nenhuma outra | O caso de CORS da lista 4.2 (origem fora da lista → sem `Access-Control-Allow-Origin`) verde em `task test:e2e` com a configuração de `dev` também |
| M-0018 | agente do front (D10) | Proxy do Vite (regra 8) e client com caminho relativo (regra 7) | Sem variável `VITE_*` com URL da API; destino do proxy só em `vite.config.ts` | `task test:web` verde e o caso do `qa-tester` que procura URL absoluta do backend no `dist/` depois de `task build` passa |
| M-0021 | executor que a ficha escolher (ver Consequências, `.claude/**`); testes do `qa-tester` | `frontend/Dockerfile`, `frontend/.dockerignore`, `frontend/nginx/**`, serviço `web` no compose, `X-Forwarded-For` confiável (regra 20), alvos do `Taskfile.yml` e E3/E4 no CI | Tag exata, não-root, `HEALTHCHECK` exec; nada de segredo no `web`; não tocar teste; `arquivos:` da ficha tem de listar também `backend/src/main/resources/application*.yml` (regra 20), além do que a decomposição já prevê | `task image:test`, `task scan`, `task smoke`, `task test` (com o `ComposeEstaticoTest` ampliado) e `task test:web:e2e` verdes |
| Fase 5 | a decompor | CSP no nginx, borda TLS (Q2), compose de produção | CSP sem `unsafe-inline` | S6 (`task zap`) e F7 com a parte de CSP verdes |

## Consequências

- **Passa a ser verdade:** o navegador vê uma origem só em dev, no compose, no E2E e em produção; o `SameSite=Strict`
  do `fintrack_rt` funciona sem exceção; o CORS não tem origem liberada em nenhum ambiente; o front pode mudar e ser
  publicado sem reconstruir o jar.
- **Passa a ser proibido:** URL absoluta da API no bundle; variável `VITE_*` com endereço de backend; origem na lista
  de CORS para resolver problema de dev; rota do nginx para a porta `8081`; imagem do front sem tag exata, como root
  ou sem `HEALTHCHECK`; remover o `Secure` do cookie para o teste passar em `http://localhost`.
- **Fica mais caro:** uma imagem a mais para construir, escanear e publicar (o E3, hoje ≤ 8 min, ganha o build do
  Node; cache do pnpm no CI); um serviço a mais no `task up`; uma configuração de nginx a manter.
- **Risco a vigiar na M-0021/M-0022:** Chromium e Firefox aceitam cookie `Secure` em `http://localhost`; o WebKit do
  Playwright pode recusar. Se recusar, a saída é TLS no override de E2E (certificado gerado pelo `Taskfile.yml`,
  nunca versionado), não tirar o `Secure`. Se a saída pedir mais que isso, é ADR novo.

### Testes, smoke, CI e imagem (para o `qa-tester` e o `implementador`)

- **`ComposeEstaticoTest`:** hoje exige exatamente os 7 serviços. A expectativa da **M-0021** amplia, pelo
  `qa-tester`, para os 8 (com `web`), e acrescenta: `web` construído a partir de `frontend/Dockerfile`; `web` no
  conjunto de serviços com `healthcheck` de que o `up --wait` depende; `web` dependente do `app` saudável. As regras
  de tag exata e de segredo só por interpolação já valem para ele sem mudança. Até a M-0021, o teste fica como está:
  ficha anterior que acrescentar o `web` é DIVERGE.
- **S2 / `task image:test`:** passa a conferir as duas imagens. Para a do front: `Config.User` não-root,
  `HEALTHCHECK` em forma `CMD`, contêiner chega a `healthy`, nada de `.env`, `node_modules`, `src/`, `e2e/` ou `*.map`.
  Se o `tests/smoke/imagem.sh` é parametrizado ou ganha um irmão é escolha do `qa-tester`.
- **S1 / `task smoke`:** ganha, pelo `web`: `GET /` 200 com o HTML da SPA; `GET /login` 200 com o mesmo HTML
  (fallback); `GET /healthz` 200; cadastro → login feitos **pela porta do `web`** (prova o proxy e o cookie);
  `GET /api/v1/<inexistente>` pelo `web` devolve `application/problem+json`, não HTML.
- **S4 / `task scan`:** Trivy nas duas imagens; HIGH/CRITICAL com correção na imagem do nginx ou do Node quebra como
  no backend.
- **Teste do X-Forwarded-For (regra 20):** `*IT` do `qa-tester` com requisição vinda de proxy interno (IP do
  `X-Forwarded-For` conta para o balde) e com cabeçalho forjado de fora da lista (não conta).
- **CI:** E3 constrói, confere e escaneia as duas imagens; E4 sobe o compose com `web` e roda o Playwright contra
  `http://localhost:${WEB_PORT:-8088}`. Nenhum estágio novo.
- **`docs-writer`:** o README da raiz passa a dizer que a aplicação abre em `http://localhost:8088` (e a API direta
  em `:8080` só para desenvolvimento) quando a M-0021 fechar.

### Ajustes em `.claude/**` que a decisão pede (quem aplica é o loop principal)

- Escopo do agente que executar a M-0021: precisa cobrir `frontend/Dockerfile`, `frontend/.dockerignore`,
  `frontend/nginx/**`, `docker-compose*.yml`, `Taskfile.yml`, `.github/workflows/ci.yml` e
  `backend/src/main/resources/application*.yml`. Se o agente do front (D10) ficar só com `frontend/**`, a ficha
  divide o trabalho entre ele e o `implementador`.
- `hooks/config.json`: `artefatos` pode ligar `frontend/nginx/**` ao `docker-compose.yml` (mudar a porta interna de
  um exige o outro); opcional.

## Alternativas rejeitadas

- **Spring Boot servindo os estáticos (build do front dentro do jar)** — acopla o Maven ao Node e o ciclo do front ao
  do back (cada mudança de tela reconstrói e reescaneia o jar), quebra o paralelismo J3 e o escopo por pasta (D10), e
  põe CSP e cache de assets dentro da aplicação Java. A mesma origem se consegue sem isso.
- **Origem separada para a SPA com CORS com credenciais** (por exemplo `localhost:5173` → `localhost:8080`, ou
  `app.` e `api.` no mesmo domínio) — obriga `Access-Control-Allow-Credentials` e lista de origens certa por
  ambiente, preflight em toda chamada com corpo JSON e um caso de segurança a mais para cada origem; erro nessa
  lista é vazamento de sessão. Nada no FinTrack precisa de duas origens.
- **CDN ou hospedagem estática externa (Cloudflare Pages, Netlify, S3)** — domínio diferente do da API faz o
  `SameSite=Strict` não enviar o `fintrack_rt` (o refresh quebra) ou empurra para a alternativa anterior; acrescenta
  uma dependência externa e um segundo lugar de deploy antes de a Q2 dizer onde o FinTrack roda.
- **Caddy no lugar do nginx (estáticos, proxy e TLS automático num contêiner só)** — atraente para a produção, mas
  mistura esta decisão com a borda TLS, que é da Q2 e da Fase 5. Se a Q2 escolher Caddy como borda, ele fica na
  frente do `web` e esta decisão não muda.
- **Imagem `nginx` oficial (root, porta 80)** — viola S2 (não-root). A `nginx-unprivileged` é a mesma base, já
  preparada para rodar como `101` em porta alta.
- **`vite preview` ou `serve` num contêiner Node** — servidor de pré-visualização, não de produção; imagem maior e
  com runtime Node inteiro só para entregar arquivos, e ainda faltaria o proxy de `/api` em produção.
