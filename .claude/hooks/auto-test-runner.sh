#!/usr/bin/env bash
# BLOQUEIA edição que quebra teste relacionado (teste não se apaga nem se altera para fazer o
# build passar). AVISA quando o arquivo editado não tem teste nenhum.
#
# Roda em PostToolUse: o arquivo já foi escrito; o que este hook faz é não deixar a sessão
# seguir em frente com um teste vermelho atrás dela.
#
# Só a suíte de UNIDADE (`*Test`, surefire, sem contêiner), pela porta do Taskfile:
# `task test:filtro -- <Classe>`. Os `*IT` e `*E2E` precisam de Docker e levam minutos — esses
# ficam para `task test:it` e `task test:e2e`, na conversa principal. O teste relacionado a
# `backend/src/main/**/X.java` é o `XTest` (convenção de nome do surefire).
# O ramo `frontend/src/*` (`task test:web:filtro`) entra quando o alvo existir (fim da Fase 1).
#
# Por que AVISA e não BLOQUEIA no caso "sem teste": bloquear obrigaria a escrever teste antes
# de um fix de uma linha, e hook que bloqueia demais é hook que alguém desliga. O ratchet é
# automático: no dia em que o arquivo ganha o primeiro teste, o `exit 2` passa a valer.

set -uo pipefail

ROOT="${CLAUDE_PROJECT_DIR:-$(pwd)}"
PAYLOAD="$(cat)"

FILE="$(printf '%s' "$PAYLOAD" | python3 -c \
  'import json,sys; print((json.load(sys.stdin).get("tool_input") or {}).get("file_path",""))' \
  2>/dev/null)"

[ -n "$FILE" ] || exit 0
case "$FILE" in
  *.java) ;;
  *) exit 0 ;;
esac

REL="${FILE#"$ROOT/"}"
NOME="$(basename "$REL" .java)"
# AJUSTE feito na M-0001: o layout deste repositório — a pasta de código e a classe de teste que a cobre.
case "$REL" in
  backend/src/test/*IT.java|backend/src/test/*E2E.java) exit 0 ;;
  backend/src/test/*Test.java) CLASSE="$NOME" ;;
  backend/src/main/*) CLASSE="${NOME}Test" ;;
  *) exit 0 ;;
esac
SUITE="task test"

# O Java 21 do SDKMAN fica em ~/.local/bin: o .bashrc não roda em shell não interativo.
export PATH="$HOME/.local/bin:$PATH"
command -v task >/dev/null 2>&1 || exit 0

if [ -z "$(find "$ROOT/backend/src/test" -name "$CLASSE.java" -print -quit 2>/dev/null)" ]; then
  {
    echo "[auto-test-runner] aviso — nenhum teste cobre $REL (não existe $CLASSE.java)."
    echo "  A edição seguiu, mas este arquivo não tem rede de segurança. Código novo nasce com"
    echo "  teste, escrito vermelho pelo qa-tester na ficha (/expectativa)."
  } >&2
  exit 0
fi

OUTPUT="$(cd "$ROOT" && task test:filtro -- "$CLASSE" 2>&1)"
STATUS=$?

if [ $STATUS -ne 0 ]; then
  # Só as linhas que dizem O QUE falhou (o FAIL, o erro) e o resumo, cada uma cortada: a saída inteira já
  # trouxe um `.js` minificado de 180 kB para a conversa (medido na frota).
  RESUMO="$(printf '%s\n' "$OUTPUT" \
    | grep -E '(^|[[:space:]])(FAIL|×|✗)[[:space:]]|\[ERROR\]|AssertionError|Error:|Tests run:|BUILD FAILURE' \
    | cut -c1-240 | head -n 30)"
  [ -n "$RESUMO" ] || RESUMO="$(printf '%s\n' "$OUTPUT" | tail -n 15 | cut -c1-240)"
  # Com ficha em execução, o vermelho pode ser o do incremento seguinte, escrito antes do código (passo 1 do loop no CLAUDE.md).
  FICHA="$(cd "$ROOT" && python3 - "$(dirname "${BASH_SOURCE[0]}")" <<'PY' 2>/dev/null
import os, sys
sys.path.insert(0, sys.argv[1])
import check_escopo_lib as lib
pasta = "docs/mudancas"
for nome in sorted(os.listdir(pasta)) if os.path.isdir(pasta) else []:
    if nome.endswith(".md") and nome not in ("README.md", "TEMPLATE.md"):
        fm = lib.frontmatter(open(os.path.join(pasta, nome), encoding="utf-8").read())
        if lib.campo(fm, "status") == "em-execucao":
            print(lib.campo(fm, "id") or nome)
PY
)"
  {
    echo ""
    echo "[auto-test-runner] BLOQUEADO — teste relacionado quebrou após editar $REL"
    echo ""
    printf '%s\n' "$RESUMO"
    echo ""
    if [ -n "$FICHA" ]; then
      echo "Há ficha em execução ($(printf '%s' "$FICHA" | paste -sd, -)). Se o vermelho é o de um teste da expectativa"
      echo "  que o incremento seguinte da ficha torna verde, ele é esperado: siga o plano. Se é de um teste que"
      echo "  já estava verde, é regressão, e vale o que está abaixo."
      echo ""
    fi
    echo "Como corrigir:"
    echo "  Corrija o código até o teste passar. Teste não se apaga para fazer build passar."
    echo "  Se o teste virou obsoleto de verdade, o commit explica por quê."
    echo "  A saída inteira: task test:filtro -- $CLASSE"
    echo "  Rode a suíte inteira com: $SUITE   (e o e2e com: task test:e2e)"
    echo ""
  } >&2
  exit 2
fi

exit 0
