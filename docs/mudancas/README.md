# Mudanças — o elo pedido → expectativa → diff

Toda mudança de produto deste repositório tem uma ficha aqui, escrita **antes** do código. A ficha diz
o que deve mudar, onde, e como se prova; o confronto depois compara o diff com ela. Modelo:
[`TEMPLATE.md`](TEMPLATE.md).

## Nome e id

`M-NNNN-<slug>.md`, com id sequencial de quatro dígitos (`M-0001-escolhe-a-stack.md`). O id é o que os
commits citam, inclusive os de `.claude/**` (`causa: M-NNNN <letra>`, regra 3 do `CLAUDE.md`).

## Ciclo de vida (`status:`)

| Status | Quem muda | Quando | O que o hook de escopo faz |
|---|---|---|---|
| `expectativa` | `qa-tester` | ficha e testes vermelhos escritos, à espera da aprovação do Arthur | nada |
| `em-execucao` | loop principal | o Arthur aprovou; commit `test(...)` feito e gravado em `expectativa_commit:` | recusa escrita fora de `arquivos:` |
| `confrontada` | `qa-tester` | `/confrontar` escreveu o `## Confronto` com o veredito | nada |
| `fechada` | loop principal | `/session-end` com veredito CONFORME e os commits registrados | nada |

Sempre liberados, mesmo com ficha em execução: `docs/mudancas/**`, `TODO.md` e `.claude/**`
(`check_escopo_lib.SEMPRE`).

## O confronto

`task confrontar -- <id>` é a metade mecânica: arquivo fora de `arquivos:` (causa `I`), teste declarado
que não existe (`E`), artefato que não acompanhou (`R`). A janela vai de `expectativa_commit` ao `HEAD`,
mais o não commitado; `--desde <sha>`/`inicio_commit:` abre a janela depois e `--ate <sha>`/`ultimo_commit:`
fecha antes, quando os commits de outra ficha caem no meio. Referência que o git não resolve, ou janela sem nenhum
arquivo além da ficha e do `TODO.md`, é DIVERGE: nada foi comparado. O arquivo fora do escopo que outra ficha aberta
(`expectativa`, `em-execucao` ou `confrontada`) declara por caminho exato em `testes:` ou `arquivos:` é descontado do
FORA e aparece como `~ <arquivo> (M-NNNN)`; glob alheio não desconta. `artefatos:` aceita glob, que só decide se o
artefato está parado e não amplia o escopo. A metade semântica é do `qa-tester`, nunca de
quem implementou: o diff faz o **O quê**, só ele, e os testes de `testes:` viraram verdes **sem terem
sido alterados para passar**. Teste ajustado ao diff é exatamente o que o confronto existe para
impedir, e o relatório mecânico não o pega (os arquivos de `testes:` ficam fora da checagem de escopo):
quem pega é o `qa-tester` lendo o diff dos testes.

Cada item de um DIVERGE recebe uma causa com evidência: `E` expectativa, `I` implementação, `R` regra
ou hook ausente, `D` decisão não tomada, `?` não sei. A causa é proposta pelo `qa-tester` e confirmada
pelo Arthur.
