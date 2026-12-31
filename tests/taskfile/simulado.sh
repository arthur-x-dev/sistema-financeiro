#!/usr/bin/env bash
# Prova (M-0063): `task up` gera as chaves do cofre, o segredo do webhook e a credencial do cliente simulado que faltarem
# no .env, sem imprimir, sem trocar o que existe e sem ligar o agregador; `task up:simulado` liga o profile, o provedor, a
# permissão e o endereço só na chamada do compose (nada disso vai para o .env) e deixa os stubs legíveis pelo usuário do
# contêiner; `task down` alcança o serviço do profile; `task smoke` sobe com o simulador.
# Mata: chave fixa ou de outro tamanho; chave regenerada numa segunda subida ou por cima de uma que existe; linha vazia do
#       .env.example tida como preenchida (ou repetida); kid ativo inventado quando há chave; escolher um kid entre dois;
#       .env sem quebra de linha no fim colando linhas; valor impresso; chave fora do formato aceita ou impressa na recusa;
#       segredo escrito com `export`, recuo, espaço no `=`, dois-pontos ou depois de BOM (o compose o lê) coberto por um novo,
#       ou recusado depois de o .env já ter mudado; vazia com CRLF ou aspas tida como preenchida; chave com kid inválido;
#       linha comentada ou .env antigo que passa a parar; `up:simulado` sem o profile, sem o provedor, sem a
#       permissão ou com outro endereço; simulado gravado no .env (o `task up` seguinte ligaria); `task up` que liga o
#       agregador; stubs que o contêiner sem root não lê; `down` que deixa o simulador de pé; `smoke` sem o simulador.
# Roda por `task test` (ScriptsDeComposeTest) e à mão: `bash tests/taskfile/simulado.sh`. O `docker` é de mentira e o .env
# do repositório não é tocado.
set -uo pipefail
cd "$(dirname "$0")/../.."
unset COMPOSE_PROFILES FINTRACK_AGGREGATOR_PROVIDER FINTRACK_AGGREGATOR_ALLOW_SIMULATED FINTRACK_AGGREGATOR_BASE_URL

falhas=0
falha() { echo "FALHA: $*"; falhas=$((falhas + 1)); }
ok() { echo "ok: $*"; }

stubs=backend/src/test/resources/wiremock/aggregator
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/bin"
# cada chamada ao `docker` vira uma linha: o que ela recebeu do ambiente e os argumentos
cat > "$tmp/bin/docker" <<'FAKE'
#!/usr/bin/env bash
printf 'perfis=%s|provedor=%s|permite=%s|base=%s|args=%s\n' "${COMPOSE_PROFILES-}" "${FINTRACK_AGGREGATOR_PROVIDER-}" \
  "${FINTRACK_AGGREGATOR_ALLOW_SIMULATED-}" "${FINTRACK_AGGREGATOR_BASE_URL-}" "$*" >> "$(dirname "$0")/../docker.log"
case "$*" in *pg_roles*) echo 1 ;; esac
exit 0
FAKE
chmod +x "$tmp/bin/docker"

n=0
nova_copia() { # uma raiz descartável, sem .env
  n=$((n + 1))
  raiz="$tmp/$n"
  mkdir -p "$raiz/$(dirname "$stubs")" "$raiz/tests/smoke"
  cp Taskfile.yml "$raiz/Taskfile.yml"
  cp -r "$stubs" "$raiz/$stubs"
  printf 'exit 0\n' > "$raiz/tests/smoke/smoke.sh"
}
roda() { (cd "$raiz" && PATH="$tmp/bin:$PATH" NO_COLOR=1 task "$@" 2>&1); }
valor() { grep -E "^$1=" "$raiz/.env" 2>/dev/null | head -n 1 | cut -d= -f2-; }
linhas() { grep -c -E "^$1=" "$raiz/.env" 2>/dev/null; }
nova_chave() { openssl rand -base64 32 | tr -d '\n'; }
segredos=(FINTRACK_CRYPTO_KEYS FINTRACK_CRYPTO_ACTIVE_KEY_ID FINTRACK_AGGREGATOR_CLIENT_ID
  FINTRACK_AGGREGATOR_CLIENT_SECRET FINTRACK_WEBHOOK_SECRET_SIMULADO)
ligam=(FINTRACK_AGGREGATOR_PROVIDER FINTRACK_AGGREGATOR_ALLOW_SIMULATED FINTRACK_AGGREGATOR_BASE_URL)

confere_gerados() { # <cenário> <saída do task>
  local nome chaves kid v
  for nome in "${segredos[@]}"; do
    [ "$(linhas "$nome")" = "1" ] && [ -n "$(valor "$nome")" ] || { falha "$1: $nome ausente, vazia ou repetida no .env"; return; }
  done
  chaves="$(valor FINTRACK_CRYPTO_KEYS)"
  kid="${chaves%%:*}"
  printf '%s' "$chaves" | grep -Eq '^[A-Za-z0-9_-]{1,32}:[A-Za-z0-9+/]{43}=$' \
    && [ "$(printf '%s' "${chaves#*:}" | base64 -d 2>/dev/null | wc -c | tr -d ' ')" = "32" ] \
    || falha "$1: FINTRACK_CRYPTO_KEYS não é um kid:base64 de 32 bytes"
  [ "$(valor FINTRACK_CRYPTO_ACTIVE_KEY_ID)" = "$kid" ] || falha "$1: o kid ativo não é o da chave gerada"
  for nome in FINTRACK_AGGREGATOR_CLIENT_SECRET FINTRACK_WEBHOOK_SECRET_SIMULADO; do
    v="$(valor "$nome")"
    [ "${#v}" -ge 32 ] || falha "$1: $nome com menos de 32 caracteres"
  done
  [ "$(valor FINTRACK_AGGREGATOR_CLIENT_SECRET)" != "$(valor FINTRACK_WEBHOOK_SECRET_SIMULADO)" ] || falha "$1: o mesmo valor em dois segredos"
  for v in "${chaves#*:}" "$(valor FINTRACK_AGGREGATOR_CLIENT_SECRET)" "$(valor FINTRACK_WEBHOOK_SECRET_SIMULADO)"; do
    printf '%s' "$2" | grep -qF -- "$v" && falha "$1: o task imprimiu um segredo"
  done
  grep -q $'\r' "$raiz/.env" && falha "$1: retorno de carro no .env"
  for nome in "${ligam[@]}"; do
    [ -z "$(valor "$nome")" ] || falha "$1: $nome foi gravada no .env (o task up seguinte ligaria o agregador)"
  done
  [ "$(stat -c '%a' "$raiz/.env")" = "600" ] || falha "$1: .env fora do modo 600"
}

# a chamada que sobe o compose inteiro, e o que ela recebeu
sobe_tudo() { grep -E '\|args=.*up .*--build' "$tmp/docker.log" | tail -n 1; }
com_perfil() { printf '%s' "$1" | grep -Eq '^perfis=([^|]*,)?(simulado|\*)[,|]|\|args=.*--profile[ =](simulado|\*)( |$)'; }

# 1. .env novo
nova_copia; : > "$tmp/docker.log"
saida="$(roda up)" || falha "task up falhou sem .env"
confere_gerados "up sem .env" "$saida"
primeira="$(valor FINTRACK_CRYPTO_KEYS)"
antes="$(sha256sum "$raiz/.env")"
roda up > /dev/null
[ "$(sha256sum "$raiz/.env")" = "$antes" ] || falha "segunda subida mudou o .env"
# task up não liga nada
com_perfil "$(sobe_tudo)" && falha "task up ligou o profile simulado"
grep -Evq '\|provedor=\|permite=\|base=\|' "$tmp/docker.log" && falha "task up passou provedor, permissão ou endereço ao compose"
nova_copia
roda up > /dev/null
[ -n "$primeira" ] && [ "$(valor FINTRACK_CRYPTO_KEYS)" != "$primeira" ] || falha "duas instalações saíram sem chave ou com a mesma chave do cofre"

# 2. o que já existe não muda
nova_copia
{
  echo "FINTRACK_CRYPTO_KEYS=velha:$(nova_chave),atual:$(nova_chave)"
  echo "FINTRACK_CRYPTO_ACTIVE_KEY_ID=atual"
  echo "FINTRACK_AGGREGATOR_CLIENT_ID=test-cliente-que-ja-existe"
  echo "FINTRACK_AGGREGATOR_CLIENT_SECRET=test-segredo-do-cliente-que-ja-existe-0000"
  echo "FINTRACK_WEBHOOK_SECRET_SIMULADO=test-segredo-do-webhook-que-ja-existe-000"
} > "$raiz/.env"
antes="$(cat "$raiz/.env")"
roda up > /dev/null || falha "task up falhou com os segredos já no .env"
[ "$(grep -E '^FINTRACK_(CRYPTO|AGGREGATOR|WEBHOOK)_' "$raiz/.env")" = "$antes" ] \
  && ok "segredos que existiam ficaram como estavam" || falha "task up trocou ou repetiu um segredo que existia"

# 3. .env copiado do .env.example: linha vazia é linha que falta
nova_copia
for nome in "${segredos[@]}"; do echo "$nome="; done > "$raiz/.env"
saida="$(roda up)"
confere_gerados "up com as linhas vazias" "$saida"

# 4. há a chave e falta o kid ativo (sem quebra de linha no fim do arquivo)
nova_copia
chaves="minha:$(nova_chave)"
printf 'POSTGRES_DB=fintrack\nFINTRACK_CRYPTO_KEYS=%s' "$chaves" > "$raiz/.env"
roda up > /dev/null || falha "task up falhou com uma chave e sem o kid ativo"
[ "$(valor FINTRACK_CRYPTO_KEYS)" = "$chaves" ] && [ "$(valor FINTRACK_CRYPTO_ACTIVE_KEY_ID)" = "minha" ] \
  && ok "kid ativo tirado da chave que existia" || falha "com uma chave só, o kid ativo não é o dela, ou a chave mudou"

# 5. há o kid ativo e falta a chave
nova_copia
echo "FINTRACK_CRYPTO_ACTIVE_KEY_ID=minha" > "$raiz/.env"
roda up > /dev/null
case "$(valor FINTRACK_CRYPTO_KEYS)" in
  minha:?*) [ "$(valor FINTRACK_CRYPTO_ACTIVE_KEY_ID)" = "minha" ] && ok "chave gerada com o kid que existia" || falha "o kid ativo mudou" ;;
  *) falha "a chave gerada não usa o kid ativo que já existia" ;;
esac

# 5b. o kid é o da última definição, como o compose lê, e sem o retorno de carro de um arquivo CRLF
nova_copia
printf 'FINTRACK_CRYPTO_ACTIVE_KEY_ID=antiga\r\nFINTRACK_CRYPTO_ACTIVE_KEY_ID=minha\r\n' > "$raiz/.env"
roda up > /dev/null
case "$(valor FINTRACK_CRYPTO_KEYS)" in
  *$'\r'*) falha "a chave gerada levou o retorno de carro para o meio do valor" ;;
  minha:?*) ok "chave gerada com o último kid, sem retorno de carro" ;;
  *) falha "a chave gerada não usa a última definição do kid ativo" ;;
esac

# 6. duas chaves e nenhum kid ativo: não se adivinha
nova_copia
chaves="um:$(nova_chave),dois:$(nova_chave)"
echo "FINTRACK_CRYPTO_KEYS=$chaves" > "$raiz/.env"
if saida="$(roda up)"; then falha "task up seguiu com duas chaves e nenhum kid ativo"; else ok "duas chaves sem kid ativo: task up para"; fi
# o task ecoa o script inteiro, com a mensagem dentro: só a linha impressa pela recusa começa em `ERRO:`
printf '%s\n' "$saida" | grep -q '^ERRO:.*FINTRACK_CRYPTO_ACTIVE_KEY_ID' || falha "a recusa não diz o nome da variável"
for v in $(printf '%s' "$chaves" | tr ',' ' '); do
  printf '%s' "$saida" | grep -qF -- "${v#*:}" && falha "a recusa imprimiu uma chave"
done
[ "$(valor FINTRACK_CRYPTO_KEYS)" = "$chaves" ] || falha "a recusa mexeu nas chaves"
[ -z "$(valor FINTRACK_CRYPTO_ACTIVE_KEY_ID)" ] || falha "task up escolheu um kid ativo entre duas chaves"

# 6b. chave fora do formato kid:base64 e nenhum kid ativo: o up para antes de subir o app e não a imprime
k="$(nova_chave)"
for chaves in "$k" ":$k" "um:dois:$k" "um:"; do
  nova_copia; : > "$tmp/docker.log"
  echo "FINTRACK_CRYPTO_KEYS=$chaves" > "$raiz/.env"
  forma="${chaves//$k/<base64>}"
  if saida="$(roda up)"; then falha "task up seguiu com a chave na forma '$forma'"; else ok "chave na forma '$forma': task up para"; fi
  printf '%s\n' "$saida" | grep -q '^ERRO:.*FINTRACK_CRYPTO_KEYS' || falha "'$forma': a recusa não diz o nome da variável"
  printf '%s' "$saida" | grep -qF -- "$k" && falha "'$forma': a recusa imprimiu a chave"
  [ "$(valor FINTRACK_CRYPTO_KEYS)" = "$chaves" ] && [ "$(linhas FINTRACK_CRYPTO_KEYS)" = "1" ] \
    || falha "'$forma': a recusa mexeu na chave"
  [ -z "$(valor FINTRACK_CRYPTO_ACTIVE_KEY_ID)" ] || falha "'$forma': task up inventou um kid ativo"
  [ -z "$(sobe_tudo)" ] || falha "'$forma': task up subiu o compose depois da recusa"
done

# 6c. o compose também lê `export NOME=`, a linha recuada, `NOME = valor`, `NOME: valor` e a primeira linha com BOM, e
#     vale a última definição: nessas formas o task up para antes de escrever, subir ou imprimir (M-0063, confronto)
segredo=test-segredo-que-ja-existe-000000000000
recusa_a_forma() { # <rótulo> <NOME> <linha>: falta também POSTGRES_APP_PASSWORD, que seria a primeira escrita
  nova_copia; : > "$tmp/docker.log"
  printf 'POSTGRES_DB=fintrack\n%s\n' "$3" > "$raiz/.env"
  [ "$1" = "BOM" ] && printf '\357\273\277%s\n' "$3" > "$raiz/.env"
  antes="$(sha256sum "$raiz/.env")"
  if saida="$(roda up)"; then falha "$1: task up seguiu com $2 numa forma que só o compose lê"; else ok "$1: task up para"; fi
  printf '%s\n' "$saida" | grep -q "^ERRO:.*$2 " || falha "$1: a recusa não diz o nome da variável"
  printf '%s' "$saida" | grep -qF -- "$segredo" && falha "$1: a recusa imprimiu o valor"
  [ "$(sha256sum "$raiz/.env")" = "$antes" ] || falha "$1: a recusa mudou o .env"
  [ ! -s "$tmp/docker.log" ] || falha "$1: task up chamou o compose depois da recusa"
}
recusa_a_forma export FINTRACK_CRYPTO_KEYS "export FINTRACK_CRYPTO_KEYS=k1:$segredo"
recusa_a_forma recuo FINTRACK_AGGREGATOR_CLIENT_ID "  FINTRACK_AGGREGATOR_CLIENT_ID=$segredo"
recusa_a_forma "espaço no =" FINTRACK_AGGREGATOR_CLIENT_SECRET "FINTRACK_AGGREGATOR_CLIENT_SECRET = $segredo"
recusa_a_forma dois-pontos FINTRACK_WEBHOOK_SECRET_SIMULADO "FINTRACK_WEBHOOK_SECRET_SIMULADO: $segredo"
recusa_a_forma BOM FINTRACK_CRYPTO_ACTIVE_KEY_ID "FINTRACK_CRYPTO_ACTIVE_KEY_ID=$segredo"
recusa_a_forma "variável antiga" FINTRACK_JWT_PRIVATE_KEY "export FINTRACK_JWT_PRIVATE_KEY=$segredo"

# 6d. vazia com CRLF, "" ou '' é linha que falta: gera, e fica uma definição só
for vazio in '\r' '""' "''"; do
  nova_copia
  for nome in "${segredos[@]}"; do printf "%s=$vazio\n" "$nome"; done > "$raiz/.env"
  saida="$(roda up)" || falha "task up falhou com as linhas vazias ($vazio)"
  confere_gerados "up com as linhas vazias ($vazio)" "$saida"
done

# 6e. kid ativo que não serve e nenhuma chave: não se gera chave com ele
for kid in 'minha # a atual' 'abcdefghijklmnopqrstuvwxyz0123456'; do
  nova_copia; : > "$tmp/docker.log"
  echo "FINTRACK_CRYPTO_ACTIVE_KEY_ID=$kid" > "$raiz/.env"
  if saida="$(roda up)"; then falha "task up seguiu com o kid ativo '$kid'"; else ok "kid ativo '$kid': task up para"; fi
  printf '%s\n' "$saida" | grep -q '^ERRO:.*FINTRACK_CRYPTO_ACTIVE_KEY_ID ' || falha "'$kid': a recusa não diz o nome da variável"
  [ "$(linhas FINTRACK_CRYPTO_KEYS)" = "0" ] && [ "$(valor FINTRACK_CRYPTO_ACTIVE_KEY_ID)" = "$kid" ] \
    || falha "'$kid': gerou chave com o kid que não serve, ou mexeu nele"
  [ -z "$(sobe_tudo)" ] || falha "'$kid': task up subiu o compose depois da recusa"
done

# 6f. o .env de quem já usa o projeto (antes da M-0063), com comentários e linhas comentadas em qualquer forma: sobe, e
#     nada do que havia muda; o mesmo arquivo com CRLF
for fim in '' $'\r'; do
  nova_copia
  printf "%s$fim\n" POSTGRES_DB=fintrack POSTGRES_USER=fintrack POSTGRES_PASSWORD=test-senha-do-dono \
    REDIS_PASSWORD=test-senha-redis RABBITMQ_USER=fintrack RABBITMQ_PASSWORD=test-senha-rabbit GRAFANA_ADMIN_USER=admin \
    GRAFANA_ADMIN_PASSWORD=test-senha-grafana POSTGRES_APP_PASSWORD=test-senha-do-app \
    FINTRACK_AUDIT_IP_HMAC_KEY=test-chave-hmac FINTRACK_JWT_PRIVATE_KEY=dGVzdA== FINTRACK_JWT_KEY_ID=test-kid '' \
    '# FINTRACK_CRYPTO_KEYS=exemplo' '  # export FINTRACK_CRYPTO_ACTIVE_KEY_ID = exemplo' \
    '#export FINTRACK_JWT_PRIVATE_KEY: exemplo' APP_PORT=18080 'export MGMT_PORT=18081' > "$raiz/.env"
  cp "$raiz/.env" "$tmp/antigo"
  if roda up > /dev/null; then ok ".env antigo${fim:+ com CRLF}: task up segue"; else falha "task up parou num .env antigo${fim:+ com CRLF}"; fi
  head -c "$(wc -c < "$tmp/antigo")" "$raiz/.env" | cmp -s - "$tmp/antigo" || falha "task up mexeu no que havia no .env antigo"
  [ "$(tail -n +"$(($(wc -l < "$tmp/antigo") + 1))" "$raiz/.env" | cut -d= -f1 | tr '\n' ' ')" = "${segredos[*]} " ] \
    || falha "no .env antigo, o task up não acrescentou só os segredos da fase"
done

# 7. task up:simulado, com um checkout de umask 077
task --list-all --json 2>/dev/null | python3 -I -c '
import json, sys
sys.exit(0 if any(t["name"] == "up:simulado" and t.get("desc") for t in json.load(sys.stdin)["tasks"]) else 1)
' && ok "task up:simulado" || falha "alvo up:simulado ausente ou sem desc"
nova_copia; : > "$tmp/docker.log"
chmod -R go-rwx "$raiz/$stubs"
saida="$(roda up:simulado)" || falha "task up:simulado falhou"
confere_gerados "up:simulado sem .env" "$saida"
linha="$(sobe_tudo)"
com_perfil "$linha" || falha "up:simulado não ligou o profile simulado ao subir o compose"
case "$linha" in
  *'|provedor=simulado|permite=true|base=http://simulador:8080|'*) ok "up:simulado liga o provedor, a permissão e o endereço" ;;
  *) falha "up:simulado subiu o compose sem provedor=simulado, permite=true e base=http://simulador:8080" ;;
esac
grep -q 'pg_roles' "$tmp/docker.log" || falha "up:simulado não confere o papel da aplicação, como o up"
[ -z "$(find "$raiz/$stubs" -type d ! -perm -005)" ] && [ -z "$(find "$raiz/$stubs" -type f ! -perm -004)" ] \
  && ok "stubs legíveis pelo usuário do contêiner" || falha "up:simulado deixou os stubs ilegíveis para quem não é o dono"
antes="$(sha256sum "$raiz/.env")"
roda up:simulado > /dev/null
[ "$(sha256sum "$raiz/.env")" = "$antes" ] || falha "segundo up:simulado mudou o .env"

# 8. task down alcança o simulador e não apaga volume
: > "$tmp/docker.log"
roda down > /dev/null
linha="$(grep -E '\|args=compose .*down' "$tmp/docker.log" | tail -n 1)"
com_perfil "$linha" && ok "down com o profile simulado" || falha "task down não inclui o profile: o simulador ficaria de pé"
printf '%s' "$linha" | grep -Eq -- ' (-v|--volumes)( |$)' && falha "task down apaga volume"

# 9. task smoke sobe com o simulador
nova_copia; : > "$tmp/docker.log"
roda smoke > /dev/null || falha "task smoke falhou na cópia"
linha="$(sobe_tudo)"
com_perfil "$linha" && printf '%s' "$linha" | grep -q '|provedor=simulado|permite=true|' \
  && ok "smoke sobe com o simulador" || falha "task smoke não liga o simulador"

if [ "$falhas" -gt 0 ]; then
  echo "$falhas verificação(ões) falharam"
  exit 1
fi
echo "Taskfile.yml: simulador e segredos da fase com a forma prometida"
