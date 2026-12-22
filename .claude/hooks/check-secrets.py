#!/usr/bin/env python3
"""BLOQUEIA segredo literal em codigo e token guardado onde o browser le.

Dois riscos, mesmo hook porque a correcao e a mesma familia:
  1. Credencial hardcoded — vaza no git, e num front vaza tambem no BUNDLE que o browser baixa.
  2. Token de sessao em localStorage/sessionStorage — qualquer XSS vira roubo de sessao. O token
     vive em cookie httpOnly emitido pelo servidor.

Onde valor com forma de segredo e legitimo: `config.json` -> `caminhos_sinteticos` (testes,
fixtures) e arquivos `.md`/`.example`. A checagem 2 se desliga em projeto sem browser:
`config.json` -> `segredos.storage_do_browser: false`.

A chave conta tambem entre aspas (JSON, inclusive escapado dentro de String Java) e, em YAML e
`.properties`, o valor sem aspas tambem e julgado (vazio, `${...}`, `$(...)`, mapa/lista em linha e
nome de tipo nao sao literal). Placeholder inerte e so o que a allowlist da `.gitleaks.toml` libera:
prefixo `test`, `fake`, `dummy`, `exemplo` ou `segredo`, mais as formas dinamicas (`${`,
`process.env`, `import.meta.env`, `os.environ`, `useRuntimeConfig`, `<...>`). Lista mais larga que a
do gitleaks so empurra o achado para o CI (M-0026).

3. Segredo SEM LITERAL EM LUGAR NENHUM (`config.json` -> `segredos.sem_literal_em_lugar_nenhum`):
   para os nomes dessa lista, a excecao acima nao existe. Vale em todo arquivo — teste, fixture,
   `.example`, compose, Taskfile, `.md` — e em linha de comentario, sem placeholder que passe: uma
   chave "de teste" conhecida e justamente o risco. O valor e o proximo token depois
   de `:` ou `=`. Bloqueia o literal entre aspas nao vazio e o token sem aspas de 32+ caracteres de
   chave; passa o vazio, `${...}`, `$(...)`, `process.env...`, chamada de funcao e identificador
   curto. A crase so abre valor em JavaScript/TypeScript: em Markdown ela fecha o trecho de codigo.
"""

import re
import sys

sys.path.insert(0, __file__.rsplit("/", 1)[0])
from _hooklib import (  # noqa: E402
    added_text,
    block,
    caminho_sintetico,
    config,
    is_write_tool,
    read_input,
    rel_path,
)

SECRET_NAMES = r"(?:JWT_SECRET|SECRET|PASSWORD|PASSWD|API_KEY|APIKEY|TOKEN|PRIVATE_KEY|CLIENT_SECRET|SENHA)"

# Chave com nome de segredo, opcionalmente entre aspas (crua ou escapada, como num JSON dentro de String
# Java); entre aspas, o nome aceita `-` e `.` (`"db-password"`, `"spring.datasource.password"`). Num
# ternario (`? "password" : "text"`) o texto entre aspas antes de `:` nao e chave.
CHAVE = re.compile(
    rf"(?:(?P<abre>\\?['\"`])(?P<qchave>[\w.-]*{SECRET_NAMES}[\w.-]*)(?P=abre)"
    rf"|\b\w*{SECRET_NAMES}\w*\b)\s*[:=]\s*",
    re.IGNORECASE,
)
NAO_E_CHAVE_ENTRE_ASPAS = re.compile(r"\?\s*$")
VALOR_ASPAS = re.compile(r"(\\?['\"`])((?:(?!\1)[^\n])*?)\1")

URI = re.compile(r"(mongodb(?:\+srv)?|redis|postgres(?:ql)?|mysql|amqp)://[^\s'\"`:/]+:[^\s'\"`@]+@")

# Allowlist da .gitleaks.toml (os cinco prefixos) e as formas dinamicas. Nada alem disso: palavra que
# o hook libera e o gitleaks acusa so empurra o achado para o CI (M-0026, causa M-0025 R).
PLACEHOLDER = re.compile(
    r"^(?:process\.env|import\.meta\.env|useRuntimeConfig|os\.environ|<[^>]+>|\$\{|"
    r"test|fake|dummy|exemplo|segredo)",
    re.IGNORECASE,
)

# Em YAML e .properties o valor sem aspas tambem e literal; em codigo, valor sem aspas e identificador.
SEM_ASPAS_JULGADO = (".yml", ".yaml", ".properties")
SEM_ASPAS_INERTE = ("${", "$(")
# Mapa/lista em linha e indicador de bloco do YAML; `{noop}...` (prefixo de senha do Spring) nao e mapa.
SEM_ASPAS_ESTRUTURA = re.compile(r"\{[^{}]*:[^{}]*\}|\[.*\]|[|>][-+]?")
NOMES_DE_TIPO = {"string", "text", "varchar", "char", "bytea", "binary", "true", "false", "null", "~"}

STORAGE = re.compile(
    r"(localStorage|sessionStorage)\s*[.\[]\s*['\"`]?\w*(token|jwt|auth|bearer|senha|password)",
    re.IGNORECASE,
)
STORAGE_SET = re.compile(r"(localStorage|sessionStorage)\.setItem\s*\(", re.IGNORECASE)
TOKEN_WORD = re.compile(r"token|jwt|bearer|access", re.IGNORECASE)

JS = (".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs")
VALOR_ENTRE_ASPAS_JS = re.compile(r"""(["'`])([^"'`\n]*)["'`]""")
VALOR_ENTRE_ASPAS = re.compile(r"""(["'])([^"'\n]*)["']""")
VALOR_SEM_ASPAS = re.compile(r"[^\s,;})`]*")
CHAVE_LONGA = re.compile(r"[A-Za-z0-9+/_=-]{32,}")
DINAMICO = ("${", "$(", "process.env", "import.meta.env", "os.environ")


def tem_literal(path: str, line: str) -> bool:
    """A linha atribui valor literal, sem prefixo liberado, a uma chave com nome de segredo."""
    sem_aspas_julgado = path.endswith(SEM_ASPAS_JULGADO)
    for m in CHAVE.finditer(line):
        if m.group("qchave") and NAO_E_CHAVE_ENTRE_ASPAS.search(line[: m.start()]):
            continue
        resto = line[m.end():]
        aspas = VALOR_ASPAS.match(resto)
        if aspas:
            valor = aspas.group(2).strip()
        elif sem_aspas_julgado:
            valor = re.split(r"\s+#", resto, maxsplit=1)[0].strip()
            # Frase com espaco e prosa (mensagem de bundle), nao a palavra solta do G1 da M-0026.
            if (not valor or valor.startswith(SEM_ASPAS_INERTE) or valor.lower() in NOMES_DE_TIPO
                    or SEM_ASPAS_ESTRUTURA.fullmatch(valor) or re.search(r"\s", valor)):
                continue
        else:
            continue
        if len(valor) >= 4 and not PLACEHOLDER.match(valor):
            return True
    return False


def literais_proibidos(nomes: list, path: str, text: str) -> list:
    """Os nomes que nunca recebem literal, em linha nenhuma. O achado NAO repete o valor."""
    if not nomes:
        return []
    atribuicao = re.compile(r"\b((?:" + "|".join(map(re.escape, nomes)) + r")\w*)[\"']?\s*[:=]\s*")
    entre_aspas = VALOR_ENTRE_ASPAS_JS if path.endswith(JS) else VALOR_ENTRE_ASPAS
    achados = []
    for numero, line in enumerate(text.splitlines(), start=1):
        for m in atribuicao.finditer(line):
            resto = line[m.end():]
            aspas = entre_aspas.match(resto)
            if aspas:
                dentro = aspas.group(2).strip()
                literal = bool(dentro) and not dentro.startswith(DINAMICO)
            else:
                literal = bool(CHAVE_LONGA.fullmatch(VALOR_SEM_ASPAS.match(resto).group(0)))
            if literal:
                achados.append(f"`{m.group(1)}` atribuida a literal (linha {numero}) — o valor nao e repetido aqui")
    return achados


def main() -> None:
    data = read_input()
    if not is_write_tool(data):
        sys.exit(0)

    path = rel_path(data)
    text = added_text(data)
    segredos = config().get("segredos") or {}
    findings = []

    # Doc e fixture citam segredo em prosa e em exemplo; acusar isso e acusar o correto.
    literal_vale = not path.endswith(".md") and not caminho_sintetico(path)
    checa_storage = literal_vale and segredos.get("storage_do_browser", True)

    for line in text.splitlines():
        if line.lstrip().startswith(("//", "*", "#", "<!--")):
            continue
        if literal_vale and tem_literal(path, line):
            findings.append(f"segredo literal: {line.strip()[:100]}")
        if URI.search(line) and not path.endswith((".md", ".example")):
            findings.append(f"URI com credencial embutida: {line.strip()[:100]}")
        if checa_storage and (
            STORAGE.search(line) or (STORAGE_SET.search(line) and TOKEN_WORD.search(line))
        ):
            findings.append(f"token em storage do browser: {line.strip()[:100]}")

    sem_excecao = literais_proibidos(segredos.get("sem_literal_em_lugar_nenhum") or [], path, text)
    findings.extend(sem_excecao)

    if findings:
        howto = (
            segredos.get("como_corrigir")
            or "Segredo vem de variavel de ambiente lida no servidor, nunca de literal no codigo.\n"
            "Token de sessao vive em cookie httpOnly emitido pelo servidor — nunca em\n"
            "localStorage/sessionStorage/estado global."
        )
        if sem_excecao:
            howto += (
                "\n\nEste nome NUNCA recebe literal — nem em teste, fixture, .example, compose ou doc, nem\n"
                "em comentario, nem 'de desenvolvimento': chave conhecida e a que um dia aparece em stage.\n"
                "    no teste:    gere em tempo de execucao, ex. randomBytes(48).toString('base64url')\n"
                "    no compose:  referencie o ambiente, ex. ${NOME:-}\n"
                "    no .example: deixe vazio, ex. NOME=\n"
                "    na maquina:  o alvo do Taskfile que grava no .env ignorado pelo git, sem imprimir\n"
                "    no ambiente: quem gera e sela o valor e o Arthur, nunca o agente"
            )
        block("segredo em codigo ou token no browser", findings, howto)
    sys.exit(0)


if __name__ == "__main__":
    main()
