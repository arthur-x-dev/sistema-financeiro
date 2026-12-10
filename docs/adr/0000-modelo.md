# ADR-NNNN — <decisão, em uma linha, no presente: «X é feito com Y»>

- **Status:** proposto | aceito em AAAA-MM-DD | superado por ADR-NNNN
- **Data:** AAAA-MM-DD
- **Origem:** <pedido do Arthur em AAAA-MM-DD | ficha M-NNNN (causa `D`) | ADR-NNNN>
- **Depende de resposta do Arthur:** não | sim — <a pergunta>

## Contexto

O problema e as forças em jogo, com endereço (pedido, arquivo, ficha). O que torna esta decisão cara
de mudar depois. Quem lê sem ter estado na conversa precisa entender por que havia uma escolha a fazer.

## Decisão

O que fica decidido, em frases verificáveis. Nomes concretos: tabela, coluna, rota, alvo do
`Taskfile.yml`, variável de ambiente. Se a decisão tem regra que um teste pode provar, escreva a regra
de forma que o `qa-tester` consiga transformá-la em caso.

## Consequências

- O que passa a ser verdade (e o que passa a ser proibido).
- O que fica mais caro.
- O que cada agente precisa saber: `implementador`, `qa-tester`, `docs-writer`.
- Ajustes em `.claude/**` que a decisão pede (só a lista; quem aplica é o loop principal).

## Alternativas rejeitadas

- **<alternativa>** — por que não, em uma ou duas linhas.

---

Regras deste modelo:

1. ADR aceito não se reescreve. Decisão que mudou vira ADR novo, e o antigo ganha
   `Status: superado por ADR-NNNN` — a única linha que se edita num ADR aceito.
2. Resposta do Arthur a uma pergunta em aberto fecha a pergunta aqui, com a data, enquanto o ADR está
   `proposto`; depois de aceito, vira ADR novo.
3. Todo ADR entra no índice [`README.md`](README.md).
