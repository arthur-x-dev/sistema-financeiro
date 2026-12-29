---
id: M-0036
titulo: Publicar as portas do compose só em 127.0.0.1
origem: pedido do Arthur em 2026-12-29 (item «Portas do compose só em `127.0.0.1`» do TODO.md, achado do confronto da M-0007)
status: fechada
expectativa_commit: 2708b49
ultimo_commit: bee09fa
arquivos:
  - docker-compose.yml
  - .gitignore
  - .env.example
  - README.md
fora_do_escopo:
  - "`tests/smoke/smoke.sh`, `Taskfile.yml`, `.github/**`: acessam por `localhost`, que segue valendo, e o teste novo já roda no `task test` (`check` e CI)."
  - "`docker/**`, `backend/Dockerfile` (`EXPOSE`), `application*.yml`: porta dentro da rede do compose, não no host."
  - "`task dev` e `task api:export`: a JVM roda no host, fora do compose, e escuta em todas as interfaces. Se incomodar, é outra ficha."
  - "`docs/adr/**`, `docs/fases/**`: nenhuma decisão muda nesta ficha (ver «Para a M-0021»)."
  - "`TODO.md`: marcar o item é do loop principal."
  - "Perfil `prod`, `FINTRACK_SIGNUP_MODE` do compose, TLS e firewall da máquina."
testes:
  - backend/src/test/java/com/fintrack/build/PortasDoComposeTest.java
artefatos:
  - README.md
regras: []
---

## O quê
Toda porta que o compose publica no host fica presa a `127.0.0.1`: outra máquina da rede não alcança a aplicação, a
gestão, o Prometheus, o Grafana nem o Mailpit.

## Por quê
`docker-compose.yml:35-36,97,107,114` publicam sem endereço de host, ou seja, em todas as interfaces, e o compose sobe
com cadastro `OPEN` (`docker-compose.yml:21`). Quem está na mesma rede se cadastra, lê as métricas e lê no Mailpit o
link de redefinição de senha de qualquer conta.

## Como
- `docker-compose.yml`: as cinco publicações passam a `"127.0.0.1:${VAR:-padrão}:porta"`. Variáveis e padrões não mudam.
  O endereço é literal, sem variável.
- `.gitignore`: `docker-compose.override.yml`, o lugar de quem quiser abrir uma porta na própria máquina.
- `README.md`: no parágrafo «Portas no host», dizer que só a própria máquina alcança e dar a receita para abrir (abaixo);
  em «Pré-requisitos», o `task test` passa a usar o `docker compose config` (só a CLI, sem daemon). `.env.example`: o
  comentário das portas diz `127.0.0.1`.

Receita do README (precisa de Docker Compose 2.24.4+; sem `!override` as listas se somam e a porta é disputada):

```yaml
# docker-compose.override.yml (ignorado pelo git; o compose o lê sozinho)
services:
  app:
    ports: !override
      - "0.0.0.0:${APP_PORT:-8080}:8080"
      - "127.0.0.1:${MGMT_PORT:-8081}:8081"
```

O texto avisa: ao abrir, pôr `FINTRACK_SIGNUP_MODE=FIRST_USER_ONLY`; e o cookie de refresh é `Secure`, então por HTTP
fora do `localhost` a sessão não se renova.

### Quem acessa as portas
- `tests/smoke/smoke.sh` e o `curl` do README usam `localhost`. Nesta máquina ele resolve para `127.0.0.1`; onde
  resolver também para `::1`, o `curl` e o navegador tentam o `::1`, são recusados e caem no IPv4.
- Prometheus (`app:8081`), datasource do Grafana e healthchecks falam pela rede do compose: não passam pela publicação.
- Testcontainers não usa o compose.

## Decisões do gate
Adotada a recomendada sob o aval geral de 2026-12-29; o Arthur pode trocar.

1. **Abrir para a rede local.** Recomendada: nenhuma variável; só o override pessoal, serviço por serviço. Alternativa:
   `FINTRACK_BIND_ADDR` com padrão `127.0.0.1`, mais fácil, mas uma linha no `.env` abre as cinco portas de uma vez,
   gestão e Mailpit inclusive.
2. **O que o teste aceita como loopback.** Recomendada: `127.0.0.0/8` e `::1`, com o compose escrevendo `127.0.0.1` (os
   dois casos das cinco portas cobram esse valor). Alternativa: a regra geral exigir `127.0.0.1` exato.

### Para a M-0021 (serviço `web`)
O ADR-0003 (item 15) escreve `ports: "${WEB_PORT:-8088}:8080"`. Com esta ficha o `web` precisa de `127.0.0.1:` na
frente, senão o `PortasDoComposeTest` reprova. O item 16 (app publica 8080 e 8081 no host) continua atendido, e o proxy
TLS de produção, na mesma máquina, alcança o loopback. Recomendada: o `tech-lead` acrescenta o endereço ao item 15
quando abrir a M-0021. Vale o mesmo para o compose de produção da Fase 5: se ele precisar publicar para fora, a ficha
dele muda o teste às claras.

## Casos
`PortasDoComposeTest` resolve a configuração com `docker compose config` (sem subir nada, `--env-file /dev/null`,
ambiente só com `PATH`, `HOME` e `DOCKER_CONFIG`, `--profile '*'`). Os nomes abaixo são o começo do método.

| Caso | prova | mata |
|---|---|---|
| `deve_publicar_so_em_loopback_…_arquivos_de_compose_do_repositorio…` | todo `*compose*.y*ml` não ignorado pelo git, sozinho (o base) ou somado ao base, só publica em loopback | porta nova sem endereço; override ou compose E2E versionado que abre porta; serviço novo em perfil |
| `deve_publicar_as_cinco_portas_em_127_0_0_1…` | as cinco publicações, com o padrão | porta removida ou trocada (o caso geral passaria vazio); `[::1]` no lugar |
| `deve_manter_cada_variavel_de_porta…` | cada variável ainda manda na sua porta, presa em `127.0.0.1` | porta fixa no lugar da variável; variáveis trocadas |
| `deve_acusar_cada_forma_de_expor…` | o detector acusa sintaxe curta e longa sem endereço, porta sorteada, `0.0.0.0`, `::`, IP da rede, intervalo, perfil, `network_mode: host` e rede `host`; aceita loopback e `expose` | detector sem `--profile`, que aceite `host_ip` ausente ou que ignore a rede do host |
| `deve_ignorar_o_override_pessoal…` | o override pessoal é ignorado pelo git | `.gitignore` sem a linha (o override de quem abriu reprovaria a suíte e poderia ser commitado) |

### O que não tem caso
- `expose` não publica no host: só entra como permitido na amostra.
- O override pessoal (ignorado) não é lido: abrir na própria máquina é a saída prevista. `git add -f` nele volta a ser lido.
- Rede `macvlan`/`ipvlan` dá IP próprio ao contêiner na rede sem publicar porta; `docker run -p` fora do compose;
  `compose -f` de arquivo sem «compose» no nome: nada disso existe no repositório, e o teste não os vê.
- A receita do README e o efeito no kernel (outra máquina não conecta) não têm teste.
- O gate de mutação não vê a mudança (não há classe Java de produção).

## Riscos declarados
- Docker Engine anterior à 28.0 deixa uma máquina do mesmo segmento alcançar porta publicada em `127.0.0.1`
  (moby#45610). A ficha não confere a versão.
- Onde `localhost` resolver primeiro para `::1` e outro processo ouvir na mesma porta em `::1`, o acesso cai nele.
- Acesso por outro endereço (IP da máquina, celular na rede, outra VM) deixa de funcionar: é o pedido.
- O `task test` passa a exigir `git` e a CLI `docker compose` (o `ubuntu-latest` do CI tem os dois).

## Varredura do raio
- `grep -rnE '8080|8081|9090|3000|8025|APP_PORT|MGMT_PORT|PROMETHEUS_PORT|GRAFANA_PORT|MAILPIT_PORT|0\.0\.0\.0|docker-compose|compose\.override|network_mode' --exclude-dir=target --exclude-dir=.git .`
  - mudam: `docker-compose.yml`, `.env.example:20-25`, `README.md:84-85`;
  - não mudam: `tests/smoke/smoke.sh` (`localhost`), `docker/prometheus`, `docker/grafana`, `docker/healthcheck`,
    `backend/Dockerfile:22`, `application.yml`, `Taskfile.yml:142-147` (18080, `api:export`), ADR-0001/0002/0003,
    `docs/fases/fase-1.md`, fichas anteriores, `.claude/hooks/tests/run.sh`, testes em `backend/src/test/**` (Testcontainers e leitura do
    `environment` do compose).
- `grep -n 'targetTests\|excludedTestClasses' -A6 backend/pom.xml`: o PIT já exclui `com.fintrack.build.*`.
- `ls -a . docker`: não há outro arquivo de compose.

## Pronto quando
- [ ] `PortasDoComposeTest` passa (5 casos) no `task test`
- [ ] `README.md` atualizado no mesmo commit, com a receita para abrir
- [ ] `task smoke` verde no CI do PR (o `localhost` continua alcançando as portas)

## Vermelho
`flock …/suite.lock task test:filtro -- PortasDoComposeTest`, em 2026-12-29: 5 casos, 4 falhas, 0 erros.

- `…arquivos_de_compose…`: `Expecting empty but was: ["docker-compose.yml: app 8080 em *:8080", … "prometheus 9090 em *:9090"]` (as cinco).
- `…as_cinco_portas…` e `…cada_variavel…`: vieram `*:8080` … `*:9090` (e `*:18080` … `*:19090`) no lugar de `127.0.0.1:`.
- `…override_pessoal…`: `git check-ignore docker-compose.override.yml` sai com 1 (não ignorado).
- `…cada_forma_de_expor…` nasce verde de propósito: prova o detector sobre uma amostra, não o compose do repositório.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

Feito em 2026-12-29, sobre `2708b49` mais o diff sem commit.

**Relatório mecânico** (`task confrontar -- M-0036`, rodado pelo loop principal): CONFORME, 4 arquivos, todos no escopo.

**Suíte** (rodada neste confronto): `task test` com 1108 casos, 0 falhas, e `PortasDoComposeTest` 5/0 dentro dela;
`task lint` verde. Nenhum teste mudou desde `2708b49`. `task smoke` **não foi rodado**: fica para o CI do PR. `task test:it`
e `task test:e2e` não fizeram parte deste confronto.

**Análise do diff**
- Faz o pedido e só o pedido: as cinco publicações com `127.0.0.1` literal (variáveis e padrões iguais), a linha do
  `.gitignore`, o comentário do `.env.example` e os dois trechos do README. `artefatos:` (README) atualizado; `regras: []`.
- Receita do README, resolvida com `docker compose config` numa cópia no scratchpad (Compose 5.8.1): com `!override`,
  `app` fica em `0.0.0.0:8080` e `127.0.0.1:8081`, e `APP_PORT` continua valendo; sem ele, `app` publica a 8080 em
  `127.0.0.1` **e** em `0.0.0.0`, como o texto diz. O `!override` entrou no Compose 2.24.4: o `v2.24.3` usa `compose-go`
  `rc.2`, sem a tag, e o `v2.24.4` usa `rc.3`, com ela (`loader/reset.go`).
- Consumidores: `smoke.sh`, `api:export` e o README usam `localhost`; o `curl` tenta `::1` e `127.0.0.1` e conecta por um
  servidor preso só em `127.0.0.1` (conferido). Prometheus (`app:8081`), datasource do Grafana e healthchecks são da rede
  do compose. O `ci.yml` não acessa porta publicada por outro endereço.
- Cookie: `RespostaDeSessao` marca `secure(true)`; a frase do README procede. O Engine local é 29.10.2 (>= 28.0).

**Mutantes** (clone no scratchpad, um por vez, `sha256sum` conferido após cada restauração). 8 aplicados, 8 mortos.

| # | mutante | quem matou |
|---|---|---|
| M1 | `app` 8080 sem endereço | arquivos do repositório, cinco portas, variáveis |
| M2 | serviço novo em perfil, com porta aberta | os mesmos três |
| M3 | publicação do `mailpit` removida | cinco portas, variáveis |
| M4 | `[::1]` no `grafana` | cinco portas, variáveis |
| M5 | porta fixa no `prometheus` | variáveis |
| M6 | `APP_PORT` e `MGMT_PORT` trocadas | variáveis |
| M7 | `network_mode: host` no `prometheus` | arquivos do repositório |
| M8 | `.gitignore` sem a linha | override pessoal |

Não aplicados: override ou compose E2E **versionado** (exige arquivo novo, fora de `arquivos:`) e os do detector (sem
`--profile`, aceitar `host_ip` ausente, ignorar a rede do host), que mutam o próprio teste.

**Riscos e ressalvas** (não reprovam; o Arthur decide)
- O README manda pôr `FINTRACK_SIGNUP_MODE=FIRST_USER_ONLY` ao abrir o app, mas esse modo só fecha o cadastro **depois do
  primeiro usuário** (`RegisterUserService`): com o banco vazio, o primeiro da rede se cadastra e vira `ADMIN`. O texto
  segue o «Como» da ficha; sugestão: acrescentar «crie a sua conta antes de abrir».
- O README não diz que o `.env` e o override só valem depois de recriar o contêiner (`task up`), nem que, com
  `FIRST_USER_ONLY` e usuário já criado, o `task smoke` falha no cadastro.
- «Outra máquina da rede não as alcança» vale com Docker Engine 28.0+ (risco já declarado; não está no README).
- O efeito no kernel (outra máquina não conecta) segue sem teste nem verificação: nenhum `task up` neste confronto.

**Veredito: CONFORME.**

**Depois do confronto (loop principal, 2026-12-29).** As ressalvas do confronto entraram no `README.md`: criar a conta antes de abrir,
o novo `task up`, o `task smoke` nesse modo e a versão do Docker Engine. Só texto; o `docker-compose.yml` confrontado não mudou.
