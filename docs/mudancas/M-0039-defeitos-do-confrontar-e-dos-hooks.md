---
id: M-0039
titulo: Corrigir os defeitos conhecidos do confrontar.py e dos hooks
origem: pedido do Arthur em 2026-12-29 (itens do TODO.md, causas M-0001 R, M-0026 R e M-0026 E)
status: expectativa
expectativa_commit:
arquivos:
  - .claude/hooks/confrontar.py
  - .claude/hooks/check_escopo_lib.py
  - .claude/hooks/check-escopo-da-mudanca.py
  - .claude/commands/confrontar.md
  - docs/mudancas/README.md
  - TODO.md
fora_do_escopo:
  - "`guard-dangerous-commands.py`, `config.json` e `.claude/settings.json`: liberar `gh workflow run` ou qualquer comando é decisão do Arthur, à parte."
  - "`check-secrets.py`: o item 5 é só teste que faltava; o hook já se comporta certo."
  - "Exceção do hook de escopo para `testes:` durante o confronto (item 4): não se faz, ver «Decisões»."
  - "Resolver variável de `cd $VAR` no hook de escopo (item 6): só muda o recado."
  - "Glob em `testes:`: hoje acusa o glob como teste que não existe, o que falha fechado."
  - "`.claude/hooks/tests/**`: é a expectativa, a implementação não edita."
  - "`backend/**`, `tests/**`, `Taskfile.yml`, CI."
testes:
  - .claude/hooks/tests/escopo.sh
  - .claude/hooks/tests/run.sh
artefatos:
  - .claude/commands/confrontar.md
  - docs/mudancas/README.md
regras: [1, 3]
---

## O quê

O `task confrontar` deixa de dar CONFORME sem ter comparado nada, expande glob em `artefatos:` e separa, à vista e com o
dono, o arquivo que é de outra ficha aberta. O hook de escopo mantém as mesmas recusas e passa a ensinar o caminho
absoluto quando recusa um comando do Bash.

## Por quê

1. `confrontar.py:95` compara `artefatos:` por igualdade de texto (causa `R` da M-0026).
2. `check_escopo_lib.valor` devolve `# comentário` como valor quando o campo está vazio. Com `ultimo_commit: # …`, o
   `git diff` falha, `confrontar.git()` devolve vazio e o veredito sai CONFORME **sem nenhum arquivo comparado**, mesmo
   com arquivo fora do escopo na árvore. A mesma falha engolida dá CONFORME com `--ate` ou `--desde` digitado errado.
3. `confrontar.py:92` acusa como FORA os testes que a ficha seguinte commitou (D3 do confronto da M-0001, causa `R`).
4. O hook de escopo recusa rascunho em `src/test` com a ficha `em-execucao` (D2 do confronto da M-0001, causa `R`).
5. Nenhum caso cobre lista YAML em linha sem espaço no hook de segredos (causa `E` da M-0026).
6. No confronto da M-0015, o hook recusou um `sed` de caminho relativo dentro de um clone: depois de um `cd` para destino
   que só existe expandido, o relativo é lido a partir do `cwd` da chamada (árvore principal).

## Como

1. `check_escopo_lib`: `valor` devolve vazio quando o texto, sem os espaços, começa com `#` fora de aspas; `lista`
   descarta item vazio.
2. `confrontar.py`: falha do `git diff` da janela (`--ate`, `--desde` ou o campo da ficha) vira a linha
   `referência inválida: <intervalo>` e DIVERGE. Se, tirando `docs/mudancas/**`, `TODO.md` e os descontados, não sobrar
   arquivo, a linha `nenhum arquivo comparado` e DIVERGE. `.claude/**` conta como comparado.
3. `confrontar.py`: cada item de `artefatos:` passa por `glob_para_regex` para decidir se está parado. Para o escopo, a
   comparação continua literal (um glob ali não amplia nada).
4. `confrontar.py`: o que seria FORA e é caminho **exato** (sem `*`, `?` nem `/` no fim) em `testes:` ou `arquivos:` de
   outra ficha com `status` `expectativa`, `em-execucao` ou `confrontada` sai do FORA e aparece em
   `descontado(s) de FORA por outra ficha aberta: N`, uma linha `~ <arquivo> (M-NNNN)` por item.
5. `check-escopo-da-mudanca.py`: só o recado. Bloqueio vindo do Bash diz que o caminho relativo é lido a partir do `cwd`
   da chamada e pede caminho absoluto (o texto contém `caminho absoluto`). Nenhuma decisão de bloquear muda.
6. `.claude/commands/confrontar.md` e `docs/mudancas/README.md`: descrever o desconto, a janela inválida ou vazia e, para
   o item 4, que verificação que precise escrever roda num **clone no scratchpad** (o hook já permite), nunca na árvore
   principal; o que só couber na árvore fica para depois de `status: confrontada`.
7. `TODO.md`: marcar os itens fechados e registrar as dívidas de «O que não fica coberto».

Commits `fix(framework):`, um por causa, para subir ao kit por diff: janela e campo vazio (`causa: M-0001 R`; a origem
do defeito é a M-0001 do backprop-sandbox), desconto e recado (`causa: M-0001 R`), glob (`causa: M-0026 R`). Os testes
entram no commit da expectativa.

Sem implementação de referência: não há corrida, criptografia, autenticação, migration nem biblioteca nova, e o vermelho
mostra o risco.

## Decisões

| # | Recomendada (a dos testes) | Alternativa |
|---|---|---|
| D1 | O desconto vale só para caminho exato de `testes:`/`arquivos:` de outra ficha aberta. Resolve o D3 (testes são caminhos exatos) | Descontar também por glob, como o `TODO.md` sugere: resolve a implementação alheia em paralelo, mas um `backend/src/main/**` vizinho esconderia qualquer arquivo de produção fora do escopo. Afrouxa; não está no aval geral |
| D2 | «Aberta» é `expectativa`, `em-execucao` ou `confrontada`; `fechada` e sem `status` não descontam | «Tudo que não é `fechada`» |
| D3 | Janela vazia e referência inválida são DIVERGE (saída 1) | Terceiro veredito com saída 2 |
| D4 | Glob em `artefatos:` só decide se o artefato está parado | O glob também entra no escopo, como o caminho exato entra |
| D5 | Item 4 sem mudança no hook: documentar o clone no scratchpad | Exceção para `testes:` da ficha em execução. O hook não sabe quem escreve: o implementador passaria a poder alterar o teste para passar (regra 5 do checklist). É porta aberta, e não está no aval geral |
| D6 | Item 6 cabe só como recado | Expandir `VAR=/literal; cd $VAR`. Passaria a liberar comandos hoje recusados, com risco de resolver errado (variável reatribuída). Não está no aval geral |

Gate de 2026-12-29: seguem as recomendadas, sob o aval geral do Arthur da mesma data. Nenhuma afrouxa proteção.

## O que não fica coberto

- Com o desconto, uma alteração do implementador no teste de outra ficha aberta aparece como `~`, não como ✗. Quem
  confronta lê cada linha `~` contra `git log`/`git diff` do arquivo.
- Arquivo de outra ficha aberta que só casa por glob continua ✗: usar `--desde`/`--ate`.
- `--ate` sem `expectativa_commit` nem `inicio_commit` segue comparando só `<sha>~1..<sha>` (há caso que guarda isso).
- Artefato com glob é satisfeito por qualquer arquivo que case, e o mecânico continua sem olhar **onde** mudou.
- Achado na leitura, anterior a esta ficha e fora do pedido: em renomeação, `git diff --name-only` e o tratamento do
  `status --porcelain` só guardam o nome novo; mover um arquivo de fora para dentro de `arquivos:` não mostra a origem.
  Vai para o `TODO.md`.
- `.claude/**` é sempre liberado pelo hook, inclusive os testes desta ficha: quem confronta confere
  `git diff <expectativa_commit> -- .claude/hooks/tests` vazio.
- `task mutation:diff`, `task test` e `task lint` não enxergam hooks; o gate é o `task hooks:test` e os mutantes.

## Varredura do raio

- `grep -rnE "confrontar|check_escopo|check-escopo|mudancas_ativas|escopo_travado" .` (fora de `docs/mudancas` e `.git`):
  usam o parser `check-escopo-da-mudanca.py`, `confrontar.py` e `auto-test-runner.sh:71` (lê `status` e `id` com
  `campo`; o comportamento com campo preenchido não muda). Descrevem o confrontar `.claude/commands/confrontar.md`,
  `session-end.md`, `expectativa.md`, `CLAUDE.md`, `docs/mudancas/README.md`, `TEMPLATE.md`, `docs/fases/fase-1.md` e
  `Taskfile.yml:259`. Só o `confrontar.md` e o `README.md` das mudanças descrevem o que muda; o `TEMPLATE.md` já promete
  que o `# …` não entra no valor.
- `grep -rnE "FORA do escopo|NÃO mudaram|só o não commitado|CONFORME \(mecânico\)" .` (fora de `docs/mudancas` e `.git`):
  só o `confrontar.py` e o `escopo.sh`. Nenhum teste fora de `testes:` compara texto que muda.
- `grep -rnE "\.claude/hooks|confrontar" backend/src/test tests frontend`: só `tests/taskfile/alvos.sh:19`, que confere o
  nome do alvo.

## Pronto quando

- [ ] `task hooks:test` passa: os 16 casos vermelhos do `escopo.sh` ficam verdes e os demais continuam verdes.
- [ ] `git diff <expectativa_commit> -- .claude/hooks/tests` vazio.
- [ ] `task confrontar -- <id>` nas 23 fichas fechadas (M-0001 a M-0014 e M-0023 a M-0031) dá o mesmo resultado de antes:
  22 CONFORME, com a mesma contagem de «dentro do escopo», e a M-0001 DIVERGE com os mesmos 11 FORA.
- [ ] `grep -n "scratchpad" .claude/commands/confrontar.md` mostra a instrução do item 4, e `grep -n "descontado"
  docs/mudancas/README.md` mostra o desconto.
- [ ] `task confrontar -- M-0039` CONFORME.

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
