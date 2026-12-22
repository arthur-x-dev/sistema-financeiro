# Hook de segredos e `task` aninhado

Vale para script chamado pelo `Taskfile.yml`, para código ou fixture com nome de segredo e para bloqueio inesperado do hook.
Origem: M-0026 (`docs/mudancas/M-0026-hook-de-segredos-e-secrets-no-check.md`, seções «Buraco declarado» e `## Confronto`).

## 1. `task` do snap, aninhado, com stdout em arquivo morre calado

Na máquina do Arthur o `task` é o 3.55.0, instalado como snap classic. Um `task X` chamado de dentro de outro `task`, com a
saída redirecionada para **arquivo** (`task X > f 2>&1`), sai com código **201** sem imprimir nada, nem com `--verbose`.

- Com pipe funciona (`task X 2>&1 | cat > f`). Fora de um `task`, também.
- Já descartados: o `/tmp` (snap classic não o isola), o `TMPDIR` e as variáveis `SNAP_*` (testado removendo-as).
- No CI o `task` vem do `go-task/setup-task` e não tem o problema.

Regras práticas:

- script chamado por alvo do Taskfile que chama `task` captura a saída **por pipe** (com `set -o pipefail`, para não perder o
  código de saída);
- teste que só confere «saiu diferente de zero» passa com o `task` quebrado. Confira a saída esperada: o
  `tests/secrets/gitleaks.sh` faz `grep 'leaks found: [1-9]'`.

## 2. O que o `.claude/hooks/check-secrets.py` vê

Julga o valor atribuído a chave com nome de segredo (`password`, `senha`, `secret`, `token`, `api_key` e afins):

- chave entre aspas, inclusive com `-` ou `.` no nome e em JSON escapado dentro de String;
- valor sem aspas em `.yml`, `.yaml` e `.properties`. Em código, valor sem aspas é identificador.

Libera:

- os prefixos da `.gitleaks.toml` (`test`, `fake`, `dummy`, `exemplo`, `segredo`, sem diferenciar maiúsculas) e as formas
  dinâmicas (`${`, `process.env`, `import.meta.env`, `os.environ`, `useRuntimeConfig`, `<...>`);
- em YAML e properties sem aspas: vazio, `${...}`, `$(...)`, mapa `{k: v}` ou lista `[...]` em linha, indicador de bloco,
  nome de tipo e frase com espaço (prosa). **Senha com espaço e sem aspas passa**;
- o ternário (`? "password" : ...`), quando o `?` está na mesma linha;
- valor com menos de 4 caracteres e linha de comentário.

Não olha `.md` nem caminho sintético (`caminhos_sinteticos` e `sufixos_sinteticos` do `.claude/hooks/config.json`). A exceção são os
nomes de `sem_literal_em_lugar_nenhum`, no mesmo arquivo, que não recebem literal em lugar nenhum.

### Falsos positivos previstos, sobretudo quando o `frontend/` nascer

Riscos do segundo confronto; nenhum arquivo os tinha em 2026-12-22:

- tradução em i18n: `"auth.password": "<rótulo>"`;
- dependência no `package.json`: `"js-tokens": "<versão>"`;
- ternário com o `?` na linha anterior;
- em YAML sem aspas, `$VAR` sem chaves e `*âncora`.

## 3. Ficha e doc: o hook deixa passar, o gitleaks acusa depois do commit

O `task secrets` só vê **commits**, e o hook não olha `.md`. Uma ficha que cita valor de senha passa na escrita e no
`task check` anterior ao commit, e o gitleaks a acusa depois (incidente de causa proposta `E` na
`docs/mudancas/M-0025-gitleaks-verde-no-pr-8.md`). Em `.md`, descreva o valor ou escreva `<valor>`; depois de commitar a
ficha, rode `task secrets` **antes** de qualquer push, enquanto o commit ainda pode ser emendado.
