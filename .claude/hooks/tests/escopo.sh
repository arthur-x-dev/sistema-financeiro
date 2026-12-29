#!/usr/bin/env bash
# Suíte do hook de escopo e do confrontar — roda num repositório de mentira, em /tmp.
set -uo pipefail
HOOKS="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
PASS=0; FAIL=0
mkdir -p "$TMP/docs/mudancas" "$TMP/src/a" "$TMP/tests"
cat > "$TMP/docs/mudancas/M-0001-teste.md" <<'M'
---
id: M-0001
status: em-execucao
arquivos:
  - src/a/**
  - docs/x.md
testes:
  - tests/a.spec.ts
artefatos:
  - docs/artifacts/api.yml
---
M
write() { python3 -c 'import json,sys; print(json.dumps({"tool_name":"Write","cwd":sys.argv[1],"tool_input":{"file_path":sys.argv[1]+"/"+sys.argv[2],"content":"x"}}))' "$TMP" "$1"; }
expect() { local want="$1" desc="$2" payload="$3" out st got="allow"; out="$(printf '%s' "$payload" | CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/check-escopo-da-mudanca.py" 2>&1)"; st=$?; [ $st -eq 2 ] && got="block"
  if [ "$got" = "$want" ]; then PASS=$((PASS+1)); printf '  ok    %-28s %s\n' "check-escopo-da-mudanca.py" "$desc"; else FAIL=$((FAIL+1)); printf '  FALHA %-28s %s (esperado %s, obtido %s)\n' "check-escopo-da-mudanca.py" "$desc" "$want" "$got"; printf '%s\n' "$out" | sed 's/^/          /'; fi; }
echo ""; echo "Escopo da mudança"; echo ""
expect allow "dentro do glob src/a/**" "$(write src/a/b/c.ts)"
expect allow "arquivo declarado literalmente" "$(write docs/x.md)"
expect block "fora do escopo" "$(write src/c.ts)"
expect block "teste não declarado é fora do escopo" "$(write tests/outro.spec.ts)"
expect allow "TODO.md sempre permitido" "$(write TODO.md)"
expect allow "a própria mudança sempre permitida" "$(write docs/mudancas/M-0001-teste.md)"
expect allow ".claude/** sempre permitido" "$(write .claude/agents/x.md)"
# Fora da raiz do projeto, só o scratchpad da sessão passa (o security-auditor barrado na M-0024).
absoluto() { python3 -c 'import json,sys; print(json.dumps({"tool_name":"Write","cwd":sys.argv[1],"tool_input":{"file_path":sys.argv[2],"content":"x"}}))' "$TMP" "$1"; }
expect allow "o scratchpad da sessão, fora da raiz" "$(absoluto /tmp/claude-1000/-home-x-projeto/sessao/scratchpad/relatorio.md)"
expect block "outro lugar de /tmp" "$(absoluto /tmp/outro/relatorio.md)"
expect block "outro repositório" "$(absoluto /home/x/outro-repo/src/c.ts)"
expect block "o scratchpad não é porta de saída com .." "$(absoluto /tmp/claude-1000/../../home/x/outro-repo/src/c.ts)"
expect block "um prefixo parecido não é o scratchpad" "$(absoluto /tmp/claude-falso.ts)"
# A escrita pelo Bash (achado na ADR-0025): as formas comuns que gravam em arquivo.
bash_() { python3 -c 'import json,sys; print(json.dumps({"tool_name":"Bash","cwd":sys.argv[1],"tool_input":{"command":sys.argv[2]}}))' "$TMP" "$1"; }
expect block "bash: > fora do escopo" "$(bash_ 'echo x > src/c.ts')"
expect block "bash: >> fora do escopo" "$(bash_ 'printf "%s\n" x >> src/c.ts')"
expect block "bash: tee fora do escopo" "$(bash_ 'echo x | tee -a src/a/b.ts src/c.ts')"
expect block "bash: sed -i fora do escopo" "$(bash_ "sed -i 's/a/b/' src/a/b.ts src/c.ts")"
expect block "bash: sed -i com -e" "$(bash_ "sed -i.bak -e 's/a/b/' -e 's/c/d/' src/c.ts")"
expect block "bash: cp para fora do escopo" "$(bash_ 'cp src/a/b.ts src/c.ts')"
expect block "bash: cp para uma pasta fora do escopo" "$(bash_ 'cp -r src/a/b.ts tests/')"
expect block "bash: mv tira o arquivo de fora do escopo" "$(bash_ 'mv src/c.ts src/a/c.ts')"
expect block "bash: heredoc para arquivo" "$(bash_ "cat > src/c.ts <<'EOF'
const a = 1
EOF")"
expect block "bash: o segundo comando da linha" "$(bash_ 'ls src && echo x > src/c.ts')"
expect block "bash: o comando da linha de baixo" "$(bash_ 'ls src
echo x > src/c.ts')"
expect allow "bash: > dentro do escopo" "$(bash_ 'echo x > src/a/c.ts')"
# M-0001 (causa R): o relativo depois de um `cd` literal vale a partir dele.
expect allow "bash: cd dir && > relativo dentro do escopo" "$(bash_ 'mkdir -p src/a && cd src/a && echo x > b/c.ts')"
expect block "bash: cd dir && > relativo fora do escopo" "$(bash_ 'cd src && echo x > c.ts')"
expect block "bash: cd para destino expandido não esconde o alvo" "$(bash_ 'cd $X && echo x > src/c.ts')"
expect allow "bash: sed -i dentro do escopo" "$(bash_ "sed -i 's/a/b/' src/a/b.ts docs/x.md")"
expect allow "bash: mv dentro do escopo" "$(bash_ 'mv src/a/b.ts src/a/c.ts')"
expect allow "bash: TODO.md sempre permitido" "$(bash_ 'echo x >> TODO.md')"
expect allow "bash: o corpo do heredoc não é alvo" "$(bash_ "cat <<'EOF' > /tmp/claude-1000/p/s/scratchpad/n.md
if (a > b) x >> src/c.ts
EOF")"
expect allow "bash: copiar para o scratchpad" "$(bash_ 'cp src/c.ts /tmp/claude-1000/p/s/scratchpad/')"
expect allow "bash: /dev/null e 2>&1 não são arquivo" "$(bash_ 'ls src > /dev/null 2>&1; git status 2>&1 | head')"
expect allow "bash: > dentro de aspas não é redireção" "$(bash_ 'grep -n "a > b" src/c.ts')"
expect allow "bash: sed sem -i só lê" "$(bash_ "sed -n '1,5p' src/c.ts")"
# A memória do Claude, fora da raiz e fora do diff, é o mesmo caso do scratchpad (M-0042, 2026-10-06).
expect allow "a memória do Claude, fora da raiz" "$(absoluto "$HOME/.claude/projects/-home-x-projeto/memory/fato.md")"
expect allow "o índice da memória" "$(absoluto "$HOME/.claude/projects/-home-x-projeto/memory/MEMORY.md")"
expect block "outra pasta do projeto do Claude não é memória" "$(absoluto "$HOME/.claude/projects/-home-x-projeto/sessao.jsonl")"
expect block "a configuração do Claude não é memória" "$(absoluto "$HOME/.claude/settings.json")"
expect block "a memória não é porta de saída com .." "$(absoluto "$HOME/.claude/projects/p/memory/../../../../outro-repo/src/c.ts")"
# O caminho relativo do Bash se resolve pelo `cwd` do payload (M-0046, 2026-10-07: o `sed -i` de dentro de
# `apps/web`). Se o harness manda o `cwd` da subpasta, o hook acerta; se manda a raiz, o recado é o caminho absoluto.
bash_em() { python3 -c 'import json,sys; print(json.dumps({"tool_name":"Bash","cwd":sys.argv[1],"tool_input":{"command":sys.argv[2]}}))' "$TMP/$1" "$2"; }
expect allow "bash: sed -i relativo com cwd em subpasta, dentro" "$(bash_em src/a "sed -i 's/a/b/' b/c.ts")"
expect block "bash: sed -i relativo com cwd em subpasta, fora" "$(bash_em src/a "sed -i 's/a/b/' ../c.ts")"
sed -i 's/^status: em-execucao/status: confrontada/' "$TMP/docs/mudancas/M-0001-teste.md"
expect allow "mudança confrontada não trava" "$(write src/c.ts)"
sed -i 's/^status: confrontada/status: em-execucao/' "$TMP/docs/mudancas/M-0001-teste.md"
printf 'escopo_travado: false\n' >> "$TMP/docs/mudancas/M-0001-teste.md"
# o frontmatter precisa continuar fechado: reescreve com o campo dentro
python3 - "$TMP/docs/mudancas/M-0001-teste.md" <<'PY'
import sys; p=sys.argv[1]; s=open(p).read().replace("escopo_travado: false\n","").replace("status: em-execucao\n","status: em-execucao\nescopo_travado: false\n",1); open(p,"w").write(s)
PY
expect allow "escopo_travado: false desliga" "$(write src/c.ts)"
rm "$TMP/docs/mudancas/M-0001-teste.md"
expect allow "sem mudança ativa, inerte" "$(write src/c.ts)"

# --- confrontar.py num git de mentira ---
cd "$TMP" && git init -q && git config user.email t@t && git config user.name t
cat > docs/mudancas/M-0002.md <<'M'
---
id: M-0002
status: em-execucao
arquivos:
  - src/a/**
testes:
  - tests/a.spec.ts
artefatos:
  - docs/artifacts/api.yml
---
M
mkdir -p docs/artifacts && echo x > docs/artifacts/api.yml && echo t > tests/a.spec.ts && git add -A && git commit -qm base
echo y > src/a/ok.ts; echo y > docs/artifacts/api.yml
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" 2>&1)"; rc=$?
if [ $rc -eq 0 ] && printf '%s' "$out" | grep -q "CONFORME"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                dentro do escopo, teste existe, artefato mudou → CONFORME"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py conforme (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
echo z > src/fora.ts
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" 2>&1)"; rc=$?
if [ $rc -eq 1 ] && printf '%s' "$out" | grep -q "src/fora.ts"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                arquivo fora do escopo → DIVERGE"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py diverge (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
# Achado na ADR-0025 (o `E` da M-0019): o `# comentário` na linha de `testes:` virava nome de arquivo.
# E a linha `# …` na coluna 0 no meio da lista não a encerra.
rm src/fora.ts
cat > docs/mudancas/M-0003.md <<'M'
---
id: M-0003
status: em-execucao
arquivos:
  - src/a/**  # o serviço e o helper
testes:
  - tests/a.spec.ts  # o helper do caso, não é spec novo
# o e2e entra junto
  - tests/b.spec.ts
artefatos:
  - docs/artifacts/api.yml
---
M
echo t > tests/b.spec.ts
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" M-0003 2>&1)"; rc=$?
if [ $rc -eq 0 ] && printf '%s' "$out" | grep -q "CONFORME"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                # comentário na lista não é arquivo → CONFORME"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py comentário na lista (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
# Achado do confronto da M-0045: o confrontar media até o HEAD, e a primeira de duas fichas em sequência acusava
# os arquivos da segunda. `--ate <sha>` e `ultimo_commit:` fecham a janela no último commit da ficha.
git add -A && git commit -qm "o resto das fichas anteriores"
BASE="$(git rev-parse HEAD)"
cat > docs/mudancas/M-0004.md <<M
---
id: M-0004
status: confrontada
expectativa_commit: $BASE
arquivos:
  - src/a/**
---
M
echo w > src/a/da-0004.ts && git add -A && git commit -qm "a ficha M-0004"
FIM_DA_0004="$(git rev-parse HEAD)"
echo w > src/da-0005.ts && git add -A && git commit -qm "a ficha seguinte"
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" M-0004 2>&1)"; rc=$?
if [ $rc -eq 1 ] && printf '%s' "$out" | grep -q "src/da-0005.ts"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                até o HEAD, a ficha seguinte aparece → DIVERGE"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py até o HEAD (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
echo n > src/nao-commitado.ts
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" M-0004 --ate "$FIM_DA_0004" 2>&1)"; rc=$?
if [ $rc -eq 0 ] && printf '%s' "$out" | grep -q "CONFORME" && ! printf '%s' "$out" | grep -q "nao-commitado"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                --ate <sha>: só os commits da ficha, sem o não commitado → CONFORME"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py --ate (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
sed -i "s/^status: confrontada/status: confrontada\nultimo_commit: $FIM_DA_0004/" docs/mudancas/M-0004.md
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" M-0004 2>&1)"; rc=$?
if [ $rc -eq 0 ] && printf '%s' "$out" | grep -q "CONFORME"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                ultimo_commit: no frontmatter vale como o --ate → CONFORME"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py ultimo_commit (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
rm src/nao-commitado.ts
# Achado do confronto da M-0002 (sistema-financeiro): a expectativa da M-0002 foi commitada ANTES dos commits da
# M-0001, e o confrontar, medindo desde `expectativa_commit`, acusava os arquivos da M-0001. `--desde <sha>` e
# `inicio_commit:` abrem a janela depois dos commits da outra ficha, sem perder o não commitado.
git add -A && git commit -qm "o fecho da M-0004 e da seguinte"
cat > docs/mudancas/M-0006.md <<M
---
id: M-0006
status: em-execucao
expectativa_commit: $BASE
arquivos:
  - src/b/**
---
M
git add -A && git commit -qm "a expectativa da M-0006, antes da implementação de outra ficha"
mkdir -p src/b && echo v > src/b/da-0006.ts
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" M-0006 2>&1)"; rc=$?
if [ $rc -eq 1 ] && printf '%s' "$out" | grep -q "src/da-0005.ts"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                desde a expectativa, os commits de outra ficha aparecem → DIVERGE"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py desde a expectativa (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
INICIO_DA_0006="$(git rev-parse HEAD)"
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" M-0006 --desde "$INICIO_DA_0006" 2>&1)"; rc=$?
if [ $rc -eq 0 ] && printf '%s' "$out" | grep -q "CONFORME" && printf '%s' "$out" | grep -q "src/b/da-0006.ts" && ! printf '%s' "$out" | grep -q "src/da-0005.ts"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                --desde <sha>: sem os commits da outra ficha, com o não commitado → CONFORME"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py --desde (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
sed -i "s/^status: em-execucao/status: em-execucao\ninicio_commit: $INICIO_DA_0006/" docs/mudancas/M-0006.md
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" M-0006 2>&1)"; rc=$?
if [ $rc -eq 0 ] && printf '%s' "$out" | grep -q "CONFORME" && ! printf '%s' "$out" | grep -q "src/da-0005.ts"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                inicio_commit: no frontmatter vale como o --desde → CONFORME"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py inicio_commit (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi
echo u > src/b/commitado-da-0006.ts && git add -A && git commit -qm "a M-0006"
FIM_DA_0006="$(git rev-parse HEAD)"
out="$(CLAUDE_PROJECT_DIR="$TMP" python3 "$HOOKS/confrontar.py" M-0006 --ate "$FIM_DA_0006" 2>&1)"; rc=$?
if [ $rc -eq 0 ] && printf '%s' "$out" | grep -q "src/b/commitado-da-0006.ts" && ! printf '%s' "$out" | grep -q "src/da-0005.ts"; then PASS=$((PASS+1)); echo "  ok    confrontar.py                inicio_commit + --ate: só a janela da ficha → CONFORME"; else FAIL=$((FAIL+1)); echo "  FALHA confrontar.py inicio + ate (rc=$rc)"; echo "$out" | sed 's/^/          /'; fi


# =============================================================================
# M-0039: defeitos conhecidos do confrontar e dos hooks. Cada cenário monta o próprio repositório.
ok()    { PASS=$((PASS+1)); printf '  ok    %-28s %s\n' "$1" "$2"; }
falha() { FAIL=$((FAIL+1)); printf '  FALHA %-28s %s (%s)\n' "$1" "$2" "$3"; printf '%s\n' "$4" | sed 's/^/          /'; }
repo() {
  R="$(mktemp -d "$TMP/r.XXXXXX")"; cd "$R" || exit 1
  git init -q && git config user.email t@t && git config user.name t
  mkdir -p docs/mudancas docs/artifacts src/a tests
  echo x > docs/artifacts/api.yml; echo t > tests/a.spec.ts
  git add -A && git commit -qm base; BASE="$(git rev-parse HEAD)"
}
ficha() { local id="$1"; shift; { echo "---"; echo "id: $id"; printf '%s\n' "$@"; echo "---"; } > "docs/mudancas/$id.md"; }
commit() { git add -A && git commit -qm "$1"; }
novo() { mkdir -p "$(dirname "$1")"; echo "${2:-y}" > "$1"; }
# uso: caso <descrição> <rc> <ERE que deve aparecer | !ERE que não pode> …   (roda com os argumentos de $ARGS)
caso() {
  local desc="$1" quer="$2" out rc motivo="" p; shift 2
  out="$(CLAUDE_PROJECT_DIR="$R" python3 "$HOOKS/confrontar.py" "${ARGS[@]}" 2>&1)"; rc=$?
  [ $rc -eq "$quer" ] || motivo="rc=$rc, esperado $quer"
  for p in "$@"; do
    if [ "${p:0:1}" = "!" ]; then
      if printf '%s' "$out" | grep -qE -- "${p:1}"; then motivo="$motivo; não devia conter «${p:1}»"; fi
    elif ! printf '%s' "$out" | grep -qE -- "$p"; then motivo="$motivo; falta «$p»"; fi
  done
  if [ -z "$motivo" ]; then ok confrontar.py "$desc"; else falha confrontar.py "$desc" "$motivo" "$out"; fi
}

# --- campo vazio com comentário (item 2) -------------------------------------
# uso: lib <descrição> <expressão python que deve ser verdadeira>
lib() {
  local out
  if out="$(python3 -B -c 'import sys; sys.path.insert(0, sys.argv[1]); from check_escopo_lib import campo, lista; assert eval(sys.argv[2]), eval(sys.argv[2].split("==")[0])' "$HOOKS" "$2" 2>&1)"; then
    ok check_escopo_lib.py "$1"; else falha check_escopo_lib.py "$1" "asserção falsa" "$(printf '%s' "$out" | tail -1)"; fi
}
# prova: campo vazio comentado é vazio · mata: `valor` devolve o `# …` quando ele é o começo do texto
lib "campo vazio com comentário é vazio"            'campo("ultimo_commit:   # preencher", "ultimo_commit") == ""'
lib "item de lista que é só comentário não é item"  'lista("arquivos:\n  - # a definir\n  - src/a/**", "arquivos") == ["src/a/**"]'
# Guardas da leitura das fichas fechadas (passam hoje).
# prova: o `#` dentro do valor ou das aspas fica · mata: cortar em qualquer `#`
lib "# sem espaço antes é do valor"                 'campo("x: src/c#/y.ts  # nota", "x") == "src/c#/y.ts"'
lib "# entre aspas é do valor"                      'campo("x: \"# titulo\"  # nota", "x") == "# titulo"'
# prova: os formatos das fichas fechadas continuam lidos · mata: `lista` para no comentário da chave ou da coluna 0
lib "comentário na chave e na coluna 0 da lista"    'lista("arquivos:   # globs\n  - a/**  # o serviço\n# nota\n  - b.md\ntestes:\n  - t", "arquivos") == ["a/**", "b.md"]'
lib "lista em linha com comentário"                 'lista("regras: [1, 3]  # ver CLAUDE.md", "regras") == ["1", "3"]'

repo
ficha M-0101 "status: em-execucao" "expectativa_commit: $BASE" "ultimo_commit:   # preenchido no fecho" "arquivos:" "  - src/a/**"
novo src/a/ok.ts; novo src/fora.ts
# prova: comentário em `ultimo_commit:` não fecha a janela · mata: o comentário lido como sha
ARGS=(M-0101); caso "ultimo_commit comentado: o não commitado fora aparece" 1 '✗ src/fora\.ts' 'src/a/ok\.ts'

repo
ficha M-0101 "status: em-execucao" "expectativa_commit: $BASE" "inicio_commit:   # só se outra ficha commitar no meio" "arquivos:" "  - src/a/**"
novo src/a/ok.ts; novo src/fora.ts; commit "a implementação"
# prova: `inicio_commit:` comentado cai no `expectativa_commit` · mata: o comentário ganha do `expectativa_commit`
ARGS=(M-0101); caso "inicio_commit comentado: a janela abre na expectativa" 1 '✗ src/fora\.ts' "desde ${BASE:0:10}"

repo
ficha M-0101 "status: confrontada" "expectativa_commit:   # preencher" "arquivos:" "  - src/a/**"
commit "a expectativa"; novo src/fora.ts; commit "a implementação"
# prova: o caminho do TODO, campo comentado com `--ate` · mata: diff de `# …..sha` falha e vira conjunto vazio
ARGS=(M-0101 --ate "$(git rev-parse HEAD)"); caso "expectativa_commit comentado com --ate: compara o commit" 1 '✗ src/fora\.ts'

repo
ficha M-0101 "status: confrontada" "expectativa_commit:" "arquivos:" "  - src/a/**"
commit "a expectativa"; novo src/a/ok.ts; commit "a implementação"
# prova: sem sha de início, `--ate` segue comparando o último commit (passa hoje) · mata: exigir `desde` com `--ate`
ARGS=(M-0101 --ate "$(git rev-parse HEAD)"); caso "--ate sem início compara o próprio commit → CONFORME" 0 'CONFORME' '✓ src/a/ok\.ts'

# --- janela inválida ou vazia não é CONFORME (item 2) ------------------------
repo
ficha M-0101 "status: confrontada" "expectativa_commit: $BASE" "arquivos:" "  - src/a/**"
novo src/a/ok.ts; commit "a implementação"
# prova: sha que não existe no fim da janela é erro · mata: falha do git engolida como «nada mudou»
ARGS=(M-0101 --ate deadbeef); caso "--ate com referência que não existe → DIVERGE" 1 'referência inválida.*deadbeef' '!CONFORME'

repo
ficha M-0101 "status: em-execucao" "expectativa_commit: $BASE" "arquivos:" "  - src/a/**"
novo src/fora.ts; commit "a implementação, fora do escopo"; novo src/a/ok.ts
# prova: início inválido não reduz a janela ao não commitado · mata: conferir só o `--ate`
ARGS=(M-0101 --desde deadbeef); caso "--desde com referência que não existe → DIVERGE" 1 'referência inválida.*deadbeef' '!CONFORME'

repo
ficha M-0101 "status: confrontada" "expectativa_commit: $BASE" "arquivos:" "  - src/a/**"
# prova: janela vazia não é CONFORME · mata: sem checagem de «nada comparado»
ARGS=(M-0101 --ate "$BASE"); caso "janela sem commit nenhum → DIVERGE" 1 'nenhum arquivo comparado' '!CONFORME'

repo
ficha M-0101 "status: em-execucao" "expectativa_commit: $BASE" "arquivos:" "  - src/a/**"
commit "a expectativa"; echo "nota" >> docs/mudancas/M-0101.md; novo TODO.md
# prova: ficha e TODO.md não são implementação · mata: a checagem é só «conjunto vazio»
ARGS=(M-0101); caso "só a ficha e o TODO.md na janela → DIVERGE" 1 'nenhum arquivo comparado' '!CONFORME'

repo
ficha M-0101 "status: em-execucao" "expectativa_commit: $BASE" "arquivos:" "  - .claude/hooks/x.py"
commit "a expectativa"; novo .claude/hooks/x.py
# prova: ficha de `.claude/**` tem o que comparar (passa hoje) · mata: tirar todo o `SEMPRE` da conta
ARGS=(M-0101); caso "só .claude/** na janela → CONFORME" 0 'CONFORME' '!nenhum arquivo comparado'

# --- glob em artefatos: (item 1) ---------------------------------------------
glob_art() {  # uso: glob_art <arquivo a mudar> <item de artefatos:>…
  local muda="$1"; shift
  repo
  ficha M-0101 "status: em-execucao" "expectativa_commit: $BASE" "arquivos:" "  - docs/artifacts/**" "  - src/a/**" "artefatos:" "${@/#/  - }"
  commit "a expectativa"; novo "$muda" z; ARGS=(M-0101)
}
# prova: glob de artefato casa com o tocado · mata: comparação literal
glob_art docs/artifacts/api.yml 'docs/artifacts/*.yml'; caso "artefato com * tocado → CONFORME" 0 'CONFORME'
glob_art docs/artifacts/api.yml 'docs/**/api.yml';      caso "artefato com ** tocado → CONFORME" 0 'CONFORME'
# Guardas (passam hoje): artefato parado continua ✗.
# prova: glob que não casa fica parado · mata: glob tido como satisfeito sem casar
glob_art src/a/ok.ts 'docs/artifacts/*.yml';            caso "artefato com * parado → ✗" 1 'NÃO mudaram' '✗ docs/artifacts/\*\.yml'
# prova: `*` não atravessa `/` · mata: `fnmatch` no lugar de `glob_para_regex`
glob_art docs/artifacts/sub/x.yml 'docs/artifacts/*.yml'; caso "* não atravessa a pasta → ✗" 1 '✗ docs/artifacts/\*\.yml'
# prova: cada item é julgado sozinho · mata: um glob satisfeito basta para a lista inteira
glob_art docs/artifacts/api.yml 'docs/artifacts/*.yml' 'docs/outro.yml'; caso "um tocado não salva o outro parado" 1 '✗ docs/outro\.yml'
# prova: glob em artefatos: não amplia o escopo · mata: os globs de artefatos somados aos de arquivos:
repo
ficha M-0101 "status: em-execucao" "expectativa_commit: $BASE" "arquivos:" "  - src/a/**" "artefatos:" "  - docs/artifacts/*"
commit "a expectativa"; novo docs/artifacts/api.yml z; novo src/a/ok.ts
ARGS=(M-0101); caso "artefato com glob não entra no escopo" 1 'FORA do escopo' '✗ docs/artifacts/api\.yml'

# --- o que é de outra ficha aberta (item 3) ----------------------------------
vizinhas() {  # M-0101 em execução, com src/a/ok.ts por commitar
  repo
  ficha M-0101 "status: em-execucao" "expectativa_commit: $BASE" "arquivos:" "  - src/a/**"
  commit "a expectativa da M-0101"; ARGS=(M-0101)
}
# prova: os testes da ficha seguinte, já commitados, saem do FORA e aparecem com o dono · mata: sem desconto; desconto calado
vizinhas; ficha M-0102 "status: expectativa" "testes:" "  - tests/b.spec.ts  # o da seguinte"; novo tests/b.spec.ts; commit "a expectativa da M-0102"; novo src/a/ok.ts
caso "teste de ficha em expectativa é descontado" 0 'CONFORME' '~ tests/b\.spec\.ts .*M-0102' '!✗ tests/b\.spec\.ts'

# prova: confrontada e em-execucao também são abertas; vale o caminho exato de arquivos: · mata: só `expectativa`; só `testes:`
vizinhas; ficha M-0102 "status: confrontada" "testes:" "  - tests/b.spec.ts"; ficha M-0103 "status: em-execucao" "arquivos:" "  - src/b/exato.ts"
novo tests/b.spec.ts; novo src/b/exato.ts; commit "as vizinhas"; novo src/a/ok.ts
caso "confrontada e em-execucao descontam, cada uma com o seu id" 0 'CONFORME' '~ tests/b\.spec\.ts .*M-0102' '~ src/b/exato\.ts .*M-0103'

# prova: o desconto não esconde o que ninguém declarou · mata: com ficha aberta vizinha, nada mais é FORA
vizinhas; ficha M-0102 "status: expectativa" "testes:" "  - tests/b.spec.ts"; novo tests/b.spec.ts; novo src/fora.ts; novo src/a/ok.ts
caso "o arquivo de ninguém continua ✗ ao lado do descontado" 1 '✗ src/fora\.ts' '~ tests/b\.spec\.ts .*M-0102' '!~ src/fora\.ts'

# Guardas (passam hoje): o que NÃO desconta.
# prova: glob de outra ficha não desconta · mata: casar os `arquivos:` alheios com glob_para_regex
vizinhas; ficha M-0102 "status: em-execucao" "arquivos:" "  - src/b/**" "  - src/c/"; novo src/b/outro.ts; novo src/c/outro.ts; novo src/a/ok.ts
caso "glob de outra ficha aberta não desconta" 1 '✗ src/b/outro\.ts' '✗ src/c/outro\.ts' '!~ src/'
# prova: ficha fechada ou sem status não desconta · mata: descontar de toda ficha; «aberta» = «não fechada»
vizinhas; ficha M-0102 "status: fechada" "testes:" "  - tests/b.spec.ts"; ficha M-0103 "testes:" "  - tests/c.spec.ts"; novo tests/b.spec.ts; novo tests/c.spec.ts; novo src/a/ok.ts
caso "ficha fechada ou sem status não desconta" 1 '✗ tests/b\.spec\.ts' '✗ tests/c\.spec\.ts'
# prova: artefatos: de outra ficha não desconta · mata: desconto por testes+arquivos+artefatos
vizinhas; ficha M-0102 "status: expectativa" "artefatos:" "  - docs/artifacts/api.yml"; novo docs/artifacts/api.yml z; novo src/a/ok.ts
caso "artefato de outra ficha não desconta" 1 '✗ docs/artifacts/api\.yml'
# prova: se tudo na janela é das outras, desta não se comparou nada · mata: o descontado conta como comparado
vizinhas; ficha M-0102 "status: expectativa" "testes:" "  - tests/b.spec.ts"; novo tests/b.spec.ts
caso "só o que é de outra ficha na janela → DIVERGE" 1 'nenhum arquivo comparado' '~ tests/b\.spec\.ts .*M-0102' '!CONFORME'

# --- hook de escopo na janela do confronto (item 4) e o `cd` expandido --------
H="$(mktemp -d "$TMP/h.XXXXXX")"; mkdir -p "$H/docs/mudancas"
cat > "$H/docs/mudancas/M-0101.md" <<'M'
---
id: M-0101
status: em-execucao
arquivos:
  - src/a/**
testes:
  - tests/a.spec.ts
---
M
hook() {  # uso: hook <block|allow> <descrição> <ferramenta> <caminho|comando> [texto que o recado deve ter]
  local out st got=allow
  out="$(python3 -c 'import json,sys; t,v=sys.argv[2],sys.argv[3]; print(json.dumps({"tool_name":t,"cwd":sys.argv[1],"tool_input":{"command":v} if t=="Bash" else {"file_path":v,"content":"x"}}))' "$H" "$3" "$4" | CLAUDE_PROJECT_DIR="$H" python3 "$HOOKS/check-escopo-da-mudanca.py" 2>&1)"; st=$?
  [ $st -eq 2 ] && got=block
  if [ "$got" = "$1" ] && { [ -z "${5:-}" ] || printf '%s' "$out" | grep -qF -- "$5"; }; then ok check-escopo-da-mudanca.py "$2"
  else falha check-escopo-da-mudanca.py "$2" "esperado $1${5:+ com «$5»}, obtido $got" "$out"; fi
}
CLONE=/tmp/claude-1000/p/s/scratchpad/clone
# Guardas (passam hoje). prova: em execução, ninguém mexe no teste da ficha na árvore · mata: exceção para `testes:`
hook block "teste da ficha em execução é recusado (Edit)" Edit "$H/tests/a.spec.ts"
hook block "teste da ficha em execução é recusado (sed -i)" Bash "sed -i 's/a/b/' tests/a.spec.ts"
# prova: a licença de confronto cabe no clone do scratchpad · mata: scratchpad só para `.md`, ou só fora de `tests/`
hook allow "o mesmo teste, no clone do scratchpad (Write)" Write "$CLONE/tests/a.spec.ts"
hook allow "sed -i relativo depois de cd literal para o clone" Bash "cd $CLONE && sed -i 's/a/b/' tests/a.spec.ts"
# prova: `cd` expandido continua recusado, e o recado ensina a saída (M-0015) · mata: recado sem a dica; liberar o alvo
hook block "cd \$CLONE e sed relativo: recusado, pedindo caminho absoluto" Bash "cd \$CLONE && sed -i 's/a/b/' tests/a.spec.ts" "caminho absoluto"

echo ""; echo "  $PASS ok, $FAIL falha(s)"; echo ""; [ $FAIL -eq 0 ]
