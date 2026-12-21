---
id: M-0025
titulo: Deixar o task secrets verde no PR #8, com exemplo de senha de prefixo liberado e .gitleaksignore dos dois achados do eb2e7e0
origem: CI do PR #8 (execução 50805344855, job secrets, «leaks found: 2»); decisão do Arthur pela opção 1, nesta branch e no mesmo PR; causa M-0006 I e R
status: fechada
expectativa_commit: 40b6681
ultimo_commit: bea106e
arquivos:
  - backend/src/main/java/com/fintrack/auth/api/CadastroController.java
  - docs/artifacts/api.yml
  - .gitleaksignore
fora_do_escopo:
  - .gitleaks.toml: não se afrouxa (allowlist, paths, commits, stopwords). Um teste da ficha trava a allowlist no valor combinado.
  - Reescrever a história (rebase, filter-repo, force push): fora de questão, decisão do Arthur.
  - backend/src/main/java/com/fintrack/auth/api/CadastroRequest.java: só tem `format = "password"` no esquema, sem valor de exemplo.
  - backend/src/main/java/com/fintrack/shared/audit/MascaraDeDetalhes.java e application.yml: «password» ali é nome de chave e `${VARIAVEL}`, não valor; o gitleaks não os acusa.
  - docs/artifacts/README.md e README.md: varridos, sem valor de exemplo com cara de credencial (a linha 63 do README.md só descreve o `task secrets`).
  - tests/secrets/gitleaks.sh: continua provando que a configuração morde; não é ligado ao CI nem ao `task test` (Docker). Ligá-lo é outra ficha. Ver «Buraco declarado».
  - .github/workflows/ci.yml: o job `secrets` já roda `task secrets`; o `build` já depende dele. Nada a mudar.
  - Taskfile.yml e .claude/**: o ajuste da causa R (`task check` rodar `task secrets` e o hook de segredos pegar o valor) é meta-trabalho do loop principal. Ver «Por quê».
  - backend/src/test/**: da suíte, não da implementação (a implementação não edita os testes desta ficha).
testes:
  - backend/src/test/java/com/fintrack/build/SegredosDeExemploTest.java
artefatos:
  - docs/artifacts/api.yml
regras: [7]
---

## O quê

`task secrets` termina com «no leaks found» no PR #8: o exemplo de pedido do cadastro usa `exemplo-senha-longa-123` (prefixo
liberado) no `CadastroController` e no `api.yml` regenerado, e um `.gitleaksignore` na raiz ignora apenas as duas impressões
digitais dos achados do commit `eb2e7e0`.

## Por quê

O job `secrets` do CI do PR #8 falhou com `leaks found: 2` e os jobs que dependem dele foram pulados. A regra `generic-api-key`
dispara na senha de exemplo do pedido (o valor antigo, sem prefixo liberado), no commit `eb2e7e0` (feat(users), M-0006):

- `backend/src/main/java/com/fintrack/auth/api/CadastroController.java:65`, constante `EXEMPLO_PEDIDO`;
- `docs/artifacts/api.yml:23`, gerado a partir dela por `task api:export`.

O valor não é segredo, mas não começa com `test`/`fake`/`dummy`/`exemplo`/`segredo` (`.gitleaks.toml`). O gitleaks varre a
história inteira (`git` mode, 41 commits), então trocar o valor num commit novo não apaga os achados do `eb2e7e0`: daí o
`.gitleaksignore`.

**Causa proposta (a confirmar pelo Arthur):**
- `I` para o valor do exemplo: o implementador escreveu um exemplo de credencial sem o prefixo que a própria regra do repositório exige.
- `R` porque nada barrou antes do CI: (a) o hook `.claude/hooks/check-secrets.py` aceita qualquer linha que contenha
  `password`, `senha`, `example` etc. (lista de palavras liberadas, linha 50 do hook), então a linha da senha de exemplo
  passa; (b) `task check` (hooks:test, lint, test, db:check) não roda `task secrets`. Onde o ajuste `R` deve entrar, fora desta
  ficha: `Taskfile.yml` (incluir `task: secrets` em `check`, ou um alvo `check:ci` que espelhe o CI) e `.claude/hooks/check-secrets.py`
  (não liberar pela palavra `password`/`senha` no nome da chave, só pelo prefixo do valor), em commit `fix(framework):` com `causa: M-0025 R`.
  A ficha de loop principal que fizer isso deve ter `Taskfile.yml` e `.claude/**` em `arquivos:`.

## Como

1. `CadastroController.EXEMPLO_PEDIDO`: trocar `uma-senha-longa-123` por `exemplo-senha-longa-123`.
2. `task api:export` para regenerar o `docs/artifacts/api.yml` (linha 23 passa a ter o novo valor; nenhuma outra linha muda).
3. Criar `.gitleaksignore` na raiz com um comentário (exemplo de documentação, senha fictícia dos exemplos do OpenAPI, achados do
   commit `eb2e7e0`) e **só** estas duas linhas:
   ```
   eb2e7e0a1d5daea075fceab133776d8dfc3675f2:backend/src/main/java/com/fintrack/auth/api/CadastroController.java:generic-api-key:65
   eb2e7e0a1d5daea075fceab133776d8dfc3675f2:docs/artifacts/api.yml:generic-api-key:23
   ```
4. Como obter as impressões digitais (formato `<commit>:<arquivo>:<regra>:<linha>`): rodar o gitleaks fora do Taskfile, só para
   diagnóstico, com `--redact --report-format json --report-path /dev/stdout` e ler o campo `Fingerprint` de cada achado; o `task
   secrets` sem `--verbose` não imprime a impressão digital. Foi como as duas acima foram obtidas.

**Medido (gitleaks v8.30.1, imagem do `task secrets`):** o `.gitleaksignore` na raiz do repositório montado em `/repo` é lido,
mesmo sem estar commitado nem passar `--gitleaks-ignore-path`. Num clone da branch: com as duas linhas, «no leaks found»; só
com uma, «leaks found: 1». O arquivo vale, portanto, linha a linha.

## Pronto quando
- [ ] `SegredosDeExemploTest` passa (os 3 casos que falham hoje; os 2 que já passam continuam passando)
- [ ] `docs/artifacts/api.yml` regenerado por `task api:export` no mesmo commit; `task api:check` verde
- [ ] `task secrets` termina com «no leaks found» na branch `m-0006`
- [ ] `.gitleaksignore` tem só as duas impressões digitais e o comentário; `.gitleaks.toml` sem diff
- [ ] `task test` e `task lint` verdes; o job `secrets` do CI do PR #8 fica verde

## Decisões do gate (Arthur, 2026-12-21)

Ficha aprovada e as cinco perguntas decididas como recomendadas:

1. O PR #8 entra por **merge commit** (como os PRs #5 a #7), o que mantém `eb2e7e0` estável.
2. O ajuste `R` (hook `check-secrets.py` e `task secrets` no `task check`) vira **ficha própria** logo depois (M-0026).
3. Ligar `tests/secrets/gitleaks.sh` ao CI vai junto da M-0026.
4. O valor novo do exemplo é `exemplo-senha-longa-123`.
5. O `SegredosDeExemploTest` cobre só `password` por enquanto.

## Buraco declarado

- **Impressão digital depende do hash do commit.** Se o PR #8 for mesclado com *squash* ou *rebase*, o `eb2e7e0` deixa de existir
  na `main`: o `.gitleaksignore` vira letra morta (inofensiva) e o squash já traz o valor novo. Com merge commit, o `eb2e7e0`
  fica na história e o arquivo é necessário. Se o hash mudar antes do merge (rebase da branch), as linhas precisam ser refeitas.
- **`tests/secrets/gitleaks.sh` não ganha caso novo.** Provar que o `.gitleaksignore` é lido da raiz exigiria no script obter a
  impressão digital por fora do Taskfile (o `task secrets` não a imprime). A prova está medida acima e, de forma contínua, no
  próprio `task secrets` do CI. O script também não roda no `task test` nem no CI (Docker); ligá-lo é outra ficha.
- **`SegredosDeExemploTest` olha só o que se chama `password`.** Outros nomes (`senha`, `token`, `secret`) com valor de exemplo
  não são cobertos; a varredura de hoje não achou nenhum. O gitleaks continua sendo a rede de fundo.
- **O teste não executa o gitleaks**, então não prova que o `task secrets` fica verde; quem prova é o Pronto quando.

## Confronto

**Relatório mecânico** (`task confrontar -- M-0025`, desde `40b6681`): 3 arquivos no escopo, todos ✓ (`.gitleaksignore`,
`CadastroController.java`, `docs/artifacts/api.yml`); resultado «CONFORME (mecânico)». `git diff 40b6681 -- backend/src/test tests`
está vazio: nenhum teste foi tocado depois da expectativa.

**Suíte** (rodada por quem confronta, na árvore sem mutante):
- `task secrets`: «42 commits scanned», «no leaks found».
- `task test`: 422 testes, 0 falhas (`SegredosDeExemploTest` 5/0).
- `task lint`: verde (SpotBugs 0).
- `task api:check`: «No breaking changes to report».
- `task test:e2e`: 45 testes, 0 falhas (`CadastroE2E` 23/0), com o exemplo novo no contrato que o validador lê.

**Mutantes** (um de cada vez; sha256 antes e depois conferido; `git status --short` final igual ao inicial):

| # | Mutante | Quem matou |
|---|---|---|
| 1 | tirar a linha do `api.yml:23` do `.gitleaksignore` | `task secrets` («leaks found: 1») e `SegredosDeExemploTest.deve_guardar_so_as_duas_impressoes_digitais_do_eb2e7e0_quando_o_gitleaksignore_e_lido` |
| 2 | terceira linha qualquer no `.gitleaksignore` | o mesmo teste das duas impressões digitais |
| 3 | `EXEMPLO_PEDIDO` de volta a `uma-senha-longa-123` | `SegredosDeExemploTest.deve_ter_prefixo_liberado_em_todo_password_de_exemplo_quando_o_codigo_de_producao_e_lido` |
| 4 | afrouxar a allowlist da `.gitleaks.toml` | **não aplicado**: o hook de escopo recusou (`.gitleaks.toml` fora de `arquivos:`). Recusa registrada, não contornada. |

Nenhum mutante sobreviveu; o 4 ficou sem prova nesta rodada. Os três hashes voltaram ao original.

**Análise.** O diff faz o pedido e só o pedido: uma troca de literal no controller, uma linha no `api.yml` gerado (nenhuma outra
muda) e o `.gitleaksignore` com comentário e exatamente as duas impressões digitais do `eb2e7e0`. `.gitleaks.toml`, `Taskfile.yml`,
`.claude/**` e testes sem diff, como em `fora_do_escopo`. As decisões do gate estão cumpridas (valor `exemplo-senha-longa-123`; só
`password` coberto; M-0026 para o ajuste `R` e o `gitleaks.sh`). O «Buraco declarado» continua valendo: o `.gitleaksignore` depende do
hash `eb2e7e0` (merge commit mantém; squash/rebase o tornam letra morta ou exigem refazer), e o teste não executa o gitleaks.
Sobre o mutante 4: o teste lê a allowlist da `.gitleaks.toml` e a compara com o valor combinado (linhas 34-38 do teste), mas esta
rodada não o exerceu; fica como dívida de prova, baixa, porque o arquivo está sem diff.

**Incidente da expectativa (causa proposta `E`).** Depois da implementação, `task secrets` ainda dava «leaks found: 2»: os achados
estavam no próprio commit da expectativa (`836fb2c`), nas linhas 37 e 49 desta ficha, que citavam o valor antigo no formato
`"password": "..."`. A ficha criou o problema que descreve. Com autorização do Arthur, as duas linhas foram reescritas sem o literal e
o commit local (nunca enviado) foi emendado; o hash virou `40b6681` e `expectativa_commit:` foi atualizado. `git diff 836fb2c 40b6681`
mostra só essas duas linhas; testes e o resto da ficha não mudaram. Depois, `task secrets`: «no leaks found». Lição para a M-0026: o
`task secrets` (ou o hook) deve rodar também sobre a ficha antes do commit da expectativa. Causa `E` é proposta; confirma o Arthur.

**Veredito: CONFORME.** Causa do incidente: `E`, confirmada pelo Arthur em 2026-12-21. Evidência: `task secrets` limpo, `task test` 422/0, `task test:e2e` 45/0,
`task lint` e `task api:check` verdes, mutantes 1 a 3 mortos com restauração verificada, `git diff 40b6681 -- backend/src/test tests` vazio.

- Commits: `40b6681` (test(build), expectativa, emendada antes do envio) e `bea106e` (fix(users), implementação, `causa: M-0006 I`). `task check` verde (422/0) e `task secrets` limpo no fechamento. Fechada em 2026-12-21.
