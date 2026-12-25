---
id: M-0030
titulo: Preservar o UUID inteiro no mascaramento, sem deixar de mascarar o cartão
origem: TODO.md («M-0030, mascaramento confunde UUID com cartão»); LogMascaramentoIT:97 no CI da main (execução 51197335237, job cover)
status: expectativa
expectativa_commit:
arquivos:
  - backend/src/main/java/com/fintrack/shared/logging/Mascaramento.java
  - TODO.md
fora_do_escopo:
  - MascaraDeDetalhes e TrilhaDeAuditoriaJdbc não mudam. A auditoria não tem padrão de cartão próprio, todo texto do details passa por Mascaramento.mascarar.
  - MascaraDeDetalhes devolve Number sem mascarar (um cartão guardado como long sairia inteiro). Defeito anterior, sem relação com UUID, fica para ficha própria.
  - Número de 4 dígitos antes do cartão desloca a janela da regra («2026 4111 1111 1111 1111» deixa o último bloco à mostra). Anterior, fica para ficha própria, salvo o caso em que o número é o fim de um UUID, que é desta ficha.
  - CHAVE_SENSIVEL, EMAIL e CPF não mudam.
  - A coluna correlation_id da auditoria e o correlationId do ProblemDetail não passam por Mascaramento. CorrelationIdIT, TrilhaDeAuditoriaIT, DoisPapeisNoContextoIT, LoginE2E e CadastroE2E não têm a instabilidade e não mudam.
  - backend/src/test/**, que entra no commit da expectativa; a implementação não toca.
testes:
  - backend/src/test/java/com/fintrack/shared/logging/MascaramentoTest.java
  - backend/src/test/java/com/fintrack/shared/audit/MascaraDeDetalhesTest.java
  - backend/src/test/java/com/fintrack/shared/LogMascaramentoIT.java
artefatos: []
regras: [1]
---

## O quê
Um UUID (8-4-4-4-12 hexadecimal, maiúsculo ou minúsculo, sem letra nem dígito colado antes ou depois) sai do
`Mascaramento.mascarar` igual ao que entrou, no log e no `details` da auditoria. Tudo o que era mascarado fora dele
continua mascarado, e o cartão vizinho de um UUID passa a sair inteiro.

## Por quê
`Mascaramento.java:29`, `(?<!\w)(?:\d{4}[ -]?){3}\d{4}(?!\w)`, lê como cartão um bloco de 16 dígitos do UUID. Medido
antes da ficha: corta 0,13% dos UUIDs (1 milhão sorteados). Some o `correlationId` do log e identificadores da trilha
(ADR-0001 seção 2), e o `LogMascaramentoIT` falhou na `main` por isso.

Dentro de um UUID o bloco só cabe em duas posições: os três primeiros grupos (`72298592-1365-4387-…`) e os dois
últimos (`…-9123-123456789012`). No meio não cabe. Com texto ao lado há mais duas: número de 4 dígitos antes do UUID
(`2026 72298592-1365-…`) e depois dele (`…-123456789012 2026`).

A expectativa achou também **vazamento** no código atual: quando o UUID termina em 12 dígitos e é seguido de um cartão,
o fim do UUID consome o primeiro bloco do cartão e os outros 12 dígitos saem em claro
(`…-a123-[MASCARADO] 1111 1111 1111`). Com hífen entre os dois acontece o mesmo.

## Como
A regra de cartão passa a enxergar o UUID inteiro como uma unidade que não é tocada nem doa dígitos a um cartão. A
forma da expressão é do implementador (a sugestão é mascarar o cartão só nos trechos **entre** os UUIDs). Duas formas
que parecem servir e não servem:

- ignorar o casamento de cartão que encosta num UUID: o cartão depois do UUID sai inteiro em claro;
- uma alternação só, `UUID|cartão`: o número antes do UUID (`2026 72298592-1365-…`) ainda engole o começo dele.

Trocar as bordas por «sem hífen vizinho» também não: `cartao-4111-1111-1111-1111` vazaria.

`CHAVE_SENSIVEL` continua rodando antes, então `token=<uuid>` continua mascarado. O Javadoc da classe passa a dizer que
UUID é preservado.

Limite aceito: 16 dígitos escritos **dentro** de algo com a forma inteira de UUID
(`41111111-1111-1111-0000-000000000000`) deixam de ser mascarados.

## Casos
`MascaramentoTest`:

- `deve_devolver_o_uuid_inteiro_…` (11 linhas, vermelhas) · prova: as duas posições, os vizinhos numéricos, hífen e
  sublinhado colados, dois UUIDs na linha · mata: preservar só o começo ou só o fim, só minúsculas, só o primeiro UUID,
  borda `\w` ou `[\w-]` no UUID, alternação `UUID|cartão`.
- `deve_mascarar_o_cartao_inteiro_…` (vermelho) · prova: o fim do UUID não consome o cartão · mata: o código atual e
  «ignorar o casamento que encosta num UUID».
- `deve_continuar_mascarando_…` · guarda contra vazamento, 9 linhas; a `UUID-cartão` é vermelha, as outras 8 já passam:
  - `cartão depois de UUID`, `cartão antes de UUID` · prova: a linha com UUID ainda mascara o cartão · mata: pular a
    linha que tem UUID.
  - `UUID-cartão` (vermelha) · prova: hífen entre os dois não vaza · mata: o código atual.
  - `cartão-UUID` · prova: o cartão colado antes do UUID some · mata: ignorar o que tem hífen e hexadecimal depois.
  - `hífen antes do cartão`, `hífen depois do cartão` · prova: hífen vizinho não protege · mata: borda «sem hífen».
  - `começo de UUID sem o resto` · prova: só a forma inteira protege · mata: isentar o prefixo 8-4-4.
  - `último grupo longo demais` · prova: o UUID tem borda · mata: reconhecer UUID sem olhar o que vem depois.
  - `UUID em chave sensível` · prova: o segredo com cara de UUID some · mata: proteger o UUID antes de
    `CHAVE_SENSIVEL`.

`MascaraDeDetalhesTest` (vermelho) · prova: no `details`, o UUID como objeto, em lista e em mapa aninhado chega inteiro,
e cartão e `token` continuam mascarados · mata: a correção feita só no caminho do log.

`LogMascaramentoIT` (o caso do JSON, vermelho) · prova: o `correlationId` do MDC chega inteiro ao JSON · mata: a correção
que não vale no customizer do log. Os quatro marcadores deixaram de ser sorteados (eram `marcador-<uuid>`, com a mesma
instabilidade).

## Pronto quando
- [ ] `task test:filtro -- 'Mascara*Test'` sem falha (14 vermelhos em `expectativa_commit`)
- [ ] `task test:it` sem falha (1 vermelho em `expectativa_commit`, no `LogMascaramentoIT`)
- [ ] `task test`, `task verify` e `task lint` verdes
- [ ] `task mutation:diff` sem mutante sobrevivente em `Mascaramento`
- [ ] o item M-0030 do `TODO.md` fechado

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._

- `task confrontar`: CONFORME | DIVERGE (colar o relatório)
- Suíte: `<comando>` → verde? o que ficou vermelho?
- O diff faz o **O quê**? Só isso? O que entrou a mais, o que ficou de fora:
- **Veredito: CONFORME | DIVERGE**
- **Causa** (uma por item, com a evidência; sem evidência, `?`):
- Commits:
