---
id: M-0030
titulo: Preservar o UUID inteiro no mascaramento, sem deixar de mascarar o cartão
origem: TODO.md («M-0030, mascaramento confunde UUID com cartão»); LogMascaramentoIT:97 no CI da main (execução 51197335237, job cover)
status: fechada
expectativa_commit: 72cb725
ultimo_commit: 541d8ae
arquivos:
  - backend/src/main/java/com/fintrack/shared/logging/Mascaramento.java
  - TODO.md
fora_do_escopo:
  - MascaraDeDetalhes e TrilhaDeAuditoriaJdbc não mudam. A auditoria não tem padrão de cartão próprio, todo texto do details passa por Mascaramento.mascarar.
  - MascaraDeDetalhes devolve Number sem mascarar (um cartão guardado como long sairia inteiro). Defeito anterior, sem relação com UUID, fica para ficha própria.
  - (emenda) Formatos que a regra de cartão nunca cobriu, com ou sem UUID, continuam fora: cartão colado em «_» ou em letra, separador que não é espaço nem hífen, número de dígitos que não fecha em blocos de 4. O número de 4 dígitos antes do cartão deixou de estar fora do escopo.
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

(emenda) Cartão é **16 ou mais** dígitos em blocos de 4 (colados, com espaço ou hífen): o número de 4 dígitos ao lado,
antes ou depois, não desloca mais a regra e some junto. «Continua mascarado» vale para dado sensível: os dígitos de um
UUID e o número antes dele, que a regra antiga apagava por engano, passam a sair.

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

(emenda) O 1º confronto (DIVERGE) achou um vazamento que a primeira versão da ficha não previu:
`<uuid terminado em 12 dígitos> 1234 4111 1111 1111 1111` saía `<uuid> [MASCARADO] 1111`. A regra antiga só escondia os
quatro últimos porque o UUID doava dígitos. Sem UUID o defeito já existia (`2026 4111 1111 1111 1111` →
`[MASCARADO] 1111`) e estava adiado; agora entra. O confronto achou também a borda esquerda do UUID sem teste.

## Como
A regra de cartão passa a enxergar o UUID inteiro como uma unidade que não é tocada nem doa dígitos a um cartão. A
forma da expressão é do implementador (a sugestão é mascarar o cartão só nos trechos **entre** os UUIDs). Duas formas
que parecem servir e não servem:

- ignorar o casamento de cartão que encosta num UUID: o cartão depois do UUID sai inteiro em claro;
- uma alternação só, `UUID|cartão`: o número antes do UUID (`2026 72298592-1365-…`) ainda engole o começo dele.

Trocar as bordas por «sem hífen vizinho» também não: `cartao-4111-1111-1111-1111` vazaria.

`CHAVE_SENSIVEL` continua rodando antes, então `token=<uuid>` continua mascarado. O Javadoc da classe passa a dizer que
UUID é preservado.

(emenda) **Decisão do Arthur, 2026-12-25:** a regra de cartão passa a mascarar 16 **ou mais** dígitos em blocos de 4
(colados, com um espaço ou um hífen entre blocos), sem letra, dígito ou «_» colado nas pontas, e a busca continua só nos
trechos entre os UUIDs. A forma da expressão é do implementador. O Javadoc passa a dizer «16 ou mais dígitos em blocos
de 4».

(emenda) A forma literal `(?<!\w)(?:\d{4}[ -]?){3,}\d{4}(?!\w)` **não serve**: no `java.util.regex` o grupo repetido
com separador opcional usa a pilha a cada volta. O loop principal mediu em Java `StackOverflowError` com `"4111 "` ×
10.000 e com `"4111"` × 3.000, o que a `{3}` da `main` não faz: é regressão num caminho de log e auditoria. A forma que
ele propõe, `(?<!\w)(?:\d{4})++(?!\w)(?:[ -](?:\d{4})++(?!\w))*+` mascarando só o casamento com 16 dígitos ou mais,
foi comparada por ele com a literal em 5 milhões de textos sorteados (0 diferenças, 1.121.985 mascarados) e passou por
200.000 blocos em até 42 ms, sem estouro.

(emenda, 2º confronto) Essa forma possessiva aninhada **não é a que ficou**: segundo o loop principal, o `task lint` a
reprovou (SpotBugs, REDOS). No código, a expressão acha só o grupo colado, `(?<!\w)(?:\d{4})++(?!\w)`, e
`mascararCartao`/`saoVizinhos` juntam em Java os grupos separados por um só espaço ou hífen, com mínimo de 16 dígitos.
O loop principal comparou a classe com a regra literal `{3,}` em 1.856.063 textos (0 diferenças, 416.607 mascarados) e
mediu 200.000 blocos em 234 ms.

(emenda) No `TODO.md`, o
item dos vazamentos anteriores fica só com o `Number` do `MascaraDeDetalhes`.

(emenda) Custos aceitos:

- número de 4 dígitos vizinho ao cartão some junto (`4111 1111 1111 1111 2026` → `[MASCARADO]`);
- código de 20 ou mais dígitos em blocos de 4 também é mascarado.

(emenda) Medido em Python, com as mesmas expressões, em 300 mil textos sorteados com um cartão, até três UUIDs ou
números de 4 dígitos, separados por espaço ou hífen: fica algum dígito do cartão à mostra em 45.874 textos com a regra
da `main`, em 47.848 com o código da primeira implementação e em nenhum com a regra nova.

Limite aceito: 16 dígitos escritos **dentro** de algo com a forma inteira de UUID
(`41111111-1111-1111-0000-000000000000`) deixam de ser mascarados.

(emenda) Observado no 1º confronto, vizinho desse limite e não coberto pelo texto dele: em
`abcdef12-abcd-abcd-abcd-411111111111 1111` os 16 dígitos começam dentro da forma de UUID e terminam fora, e saem
inteiros. A regra nova não muda isso. É texto artificial; fica registrado.

(2ª emenda) **Decisão do Arthur, 2026-12-25:** entra a guarda dos grupos não vizinhos, que faltava no 2º confronto
(DIVERGE). O cartão escrito com ponto (`4111.1111.1111.1111`) não é mascarado hoje nem na `main`, e esta ficha mantém
isso; cobrir o ponto é assunto da ficha dos defeitos anteriores.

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
  - (emenda) `primeiro grupo longo demais` (já verde) · prova: o UUID tem borda à esquerda · mata: reconhecer UUID sem
    olhar o que vem antes (o mutante que sobreviveu no 1º confronto).
- (emenda) `deve_mascarar_o_cartao_inteiro_quando_ha_blocos_de_4_digitos_junto_dele` (7 linhas, vermelhas):
  - `UUID, número, cartão`, `UUID, ano, cartão` · prova: os dois textos do 1º confronto saem sem dígito de cartão ·
    mata: regra de exatamente 16 dígitos.
  - `um número antes`, `dois números antes`, `número antes, hífens` · prova: a janela não desloca, com um ou mais blocos
    antes · mata: exatamente 16 e «até 20» (este, pelos dois números).
  - `número depois` · prova: o custo aceito, o bloco seguinte some junto · mata: exatamente 16.
  - `20 dígitos colados` · prova: sequência longa em blocos de 4 não passa inteira · mata: exatamente 16.
- (emenda) `deve_deixar_como_esta_o_que_nao_completa_um_bloco_de_4_ou_nao_chega_a_16_digitos` (4 linhas, já verdes):
  - `12 dígitos em três blocos` · prova: abaixo de 16 não é cartão · mata: limiar 12.
  - `17 dígitos colados` · prova: só blocos inteiros · mata: tirar o `(?!\w)` do fim.
  - `número de 3 antes`, `número de 3 depois` · prova: só bloco de 4 some junto · mata: blocos `\d{1,4}`.
- (emenda) `deve_mascarar_sem_estourar_…` (3 linhas, vermelhas): 50.000 blocos com espaço, 3.000 com hífen e 3.000
  colados · prova: texto longo não derruba o log · mata: a forma literal `{3,}` (`StackOverflowError`). Sem asserção de
  tempo. Com hífen e colado a sequência é curta porque a regra de e-mail, anterior a esta ficha, leva tempo quadrático
  em texto sem espaço (medido no clone: 1,2 s com 12.000 caracteres, 18 s com 48.000).
- (emenda) `deve_devolver_o_texto_inalterado_sem_estourar_…` (já verde): 3.000 blocos colados mais um dígito · prova: a
  sequência longa que não fecha em bloco de 4 fica como está, sem erro · mata: a forma literal e tirar o `(?!\w)`.

- (2ª emenda) `deve_deixar_como_esta_os_grupos_que_nao_sao_vizinhos` (3 linhas: texto entre os grupos, dois espaços,
  ponto; nascem verdes) · prova: somar 16 dígitos não basta, só um espaço ou um hífen junta dois grupos · mata: juntar
  qualquer grupo, aceitar dois caracteres de distância e aceitar qualquer separador.

`MascaraDeDetalhesTest` (vermelho) · prova: no `details`, o UUID como objeto, em lista e em mapa aninhado chega inteiro,
e cartão e `token` continuam mascarados · mata: a correção feita só no caminho do log.

`LogMascaramentoIT` (o caso do JSON, vermelho) · prova: o `correlationId` do MDC chega inteiro ao JSON · mata: a correção
que não vale no customizer do log. Os quatro marcadores deixaram de ser sorteados (eram `marcador-<uuid>`, com a mesma
instabilidade).

## Pronto quando
- [x] `task test:filtro -- 'Mascara*Test'` sem falha (14 vermelhos em `expectativa_commit`)
- [x] `task test:it` sem falha (1 vermelho em `expectativa_commit`, no `LogMascaramentoIT`)
- [x] `task test`, `task verify` e `task lint` verdes
- [x] `task mutation:diff` sem mutante sobrevivente em `Mascaramento`
- [x] o item M-0030 do `TODO.md` fechado

(emenda) Medido num clone com a forma possessiva aninhada, antes da implementação (a final é outra; ver o Como e o 2º
confronto): `Mascara*Test` 61 de 61. Mutantes, todos mortos: a literal `{3,}` (4
erros `StackOverflowError`), limiar 12 (1 falha), limiar 20 (17), sem o `(?!\w)` (2). O mutante do UUID sem a borda
esquerda foi morto (1 falha) e não depende da forma da regra de cartão.

## Pronto quando (emenda)
- [x] (emenda) `task test:filtro -- 'Mascara*Test'` sem falha (10 vermelhos sobre a primeira implementação)
- [x] (emenda) `task test`, `task verify` e `task lint` verdes
- [x] (emenda) `task mutation:diff` sem mutante sobrevivente em `Mascaramento`
- [x] (emenda) Javadoc de `Mascaramento` e item dos vazamentos anteriores do `TODO.md` atualizados

## Pronto quando (2ª emenda)
- [x] (2ª emenda) `task test:filtro -- 'Mascara*Test'` sem falha, com a guarda dos grupos não vizinhos, e
  `task mutation:diff` sem mutante sobrevivente em `Mascaramento`

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou. 1º confronto, 2026-12-25, working tree sobre `72cb725`._

### Relatório mecânico

```
== M-0030-mascaramento-preserva-uuid.md (em-execucao) desde 72cb725 ==
  dentro do escopo: 2 arquivo(s)
    ✓ TODO.md
    ✓ backend/src/main/java/com/fintrack/shared/logging/Mascaramento.java
  → CONFORME (mecânico)
```

### Suíte

- `task verify`: verde, 513 de unidade e 182 IT+E2E, gates do JaCoCo cumpridos (6 min 36 s, em paralelo com os mutantes). Cobre `task test` e `task test:it`.
- `task lint`: verde (0 violações de Checkstyle, 0 do SpotBugs).
- `task mutation:diff`: não repetido aqui. O loop principal mediu 5 de 5 mortos.
- Vermelho na expectativa, conferido: com a regra antiga (mutante M0), `Mascara*Test` tem 14 falhas em 45; `task test:it` num clone em `72cb725` tem 1 falha em 126, `LogMascaramentoIT:97`. Os dois números batem com «Pronto quando», e o IT também prova que a correção vale no customizer do log.
- Nenhum teste mudou depois de `72cb725` (`git diff 72cb725 -- backend/src/test` vazio).

### Mutantes

Aplicados um a um pelo `Edit` num clone no scratchpad, com `task test:filtro -- 'Mascara*Test'`. O `sha256` do clone antes de cada um e depois de cada restauração foi `0c61c1dab7d6f189cf3fe124139507dd5df45496b09085448d028343e6f2197c`, igual ao do working tree, que não foi tocado.

| # | Mutante | Falhas em 45 | Quem matou |
|---|---|---|---|
| M0 | regra de cartão antiga (texto inteiro) | 14 | os três métodos novos de `MascaramentoTest` e `MascaraDeDetalhesTest` |
| M1 | UUID só minúsculo | 2 | `deve_devolver_o_uuid_inteiro_…` |
| M2 | borda do UUID `\w` | 2 | `deve_devolver_o_uuid_inteiro_…` |
| M3 | borda do UUID `[\w-]` | 5 | `…_devolver_…`, `…_continuar_mascarando_…`, `MascaraDeDetalhesTest` |
| M4 | UUID sem borda nenhuma | 1 | `…_continuar_mascarando_…` |
| M5 | só o primeiro UUID | 1 | `…_devolver_…` |
| M6 | alternação `UUID\|cartão` | 1 | `…_devolver_…` |
| M7 | ignorar o casamento que encosta num UUID | 2 | `…_depois_de_um_uuid_…`, `…_continuar_mascarando_…` |
| M8 | borda do cartão «sem hífen» | 6 | `…_continuar_mascarando_…` |
| M9 | isentar o prefixo 8-4-4 | 2 | `…_continuar_mascarando_…` |
| M10 | proteger o UUID antes de `CHAVE_SENSIVEL` | 1 | `…_continuar_mascarando_…` |
| M11 | pular a linha que tem UUID | 5 | `…_continuar_mascarando_…`, `…_depois_de_um_uuid_…` |
| M12 | UUID sem a borda **da esquerda** | 0 | **sobreviveu** |
| M13 | preservar só o começo (8-4-4) do UUID | 9 | `…_devolver_…`, `…_continuar_…`, `…_depois_de_um_uuid_…`, `MascaraDeDetalhesTest` |
| M14 | preservar só o fim (4-12) do UUID | 8 | `…_devolver_…`, `MascaraDeDetalhesTest` |

### O diff contra o «O quê»

O diff só toca o que a ficha pede: o padrão `UUID`, o corte em trechos, o Javadoc e o `TODO.md`. O UUID inteiro sai intacto e o vazamento do fim do UUID sobre o cartão seguinte foi fechado. `artefatos: []` confere (contrato e banco não mudam) e a regra 1 foi respeitada. As duas entradas do `TODO.md` conferem com o código (`2026 4111 1111 1111 1111` → `[MASCARADO] 1111`, visto na execução). O item M-0030 aberto é do `/session-end`.

Procurei texto que passe a vazar algo antes mascarado (comparação das duas regras sobre 1,5 milhão de textos sorteados, em Python com as mesmas expressões; os casos abaixo confirmados em Java):

1. **UUID, número de 4 dígitos, cartão.** `<uuid terminado em 12 dígitos> 1234 4111 1111 1111 1111` e `550e8400-…-446655440000 2026 4111 1111 1111 1111` saem `… [MASCARADO] 1111`. Na `main` saíam `…[MASCARADO] [MASCARADO]`: os quatro últimos dígitos do cartão passam a aparecer. A `main` só os escondia porque o UUID doava dígitos, e sem UUID o mesmo texto já vaza (defeito adiado em `fora_do_escopo`). Mesmo assim contraria «Tudo o que era mascarado fora dele continua mascarado», e o limite aceito não cobre o caso.
2. **Observação, sem pedido de mudança.** `abcdef12-abcd-abcd-abcd-411111111111 1111` sai inteiro: os 16 dígitos começam dentro da forma de UUID e terminam fora. É vizinho do limite aceito («16 dígitos **dentro**»), mas não é o mesmo; é artificial. Convém o Arthur saber ao registrar o limite.
3. Números antes do UUID (`2026 72298592-…`) deixam de ser mascarados: é o que os testes pedem.

### Veredito: DIVERGE

1. **Os quatro últimos dígitos do cartão depois de «UUID + 4 dígitos» (item 1).** Escolha do Arthur:
   - corrigir no código, dentro de `arquivos:`: além dos trechos, mascarar também os casamentos da regra no texto inteiro **que não encostam em UUID**, unindo os intervalos. Simulado em memória (não em Java): fecha os dois exemplos e mantém `…123456789012 2026 itens` intacto. Pede antes um caso vermelho em `MascaramentoTest`;
   - ou aceitar como limite e escrever isso no «O quê» e no item dos vazamentos anteriores do `TODO.md`, sem mudar código.
2. **Falta teste da borda esquerda do UUID (M12 sobreviveu).** O «O quê» promete «sem letra nem dígito colado antes», e só o «depois» está provado. O código está certo. Caso que mata, a acrescentar em `deve_continuar_mascarando_…`: `ref x12345678-abcd-abcd-1234-123456789012` → `ref x12345678-abcd-abcd-[MASCARADO]`.

### Causa (proposta; quem confirma é o Arthur)

- Item 1: **E**. A ficha pede ao mesmo tempo «tudo continua mascarado» e um UUID que não «doa dígitos a um cartão», e sugere «só nos trechos entre os UUIDs»; nenhum caso junta UUID, número e cartão. A implementação seguiu a sugestão.
- Item 2: **E**. A tabela de casos tem «último grupo longo demais» e nenhum par para o primeiro grupo.
- Defeito original (UUID cortado como cartão): **E**. O contrato da M-0001 (`M-0001-…md`, linhas 144-145) manda esconder 16 dígitos «onde quer que apareçam», no mesmo plano que usa UUID como `correlationId` (linha 136), sem dizer que UUID é preservado nem ter caso com UUID de dígitos; o código de `ab51771` fez o que o contrato dizia.

- Commits:

### 2º confronto, 2026-12-25 (working tree sobre `49561a1`)

**Mecânico:** `task confrontar -- M-0030` CONFORME, só `TODO.md` e `Mascaramento.java` (rodado pelo loop principal; não
repeti).

**Suíte**

- `task verify`: verde, 529 de unidade e 182 IT+E2E, gates do JaCoCo cumpridos.
- `task lint`: verde (0 violações de Checkstyle, 0 do SpotBugs).
- `task mutation:diff` num clone com o working tree por cima: **18 de 19**. Sobrevive «replaced boolean return with
  true» em `saoVizinhos`.
- Nenhum teste mudou depois de `49561a1`.

**Mutantes manuais** (um a um num clone, `task test:filtro -- 'Mascara*Test'`, 61 testes; `sha256` de volta a
`eedb143ca5801b98dc58628744b09ed13c60e815dd117b70dbe9a5391ed114e4` no fim, o mesmo do working tree)

| Mutante | Falhas | Quem matou |
|---|---|---|
| mínimo 12 | 1 | `…_nao_completa_um_bloco_de_4_…` |
| mínimo 20 | 17 | guardas de UUID, de cartão simples e `MascaraDeDetalhesTest` |
| hífen fora dos separadores | 9 | `…_continuar_mascarando_…`, `…_blocos_de_4_digitos_junto_dele`, `…_sequencia_longa_…` |
| espaço fora dos separadores | 14 | os mesmos métodos, `…_nao_completa_…`, `MascaraDeDetalhesTest` |
| UUID sem a borda esquerda | 1 | `…_continuar_mascarando_…` |
| volta à regra `{3}` | 10 | `…_blocos_de_4_digitos_junto_dele`, `…_sequencia_longa_…` |
| literal `{3,}` | 4 | `StackOverflowError` nos quatro casos longos |
| dois caracteres de distância aceitos | 0 | **sobreviveu** |
| qualquer separador de um caractere | 0 | **sobreviveu** |
| `saoVizinhos` devolve sempre `true` | 0 | **sobreviveu** |

**A guarda que falta não entrou.** O hook de escopo recusou o `Edit` no `MascaramentoTest.java`: com a ficha em
`em-execucao`, ele está fora de `arquivos:`. Não ampliei o escopo nem contornei. Testei a candidata só no clone:
`task mutation:diff` 19 de 19; `Mascara*Test` 64 de 64; mata os três sobreviventes (1, 1 e 3 falhas). A acrescentar:

```java
    /** M-0030: somam 16 dígitos ou mais, mas só um espaço ou um hífen faz de dois grupos um número só. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "texto entre os grupos | pedido 2026 itens 4111 1111 1111 fim",
        "dois espaços          | cod 4111 1111  1111 1111 fim",
        "ponto                 | cod 4111.1111.1111.1111 fim"})
    void deve_deixar_como_esta_os_grupos_que_nao_sao_vizinhos(String rotulo, String texto) {
        assertThat(Mascaramento.mascarar(texto.trim())).isEqualTo(texto.trim());
    }
```

Caso para os Casos, quando o teste entrar: `…_grupos_que_nao_sao_vizinhos` (3 linhas, nascem verdes) · prova: grupos
com outro texto, dois espaços ou ponto entre eles não são juntados · mata: juntar qualquer grupo, aceitar dois
caracteres de distância e aceitar qualquer separador.

**O diff contra a ficha emendada.** Faz o pedido e só ele: o código cumpre o «O quê» e o «Como». O Javadoc diz «16 ou
mais dígitos em blocos de 4» e o UUID preservado; o `TODO.md` reflete os dois defeitos anteriores (`Number` e o tempo
quadrático do `EMAIL`), e o item M-0030 aberto é do `/session-end`. `artefatos: []` e a regra 1 conferem.

**Vazamento novo em relação à `main`: nenhum além do já registrado.** Sonda descartável no clone, a classe real contra
a regra da `main` em 1.490.125 textos sorteados: 0 dígitos escondidos pela `main` e agora à mostra fora de um casamento
que encosta em UUID. Os que encostam são de dois tipos: números antes do UUID (4.035 ocorrências, ex.: `4111 72298592-…`)
e números que a `main` juntava ao fim do UUID (2.680, ex.: `…-123456789012 4111`, menos de 16 dígitos fora do UUID). A
ficha já os aceita («O quê» emendado e o caso `número depois do UUID`).

**Veredito: DIVERGE** — o código está conforme; falta a guarda acima, sem a qual o item «`task mutation:diff` sem mutante
sobrevivente» não se cumpre (18 de 19).

**Causa (proposta; quem confirma é o Arthur):** **E**. O «Como» promete «um espaço ou um hífen entre blocos» e nenhum
caso prova que dois grupos separados de outro modo ficam como estão. Os 61 testes passam com os três mutantes. A lacuna
apareceu quando a junção passou da expressão para o Java.

- Commits:

### 3º confronto, 2026-12-25 (working tree sobre `5811e4b`)

**Mecânico:** `task confrontar -- M-0030` CONFORME, só `TODO.md` e `Mascaramento.java`.

**Suíte**

- `task verify`: verde, 532 de unidade e 182 IT+E2E, gates do JaCoCo cumpridos.
- `task lint` (num clone com o working tree por cima): verde, 0 violações de Checkstyle e 0 do SpotBugs.
- `task mutation:diff` (no mesmo clone): **19 de 19**, sem sobrevivente.
- Nenhum teste mudou depois de `5811e4b`. A guarda de `5811e4b` é a que o 2º confronto pediu.

**Mutantes:** os três que sobreviveram no 2º confronto agora morrem em `…_grupos_que_nao_sao_vizinhos`, com 64 testes:
dois caracteres de distância aceitos (1 falha), qualquer separador de um caractere (1) e `saoVizinhos` sempre `true` (3).
O `sha256` do clone voltou a `eedb143ca5801b98dc58628744b09ed13c60e815dd117b70dbe9a5391ed114e4`.

**Vale do 2º confronto**, porque o `sha256` de `Mascaramento.java` é o mesmo e os testes só ganharam casos: os demais
mutantes manuais mortos, a sonda contra a `main` (nenhum vazamento novo além do registrado) e a leitura do diff contra a
ficha, o Javadoc, o `TODO.md`, `artefatos:` e `regras:`. O diff de produção continua sendo só o pedido.

**Pendências para o `/session-end`, fora do veredito:** fechar o item M-0030 do `TODO.md`, cujo texto ainda diz «falta o
2º confronto»; registrar os commits.

**Veredito: CONFORME**

- Commits: `72cb725` (test(logging), expectativa), `49561a1` (test(logging), emenda), `5811e4b` (test(logging), 2ª emenda)
  e `541d8ae` (fix(logging), implementação). As partes do `task check` verdes no fechamento (532 de unidade). Causa `E`
  confirmada pelo Arthur em 2026-12-25 nos dois DIVERGE e no defeito original (M-0001). Fechada em 2026-12-25.
