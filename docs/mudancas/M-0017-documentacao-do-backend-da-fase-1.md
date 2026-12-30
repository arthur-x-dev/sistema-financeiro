---
id: M-0017
titulo: Documentar o backend da Fase 1 no README e no docs/security.md
origem: docs/fases/fase-1.md, seção M-0017; D2 da mesma decomposição; ADR-0001 (seções 8 e 9); ADR-0002 (seção 4) e ADR-0004
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 0ab81cd
ultimo_commit: 5e94e39
arquivos:
  - README.md
  - docs/security.md
fora_do_escopo:
  - "`Taskfile.yml` e `.github/**`: o teste roda pelo `task test` e o roteiro pelo `task smoke`, que a CI já chama (D1)."
  - "Código, `docs/artifacts/**`, `.env.example`, compose: a documentação descreve o que há; divergência achada vira item do TODO."
  - "`docs/integrations.md` (Fase 3), documentação do frontend e da CSP (M-0018 em diante, Fase 5)."
  - "`docs/adr/**`, `docs/fases/**`, `TODO.md`."
testes:
  - tests/docs/security-secoes.sh
  - tests/docs/roteiro.sh
  - tests/smoke/smoke.sh
  - backend/src/test/java/com/fintrack/build/ScriptsDeInfraTest.java
artefatos:
  - README.md
  - docs/security.md
regras: [1]
---

## O quê
O `README.md` leva quem clonou o repositório do `task up` ao próprio perfil (cadastro, login, `GET /users/me`) em 5
minutos e lista todos os alvos do `Taskfile.yml`; o `docs/security.md`, novo, descreve a segurança do backend como o
código a faz.

## Por quê
`docs/security.md` não existe, e a fase-1 (seção M-0017 e D2), o ADR-0001 (seção 9 e risco da retenção) e o ADR-0002
(«a matriz de autorização e a política com Redis fora») o prometem. O `README.md` não tem roteiro de cadastro e não cita
`task deps:baixar`, `task wrapper:aquecer`, `task hooks:test` (só o nome solto) nem `task confrontar`.

**Depende da M-0044 implementada**: a frase sobre o `Accept` recusado antes do efeito só vale depois dela.

## Como
- **Executor:** `docs-writer`. Só os dois arquivos. Cada fato vem da fonte da tabela abaixo; o que não tiver fonte não entra.
- O `README.md` atual fica; entram o roteiro, o link para `docs/security.md`, as linhas que faltam nas tabelas de alvos e,
  na linha do `task mutation`, que ele mede `auth`, `users` e partes de `shared` (M-0037).
- **Formato que o teste lê** (títulos exatos, `## `):
  - no `README.md`, `## Cadastro e login em 5 minutos`: um bloco `bash` com `task up` (sem `curl`) e outro com os `curl`,
    que roda sozinho com `bash -euo pipefail` numa pasta vazia: `curl -f`, `http://localhost:${APP_PORT:-8080}`, e-mail
    novo a cada execução (`$(date +%s)`/`$RANDOM`), senha literal com prefixo `exemplo-` e 12+ caracteres, token tirado
    da resposta do login com `sed` (sem `jq`), e o último comando mostra o JSON do `/api/v1/users/me`;
  - em `docs/security.md`, as 11 seções da tabela abaixo;
  - `## Matriz de autorização`: tabela `| método | rota | nível |` com exatamente as rotas `/api/v1` da
    `MatrizDeAutorizacao`, nível `PUBLICO`, `USER` ou `ADMIN`;
  - `## Tempos e limites`: tabela `| item | valor |` com estes rótulos e a unidade escrita assim:

| Rótulo | Valor hoje | Fonte |
|---|---|---|
| Access token | 15 min | `SessaoEmitida` |
| Refresh token | 14 dias | `SessaoEmitida` |
| Teto da sessão | 30 dias | `SessaoEmitida` |
| Link de redefinição de senha | 30 min | `ForgotPasswordService` |
| Exportação dos dados | 7 dias | `DataExportService` |
| Carência da exclusão | 30 dias | `AccountDeletionService` |
| Falhas de senha até o bloqueio | 5 | `RegraDoBloqueio` |
| Primeiro bloqueio | 1 min | `RegraDoBloqueio` |
| Bloqueio máximo | 15 min | `RegraDoBloqueio` |
| Memória das falhas | 24 h | `RegraDoBloqueio` |
| Logins por IP por minuto | 30 | `application.yml` |
| Cadastros por IP por hora | 10 | `application.yml` |
| Pedidos de redefinição por IP por hora | 10 | `application.yml` |
| Pedidos de redefinição por e-mail por hora | 3 | `TetosDasCotas` |
| Tamanho da senha nova | 12 a 128 caracteres | `CadastroRequest` |

### Conteúdo mínimo do `docs/security.md`

| Seção | O que tem de dizer | Fonte |
|---|---|---|
| `Senhas` | Argon2id; 12 a 128 na senha nova; senha atual exigida na troca, na exclusão e **no pedido de exportação** (M-0034), com o mesmo contador de tentativas por usuário, à parte do login; redefinição por link de uso único | `Argon2PasswordHasher`, `ChangeOwnPasswordService`, `DeleteOwnAccountService`, `RequestOwnDataExportService`, `ResetPasswordService` |
| `Tokens de acesso` | JWT ES256 com `kid`; claims `sub`, `roles`, `jti`, `iat`, `exp`; só no corpo da resposta, nunca em cookie nem em storage; a cada pedido: assinatura, revogação por `jti` (Redis e confirmação no Postgres) e usuário relido (bloqueio, exclusão e papel valem na hora) | `Es256AccessTokenIssuer`, `Es256AccessTokenVerifier`, `AuthenticateService`, `FiltroDoBearer`, ADR-0001 §4 |
| `Cookie de refresh` | `fintrack_rt`; `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth`; token opaco aleatório, o banco só guarda o SHA-256; por que o CSRF fica desligado | `RespostaDeSessao`, `TokenOpaco`, `SecurityConfig` |
| `Rotação e reuso` | cada refresh vale uma vez; o segundo uso derruba a sessão inteira (401 `token-reused`, linha na trilha); logout, redefinição e troca de senha: o que cada um encerra (a troca encerra todas e abre uma nova); access tokens já emitidos duram até expirar, salvo o do logout | `RefreshService`, `LogoutService`, `ResetPasswordService`, `ChangeOwnPasswordService` |
| `Rate limit` | cotas por IP e por e-mail, bloqueio progressivo que dobra, 429 com `Retry-After`; chaves do Redis por HMAC, sem e-mail nem IP em claro | `TetosDasCotas`, `RegraDoBloqueio`, `ChavesDoLimite`, `LoginService`, `ForgotPasswordService` |
| `Redis fora do ar` | limite e bloqueio continuam na memória de cada instância (métrica `fintrack_ratelimit_fallback_total`); a revogação é decidida pelo Postgres; com o banco fora, autenticação e logout são 503 | `QuedaParaMemoria`, `CacheDeRevogadosNoRedis`, `FiltroDoBearer`, `LogoutService`, ADR-0002 M3 |
| `Matriz de autorização` | nega por padrão; a tabela; tudo sob `/api/v1/admin` exige `ADMIN`; recurso de outro usuário é 404 | `SecurityConfig`, `MatrizDeAutorizacao`, ADR-0001 §2 |
| `LGPD e retenção` | consentimentos (`TERMS` e `DATA_PROCESSING` obrigatórios, `BANK_SHARING` opcional, versão da política); exportação (pedida com a senha atual, job por minuto, sem hashes, prazo da tabela); exclusão (acesso cai na hora, expurgo depois da carência, a trilha fica com UUID e HMAC do IP); o que o expurgo horário de tokens apaga; a trilha não é alterável pela aplicação; retenção decidida de 5 anos para a trilha **sem job que a apague ainda**; backups fora do escopo | `ConsentService`, `DataExportService`, `AccountDeletionService`, `PurgeExpiredTokensService`, `IpHmac`, `docker/postgres/`, D4 da fase-1 |
| `Tempos e limites` | a tabela acima | idem |
| `Entrada e respostas` | erro em `ProblemDetail`, com a lista de `type` no ADR-0004 (link); campo desconhecido é 400; U+0000 e surrogate solto são 400 (M-0033); nome de exibição sem quebra de linha nem inversor de escrita, no cadastro e na edição (M-0043); `Accept` que a rota não atende é 406 **antes do efeito** (M-0044); multipart desligado até haver rota de upload (M-0041); `Cache-Control: no-store`, `Referrer-Policy: no-referrer`, HSTS em `prod`, CORS fechado por padrão; portas do compose só em `127.0.0.1` (M-0036); Actuator só na porta de gestão, sem Swagger em `prod` | ADR-0004, `SecurityConfig`, fichas citadas, `application-prod.yml`, `docker-compose.yml` |
| `Riscos declarados` | D2: o 409 do cadastro revela que o e-mail existe (freado pelo limite por IP); quem sabe o e-mail pode provocar o bloqueio dele e gastar os pedidos de redefinição; access token vale até expirar depois de troca de senha; como relatar um problema fica a critério do Arthur | D2, TODO.md («riscos aceitos») |

No `README.md`, além do roteiro: `task deps:baixar` e `task wrapper:aquecer` (M-0040, M-0038).

### O que o `docs/security.md` não diz (repositório público)
Descreve o mecanismo e o risco aceito em nível de efeito. Não entra: passo a passo de abuso; itens **em aberto** ou dívidas
do `TODO.md` que orientem um ataque (porta de gestão fora do catálogo, respostas de erro sem os cabeçalhos de segurança,
`toString` do cadastro, refresh sem limite de taxa, contagem de IPv6, limites compartilhados atrás de proxy, scan que
ignora CVE sem correção); versões de dependências; endereço, chave ou valor de ambiente real. Corrigido o item, ele pode
entrar. Conferido por leitura no confronto e no gate do Arthur, sem teste.

## Decisões (recomendada → alternativa)

**Gate de 2026-12-29:** seguiram as recomendadas, sob a autorização geral do Arthur.
1. **Quem roda o script:** o `ScriptsDeInfraTest` (`task test`, já na CI; sozinho por
   `task test:filtro -- ScriptsDeInfraTest`) → alvo `task docs:test` e passo novo no `ci.yml`.
2. **Todo alvo do `Taskfile.yml` tem de estar no `README.md`** (ficha que criar alvo passa a listar o `README.md` em
   `arquivos:`) → exigir só que o citado exista.
3. **O roteiro do README é executado pelo `task smoke`** (`tests/docs/roteiro.sh`, duas vezes, para pegar e-mail fixo;
   a CI o confere em todo PR; custa 2 dos 10 cadastros por hora do IP em quem roda o smoke em laço) → só à mão no
   confronto.
4. **Matriz, tempos e cookie conferidos contra o código** (renomear constante ou mudar valor passa a exigir o documento
   junto) → só seções e alvos.
5. **Descartado:** âncoras de link (a regra de slug com acento varia); nomes de classe no texto (renomear quebraria sem
   ganho); portas e endereços (o `PortasDoComposeTest` já guarda o compose); códigos do ADR-0004 (o documento aponta para
   ele); palavra-chave solta por seção (passa com texto errado); «não dizer o que ajuda um ataque» (não é mecânico).

## Implementação de referência
Não houve: é documentação, sem corrida nem API nova. O script foi provado com um par de documentos de mentira correto
(passa) e 32 mutantes, um por vez (todos reprovam; um sobreviveu na primeira rodada, o do caminho sem curinga, e o script
foi corrigido). O `roteiro.sh` foi provado contra um servidor de mentira local: o certo passa; rota, extração do token,
cabeçalho, e-mail fixo, variável de fora e perfil ausente reprovam.

## Pronto quando
- [ ] `tests/docs/security-secoes.sh` passa (vermelho em `expectativa_commit`), e o `ScriptsDeInfraTest` com ele, no `task test`
- [ ] `task smoke` passa com o passo «roteiro do README»
- [ ] `task check` verde (o `secrets` lê os exemplos do `README.md`)
- [ ] `README.md` e `docs/security.md` no mesmo commit

### Casos do teste
| Caso | Prova | Mata |
|---|---|---|
| seções | as 11 do `security.md` e o roteiro existem com conteúdo | seção faltando ou só o título |
| alvos | todo `task x` citado existe; todo alvo está no README; link para `docs/security.md` | `task smok`; alvo novo não contado; documento órfão |
| rotas | todo `/api/v1/...` está no `api.yml`, com o verbo quando citado | rota inventada; verbo errado |
| variáveis | toda variável citada existe na configuração | nome trocado |
| caminhos e links | arquivo citado e link relativo existem | ADR ou pasta com nome errado |
| matriz | igual à `MatrizDeAutorizacao` | rota faltando, a mais ou com nível trocado |
| tempos e limites | cada linha igual ao código | TTL, teto ou tentativa escritos errados |
| cookie | nome e atributos iguais ao `RespostaDeSessao` | `SameSite=Lax`, outro `Path` |
| roteiro, estático | passos presentes; nada lê `.env`; senha de exemplo com prefixo e 12+ | passo faltando; `source .env`; senha curta |
| roteiro, executado | os comandos funcionam duas vezes contra o compose | rota, campo ou token errados; e-mail fixo |

## Varredura do raio
- `grep -rn "README\|security\.md" backend/src/test tests .github Taskfile.yml .gitleaks.toml`: nenhum teste compara texto do
  `README.md` atual (os achados são `README.md` de repositórios descartáveis e `docs/artifacts/README.md`).
- `grep -rln "security\.md" .`: ADR-0001, ADR-0002, ADR-0004, fase-1, pedido original e fichas M-0001, 0006, 0007, 0010. Todos
  prometem o arquivo; nenhum muda.
- Comportamento antigo: não há (só documentação). O `smoke.sh` ganha um passo e o `ScriptsDeInfraTest`, um parâmetro.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

**Veredito (2026-12-29): DIVERGE** — três frases falsas, quatro mais fortes ou mais vagas que o código, um passo que falta no README e um mutante prometido que sobrevive.

**Rodado:** `security-secoes.sh` passa; `task confrontar -- M-0017` CONFORME (mecânico); `task lint` verde; `task test` com 1510 casos e 49 falhas, todas da M-0044 ainda sem código (`AcceptNaoAtendidoWebTest` e `RespostaComecadaTest`); `ScriptsDeInfraTest` 3 de 3.

**Falsas** (correção sugerida; causa proposta):
1. «Redis fora do ar»: «O limite e o bloqueio não se abrem». A memória começa vazia: contagem e bloqueio que estavam no Redis não passam para ela (e ela guarda até 10 000 chaves). Trocar por «O limite e o bloqueio continuam valendo, contados na memória de cada instância, a partir do zero e sem partilha entre instâncias». Fonte: `BloqueioComReserva`, `LimiteConfig`, `MemoriaLimitada`. Causa `I`.
2. Mesma seção: a métrica «conta essas quedas». Conta cada operação atendida na memória, não as quedas. Fonte: `QuedaParaMemoria`. Causa `I`.
3. «Rate limit»: «As chaves do Redis são calculadas por HMAC». As de revogação levam o `jti` sem HMAC. Trocar por «As chaves de limite e de bloqueio no Redis…». Fonte: `ChavesDoLimite`, `CacheDeRevogadosNoRedis`. Causa `E` (a tabela de conteúdo diz «chaves do Redis por HMAC»).

**Mais fortes ou vagas:**
4. «Rotação e reuso»: a tabela não tem a linha do reuso, e «A sessão inteira cai» deixa crer que o access token cai junto. Acrescentar «Reuso de refresh token | a sessão daquele token | valem até expirar». Fonte: `RefreshService`, `AuthenticateService`. Causa `I`.
5. «Tokens de acesso»: «Bloqueio […] vale na hora» confunde com o bloqueio progressivo do login, que não derruba token. Trocar por «Conta que deixa de estar ativa, e mudança de papel, valem na hora». Fonte: `UserStoreJdbc.buscarAtivo`. Causa `E` (a ficha usa a mesma palavra).
6. «Trilha de auditoria»: o contêiner da aplicação também recebe o papel dono, para o Flyway na partida. Acrescentar «As migrations, na partida, usam o papel dono». Fonte: `docker-compose.yml`, `SPRING_FLYWAY_*`. Causa `E` (a ficha diz «não é alterável pela aplicação»).
7. «Entrada»: «Os erros saem como `ProblemDetail`» vale para a API, não para todo erro do processo. Trocar por «Os erros da API saem…». Causa `I`.

**Roteiro do README:**
8. O parágrafo de abrir a porta não manda criar a própria conta antes de abrir: com o banco vazio e `FIRST_USER_ONLY`, quem chegar primeiro pela rede vira `ADMIN`. A ordem é `FIRST_USER_ONLY`, `task up`, criar a conta ainda em `127.0.0.1`, e só então o override e outro `task up`. Vale avisar no roteiro que a conta de exemplo, criada no modo aberto, deixa aquele banco sem administrador. Causa `I`. Menor: os pré-requisitos justificam o Docker sem citar o `task up`.

**Mutantes** (cópia dos documentos, só o script):

| Mutante | Resultado |
|---|---|
| `SameSite=Lax` no bloco do cookie | **sobrevive**: a prosa ainda diz `SameSite=Strict`, e o script só procura o atributo em algum ponto da seção |
| `/admin/users` como `USER` na matriz | morre (matriz) |
| Access token `30 min` | morre (tempos e limites) |
| «a senha é guardada em claro» | sobrevive (esperado: prosa sem teste) |

9. A linha «cookie» da tabela de casos promete matar `SameSite=Lax`; o script não mata neste formato. Causa `E` (expectativa). Correção no teste: recusar todo `SameSite=` e `Path=` da seção que difira do código.

**Conferido e verdadeiro:** matriz, tempos, o que logout, redefinição, troca e exclusão encerram, o que zera o contador do login, 503 com o banco fora, exportação, exclusão e expurgos, `FIRST_USER_ONLY` (no modo `OPEN` ninguém vira `ADMIN`, e nenhuma rota promove conta), HSTS, `Cache-Control`, CORS, Actuator, Swagger e portas. A frase do `Accept`, inclusive «nem contado», bate com a implementação da M-0044 ainda não commitada; a M-0017 só pode entrar depois dela. Não se achou item em aberto do `TODO.md` revelado; o cadastro que reabre é risco já público, para o Arthur confirmar no gate.

**Pendências:** `task smoke` (executa o roteiro) fica para o CI do PR; `task check` não rodou inteiro (o `secrets` só examina commits e não vê worktree); falta o commit único dos dois documentos.

Além do padrão: rodar `task smoke` (é quem executa o roteiro; não rodou na expectativa) e ler o `docs/security.md` contra
a tabela de conteúdo e a lista do que ele não diz.

### 2º confronto (2026-12-29)

**Veredito: CONFORME** — os itens 1 a 9 do 1º confronto estão resolvidos, e não achei frase falsa nova.

- **1 a 8:** corrigidos. No 1, «não herda o que estava no Redis» é mais exato que a redação sugerida: a memória não é limpa quando o Redis volta (só a contagem liberada por acerto), então pode guardar sobras de uma queda anterior (`BloqueioComReserva`).
- **`task up` antes de editar o `.env`:** correto. O alvo só gera as senhas do banco, do Redis, do RabbitMQ e do Grafana quando o arquivo não existe; criá-lo à mão só com o modo deixaria essas variáveis de fora.
- **9:** o `security-secoes.sh` passou a conferir todo `SameSite=` e `Path=` da seção do cookie. Reprova `Lax` só no bloco e só na prosa, e `Path` trocado; o documento certo passa.
- **Rodado:** `security-secoes.sh` passa; `ScriptsDeInfraTest` 3 de 3; `task confrontar -- M-0017` CONFORME (mecânico). `task lint` e a suíte inteira não foram repetidos: mudaram só documentos e o script.
- **Observação, não bloqueia:** «Para ter um, veja a ordem», depois do roteiro, não vale para o banco em que ele rodou; a seção apontada diz isso (cadastro fechado, sem comando para promover).
- **Pendências:** a M-0044 entra antes (frase do `Accept`); `task smoke` fica para o CI do PR; o script emendado vai num commit `test(docs):`, e `README.md` com `docs/security.md` num só commit.
