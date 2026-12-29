#!/usr/bin/env bash
# Prova (M-0017): os comandos do «Cadastro e login em 5 minutos» do README funcionam como estão escritos. Executa os
# blocos `bash` da seção que chamam `curl`, numa pasta vazia, contra o compose já de pé (o `task up` do roteiro é o
# bloco sem curl). Roda no fim do tests/smoke/smoke.sh (`task smoke`); DOCS_RAIZ como no security-secoes.sh.
# Mata: rota, verbo, campo, cabeçalho ou extração do token errados no roteiro; bloco que só funciona com estado de fora;
#       e-mail fixo (a 2ª execução dá 409).
set -uo pipefail
export LC_ALL=C
cd "$(dirname "$0")/../.."
readme="$(cd "${DOCS_RAIZ:-.}" && pwd)/README.md"

passos="$(awk '
  /^## / && !cerca { dentro = ($0 == "## Cadastro e login em 5 minutos"); next }
  /^```/ { if (cerca) { if (bloco ~ /curl /) printf "%s", bloco; cerca = 0 } else if (dentro && /^```(bash|sh|shell)[ \t]*$/) { cerca = 1; bloco = "" }; next }
  cerca { bloco = bloco $0 "\n" }
' "$readme")"
[ -n "$passos" ] || { echo "FALHA: README.md sem bloco bash com curl em '## Cadastro e login em 5 minutos'"; exit 1; }

# duas execuções: a segunda pega o e-mail fixo. Gasta 2 dos 10 cadastros por hora do IP.
pasta="$(mktemp -d)"
for vez in 1 2; do
  saida="$(cd "$pasta" && timeout 60 bash -euo pipefail -c "$passos")" \
    || { echo "FALHA: o roteiro do README parou num comando (execução $vez)"; exit 1; }
  # o último passo é o GET /users/me: o perfil na saída prova que o token saiu do login e foi aceito
  grep -Eq '"email" *: *"[^"]+@' <<< "$saida" && grep -q '"roles"' <<< "$saida" \
    || { echo "FALHA: o roteiro não termina mostrando o perfil de /api/v1/users/me (execução $vez)"; exit 1; }
done
echo "roteiro do README: cadastro, login e perfil funcionaram duas vezes"
