#!/usr/bin/env python3
"""A metade MECÂNICA do confronto expectativa × diff (`task confrontar [id]`).

Para cada mudança `em-execucao`/`confrontada` (ou a de `id` dado), compara o que mudou no repositório
com o que a expectativa declarou:

  - arquivos tocados ⊆ `arquivos:` (+ os sempre permitidos)?      → fora do escopo listados
  - `testes:` declarados existem no disco?                          → expectativa sem teste é prosa
  - `artefatos:` declarados foram tocados?                          → regra "artefato no mesmo commit"

O que mudou = arquivos não commitados (working tree + índice) ∪ commits desde `expectativa_commit:`,
quando o frontmatter o registra. Com `--ate <sha>` (ou `ultimo_commit:` no frontmatter), o que mudou é
só `expectativa_commit..<sha>`, sem o não commitado: com duas fichas em sequência, a primeira deixa de
acusar os arquivos da segunda (o achado do confronto da M-0045). Com `--desde <sha>` (ou `inicio_commit:`
no frontmatter), a janela abre em `<sha>` em vez de `expectativa_commit`: quando a expectativa foi commitada antes
dos commits de outra ficha, estes deixam de ser acusados (o achado do confronto da M-0002 do sistema-financeiro).

Janela que o git não resolve, ou sem nenhum arquivo a comparar além da ficha e do `TODO.md`, é DIVERGE: não achar nada
fora do escopo só vale quando algo foi olhado. O arquivo fora do escopo que outra ficha ABERTA declara por caminho exato
em `testes:` ou `arquivos:` sai do FORA e aparece como `~`, com o dono; glob alheio não desconta, porque um
`src/main/**` vizinho esconderia produção fora do escopo.

Sai com 1 em DIVERGE. A metade SEMÂNTICA — "fez o que foi pedido, e
só isso?" — é do `qa-tester`, que lê este relatório, roda a suíte e escreve o veredito na mudança.

O limite, escrito (achado na ADR-0025): do artefato, ele confere QUE mudou, nunca ONDE. Uma linha
qualquer no `api.yml` satisfaz o `✓`, mesmo que a rota da ficha continue descrita como antes. Saber
onde pediria amarrar cada fonte a uma seção do artefato, e isso é a metade semântica: o `qa-tester`
lê o diff do artefato. Um `# comentário` nas listas do frontmatter é comentário, não item.
"""

import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check_escopo_lib import SEMPRE, campo, frontmatter, glob_para_regex, lista  # noqa: E402


ABERTAS = ("expectativa", "em-execucao", "confrontada")


class JanelaInvalida(Exception):
    """O git não resolveu o intervalo da janela."""


def git(*args, root):
    r = subprocess.run(["git", *args], cwd=root, capture_output=True, text=True)
    return r.stdout if r.returncode == 0 else ""


def da_janela(root: str, intervalo: str) -> set:
    r = subprocess.run(["git", "diff", "--name-only", intervalo, "--"], cwd=root, capture_output=True, text=True)
    if r.returncode != 0:
        raise JanelaInvalida(intervalo)
    return {l.strip() for l in r.stdout.splitlines() if l.strip()}


def fichas(pasta: str) -> list:
    """(nome do arquivo, frontmatter) de cada ficha, em ordem."""
    return [(nome, frontmatter(open(os.path.join(pasta, nome), encoding="utf-8").read()))
            for nome in sorted(os.listdir(pasta)) if nome.endswith(".md") and nome not in ("README.md", "TEMPLATE.md")]


def donos_alheios(todas: list, atual: str) -> dict:
    """Caminho exato -> id da outra ficha aberta que o declara em `testes:` ou `arquivos:`."""
    donos = {}
    for nome, fm in todas:
        if nome == atual or campo(fm, "status") not in ABERTAS:
            continue
        for item in lista(fm, "testes") + lista(fm, "arquivos"):
            if not ("*" in item or "?" in item or item.endswith("/")):
                donos.setdefault(item, campo(fm, "id") or nome)
    return donos


def mudados(root: str, desde: str, ate: str = "") -> set:
    if ate:
        return da_janela(root, f"{desde or ate + '~1'}..{ate}")
    arquivos = set()
    for l in git("status", "--porcelain", "--untracked-files=all", root=root).splitlines():
        if len(l) > 3:
            caminho = l[3:].strip()
            if " -> " in caminho:
                caminho = caminho.split(" -> ", 1)[1]
            arquivos.add(caminho.strip('"'))
    if desde:
        arquivos |= da_janela(root, f"{desde}..HEAD")
    return arquivos


def main() -> int:
    root = os.environ.get("CLAUDE_PROJECT_DIR") or os.getcwd()
    args = sys.argv[1:]
    opcoes = {}
    for nome_opcao in ("--ate", "--desde"):
        if nome_opcao in args:
            i = args.index(nome_opcao)
            opcoes[nome_opcao] = args[i + 1] if i + 1 < len(args) else ""
            args = args[:i] + args[i + 2 :]
    ate_da_linha = opcoes.get("--ate", "")
    desde_da_linha = opcoes.get("--desde", "")
    alvo = args[0] if args else ""
    pasta = os.path.join(root, "docs", "mudancas")
    if not os.path.isdir(pasta):
        print("docs/mudancas/ não existe — nada a confrontar."); return 0
    rc = 0; achou = False
    todas = fichas(pasta)
    for nome, fm in todas:
        status = campo(fm, "status")
        if alvo:
            if alvo not in nome and alvo != campo(fm, "id"):
                continue
        elif status not in ("em-execucao", "confrontada"):
            continue
        achou = True
        globs = lista(fm, "arquivos"); testes = lista(fm, "testes"); artefatos = lista(fm, "artefatos")
        desde = desde_da_linha or campo(fm, "inicio_commit") or campo(fm, "expectativa_commit")
        ate = ate_da_linha or campo(fm, "ultimo_commit")
        janela = (f" desde {desde[:10] or '?'} até {ate[:10]}" if ate
                  else f" desde {desde[:10]}" if desde else " — só o não commitado")
        print(f"\n== {nome} ({status}){janela} ==")
        try:
            tocados = mudados(root, desde, ate)
        except JanelaInvalida as e:
            print(f"  referência inválida: {e}")
            print("  → DIVERGE (mecânico) — o git não resolve a janela, e nada foi comparado")
            rc = 1
            continue
        regexes = [glob_para_regex(g) for g in globs]
        declarados = set(testes) | set(artefatos)   # o que a expectativa nomeou tambem e escopo
        fora = sorted(a for a in tocados if not (a.startswith(SEMPRE) or a == "TODO.md" or a in declarados or any(r.match(a) for r in regexes)))
        donos = donos_alheios(todas, nome)
        descontados = [a for a in fora if a in donos]
        fora = [a for a in fora if a not in donos]
        comparados = [a for a in tocados
                      if not (a.startswith("docs/mudancas/") or a == "TODO.md" or a in descontados)]
        dentro = sorted(a for a in tocados if any(r.match(a) for r in regexes))
        testes_faltando = [t for t in testes if not os.path.exists(os.path.join(root, t))]
        artefatos_parados = [a for a in artefatos if not any(map(glob_para_regex(a).match, tocados))]
        print(f"  dentro do escopo: {len(dentro)} arquivo(s)")
        for a in dentro: print(f"    ✓ {a}")
        if fora:
            print(f"  FORA do escopo: {len(fora)}")
            for a in fora: print(f"    ✗ {a}")
        if descontados:
            print(f"  descontado(s) de FORA por outra ficha aberta: {len(descontados)}")
            for a in descontados: print(f"    ~ {a} ({donos[a]})")
        if not comparados:
            print("  nenhum arquivo comparado: a janela não tem nada além da ficha, do TODO.md e do que é de outra ficha")
        if testes_faltando:
            print("  testes declarados que NÃO existem:")
            for t in testes_faltando: print(f"    ✗ {t}")
        if artefatos_parados:
            print("  artefatos declarados que NÃO mudaram:")
            for a in artefatos_parados: print(f"    ✗ {a}")
        diverge = bool(fora or testes_faltando or artefatos_parados or not comparados)
        print("  → " + ("DIVERGE (mecânico) — cada ✗ é escopo ampliado sem escrever, expectativa sem teste, ou artefato parado; janela sem arquivo comparado também diverge" if diverge else "CONFORME (mecânico) — falta o veredito do qa-tester: a suíte ficou verde, o comportamento é o pedido, e o artefato mudou ONDE devia? (aqui só se confere que mudou)"))
        rc = 1 if diverge else rc
    if not achou:
        print("Nenhuma mudança em execução em docs/mudancas/. Para abrir uma: /expectativa <pedido>.")
    return rc


if __name__ == "__main__":
    sys.exit(main())
