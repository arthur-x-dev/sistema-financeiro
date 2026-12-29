#!/usr/bin/env bash
# Testa os hooks contra amostras positivas (deve bloquear) e negativas (deve passar).
#
# Hook nunca validado e hook em que voce confia sem motivo. Rode isto antes de confiar neles,
# e de novo toda vez que mexer em regex de hook OU em `config.json`.
#
#   bash .claude/hooks/tests/run.sh   (ou: task hooks:test)
#
# A suite NAO le o `config.json` do projeto: ela monta as proprias configuracoes num diretorio
# temporario e aponta `CLAUDE_HOOKS_CONFIG` para elas. Assim ela testa o MECANISMO (inclusive o
# liga/desliga da fronteira e os comandos extras vindos de config), e continua verde depois que
# voce adapta o projeto.

set -uo pipefail

HOOKS="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export CLAUDE_PROJECT_DIR="${CLAUDE_PROJECT_DIR:-$(cd "$HOOKS/../.." && pwd)}"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

PASS=0
FAIL=0

# --- configuracoes de fixture ------------------------------------------------
python3 - "$TMP" <<'PY'
import json, os, sys

tmp = sys.argv[1]

ativa = {
    "nome": "SuiteDeHooks",
    "dono": "quem decide publicar",
    "fronteira": {
        "ativa": True,
        "titulo": "chamada ao servico externo fora do BFF",
        "alvos": "['\"`]\\s*(?:https?://[^'\"`]*)?/(auth|users)\\b",
        "chamadas": "\\$fetch\\s*\\(|\\bfetch\\s*\\(|useFetch\\s*\\(",
        "camada_servidor": ["server/"],
        "extensoes": [".ts", ".vue"],
        "janela": 3,
        "como_corrigir": "Crie a rota no BFF.",
    },
    "segredos": {"storage_do_browser": True, "sem_literal_em_lugar_nenhum": ["CHAVE_MESTRA_DA_SUITE"]},
    "caminhos_sinteticos": ["test/", "tests/", ".claude/hooks/tests/", "../"],
    "docs": {"idioma": "pt-BR"},
    "comandos_bloqueados": [
        {"padrao": "\\b(mongosh|mongodump)\\b", "motivo": "este projeto nao fala com banco"}
    ],
    "inbox": {"dir": "docs/inbox", "artefatos": "docs/artifacts"},
}

inerte = {
    "nome": "SuiteDeHooks",
    "fronteira": {"ativa": False},
    "segredos": {"storage_do_browser": False},
    "docs": {"idioma": "en"},
    "comandos_bloqueados": [],
}

# A `ativa` nao tem `push`: com ela o guard fica no modo antigo (nenhum push). Esta e a forma do
# config.json do projeto, que libera push fora da `main` (desenho 0004 do claude-orchestrator).
push_liberado = dict(ativa, push={"protegidos": ["main"]})

for nome, dados in (("config-ativa.json", ativa), ("config-inerte.json", inerte),
                    ("config-push.json", push_liberado)):
    with open(os.path.join(tmp, nome), "w", encoding="utf-8") as fh:
        json.dump(dados, fh, ensure_ascii=False, indent=2)
PY

ATIVA="$TMP/config-ativa.json"
INERTE="$TMP/config-inerte.json"
PUSH="$TMP/config-push.json"
export CLAUDE_HOOKS_CONFIG="$ATIVA"

# --- helpers -----------------------------------------------------------------

# uso: expect <esperado:block|allow> <hook> <descricao> <json-payload>
expect() {
  local want="$1" hook="$2" desc="$3" payload="$4"
  local out status
  out="$(printf '%s' "$payload" | python3 "$HOOKS/$hook" 2>&1)"
  status=$?
  local got="allow"
  [ $status -eq 2 ] && got="block"

  if [ "$got" = "$want" ]; then
    PASS=$((PASS + 1))
    printf '  ok    %-28s %s\n' "$hook" "$desc"
  else
    FAIL=$((FAIL + 1))
    printf '  FALHA %-28s %s (esperado %s, obtido %s)\n' "$hook" "$desc" "$want" "$got"
    printf '%s\n' "$out" | sed 's/^/          /'
  fi
}

# Hook que AVISA passa (exit 0) mas precisa ter falado — senao "virou aviso" e so "foi desligado".
expect_warn() {
  local hook="$1" desc="$2" needle="$3" payload="$4"
  local out status
  out="$(printf '%s' "$payload" | python3 "$HOOKS/$hook" 2>&1)"
  status=$?

  if [ $status -eq 0 ] && printf '%s' "$out" | grep -qF "$needle"; then
    PASS=$((PASS + 1))
    printf '  ok    %-28s %s\n' "$hook" "$desc"
  else
    FAIL=$((FAIL + 1))
    printf '  FALHA %-28s %s (esperado exit 0 com "%s", exit %s)\n' "$hook" "$desc" "$needle" "$status"
    printf '%s\n' "$out" | sed 's/^/          /'
  fi
}

write() {
  python3 -c '
import json, sys
print(json.dumps({
  "hook_event_name": "PreToolUse",
  "tool_name": "Write",
  "cwd": sys.argv[1],
  "tool_input": {"file_path": sys.argv[1] + "/" + sys.argv[2], "content": sys.argv[3]},
}))' "$CLAUDE_PROJECT_DIR" "$1" "$2"
}

bash_cmd() {
  python3 -c '
import json, sys
print(json.dumps({
  "hook_event_name": "PreToolUse",
  "tool_name": "Bash",
  "tool_input": {"command": sys.argv[1]},
}))' "$1"
}

# Roda um caso com OUTRA configuracao. Nao use o prefixo `VAR=x funcao`: para funcao de shell o
# bash nao garante que a variavel volte ao valor anterior, e um teste vazaria no seguinte.
com_config() {
  local cfg="$1"
  shift
  local anterior="${CLAUDE_HOOKS_CONFIG:-}"
  export CLAUDE_HOOKS_CONFIG="$cfg"
  "$@"
  local rc=$?
  export CLAUDE_HOOKS_CONFIG="$anterior"
  return $rc
}

# Valores com forma de segredo sao MONTADOS em tempo de execucao, nunca escritos literalmente
# aqui: assim este arquivo atravessa os hooks do repositorio que hospeda o template sem virar
# falso positivo, e os testes continuam vendo o literal de verdade.
Q="'"
VALOR_FALSO="k9x2mQ7pL4nR8sT1vW3z"
LS="localStorage"

echo ""
echo "Hooks — amostras positivas e negativas"
echo ""

# --- check-boundary (fronteira ATIVA) ----------------------------------------
expect block check-boundary.py "fetch ao servico externo em componente" \
  "$(write app/pages/login.vue "const r = await \$fetch('http://localhost:3000/auth/login', { method: 'POST' })")"
expect block check-boundary.py "useFetch a /users em composable" \
  "$(write app/composables/useUsuarios.ts "return useFetch('/users/' + id + '/grants')")"
expect allow check-boundary.py "camada de servidor pode falar com o externo" \
  "$(write server/api/sessao/login.post.ts "const r = await \$fetch(base + '/auth/login', { method: 'POST' })")"
expect allow check-boundary.py "componente falando com o proprio BFF" \
  "$(write app/pages/login.vue "const r = await \$fetch('/api/sessao/login', { method: 'POST', body })")"
expect allow check-boundary.py "exempt declarado" \
  "$(write app/plugins/health.client.ts "// fronteira-exempt: healthcheck publico sem dado
await fetch('/auth/health')")"
expect allow check-boundary.py "arquivo de teste ignorado" \
  "$(write tests/login.spec.ts "await fetch('/auth/login')")"
expect allow check-boundary.py "extensao fora da lista ignorada" \
  "$(write app/legado.php "fetch('/auth/login')")"

# O liga/desliga precisa ser testado: fronteira desligada tem que ficar INERTE, nao "quase".
com_config "$INERTE" \
  expect allow check-boundary.py "fronteira desligada nao acusa nada" \
  "$(write app/pages/login.vue "const r = await \$fetch('http://localhost:3000/auth/login')")"

# --- check-secrets -----------------------------------------------------------
expect block check-secrets.py "segredo literal" \
  "$(write server/config.ts "const API_KEY = ${Q}${VALOR_FALSO}${Q};")"
expect allow check-secrets.py "segredo via variavel de ambiente" \
  "$(write server/config.ts "const chave = process.env.API_KEY;")"
expect allow check-secrets.py "placeholder em pt-BR e inerte" \
  "$(write server/config.ts "process.env.API_KEY = ${Q}segredo-de-teste-descartavel${Q};")"
expect allow check-secrets.py "caminho sintetico (teste) nao e acusado" \
  "$(write tests/setup.ts "const API_KEY = ${Q}${VALOR_FALSO}${Q};")"
expect block check-secrets.py "token em localStorage" \
  "$(write app/composables/useSessao.ts "${LS}.setItem(${Q}accessToken${Q}, token)")"
expect allow check-secrets.py "localStorage sem token (preferencia de UI)" \
  "$(write app/composables/useTema.ts "${LS}.setItem(${Q}tema${Q}, ${Q}escuro${Q})")"
expect allow check-secrets.py "doc cita exemplo em prosa" \
  "$(write docs/guia.md "Ex.: const API_KEY = ${Q}${VALOR_FALSO}${Q}; e bloqueado.")"
com_config "$INERTE" \
  expect allow check-secrets.py "projeto sem browser nao checa storage" \
  "$(write server/sessao.ts "${LS}.setItem(${Q}accessToken${Q}, token)")"

# --- check-secrets: M-0026 ---------------------------------------------------
# 1a) chave entre aspas e valor sem aspas em YAML/properties; 1b) só libera o prefixo da .gitleaks.toml.
# Nome da chave e valor são montados aqui: nenhum par aparece por extenso neste arquivo.
KP="pass""word"
KS="se""nha"
SEM_PREFIXO="uma-${KS}-longa-123"
COM_PREFIXO="exemplo-${KS}-longa-123"
BS='\'
EQ="${BS}\""   # aspas escapada, como dentro de uma String Java
J=backend/src/main/java/com/fintrack/x/Exemplo.java

expect block check-secrets.py "1a: chave entre aspas em .json" \
  "$(write docs/exemplos/pedido.json "{\"${KP}\": \"${SEM_PREFIXO}\"}")"
expect block check-secrets.py "1a: JSON em text block Java, no meio da linha" \
  "$(write $J "{\"email\": \"ana@exemplo.com\", \"${KP}\": \"${SEM_PREFIXO}\", \"displayName\": \"Ana\",")"
expect block check-secrets.py "1a: JSON escapado em String Java" \
  "$(write $J "String corpo = \"{${EQ}${KP}${EQ}: ${EQ}${SEM_PREFIXO}${EQ}}\";")"
expect block check-secrets.py "1a: chave entre aspas simples em objeto TS" \
  "$(write frontend/src/exemplo.ts "const corpo = { ${Q}${KS}${Q}: ${Q}${VALOR_FALSO}${Q} };")"
expect block check-secrets.py "1a: YAML sem aspas (o api.yml do PR #8)" \
  "$(write docs/artifacts/api.yml "                  ${KP}: ${SEM_PREFIXO}")"
expect block check-secrets.py "1a: YAML sem aspas, outro nome e .yaml" \
  "$(write config/app.yaml "  client_secret: ${VALOR_FALSO}")"
expect block check-secrets.py "1a: .properties sem aspas" \
  "$(write backend/src/main/resources/application.properties "spring.datasource.${KP}=${VALOR_FALSO}")"
expect block check-secrets.py "1a: lista de ambiente do compose, sem aspas" \
  "$(write docker-compose.yml "      - DB_${KP^^}=${VALOR_FALSO}")"

expect allow check-secrets.py "1a: chave entre aspas, valor do ambiente" \
  "$(write docs/exemplos/pedido.json "{\"${KP}\": \"\${SENHA_DO_AMBIENTE}\"}")"
expect allow check-secrets.py "1a: chave entre aspas, valor vazio" \
  "$(write docs/exemplos/pedido.json "{\"${KP}\": \"\"}")"
expect allow check-secrets.py "1a: JSON escapado com prefixo liberado" \
  "$(write $J "String corpo = \"{${EQ}${KP}${EQ}: ${EQ}${COM_PREFIXO}${EQ}}\";")"
expect allow check-secrets.py "1a: chave entre aspas, valor é identificador" \
  "$(write frontend/src/exemplo.ts "enviar({ \"${KP}\": senhaDigitada });")"
expect allow check-secrets.py "1a: ternário de tipo de campo não é par chave-valor" \
  "$(write frontend/src/Campo.tsx "<input type={visivel ? \"text\" : \"${KP}\"} /><input type={oculto ? \"${KP}\" : \"text\"} />")"
expect allow check-secrets.py "1a: tipo em TypeScript" \
  "$(write frontend/src/exemplo.ts "type Credencial = { ${KP}: string };")"
expect allow check-secrets.py "1a: atribuição de identificador em Java" \
  "$(write $J "this.${KP} = senhaDigitada;")"
expect allow check-secrets.py "1a: YAML com variável de ambiente" \
  "$(write backend/src/main/resources/application.yml "    ${KP}: \${SPRING_X:}")"
expect allow check-secrets.py "1a: YAML com substituição de comando no Taskfile" \
  "$(write Taskfile.yml "            echo \"REDIS_${KP^^}=\$(sorteio)\"")"
expect allow check-secrets.py "1a: YAML, chave sem valor na linha" \
  "$(write docs/artifacts/api.yml "        ${KP}:
          type: string
          format: ${KP}")"
expect allow check-secrets.py "1a: YAML, mapa em linha" \
  "$(write docs/artifacts/schema.yml "      ${KP}_hash: {tipo: text, nulo: false}")"
expect allow check-secrets.py "1a: YAML, nome de tipo" \
  "$(write docs/artifacts/schema.yml "      ${KP}: string")"
expect allow check-secrets.py "1a: YAML sem aspas com prefixo liberado" \
  "$(write docs/artifacts/api.yml "                  ${KP}: ${COM_PREFIXO}")"
# Frase com espaço e sem aspas é prosa (mensagem de bundle), não literal.
expect allow check-secrets.py "1a: .properties, frase sem aspas é prosa" \
  "$(write backend/src/main/resources/messages.properties "openapi.cadastro.${KP}=${KS^} de 12 a 128 caracteres, sem regra de composição.")"

# pós-confronto 1: chave entre aspas com `-`/`.`, exclusão só do ternário, `{noop}` não é mapa, comentário em YAML.
expect block check-secrets.py "1a: chave entre aspas com hífen no nome" \
  "$(write docs/exemplos/pedido.json "{\"db-${KP}\": \"${SEM_PREFIXO}\"}")"
expect block check-secrets.py "1a: chave entre aspas com ponto no nome" \
  "$(write docs/exemplos/pedido.json "{\"spring.datasource.${KP}\": \"${SEM_PREFIXO}\"}")"
expect block check-secrets.py "1a: chave entre aspas em item de lista YAML, valor sem aspas" \
  "$(write config/app.yaml "      - \"${KP}\": ${SEM_PREFIXO}")"
expect block check-secrets.py "1a: fragmento JSON que começa na aspa da String Java" \
  "$(write $J "String s = \"${EQ}${KP}${EQ}: ${EQ}${SEM_PREFIXO}${EQ}\";")"
expect block check-secrets.py "1a: YAML, {noop} no valor não é mapa em linha" \
  "$(write config/app.yaml "  ${KP}: {noop}${VALOR_FALSO}")"
expect allow check-secrets.py "1a: YAML, mapa em linha sem espaço" \
  "$(write docs/artifacts/schema.yml "      ${KP}_hash: {tipo:text}")"
# M-0039 (causa `E` da M-0026): a lista em linha SEM espaço só passa pelo ramo `\[.*\]` (com espaço, a regra da prosa a pula).
# prova: lista em linha do YAML não é literal · mata: `SEM_ASPAS_ESTRUTURA` sem o ramo `\[.*\]`
expect allow check-secrets.py "M-0039: YAML, lista em linha sem espaço" \
  "$(write docs/artifacts/schema.yml "      ${KP}_campos: [hash,sal]")"
# prova: só a lista inteira é estrutura · mata: ramo afrouxado para `\[.*` (qualquer valor que comece com `[`)
expect block check-secrets.py "M-0039: YAML, valor que só começa com colchete" \
  "$(write config/app.yaml "  ${KP}: [hash]-${VALOR_FALSO}")"
expect block check-secrets.py "1a: YAML sem aspas seguido de comentário" \
  "$(write config/app.yaml "  ${KP}: ${SEM_PREFIXO}  # comentário")"
expect allow check-secrets.py "1a: YAML com prefixo liberado seguido de comentário" \
  "$(write config/app.yaml "  ${KP}: ${COM_PREFIXO}  # nota de algo")"

for p in "$KP" secret "$KS" example placeholder todo demo descartavel qualquer isto-nao nao-e change-me your xxx; do
  expect block check-secrets.py "1b: prefixo ${p} fora da .gitleaks.toml" \
    "$(write server/config.ts "const API_KEY = ${Q}${p}-${VALOR_FALSO}${Q};")"
done
expect block check-secrets.py "1b: a mesma lista vale no YAML sem aspas" \
  "$(write docs/artifacts/api.yml "  ${KP}: ${KS}-${VALOR_FALSO}")"

for p in test fake dummy exemplo segredo TEST Exemplo; do
  expect allow check-secrets.py "1b: prefixo ${p} liberado" \
    "$(write server/config.ts "const API_KEY = ${Q}${p}-${VALOR_FALSO}${Q};")"
done
for v in '${CHAVE}' 'process.env.CHAVE' 'import.meta.env.CHAVE' 'os.environ[CHAVE]' 'useRuntimeConfig().chave' '<sua-chave>'; do
  expect allow check-secrets.py "1b: forma dinâmica ${v}" \
    "$(write server/config.ts "const API_KEY = \"${v}\";")"
done

# --- check-secrets: `sem_literal_em_lugar_nenhum` (o mecanismo; a lista deste projeto vem depois) ---
# Vale em TODO arquivo, inclusive nesta suite: o nome da variavel e o valor sao montados aqui, nunca
# escritos juntos por extenso, senao o proprio hook recusaria este arquivo.
CM="CHAVE_MESTRA_DA_SUITE"
B64="Zm9vYmFyYmF6cXV4MTIzNDU2Nzg5MGFiY2RlZmdoaWprbG1u"
expect block check-secrets.py "chave-mestra literal num e2e (teste nao isenta)" \
  "$(write apps/api/test/qualquer.e2e-spec.ts "process.env.${CM}_V1 = ${Q}test-chave-mestra-de-desenvolvimento-0123456789${Q}")"
expect block check-secrets.py "chave-mestra literal num spec, mesmo curta" \
  "$(write apps/api/src/dominio/cofre/cifra.spec.ts "const env = { ${CM}_V2: ${Q}x${Q}.repeat(48) }")"
expect block check-secrets.py "chave-mestra em comentario do .env.example" \
  "$(write apps/api/.env.example "# ${CM}_V1=${B64}")"
expect block check-secrets.py "chave-mestra literal no compose" \
  "$(write docker-compose.yml "      ${CM}_V1: \"abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG\"")"
expect block check-secrets.py "chave-mestra no valor padrao do compose" \
  "$(write docker-compose.yml "      ${CM}_V1: \${${CM}_V1:-${B64}}")"
expect block check-secrets.py "chave-mestra num trecho de codigo do .md" \
  "$(write docs/runbooks/qualquer.md "Exemplo: \`${CM}_V1=${B64}\`")"
expect allow check-secrets.py "chave-mestra vazia no .env.example" \
  "$(write apps/api/.env.example "${CM}_V1=")"
expect allow check-secrets.py "chave-mestra vinda do ambiente no compose" \
  "$(write docker-compose.yml "      ${CM}_V1: \${${CM}_V1:-}")"
expect allow check-secrets.py "chave-mestra efemera no runner do e2e" \
  "$(write apps/api/vitest.config.e2e.ts "      ${CM}_V1: randomBytes(48).toString(${Q}base64url${Q})")"
expect allow check-secrets.py "chave-mestra gerada pelo shell no Taskfile" \
  "$(write Taskfile.yml "      - echo \"${CM}_V1=\$(python3 -c ${Q}import secrets; print(secrets.token_urlsafe(48))${Q})\" >> .env")"
expect allow check-secrets.py "chave-mestra por identificador no spec" \
  "$(write apps/api/src/dominio/cofre/cifra.spec.ts "carregarChavesMestras({ ${CM}_V1: V1, ${CM}_V2: curta })")"
expect allow check-secrets.py "identificador de 16+ letras e codigo" \
  "$(write apps/api/src/dominio/cofre/cifra.spec.ts "const env = { ${CM}_V1: chaveMestraDoRunner }")"
expect allow check-secrets.py "no .md a crase fecha o trecho, nao abre valor" \
  "$(write docs/runbooks/qualquer.md "O \`.env.example\` ganha \`${CM}_V1=\` vazia, gerada por \`task cofre:chave-local\`.")"
com_config "$INERTE" \
  expect allow check-secrets.py "sem a lista no config, a regra nao existe" \
  "$(write apps/api/test/qualquer.e2e-spec.ts "process.env.${CM}_V1 = ${Q}test-chave-mestra-de-desenvolvimento-0123456789${Q}")"

# --- guard-dangerous-commands ------------------------------------------------
expect block guard-dangerous-commands.py "git push" "$(bash_cmd 'git push origin main')"
expect block guard-dangerous-commands.py "deploy" "$(bash_cmd 'vercel --prod')"
expect block guard-dangerous-commands.py "publicacao de pacote" "$(bash_cmd 'npm publish --access public')"
expect allow guard-dangerous-commands.py "task dev" "$(bash_cmd 'task dev')"
expect allow guard-dangerous-commands.py "git status" "$(bash_cmd 'git status --short')"

# Opcao GLOBAL do git antes do subcomando — regressao real: `git -C /caminho push` escapava de
# `\bgit\s+push\b`. Nao apague estes casos.
expect block guard-dangerous-commands.py "push com -C" \
  "$(bash_cmd 'git -C /tmp/x push origin main')"
expect block guard-dangerous-commands.py "reset --hard com -C" \
  "$(bash_cmd 'git -C /tmp/x reset --hard HEAD~1')"
expect allow guard-dangerous-commands.py "status com -C (leitura)" \
  "$(bash_cmd 'git -C /tmp/x status --short')"

# Regra vinda do config.json — o caminho pelo qual um projeto adiciona o que E irreversivel NELE.
expect block guard-dangerous-commands.py "comando extra do config" \
  "$(bash_cmd 'mongosh --uri mongodb://localhost:27017/app')"
com_config "$INERTE" \
  expect allow guard-dangerous-commands.py "sem regra extra no config, passa" \
  "$(bash_cmd 'mongosh --uri mongodb://localhost:27017/app')"

# Push julgado pelo DESTINO (desenho 0004 do claude-orchestrator). Sem `push.protegidos` no config,
# o modo antigo: nem o stage passa. Com ele, push fora da `main` passa, inclusive embrulhado — o guard
# le o `bash -c` como o shell leria — e a `main` continua recusada por qualquer caminho.
expect block guard-dangerous-commands.py "sem push.protegidos, nem o stage" \
  "$(bash_cmd 'git push origin stage')"
com_config "$PUSH" \
  expect allow guard-dangerous-commands.py "push para o stage, por extenso" \
  "$(bash_cmd 'git push origin stage')"
com_config "$PUSH" \
  expect allow guard-dangerous-commands.py "push embrulhado, julgado pelo destino" \
  "$(bash_cmd 'bash -c "git push origin stage"')"
com_config "$PUSH" \
  expect block guard-dangerous-commands.py "push na main" \
  "$(bash_cmd 'git push origin main')"
com_config "$PUSH" \
  expect block guard-dangerous-commands.py "push na main por HEAD:main" \
  "$(bash_cmd 'git push origin HEAD:main')"
com_config "$PUSH" \
  expect block guard-dangerous-commands.py "push na main embrulhado" \
  "$(bash_cmd 'bash -c "git push origin main"')"



# Desenho 0007: o valor do segredo nao passa pelo agente. O modelo do .env nao e segredo.
expect block guard-dangerous-commands.py "cat .env le segredo" "$(bash_cmd 'cat .env')"
expect allow guard-dangerous-commands.py "cat .env.example e o modelo" "$(bash_cmd 'cat .env.example')"

# --- auto-test-runner (PostToolUse): a saida cortada, e o vermelho esperado com ficha em execucao ---
# Um repositorio de mentira com um `task` falso: ele despeja uma linha de 180 kB (um log sem quebra),
# as linhas do surefire que dizem o que falhou, e sai com 1.
ATR="$TMP/atr"
PKG="backend/src/main/java/com/fintrack/x"
TPKG="backend/src/test/java/com/fintrack/x"
mkdir -p "$ATR/$PKG" "$ATR/$TPKG" "$ATR/bin" "$ATR/docs/mudancas"
: > "$ATR/$PKG/Tela.java"; : > "$ATR/$PKG/SemTeste.java"
: > "$ATR/$TPKG/TelaTest.java"; : > "$ATR/$TPKG/TelaIT.java"
cat > "$ATR/bin/task" <<'SH'
#!/usr/bin/env bash
echo "$*" > "$(dirname "$0")/ultima-chamada"
python3 -c 'print("m" * 180000)'
echo "[ERROR] Failures: "
echo "[ERROR]   TelaTest.deve_mostrar_o_titulo:12 expected: <1> but was: <2>"
echo "[ERROR] Tests run: 4, Failures: 1, Errors: 0, Skipped: 0"
echo "[INFO] BUILD FAILURE"
exit 1
SH
chmod +x "$ATR/bin/task"
atr_rodar() {
  rm -f "$ATR/bin/ultima-chamada"
  python3 -c 'import json,sys; print(json.dumps({"tool_name":"Edit","tool_input":{"file_path":sys.argv[1]}}))' \
    "$ATR/$1" | CLAUDE_PROJECT_DIR="$ATR" PATH="$ATR/bin:$PATH" bash "$HOOKS/auto-test-runner.sh" 2>&1
}
atr_ok()   { PASS=$((PASS + 1)); printf '  ok    %-28s %s\n' "auto-test-runner.sh" "$1"; }
atr_falha() {
  FAIL=$((FAIL + 1)); printf '  FALHA %-28s %s (exit %s, %s caracteres)\n' "auto-test-runner.sh" "$1" "$2" "${#3}"
  printf '%s\n' "$3" | cut -c1-200 | head -20 | sed 's/^/          /'
}
# uso: expect_atr <descricao> <arquivo editado> <deve conter> <nao deve conter>
expect_atr() {
  local desc="$1" arq="$2" tem="$3" nao="$4" out status
  out="$(atr_rodar "$arq")"; status=$?
  if [ $status -eq 2 ] && [ ${#out} -lt 4000 ] && printf '%s' "$out" | grep -qF -- "$tem" \
     && ! printf '%s' "$out" | grep -qF -- "$nao"; then
    atr_ok "$desc"
  else
    atr_falha "$desc" "$status" "$out"
  fi
}
MMM="mmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmmm"
expect_atr "vermelho: so as linhas do surefire, sem a linha de 180 kB" "$PKG/Tela.java" "Tests run: 4, Failures: 1" "$MMM"
expect_atr "sem ficha em execucao, nao fala em vermelho esperado" "$TPKG/TelaTest.java" "TelaTest.deve_mostrar_o_titulo" "esperado"
if [ "$(cat "$ATR/bin/ultima-chamada" 2>/dev/null)" = "test:filtro -- TelaTest" ]; then
  atr_ok "classe de producao roda o XTest pela porta do Taskfile"
else
  atr_falha "classe de producao roda o XTest pela porta do Taskfile" "-" "$(cat "$ATR/bin/ultima-chamada" 2>/dev/null)"
fi
out="$(atr_rodar "$TPKG/TelaIT.java")"; status=$?
if [ $status -eq 0 ] && [ ! -e "$ATR/bin/ultima-chamada" ]; then
  atr_ok "*IT nao dispara (precisa de Docker)"
else
  atr_falha "*IT nao dispara (precisa de Docker)" "$status" "$out"
fi
out="$(atr_rodar "$PKG/SemTeste.java")"; status=$?
if [ $status -eq 0 ] && [ ! -e "$ATR/bin/ultima-chamada" ] && printf '%s' "$out" | grep -qF "nenhum teste cobre"; then
  atr_ok "producao sem XTest avisa e deixa passar"
else
  atr_falha "producao sem XTest avisa e deixa passar" "$status" "$out"
fi
printf -- '---\nid: M-0099\nstatus: em-execucao\narquivos:\n  - backend/**\n---\n' > "$ATR/docs/mudancas/M-0099-teste.md"
expect_atr "com ficha em execucao, diz que o vermelho do incremento seguinte e esperado" "$PKG/Tela.java" "M-0099" "$MMM"

# --- check-docs-pt-br (avisa, nao bloqueia) ----------------------------------
expect_warn check-docs-pt-br.py "prosa sem acento avisa e deixa passar" 'nao' \
  "$(write docs/qualquer.md 'A pagina nao carrega o usuario.')"
expect allow check-docs-pt-br.py "prosa acentuada" \
  "$(write docs/qualquer.md 'A página não carrega o usuário.')"
expect allow check-docs-pt-br.py "identificador em crase" \
  "$(write docs/qualquer.md 'O campo aceita `usuario` como valor.')"
com_config "$INERTE" \
  expect allow check-docs-pt-br.py "projeto que documenta em outro idioma" \
  "$(write docs/qualquer.md 'A pagina nao carrega o usuario.')"

# --- check-inbox-sync --------------------------------------------------------
# Este hook le o DISCO (o inbox e a copia do artefato), entao cada caso monta um repositorio de
# mentira num diretorio temporario e roda o hook com CLAUDE_PROJECT_DIR apontando para la.
ARTEFATO="api.yml"

inbox_fixture() {
  # uso: inbox_fixture <estado> <sha-registrado | REAL>  -> imprime o diretorio criado
  local estado="$1" sha="$2" dir
  dir="$(mktemp -d "$TMP/inbox.XXXXXX")"
  mkdir -p "$dir/docs/artifacts" "$dir/docs/inbox"
  printf 'schema_version: 1\n' >"$dir/docs/artifacts/$ARTEFATO"
  if [ "$sha" = "REAL" ]; then
    sha="sha256:$(sha256sum "$dir/docs/artifacts/$ARTEFATO" | cut -d' ' -f1)"
  fi
  printf -- '---\nestado: %s\nartefatos:\n  %s: %s\n---\n\ncorpo\n' \
    "$estado" "$ARTEFATO" "$sha" >"$dir/docs/inbox/teste.md"
  printf '%s' "$dir"
}

expect_inbox() {
  # uso: expect_inbox <block|allow> <descricao> <diretorio-fixture> [comando]
  local want="$1" desc="$2" dir="$3" cmd="${4:-git commit -m wip}"
  local out status got
  out="$(bash_cmd "$cmd" | CLAUDE_PROJECT_DIR="$dir" python3 "$HOOKS/check-inbox-sync.py" 2>&1)"
  status=$?
  got="allow"
  [ $status -eq 2 ] && got="block"

  if [ "$got" = "$want" ]; then
    PASS=$((PASS + 1))
    printf '  ok    %-28s %s\n' "check-inbox-sync.py" "$desc"
  else
    FAIL=$((FAIL + 1))
    printf '  FALHA %-28s %s (esperado %s, obtido %s)\n' "check-inbox-sync.py" "$desc" "$want" "$got"
    printf '%s\n' "$out" | sed 's/^/          /'
  fi
}

SHA_FALSO="sha256:0000000000000000000000000000000000000000000000000000000000000000"

expect_inbox block "copia diverge do sha do contrato" "$(inbox_fixture pendente "$SHA_FALSO")"
expect_inbox block "divergencia com contrato em andamento" "$(inbox_fixture em-andamento "$SHA_FALSO")"
expect_inbox allow "copia bate com o sha do contrato" "$(inbox_fixture pendente REAL)"
expect_inbox allow "contrato entregue nao olha mais" "$(inbox_fixture entregue "$SHA_FALSO")"
expect_inbox allow "comando que nao e commit passa direto" \
  "$(inbox_fixture pendente "$SHA_FALSO")" "git status --short"
expect_inbox allow "repositorio sem inbox nao bloqueia nada" "$(mktemp -d "$TMP/vazio.XXXXXX")"

echo ""
echo "  $PASS ok, $FAIL falha(s)"
echo ""
[ $FAIL -eq 0 ]
