---
id: M-0039
titulo: Corrigir os defeitos conhecidos do confrontar.py e dos hooks
origem: pedido do Arthur em 2026-12-29 (itens do TODO.md, causas M-0001 R, M-0026 R e M-0026 E)
status: fechada
expectativa_commit: 2eedfa6
ultimo_commit: a416ad1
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

Gate de 2026-12-29: seguem as recomendadas, sob o aval geral do Arthur da mesma data. O hook de escopo não
afrouxa. O desconto (D1), pedido no `TODO.md`, afrouxa o confrontar: arquivo de teste ou de produção que outra ficha aberta declara
por caminho exato deixa de dar DIVERGE e vira uma linha `~` (texto corrigido depois do confronto).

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
_`qa-tester` novo, 2026-12-29, sobre `2eedfa6` mais o não commitado._

**Mecânico.** `task confrontar -- M-0039`: CONFORME, 6 arquivos dentro do escopo.

**Suíte.** `task hooks:test` rodado por este confronto: 124, 88 e 13 ok, 0 falhas. Com os hooks de `2eedfa6`, o
`escopo.sh` dá 72 ok e 16 falhas (os vermelhos prometidos). `git diff 2eedfa6 -- .claude/hooks/tests` vazio. Nas 23
fichas fechadas: 22 CONFORME e a M-0001 DIVERGE com 11 FORA; entre hooks velhos e novos, na mesma árvore, só muda a
frase final da M-0001.

**O diff** faz o **Como** de 1 a 6, e nada além. Os trechos removidos do `TODO.md` correspondem ao resolvido (glob em
`artefatos:`, campo vazio, testes da ficha seguinte, licença de confronto, caso do hook de segredos). `confrontar.md` e
o `README.md` descrevem o comportamento visto.

**Ataques** (repositórios de mentira, hooks velhos × novos):

- **Mais frouxo, de propósito (D1):** arquivo fora do escopo declarado por outra ficha aberta vai de DIVERGE para
  CONFORME com `~`. Vale também para **produção** em `arquivos:` alheio e para exclusão do arquivo, não só para o teste
  de «O que não fica coberto». Duas abertas com o mesmo caminho: aparece o primeiro dono. Glob e `dir/` não descontam.
- **Mais frouxo, novo:** `artefatos:` amplo (`docs/**`) é satisfeito pela própria ficha. `docs/artifacts/*.yml` não.
- **Hook de escopo e parser:** decisão igual. `status:` e `escopo_travado:` comentados dão o mesmo resultado; `lista`
  só deixa de devolver itens vazios ou de comentário. Nas fichas existentes, 0 diferença entre os parsers.
- **Janela:** referência inexistente, `--ate` no primeiro commit sem início e índice corrompido sem commit na janela
  passaram de CONFORME a DIVERGE.
- **Já existiam, iguais antes:** mover produção de fora para dentro de `arquivos:` dá CONFORME (no `TODO.md`); nome com
  ` -> ` não commitado é lido pelo trecho final; nome com acento ou aspas commitado vira `✗` mesmo dentro do escopo
  (falha fechado); `--ate`/`--desde` sem valor cai, calado, na janela da ficha; falha do `git status` segue engolida.

**Mutantes** (um por cópia de `.claude/hooks` no scratchpad, pelo `Edit`, restaurados pelo `Edit` inverso; os 45
sha256 voltaram aos de antes):

| # | Mutação | Quem matou |
|---|---|---|
| 1 | `valor` devolve o `# …` | 5 casos (campo comentado) |
| 2 | item só comentário entra na lista em bloco | «item de lista que é só comentário» |
| 3 | item vazio entra na lista **em linha** | **sobreviveu** |
| 4 | referência inválida engolida | `--ate` e `--desde` inexistentes |
| 5 | sem a checagem de nada comparado | 3 casos de janela |
| 6 | `.claude/**` fora da conta | «só .claude/** na janela» |
| 7 | descontado conta como comparado | «só o que é de outra ficha» |
| 8 | `artefatos:` literal | `*` e `**` tocados |
| 9 | glob de artefato amplia o escopo | «artefato com glob não entra no escopo» |
| 10 | glob alheio desconta | «glob de outra ficha aberta» |
| 11 | ficha fechada ou sem status desconta | o caso do mesmo nome |
| 12 | só `expectativa` é aberta | «confrontada e em-execucao descontam» |
| 13 | `artefatos:` alheio desconta | «artefato de outra ficha não desconta» |
| 14 | recado sem `caminho absoluto` | «cd $CLONE e sed relativo» |
| 15 | desconto calado | 4 casos com `~` |

**Riscos e pendências** (nenhum muda o veredito):

- Mutante 3: falta caso de lista em linha com item vazio (`[a, ]`). Dívida de teste.
- **Como** 7 em parte: o `TODO.md` não registra o vizinho que só casa por glob nem o artefato com glob amplo; ficam
  escritos só aqui e em «O que não fica coberto».
- Faltam os commits `fix(framework):` por causa; o `confrontar.py` leva mais de uma e pede separação por trecho.

**Veredito: CONFORME.**
