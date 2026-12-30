---
id: M-0063
titulo: Ligar o agregador simulado no compose com um comando e gerar os segredos da fase
origem: docs/fases/fase-3.md, seções 3.3, 3.4 e «M-0063», com a decisão D1 (aprovada pelo Arthur em 2026-12-30)
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: c994657
ultimo_commit: a4d60a9
arquivos:
  - docker-compose.yml
  - .env.example
  - Taskfile.yml   # só `up`, `up:simulado`, `down` e `smoke`
  - README.md
fora_do_escopo:
  - "Código Java, `application*.yml`, `pom.xml`, migration, rota e `api.yml`: o conector é da M-0060 e a rota de conectar, da M-0064"
  - "Os stubs de `backend/src/test/resources/wiremock/aggregator`: o compose monta os que existem"
  - "`task smoke` conectar, receber webhook e ver transação (critério C5 da fase): M-0064, M-0067 e M-0068"
  - "Varrer a imagem do WireMock no `task scan` e criar o Dependabot (decisões 4 e 5)"
  - "Exigir `https` de provedor real (M-0073) e rotacionar chave do cofre (M-0069)"
  - "`docs/security.md` (M-0074), `docs/integrations.md` e os ADRs"
testes:
  - backend/src/test/java/com/fintrack/build/ComposeEstaticoTest.java
  - backend/src/test/java/com/fintrack/build/ScriptsDeComposeTest.java
  - backend/src/test/java/com/fintrack/testsupport/ImagensSincronizadasTest.java
  - tests/taskfile/simulado.sh
  - tests/smoke/smoke.sh
artefatos:
  - .env.example
  - README.md
regras: [7]
---

## O quê
`task up:simulado` sobe o ambiente com o agregador simulado num contêiner WireMock; `task up` continua sem agregador; e o
`task up` gera no `.env` as chaves do cofre, o segredo do webhook e a credencial do cliente simulado que faltarem.

## Por quê
O conector da M-0060 só roda nos testes: não há serviço que o responda, o compose não repassa as variáveis da seção 3.3 e o
cofre da M-0059 não tem chave no ambiente local (Fase 3, seção «M-0063»; D1).

## Como
- **Serviço `simulador`** (o nome não pode ter `_`: o adaptador o recusaria como host): imagem
  `wiremock/wiremock:3.13.2-alpine`, `profiles: [simulado]`, `user: "65534:65534"`, `read_only: true`, `tmpfs` em `/tmp`, sem
  `ports`, healthcheck em `/__admin/health` (a imagem tem `wget`). Monta só
  `./backend/src/test/resources/wiremock/aggregator/mappings` em `/home/wiremock/mappings:ro`.
- **`app`:** recebe as nove variáveis como `${NOME:-}` (`ALLOW_SIMULATED`, `${NOME:-false}`). Sem `depends_on` do simulador.
- **`task up`:** completa o `.env`, linha a linha e só o que falta ou está vazio: `FINTRACK_CRYPTO_KEYS=<kid>:<openssl rand
  -base64 32>`, `FINTRACK_CRYPTO_ACTIVE_KEY_ID`, `FINTRACK_AGGREGATOR_CLIENT_ID`, `..._CLIENT_SECRET` e
  `FINTRACK_WEBHOOK_SECRET_SIMULADO` (32 caracteres ou mais). `_PREVIOUS` não é gerada.
- **`task up:simulado`:** `chmod -R a+rX` na pasta dos stubs e o mesmo caminho do `task up`, com `simulado` no profile e, só
  na chamada do compose, `FINTRACK_AGGREGATOR_PROVIDER=simulado`, `..._ALLOW_SIMULATED=true` e
  `..._BASE_URL=http://simulador:8080`. Nada disso vai para o `.env`. Reaproveitar o `up` com `task: up` e uma `vars`: um
  `task up` em processo novo esconde o `--wait` do `task --dry smoke`, que o `alvos-infra.sh` já cobra.
- **`task down`:** `docker compose --profile simulado down` (sem o profile, o contêiner do simulador fica de pé e prende a rede).
- **`task smoke`:** usa o `up:simulado`. O `smoke.sh` exporta as mesmas quatro variáveis, para a recriação do `app` não desligar
  o simulado.
- **`README.md`:** `up:simulado` na tabela e um parágrafo curto: os dados são fictícios, `task up` volta a subir o app sem
  agregador (o contêiner do simulador fica parado de uso até o `task down`), e **não apagar nem trocar `FINTRACK_CRYPTO_KEYS`**.

**Referência de implementação:** não houve para o compose. Para os scripts, um rascunho do `Taskfile.yml` numa pasta solta do
scratchpad, só para provar que o script novo, o `alvos-infra.sh` e o `alvos.sh` admitem verde juntos; descartado.

**Imagem:** o manifesto de `wiremock/wiremock:3.13.2-alpine` existe no registro (consulta pública, sem baixar a imagem): amd64,
perto de 90 MB, contra 127 MB da variante sem `-alpine`. As duas rodam como root por padrão. Que o WireMock sobe sem root e só
leitura **ainda não foi visto**: quem prova é o `task smoke`.

## Decisões para o gate
| # | Decisão | Recomendada (é a que os testes fixam) | Alternativa |
|---|---|---|---|
| 1 | Imagem | `3.13.2-alpine`, na versão do `wiremock.version` do `pom.xml` | `3.13.2` (Ubuntu, maior) |
| 2 | Quem alterna entre `up:simulado` e `up` | o `up` recria o `app` sem agregador e não mexe no contêiner do simulador, que fica de pé sem uso até o `down` | o `up` também remover o contêiner do simulador |
| 3 | Onde ficam o provedor, a permissão e o endereço | só no ambiente da chamada do `up:simulado` | gravar no `.env`: o `task up` seguinte ligaria o agregador, contra o ADR-0001 |
| 4 | `task scan` | continua só na imagem da aplicação: o simulador é local, atrás de profile, sem porta e nunca vai a produção | varrer também o WireMock: CVE de imagem de terceiro passaria a barrar o PR |
| 5 | Atualização da imagem | à mão, junto do `wiremock.version` (o teste de versões cobra). O repositório não tem Dependabot | criar `.github/dependabot.yml`: ficha própria |
| 6 | Kid ativo ausente | uma chave no `.env`: usa o kid dela; duas ou mais: o `up` para e diz o nome da variável | pegar a primeira, ou a última |
| 7 | Chave ausente com kid ativo presente | gera a chave com esse kid | parar e pedir a chave de volta |
| 8 | Stubs ilegíveis (umask restrito) | o `up:simulado` faz `chmod a+rX` só na pasta dos stubs (o git não vê a mudança) | rodar o contêiner com o uid de quem chama |
| 9 | Endereço e `https` | `http://simulador:8080` na rede do compose; a regra de `https` é só de provedor real e segue para a M-0073. Não muda ADR | TLS no simulador |
| 10 | O que o `task smoke` prova agora | o app parte em `prod` com o simulado e o simulador responde os stubs pela rede; conectar pelo app chega com a M-0064 | esperar as rotas para mexer no `smoke` |

**Gate de 2026-12-30:** seguiram as recomendadas, sob a autorização geral do Arthur.

## Pronto quando
- [x] `ComposeEstaticoTest`, `ImagensSincronizadasTest` e `ScriptsDeComposeTest` passam (o script `tests/taskfile/simulado.sh` incluído)
- [x] `task test` e `task lint` verdes; `PortasDoComposeTest` segue com as cinco portas e `SimuladoForaDoPadraoTest`, verde
- [x] `task smoke` passa com o simulador (no CI, ou à mão pelo Arthur)
- [x] `task up` sobe sem agregador
- [x] `.env.example` e `README.md` atualizados no mesmo commit

### O que cada caso prova
| Caso | Prova | Mata |
|---|---|---|
| `ComposeEstaticoTest`: sem profile só os sete | `task up` não traz o simulador | simulador sem profile |
| idem: profile e portas | nada de fora alcança o simulador | outro profile; `ports`; rede do host |
| idem: usuário e disco | a imagem não roda como root nem escreve | sem `user`; `user: 0`; sem `read_only` |
| idem: stubs | o compose responde o mesmo que a suíte | cópia dos stubs; sem `:ro`; montar sobre `/home/wiremock` |
| idem: healthcheck | o `--wait` espera o WireMock | sem checagem própria |
| idem: variáveis do `app` e do `.env.example` | o que se exporta chega; vazio não liga | variável que falta; padrão preenchido; literal |
| `ImagensSincronizadasTest`: WireMock | mesma versão do teste | tag divergente; `latest`; variante sem `-alpine` |
| `simulado.sh`: geração, segunda subida, `.env` existente | segredos válidos, sem imprimir e sem troca | chave fixa; regeneração; linha vazia tida como preenchida; kid inventado; valor impresso |
| `simulado.sh`: `up:simulado`, `up`, `down`, `smoke` | quem liga e quem não liga | sem profile, provedor, permissão ou endereço; gravar no `.env`; `up` que liga; stubs ilegíveis; `down` sem profile; `smoke` com `up` |
| `smoke.sh` passos 1, 2b e 2c (só roda no `task smoke`) | contra o contêiner de verdade | stubs não montados ou ilegíveis; WireMock que não sobe sem root; template desligado; app sem o simulado |

**Teste alterado:** `deve_subir_os_sete_servicos_do_adr_quando_o_compose_e_lido` virou
`deve_subir_sem_profile_so_os_sete_servicos_do_adr_quando_o_compose_e_lido`: a D1 põe um oitavo serviço, e os sete continuam
sendo os únicos sem profile.

### O que fica sem cobertura
- `smoke.sh` não foi rodado na expectativa: pede o ambiente de pé. É o único que vê o WireMock sem root e só leitura.
- O `README.md` não tem teste; o confronto lê.
- `chmod` dos stubs: provado numa cópia, não contra o usuário do contêiner com um checkout de umask 077.
- O gate de mutação não vê esta ficha: não há classe Java de produção.

### Vermelho
`task test:filtro` com `ComposeEstaticoTest`, `ScriptsDeComposeTest`, `ImagensSincronizadasTest` e os testes que leem o compose ou
o `.env.example`, sem a implementação: 62 casos, 9 falham, todos os novos ou alterados.

```
7  ComposeEstaticoTest: não há o serviço `simulador`; `app` e `.env.example` sem as variáveis
1  ImagensSincronizadasTest: não há o serviço `simulador`
1  ScriptsDeComposeTest (simulado.sh), com 16 falhas: sem chave do cofre no .env; duas chaves sem kid ativo e o `up`
   segue; sem o alvo `up:simulado`; `down` sem o profile; `smoke` sem o simulador
```

Passam sem mudança o `alvos-infra.sh`, `PortasDoComposeTest`, `SimuladoForaDoPadraoTest` e os demais: são as guardas do que
não pode mudar.

### Varredura do raio
| Comando (na raiz, sem `target`, `.git` e `docs/mudancas`) | Achou |
|---|---|
| `grep -rniE "sete servi\|7 servi\|os sete"` | `ComposeEstaticoTest` e `smoke.sh` (em `testes:`); `ADR-0003` e `fase-1.md` falam dos sete serviços do ADR-0001, que continuam sem profile. A M-0021 vai mexer no mesmo caso |
| `grep -rnE "task (up\|down\|smoke)"` | `README.md` (em `arquivos:`); `alvos-infra.sh` (segue verde com o rascunho); `ci.yml` chama `task smoke` e não muda; comentários em testes de configuração, sem asserção sobre o texto; ADR-0001 já descreve o `up:simulado` |
| `grep -rln "docker-compose\|\.env\.example" backend/src/test tests` | `PortasDoComposeTest`, `DoisPapeisNoComposeTest`, `LoginConfiguracaoTest`, `LimiteConfiguracaoTest`, `RedefinicaoConfiguracaoTest`, `SimuladoForaDoPadraoTest` e `security-secoes.sh`: continuam como estão |
| `grep -rnE "FINTRACK_(CRYPTO\|AGGREGATOR\|WEBHOOK)"` | `application.yml` já lê as nove (M-0059 e M-0060); `docs/integrations.md` as descreve e não muda; compose, `.env.example`, `Taskfile.yml` e `README.md` não as tinham |

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

### Confronto, 2026-12-30 (`c994657`..`4bbff89`): **DIVERGE**, causa proposta `E`

**O que diverge: o `task up` cobre um segredo que existia.** Ele só reconhece a linha que começa em `NOME=`. O compose também
lê `export NOME=`, a linha recuada, `NOME = valor` e `NOME: valor` (visto no `docker compose config`, com arquivo de sonda), e
vale a última definição. Numa dessas formas, o `up` acha que falta, sorteia outro e o escreve no fim: o app passa a usar o
novo, inclusive a chave do cofre, com o mesmo kid `k1`. A linha antiga fica no arquivo, e apagar as novas desfaz, menos para o
que já tiver sido cifrado com a nova. Caso vermelho, em `simulado.sh` (6c): as cinco variáveis da ficha são repetidas. Só
acontece com arquivo editado à mão; o `task up` escreve sempre `NOME=`. A busca `^NOME=` já existia para as variáveis
anteriores, que têm o mesmo comportamento. Causa `E`: a ficha promete não trocar, e nenhum caso usava outra forma.

- `task confrontar`: CONFORME (mecânico), 4 arquivos dentro do escopo, nenhum teste alterado pela implementação.
- Suíte: `task test:filtro` com `ScriptsDeComposeTest`, `ComposeEstaticoTest`, `ImagensSincronizadasTest`, `PortasDoComposeTest`
  e `SimuladoForaDoPadraoTest`: 29 casos, só o do `simulado.sh` vermelho, pelo 6c. `lint`, `cover` e `api:check`: com quem
  pediu o confronto.
- O diff faz o **O quê**, e nada entrou a mais. `README.md` e `.env.example`: frases conferidas, sem falsa.

**Conferido**
- Casos novos em `simulado.sh`, verdes: chave fora do formato `kid:base64` sem kid ativo (quatro formas: o `up` para antes de
  subir o app, não imprime nem mexe) e kid tirado da última definição, sem o `\r` de um arquivo CRLF.
- Caso corrigido: a recusa de duas chaves «diz o nome da variável» passava sempre, porque o `task` ecoa o script com a
  mensagem dentro. Agora só vale a linha que começa em `ERRO:`.
- Sonda descartada: `task -v`, duas vezes, não imprimiu nenhum valor; `openssl` falhando no meio não deixa linha pela metade, e
  a rodada seguinte completa. Aspas, comentário na linha das chaves, linha repetida e arquivo sem quebra no fim não trocam nada.
- Os valores gerados passam pelo que a aplicação exige: kid `k1`, 32 bytes, segredos de 32 caracteres.
- Mutantes, um por vez: morreram linha vazia tida como preenchida, sem a quebra de linha antes de acrescentar, chave gerada sem
  o kid ativo e `case` sem `*:*:*`. `tail` trocado por `head` e `tr` sem `\r` sobreviviam; o caso 5b os mata. Os demais `mata:`
  declarados não foram aplicados.

**Contêiner e `smoke.sh`: condicionados ao `task smoke` do CI do PR.** Nenhuma imagem foi baixada nem contêiner subido. Pela
configuração e pelo entrypoint da imagem, o que o compose pede fecha: `command` começando em `-` vira argumento do
`wiremock.Run`; não há `VOLUME` nem `User`; a pasta de trabalho é `/home/wiremock`, com `mappings` e `__files` já criadas; a
porta é a 8080; `/tmp` é o único disco gravável. O `--no-request-journal` não afeta `/__admin/mappings`. No passo 2c, um
`busybox wget` da máquina (não o da imagem do Prometheus) aceitou as opções e a resposta 201.

**Observações, sem caso vermelho**
- Linha vazia com CRLF (`NOME=\r`) ou `NOME=""` conta como preenchida: nada é gerado, o compose lê vazio e o app do
  `up:simulado` não parte.
- `FINTRACK_CRYPTO_ACTIVE_KEY_ID=kid # comentário` sem chave: o `up` gera a chave com o comentário colado no kid, e o app não
  parte.
- Variável exportada no terminal vence o arquivo. O `up:simulado` só fixa provedor, permissão e endereço: a credencial de
  cliente que estiver ali vai para o simulador. Rever quando houver provedor real.
- A frase do `README.md` «as rotas para conectar uma conta ainda não existem» envelhece com a M-0064.
- Commits: os casos e este confronto, a commitar por quem pediu.

### Segundo confronto, 2026-12-30 (conserto `a4d60a9`): **CONFORME**, com o contêiner condicionado

- O 6c passa. Nas formas que só o compose lê (`export`, recuo, espaço no `=`, dois-pontos, primeira linha com BOM, e a chave
  do JWT com `export`), o `up` para com `ERRO:` e o nome, o arquivo fica byte a byte igual, nada é impresso e o compose não é
  chamado.
- Casos novos em `simulado.sh`: uma forma por vez, para nenhuma se esconder atrás da primeira recusa; vazia com CRLF, `""` e
  `''`; kid ativo com comentário ou de 33 caracteres; e o arquivo de antes desta ficha, com LF e CRLF, linhas comentadas e
  `export` numa variável que o `up` não gera: segue, o que havia não muda e só entram os cinco segredos da fase.
- Mutantes, um por vez, todos mortos: sem a checagem das formas; checagem dentro do laço, depois da primeira escrita; linha
  comentada contando; BOM de fora; vazia com CRLF tida como preenchida; kid sem conferência.
- `task test:filtro` com `ScriptsDeComposeTest`, `ScriptsDeInfraTest`, `ComposeEstaticoTest`, `ImagensSincronizadasTest` e
  `PortasDoComposeTest`: 29 casos, todos verdes.
- Muda o comportamento para quem já tinha um dos nove nomes numa dessas formas: o `task up` passa a parar, com a instrução.
- A recusa do kid acontece no meio do laço: as variáveis anteriores que faltavam já foram acrescentadas. Nada existente muda.
- Das observações do primeiro confronto, a vazia com CRLF ou aspas e o kid com comentário ficaram resolvidas; as outras duas
  seguem. O contêiner e o `smoke.sh` continuam condicionados ao `task smoke` do CI do PR.
- Commits: os casos e este bloco, a commitar por quem pediu.

**Suíte completa, loop principal (2026-12-30), com a M-0060 fechada junto:** `task lint`, `task cover` (3149 testes de unidade e
1114 de integração e E2E) e `task api:check` verdes; `gitleaks` sobre o histórico, sem achado. `task mutation:diff` não rodou: a
ficha não tem classe Java de produção. O job `smoke` do CI do
PR #59 passou: o simulador subiu sem root e só com leitura, carregou todos os stubs e respondeu ao token e à criação de conexão.
