#!/usr/bin/env bash
# Prova (M-0017): o README.md e o docs/security.md existem, têm as seções obrigatórias e o que citam bate com a fonte.
# Cada bloco abaixo diz o que prova e o mutante que mata. Não sobe nada, não usa JVM nem Docker e não lê o .env.
# Roda por `task test` (ScriptsDeInfraTest) e à mão: `bash tests/docs/security-secoes.sh`.
# DOCS_RAIZ=<dir> lê README.md e docs/security.md de outro lugar (para provar o próprio script); as fontes (Taskfile,
# api.yml, código, configuração) e os caminhos citados são sempre os deste repositório.
set -uo pipefail
export LC_ALL=C
cd "$(dirname "$0")/../.."

DOCS_RAIZ="${DOCS_RAIZ:-.}"
README="$DOCS_RAIZ/README.md"
SEG="$DOCS_RAIZ/docs/security.md"
JAVA=backend/src/main/java/com/fintrack
ROTEIRO='Cadastro e login em 5 minutos'

falhas=0
falha() { echo "FALHA: $*"; falhas=$((falhas + 1)); }

# o corpo da seção `## <título>`, até o próximo `## `
secao() { awk -v alvo="## $2" '/^```/ { cerca = !cerca } !cerca && /^## / { dentro = ($0 == alvo); next } dentro' "$1"; }

# só o que está em código: as linhas dos blocos cercados e, fora deles, cada trecho entre crases (mesmo quebrado em linhas)
codigo() {
  awk '
    function despeja(   n, i, p) { n = split(texto, p, "`"); for (i = 2; i <= n; i += 2) print p[i]; texto = "" }
    /^[ \t]*```/ { despeja(); cerca = !cerca; next }
    cerca { print; next }
    /^[ \t]*$/ { despeja(); next }
    { texto = texto " " $0 }
    END { despeja() }
  ' "$1"
}

docs=()
for doc in "$README" "$SEG"; do
  if [ -f "$doc" ]; then docs+=("$doc"); else falha "arquivo ausente: ${doc#"$DOCS_RAIZ"/}"; fi
done

# --- 1. seções obrigatórias, com conteúdo -----------------------------------------------------------------------------
# mata: documento sem uma das seções do pedido, ou com o título e nada dentro
exigir_secao() {
  [ -f "$1" ] || return 0
  secao "$1" "$2" | grep -Evq '^[[:space:]]*($|#)' || falha "${1#"$DOCS_RAIZ"/}: seção ausente ou vazia: '## $2'"
}
for titulo in 'Senhas' 'Tokens de acesso' 'Cookie de refresh' 'Rotação e reuso' 'Rate limit' 'Redis fora do ar' \
  'Matriz de autorização' 'LGPD e retenção' 'Tempos e limites' 'Entrada e respostas' 'Riscos declarados' \
  'Dinheiro e saldo' 'Recorrências e parcelas' 'Comprovantes'; do
  exigir_secao "$SEG" "$titulo"
done
exigir_secao "$README" "$ROTEIRO"
RESUMO='Contas, lançamentos e comprovantes'
exigir_secao "$README" "$RESUMO"

# --- 2. alvos do task -------------------------------------------------------------------------------------------------
alvos="$(awk '/^tasks:/ { t = 1; next } t && /^  [a-z][a-z0-9:_-]*:[ \t]*$/ { sub(/^  /, ""); sub(/:[ \t]*$/, ""); print }' Taskfile.yml)"
[ -n "$alvos" ] || falha "fonte: nenhum alvo lido do Taskfile.yml"
citados() { codigo "$1" | grep -oE '(^|[^A-Za-z0-9_./-])task +[a-z][a-z0-9:_-]*' | sed -E 's/^.*task +//; s/:$//' | sort -u; }

# mata: alvo citado que não existe (`task smok`, alvo renomeado)
for doc in "${docs[@]}"; do
  for alvo in $(citados "$doc"); do
    grep -qxF -- "$alvo" <<< "$alvos" || falha "${doc#"$DOCS_RAIZ"/}: cita 'task $alvo', que não está no Taskfile.yml"
  done
done
# mata: alvo do Taskfile que o README não conta (os novos: deps:baixar, wrapper:aquecer)
if [ -f "$README" ]; then
  no_readme="$(citados "$README")"
  for alvo in $alvos; do
    grep -qxF -- "$alvo" <<< "$no_readme" || falha "README.md: não cita 'task $alvo'"
  done
  grep -qF '](docs/security.md' "$README" || falha "README.md: sem link para docs/security.md"
fi

# --- 3. rotas da API --------------------------------------------------------------------------------------------------
# mata: rota inventada ou renomeada, e verbo errado para a rota
contrato="$(awk '
  /^  \/[^ ]*:[ \t]*$/ { p = $1; sub(/:$/, "", p); gsub(/\{[^}]*\}/, "{}", p); print "* " p; next }
  /^    (get|post|put|patch|delete):[ \t]*$/ { m = $1; sub(/:$/, "", m); if (p != "") print toupper(m) " " p; next }
  /^[^ ]/ { p = "" }
' docs/artifacts/api.yml)"
[ -n "$contrato" ] || falha "fonte: nenhuma rota lida de docs/artifacts/api.yml"
for doc in "${docs[@]}"; do
  while read -r verbo rota; do
    [ -n "${verbo:-}" ] || continue
    [ -n "${rota:-}" ] || { rota="$verbo"; verbo='*'; }
    rota="$(sed -E 's#\{[^}]*\}#{}#g; s#/\*\*?$##; s#[./]+$##' <<< "$rota")"
    # sem verbo vale também o prefixo de rotas (`/api/v1/admin`, o Path do cookie)
    awk -v v="$verbo" -v r="$rota" '$1 == v && ($2 == r || (v == "*" && index($2, r "/") == 1)) { achou = 1 }
      END { exit !achou }' <<< "$contrato" || falha "${doc#"$DOCS_RAIZ"/}: rota '$verbo $rota' não existe no api.yml"
  done < <(cat "$doc" | tr '`|' '  ' | grep -oE '((GET|POST|PUT|PATCH|DELETE)[[:space:]]+)?(\$\{?[A-Za-z_]+\}?)?/api/v1[A-Za-z0-9_{}/.*-]*' \
    | sed -E 's#\$\{?[A-Za-z_]+\}?##' | sort -u)
done

# --- 4. variáveis de ambiente -----------------------------------------------------------------------------------------
# mata: variável inventada ou com nome trocado (`FINTRACK_LOGIN_LIMIT`)
fontes_env=(.env.example docker-compose.yml Taskfile.yml backend/src/main/resources/application*.yml)
conhecidas="$(cat "${fontes_env[@]}" | grep -oE '[A-Z][A-Z0-9]*(_[A-Z0-9]+)+' | sort -u)"
for doc in "${docs[@]}"; do
  for var in $(codigo "$doc" | grep -oE '(^|[^A-Za-z0-9_])((FINTRACK|SPRING|POSTGRES|REDIS|RABBITMQ|GRAFANA|MANAGEMENT|PROMETHEUS|MAILPIT)_[A-Z0-9_]*[A-Z0-9_]\*?|(APP|MGMT)_PORT)' \
    | sed -E 's/^[^A-Z]*//' | sort -u); do
    case "$var" in
      *'*') grep -q "^${var%\*}" <<< "$conhecidas" || falha "${doc#"$DOCS_RAIZ"/}: nenhuma variável começa com '$var'" ;;
      *) grep -qxF -- "$var" <<< "$conhecidas" \
           || falha "${doc#"$DOCS_RAIZ"/}: variável '$var' não está no .env.example, no compose, no Taskfile nem no application*.yml" ;;
    esac
  done
done

# --- 5. caminhos e links ----------------------------------------------------------------------------------------------
# mata: arquivo citado que não existe (ADR, script ou diretório com nome errado)
for doc in "${docs[@]}"; do
  while read -r caminho; do
    [ -n "$caminho" ] || continue
    case "$caminho" in *'*'*) compgen -G "$caminho" > /dev/null ;; *) [ -e "$caminho" ] ;; esac \
      || falha "${doc#"$DOCS_RAIZ"/}: caminho citado não existe: $caminho"
  done < <(codigo "$doc" | tr ' \t"'"'"'(),;=' '\n' \
    | grep -E '^(\./)?((backend|docs|tests|docker|frontend|\.github|\.mvn|\.claude)/|(Taskfile\.yml|docker-compose\.yml|\.env\.example|\.gitleaks\.toml|\.trivyignore|mvnw)$)' \
    | grep -vE '^(\./)?backend/target|[<>$]|\.\.\.' | sed -E 's/[.:]+$//' | sort -u)
done
# mata: link relativo quebrado (resolvido a partir da pasta que o documento tem no repositório)
for doc in "${docs[@]}"; do
  base=.; [ "$doc" = "$SEG" ] && base=docs
  while read -r alvo; do
    [ -n "$alvo" ] || continue
    [ -e "$base/$alvo" ] || { [ "$alvo" = security.md ] && [ -f "$SEG" ]; } || { [ "$alvo" = docs/security.md ] && [ -f "$SEG" ]; } \
      || falha "${doc#"$DOCS_RAIZ"/}: link quebrado: $alvo"
  done < <(grep -oE '\]\([^)]+\)' "$doc" | sed -E 's/^\]\(//; s/\)$//; s/#.*$//' | grep -vE '^$|^[a-z]+:')
done

# --- 6. matriz de autorização -----------------------------------------------------------------------------------------
# A fonte é a MatrizDeAutorizacao, que o MatrizDeAutorizacaoTest confere contra as rotas reais.
# mata: rota faltando, a mais, ou com o nível trocado (a de administração descrita como USER)
matriz="$(tr '\n' ' ' < backend/src/test/java/com/fintrack/security/MatrizDeAutorizacao.java \
  | grep -oE 'new Linha\( *"[A-Z]+", *"/api/v1[^"]*", *Nivel\.[A-Z]+' \
  | sed -E 's/^new Linha\( *"([A-Z]+)", *"([^"]*)", *Nivel\.([A-Z]+)/\1 \2 \3/' | sort)"
[ -n "$matriz" ] || falha "fonte: nenhuma linha lida da MatrizDeAutorizacao"
if [ -f "$SEG" ]; then
  descrita="$(secao "$SEG" 'Matriz de autorização' | tr -d '` *' | sed 's/PÚBLICO/PUBLICO/g' \
    | awk -F'|' '$2 ~ /^(GET|POST|PUT|PATCH|DELETE)$/ { print $2 " " $3 " " $4 }' | sort)"
  while read -r linha; do [ -n "$linha" ] && falha "docs/security.md: a matriz não tem a linha: $linha"; done \
    < <(comm -23 <(echo "$matriz") <(echo "$descrita"))
  while read -r linha; do [ -n "$linha" ] && falha "docs/security.md: a matriz tem linha que o código não tem: $linha"; done \
    < <(comm -13 <(echo "$matriz") <(echo "$descrita"))
fi

# --- 7. tempos e limites ----------------------------------------------------------------------------------------------
# mata: prazo ou teto escrito diferente do código (ou mudado no código sem mudar o documento)
duracao() { # <arquivo> <constante> -> «15 min», «14 dias», «24 h»
  sed -nE "s/.* $2 = Duration\.of(Minutes|Days|Hours)\(([0-9]+)\).*/\2 \1/p" "$1" | head -n 1 \
    | sed 's/Minutes$/min/; s/Days$/dias/; s/Hours$/h/'
}
inteiro() { sed -nE "s/.* $2 = ([0-9]+);.*/\1/p" "$1" | head -n 1; }
padrao() { sed -nE "s/.*\\\$\{$1:([0-9]+)\}.*/\1/p" backend/src/main/resources/application.yml | head -n 1; }
tamanho() { awk '/@Size\(/ { s = $0 } /^[ \t]*String password,/ { print s; exit }' "$JAVA/auth/api/CadastroRequest.java" \
  | sed -nE 's/.*@Size\(min = ([0-9]+), max = ([0-9]+)\).*/\1 a \2 caracteres/p'; }
tabela=''
[ -f "$SEG" ] && tabela="$(secao "$SEG" 'Tempos e limites' | grep '^|' | sed -E 's/[`*]//g; s/[[:space:]]*\|[[:space:]]*/|/g')"
item() { # <rótulo> <valor lido da fonte>
  [ -n "$2" ] || { falha "fonte: valor de '$1' não encontrado no código"; return; }
  [ -f "$SEG" ] || return 0
  grep -qF -- "|$1|$2|" <<< "$tabela" || falha "docs/security.md: 'Tempos e limites' sem a linha '| $1 | $2 |'"
}
sessao="$JAVA/auth/application/SessaoEmitida.java"
bloqueio="$JAVA/auth/infrastructure/ratelimit/RegraDoBloqueio.java"
item 'Access token' "$(duracao $sessao VALIDADE_DO_ACCESS)"
item 'Refresh token' "$(duracao $sessao VALIDADE_DO_REFRESH)"
item 'Teto da sessão' "$(duracao $sessao TETO_DA_FAMILIA)"
item 'Link de redefinição de senha' "$(duracao $JAVA/auth/application/ForgotPasswordService.java VALIDADE)"
item 'Exportação dos dados' "$(duracao $JAVA/users/application/DataExportService.java VALIDADE)"
item 'Carência da exclusão' "$(duracao $JAVA/users/application/AccountDeletionService.java CARENCIA)"
item 'Falhas de senha até o bloqueio' "$(inteiro $bloqueio FALHAS_ATE_BLOQUEAR)"
item 'Primeiro bloqueio' "$(duracao $bloqueio PRIMEIRO_BLOQUEIO)"
item 'Bloqueio máximo' "$(duracao $bloqueio BLOQUEIO_MAXIMO)"
item 'Memória das falhas' "$(duracao $bloqueio MEMORIA)"
item 'Logins por IP por minuto' "$(padrao FINTRACK_LOGIN_LIMIT_PER_IP)"
item 'Cadastros por IP por hora' "$(padrao FINTRACK_SIGNUP_LIMIT_PER_IP)"
item 'Pedidos de redefinição por IP por hora' "$(padrao FINTRACK_FORGOT_LIMIT_PER_IP)"
item 'Pedidos de redefinição por e-mail por hora' "$(inteiro $JAVA/auth/infrastructure/ratelimit/TetosDasCotas.java ESQUECI_POR_HORA_POR_EMAIL)"
item 'Tamanho da senha nova' "$(tamanho)"

# Fase 2 (M-0058). mata: limite novo fora da tabela, ou diferente do código
TX="$JAVA/transactions"
mib="$(sed -nE 's/^[ \t]*max-file-size:[ \t]*([0-9]+)MB[ \t]*$/\1/p' backend/src/main/resources/application.yml)"
parcelas_min="$(sed -nE 's/.*@Min\(value = ([0-9]+), message = "\{validation\.parcelas\}"\).*/\1/p' $TX/api/CreateTransactionRequest.java)"
parcelas_max="$(sed -nE 's/.*@Max\(value = ([0-9]+), message = "\{validation\.parcelas\}"\).*/\1/p' $TX/api/CreateTransactionRequest.java)"
anos="$(inteiro $TX/application/TransactionService.java ANOS_ADIANTE)"
[ "$anos" = "$(inteiro $TX/application/RecurrenceService.java ANOS_ADIANTE)" ] \
  || falha "fonte: lançamento e recorrência têm tetos de data diferentes; a tabela precisa de duas linhas"
item 'Tamanho do comprovante' "${mib:+$mib MiB}"
item 'Comprovantes por transação' "$(inteiro $TX/application/attachments/AttachmentService.java TETO_POR_TRANSACAO)"
nome_max="$(inteiro $TX/domain/attachments/AttachmentName.java TETO_DE_PONTOS)"
item 'Nome do arquivo do comprovante' "${nome_max:+$nome_max caracteres}"
item 'Parcelas por lançamento' "${parcelas_min:+$parcelas_min a $parcelas_max}"
item 'Data mais distante de um lançamento' "${anos:+$anos anos depois de hoje}"
item 'Ocorrências por recorrência em cada rodada' "$(inteiro $TX/application/RecurrenceService.java TETO)"
item 'Tags por transação' "$(inteiro $TX/api/ListaDeTags.java MAXIMO)"
tag_max="$(inteiro $TX/api/TextoDeTag.java MAXIMO)"
item 'Tamanho da tag' "${tag_max:+1 a $tag_max caracteres}"
padrao_min="$(inteiro $JAVA/categories/application/CategoryRuleService.java MINIMO_DO_PADRAO)"
item 'Mínimo do padrão de regra de categoria' "${padrao_min:+$padrao_min caracteres}"

# mata: número escrito no texto corrido diferente do da tabela e do código («até 5 MiB», «até 60 parcelas»)
for doc in "${docs[@]}"; do
  while read -r n; do
    [ -z "$n" ] || [ "$n" = "$mib" ] || falha "${doc#"$DOCS_RAIZ"/}: diz '$n MiB', e o código, '$mib MiB'"
  done < <(tr '\n' ' ' < "$doc" | grep -oE '[0-9]+ +MiB' | grep -oE '^[0-9]+')
  while read -r n; do
    [ -z "$n" ] || [ "$n" = "$parcelas_max" ] || falha "${doc#"$DOCS_RAIZ"/}: diz 'até $n parcelas', e o código, '$parcelas_max'"
  done < <(tr '\n' ' ' < "$doc" | grep -oE 'até +[0-9]+ +parcelas' | grep -oE '[0-9]+')
done

# --- 7b. o que a Fase 2 promete (M-0058) -------------------------------------------------------------------------------
# Cada afirmação é procurada dentro da seção, numa linha só; o título sozinho não basta. A redação é livre: os padrões
# pedem as palavras do fato, na mesma frase quando a ordem importa.
corrida() { tr '\n' ' ' | tr -s ' '; }
subsecao() { awk -v alvo="### $2" '/^```/ { cerca = !cerca } !cerca && /^##/ { dentro = ($0 == alvo); next } dentro' "$1"; }
diz() { # <rótulo> <texto> <padrão> <o que falta>
  grep -qiE -- "$3" <<< "$2" || falha "$1 não diz $4"
}
if [ -f "$SEG" ]; then
  t="$(secao "$SEG" 'Dinheiro e saldo' | corrida)"
  onde="docs/security.md: 'Dinheiro e saldo'"
  # mata: valor como número no JSON; saldo sem a abertura; pendente somada; moedas misturadas; perna apagada sozinha
  diz "$onde" "$t" '(valor|dinheiro|quantia)[^.]{0,60}texto' 'que o valor viaja como texto'
  diz "$onde" "$t" 'saldo[^.]{0,160}abertura' 'que o saldo parte do saldo de abertura'
  diz "$onde" "$t" '(pendente|futur)[^.]{0,120}(não (entra|conta|muda|move|mexe)|fora do saldo)|(não (entra|conta)|fora do saldo)[^.]{0,120}(pendente|futur)' \
    'que o lançamento pendente fica fora do saldo'
  diz "$onde" "$t" 'mesma moeda' 'que a transferência é entre contas da mesma moeda'
  diz "$onde" "$t" '(apag|exclu)[^.]{0,80}perna[^.]{0,80}(duas|outra|par)' 'que apagar uma perna da transferência apaga as duas'

  t="$(secao "$SEG" 'Recorrências e parcelas' | corrida)"
  onde="docs/security.md: 'Recorrências e parcelas'"
  # mata: sobra na última; efetivação na hora; fuso omitido; datas perdidas descartadas; edição retroativa
  diz "$onde" "$t" '(sobra|resto|diferença)[^.]{0,60}primeira|primeira[^.]{0,60}(sobra|resto|diferença)' 'que a sobra da divisão vai na primeira parcela'
  diz "$onde" "$t" 'hora em hora|a cada hora' 'que o job roda de hora em hora'
  diz "$onde" "$t" 'fuso' 'em que fuso o dia é contado'
  diz "$onde" "$t" '(perdid|atrasad|que faltaram)' 'o que acontece com as datas perdidas numa parada'
  diz "$onde" "$t" '(não (muda|mexe|altera|apaga|toca)|continua)[^.]{0,120}já (foi |foram )?(criad|lançad|gerad)|já (foi |foram )?(criad|lançad|gerad)[^.]{0,120}(não (muda|some)|continua|fica)' \
    'que editar ou excluir a recorrência não mexe no que já foi criado'

  t="$(secao "$SEG" 'Comprovantes' | corrida)"
  onde="docs/security.md: 'Comprovantes'"
  # mata: onde os arquivos ficam omitido; antivírus ou cópia de segurança prometidos; download em linha; tipo pelo nome
  diz "$onde" "$t" 'attachments-data' 'o volume onde os arquivos ficam (attachments-data)'
  diz "$onde" "$t" 'FINTRACK_ATTACHMENTS_DIR' 'a variável da pasta (FINTRACK_ATTACHMENTS_DIR)'
  diz "$onde" "$t" '(não há|sem|nenhum)[^.]{0,30}antivírus' 'que não há antivírus'
  diz "$onde" "$t" '(não há|sem|nenhum|não tem)[^.]{0,30}(backup|cópia de segurança)' 'que o volume não tem cópia de segurança'
  diz "$onde" "$t" 'PDF[^.]{0,20}PNG[^.]{0,20}JPEG' 'os tipos aceitos'
  diz "$onde" "$t" '(pelos|nos) (próprios )?bytes|conteúdo do arquivo' 'que o tipo sai dos bytes'
  diz "$onde" "$t" 'Content-Disposition: attachment' 'que o download sai como anexo'
  diz "$onde" "$t" '(dono|próprio usuário|de outr[ao] (pessoa|usuário))[^.]{0,120}|404' 'quem pode baixar'

  # o alcance da LGPD: os dados da Fase 2 nomeados nos dois lados. mata: tabela nova esquecida num deles
  lgpd_export="$(subsecao "$SEG" 'Exportação dos dados' | corrida)"
  lgpd_expurgo="$(subsecao "$SEG" 'Exclusão da conta' | corrida)"
  for dado in contas 'transações' categorias regras tags 'recorrências' comprovantes; do
    diz "docs/security.md: 'Exportação dos dados'" "$lgpd_export" "$dado" "que leva: $dado"
    diz "docs/security.md: 'Exclusão da conta'" "$lgpd_expurgo" "$dado" "que o expurgo apaga: $dado"
  done
  diz "docs/security.md: 'Exportação dos dados'" "$lgpd_export" 'sem os (arquivos|bytes)|não (leva|inclui|traz) os (arquivos|bytes)' \
    'que os arquivos dos comprovantes não vão'
  diz "docs/security.md: 'Exportação dos dados'" "$lgpd_export" '(inclusive|também)[^.]{0,60}(excluíd|apagad)|(excluíd|apagad)[^.]{0,60}(também|entram|vão)' \
    'que o que foi excluído e ainda está guardado também vai'
  diz "docs/security.md: 'Exclusão da conta'" "$lgpd_expurgo" '(apag)[^.]{0,120}arquivos|arquivos[^.]{0,80}apag' 'que os arquivos são apagados'
  diz "docs/security.md: 'Exclusão da conta'" "$lgpd_expurgo" 'arquivo[^.]{0,160}log|log[^.]{0,160}arquivo' \
    'o que acontece com o arquivo que não sai do disco (fica, com registro no log)'
  # M-0075. mata: texto que ainda declara o buraco fechado; varredura sem dizer quando roda ou o que ela apaga
  onde="docs/security.md: 'Exclusão da conta'"
  diz "$onde" "$lgpd_expurgo" 'varredura[^.]{0,200}(hora em hora|a cada hora)|(hora em hora|a cada hora)[^.]{0,200}varredura' \
    'que uma varredura de hora em hora tenta de novo'
  diz "$onde" "$lgpd_expurgo" '(só|apenas|somente)[^.]{0,160}(conta|pasta)[^.]{0,80}expurgad' \
    'que a varredura só apaga pasta de conta expurgada'
  grep -qiE 'não há nova tentativa|ficam sem registro' <<< "$lgpd_expurgo" \
    && falha "$onde ainda diz que não há nova tentativa ou que os arquivos ficam sem registro"
fi
if [ -f "$README" ]; then
  t="$(secao "$README" "$RESUMO" | corrida)"
  onde="README.md: '$RESUMO'"
  # mata: README que não conta saldo, parcela, recorrência ou os limites do volume, ou não leva à explicação
  diz "$onde" "$t" 'saldo' 'como o saldo anda'
  diz "$onde" "$t" 'parcela' 'as parcelas'
  diz "$onde" "$t" 'recorrência' 'as recorrências'
  diz "$onde" "$t" 'attachments-data' 'o volume dos comprovantes'
  diz "$onde" "$t" 'antivírus' 'que não há antivírus'
  diz "$onde" "$t" 'backup|cópia de segurança' 'que não há cópia de segurança'
  diz "$onde" "$t" '\]\(docs/security\.md' 'onde está o detalhe (link para docs/security.md)'
fi

# --- 8. cookie de refresh ---------------------------------------------------------------------------------------------
# mata: atributo do cookie descrito diferente do código (SameSite=Lax, outro nome ou Path), ou omitido; e o valor errado num
# lugar da seção (só no bloco ou só na prosa) com o certo noutro
resposta="$JAVA/auth/api/RespostaDeSessao.java"
nome="$(sed -nE 's/.* COOKIE = "([^"]+)".*/\1/p' $resposta)"
path="$(sed -nE 's/.* CAMINHO_DO_COOKIE = "([^"]+)".*/\1/p' $resposta)"
samesite="$(sed -nE 's/.*\.sameSite\("([^"]+)"\).*/\1/p' $resposta)"
[ -n "$nome" ] && [ -n "$path" ] && [ -n "$samesite" ] || falha "fonte: atributos do cookie não encontrados"
if [ -f "$SEG" ]; then
  cookie="$(secao "$SEG" 'Cookie de refresh')"
  for atributo in "$nome" HttpOnly Secure "SameSite=$samesite" "Path=$path"; do
    grep -qF -- "$atributo" <<< "$cookie" || falha "docs/security.md: 'Cookie de refresh' sem '$atributo'"
  done
  # todo `SameSite=` e `Path=` da seção, não só o primeiro que bate; o ponto final da frase não faz parte do valor
  while read -r citado; do
    [ -n "$citado" ] || continue
    case "${citado%%=*}" in
      [Pp]*) esperado="$path" ;;
      *) esperado="$samesite" ;;
    esac
    [ "${citado#*=}" = "$esperado" ] || falha "docs/security.md: 'Cookie de refresh' diz '$citado', e o código, '$esperado'"
  done < <(grep -oiE '(SameSite|Path)=[^[:space:];,`)|]*' <<< "$cookie" | sed -E 's/\.+$//' | sort -u)
fi

# --- 9. o roteiro do README, sem executar (quem executa é o tests/docs/roteiro.sh) ------------------------------------
if [ -f "$README" ]; then
  roteiro="$(secao "$README" "$ROTEIRO")"
  # mata: roteiro sem um dos passos
  for passo in '(^|[^a-z])task up([^a-z:]|$)' '/api/v1/auth/register' '/api/v1/auth/login' '/api/v1/users/me' \
    'TERMS' 'DATA_PROCESSING' 'displayName' 'curl '; do
    grep -qE -- "$passo" <<< "$roteiro" || falha "README.md: o roteiro não tem '$passo'"
  done
fi
for doc in "${docs[@]}"; do
  # mata: comando que lê o .env (o `.env.example` pode)
  codigo "$doc" | grep -Eq '(^|[;&|(][[:space:]]*|\$\()(cat|source|\.|grep|sed|awk|cut|head|tail|less|export \$\(.*)[[:space:]][^|;]*\.env([[:space:]"'"'"')]|$)|--env-file[ =]\.env([[:space:]]|$)' \
    && falha "${doc#"$DOCS_RAIZ"/}: comando que lê o .env"
  # mata: senha de exemplo curta ou sem o prefixo que o gitleaks e o hook aceitam
  while read -r senha; do
    [ -n "$senha" ] || continue
    case "$senha" in
      exemplo*|test*|fake*|dummy*) [ "${#senha}" -ge 12 ] || falha "${doc#"$DOCS_RAIZ"/}: senha de exemplo com menos de 12 caracteres" ;;
      *) falha "${doc#"$DOCS_RAIZ"/}: senha literal sem prefixo exemplo/test/fake/dummy" ;;
    esac
  done < <(codigo "$doc" | grep -oE '("(password|currentPassword|newPassword)"[[:space:]]*:[[:space:]]*"|SENHA=["'"'"']?)[^"'"'"'$%<[:space:]]+' \
    | sed -E "s/^.*[:=][[:space:]]*[\"']?//")
done

if [ "$falhas" -gt 0 ]; then
  echo "$falhas verificação(ões) falharam"
  exit 1
fi
echo "documentação: seções, alvos, rotas, variáveis, caminhos, matriz e limites conferem com a fonte"
