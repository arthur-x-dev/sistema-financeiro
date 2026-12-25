---
id: M-0031
titulo: Mascarar o cartão guardado como número ou escrito com ponto, e a regra de e-mail em tempo linear
origem: TODO.md («Dois defeitos do mascaramento anteriores à M-0030»)
status: fechada
expectativa_commit: b8a585f
ultimo_commit: 2788c49
arquivos:
  - backend/src/main/java/com/fintrack/shared/logging/Mascaramento.java
  - backend/src/main/java/com/fintrack/shared/audit/MascaraDeDetalhes.java
  - TODO.md
fora_do_escopo:
  - A CHAVE de um mapa do details não passa pela regra (um cartão usado como chave sairia inteiro). As chaves são escritas no código, não vêm do usuário.
  - No log, MascaramentoJsonCustomizer só processa valor de texto. Um número passado como par chave-valor estruturado sairia sem máscara; nenhum código de produção faz isso hoje (sem addKeyValue em src/main).
  - Separadores que continuam sem juntar blocos de cartão. Barra, vírgula, dois pontos seguidos, dois espaços e cartão colado em letra ou «_».
  - CHAVE_SENSIVEL, CPF, UUID e o padrão de grupos de dígitos não mudam. Medidos com 1 milhão de caracteres hostis, todos abaixo de 125 ms e sem estouro de pilha.
  - EventoDeAuditoria, TrilhaDeAuditoriaJdbc e MascaramentoJsonCustomizer não mudam.
  - backend/src/test/**, que entra no commit da expectativa; a implementação não toca.
testes:
  - backend/src/test/java/com/fintrack/shared/audit/MascaraDeDetalhesTest.java
  - backend/src/test/java/com/fintrack/shared/logging/MascaramentoTest.java
artefatos: []
regras: [1]
---

## O quê
1. Um número do `details` da auditoria cujo valor inteiro tem a forma de um cartão (16, 20, 24… dígitos) é gravado como
   `[MASCARADO]`. Qualquer outro número continua número, com o mesmo tipo e valor.
2. A regra de e-mail leva tempo proporcional ao tamanho do texto, e mascara exatamente os mesmos trechos de antes.
3. (D1) O cartão com os blocos separados por ponto passa a ser mascarado.

## Por quê
1. `MascaraDeDetalhes.java:45` devolve `Number` sem olhar: `Map.of("cartao", 4111111111111111L)` sai inteiro na trilha.
   Provado agora por teste vermelho. Vale também para `Double` e `BigDecimal` em notação científica: conferido no
   Postgres 17, `'{"d":4.111111111111111E15}'::jsonb` volta como `4111111111111111`.
2. `Mascaramento.java`, `EMAIL`: num trecho longo sem espaço, a busca recomeça em cada posição e percorre o resto.
   Medido em Java 21: 1,5 s com 12.000 caracteres, 30 s com 48.000. O mesmo vale para uma parte local longa antes de um
   domínio longo sem terminação válida (40 s com 48.000). Prende a thread que grava o log ou a trilha.
3. `4111.1111.1111.1111` nunca foi mascarado. A M-0030 fixou isso de propósito e deixou a escolha para esta ficha.

## Como
**Números.** Decide o **valor**, não o texto do `toString`: se o número é inteiro (sem fração diferente de zero), a
regra de `Mascaramento` é aplicada ao inteiro escrito por extenso, sem notação científica; se ela mascararia, o valor
vira `[MASCARADO]`. Número com fração, `NaN` e infinito ficam como estão, sem exceção. Cobre `Long`, `Integer`,
`BigInteger`, `BigDecimal` (qualquer escala ou expoente), `Double`, `AtomicLong` e qualquer `Number`, soltos, em lista
ou em mapa aninhado. Um expoente enorme não pode virar um texto gigante em memória.

**E-mail.** Só muda o custo. A parte local continua sem limite de tamanho, o domínio também, e um e-mail pode começar
colado onde o anterior terminou (`a@b.co1c@d.io` são dois). Limitar o tamanho ou só começar no início de um trecho muda
o resultado e vaza. A forma é do implementador; o `task lint` (SpotBugs REDOS) reprova quantificador aninhado.

**Ponto (D1).** O ponto passa a juntar dois blocos, como o espaço e o hífen: um só caractere entre eles.

O Javadoc das duas classes passa a dizer o que elas cobrem. O `TODO.md` fecha o item.

## Decisões do gate

D1, D2 e D3 seguem a recomendação, pelo aval geral do Arthur em 2026-12-25 («aprove todas as decisões tomadas»); ele não
as examinou uma a uma.

**D1. Cartão com ponto entra na regra?** **Sim.** É um jeito real de
escrever o número, e o falso positivo é pequeno: exige 16 ou mais dígitos em blocos de 4. IP tem no máximo 3 dígitos
por parte, e data ou versão (`2026.12.25`) não fecham os blocos. O que passa a sumir por engano: um decimal **em
texto** com parte inteira em blocos de 4 e fração que complete 16 (`1234.567890123456`), e o número de 4 dígitos ligado
ao cartão por ponto. Número do `details` não é afetado (regra dos números, acima).

Aprovar muda a linha `ponto` de `deve_deixar_como_esta_os_grupos_que_nao_sao_vizinhos`, teste existente da M-0030: só
essa decisão justifica a mudança. Na expectativa ela virou `barra`, para a guarda «qualquer separador não junta»
continuar valendo. **Se for recusado:** sai o método `deve_tratar_o_ponto_como_separador_de_blocos_de_cartao`, a linha
`ponto` volta (ao lado da `barra`) e saem o item 3 do «O quê» e o parágrafo do ponto no «Como».

**D2. Número com fração fica fora?** **Sim.** Aplicar a regra ao texto do número mascararia
`0.3333333333333333` (16 casas). Custo aceito: `4111111111111111.50` sai como está.

**D3. Id ou valor legítimo de 16 ou 20 dígitos é mascarado.** **Aceito.** Em centavos, 16 dígitos são
R$ 10 trilhões ou mais. O caso plausível é um instante em microssegundos desde 1970 (16 dígitos), que passaria a sair
`[MASCARADO]` na trilha; hoje o `details` de produção só leva `roles`. IDs de 17 a 19 dígitos não são afetados.

## Casos
`MascaraDeDetalhesTest`:

- `deve_mascarar_o_numero_quando_o_valor_inteiro_dele_tem_a_forma_de_um_cartao` (9 vermelhas, cada uma solta, em lista
  e em mapa) · prova: `Long` (e negativo), `AtomicLong`, `BigInteger` (16 e 20 dígitos), `BigDecimal` (inteiro, `.00`,
  `E+15`) e `Double` · mata: o código atual, tratar só `Long`, tratar só 16 dígitos, decidir pelo `toString` (o `Double`
  e o `E+15` sairiam).
- `deve_manter_o_numero_com_o_mesmo_tipo_e_valor_quando_ele_nao_tem_a_forma_de_um_cartao` (12 linhas, nascem verdes) ·
  prova: centavos, 15, 17, 18 e 19 dígitos, escala, frações, `NaN`, infinito · mata: mascarar todo número longo,
  devolver texto no lugar do número, aplicar a regra ao `toString` (frações de 16 casas), converter sem tratar `NaN`.

`MascaramentoTest`:

- `deve_mascarar_em_tempo_linear_quando_o_texto_tem_um_trecho_longo_sem_espaco` (3 vermelhas) · prova: 60.000
  caracteres em menos de 5 s (hoje, dezenas de segundos; corrigido, milissegundos) · mata: o código atual e tornar só o
  quantificador possessivo, sem impedir o recomeço em cada posição.
- `deve_mascarar_os_dois_emails_quando_eles_vem_colados` (4, já verdes) · mata: só começar no início de um trecho.
- `deve_mascarar_o_email_inteiro_quando_a_parte_local_ou_o_dominio_sao_longos` (já verde) · mata: limitar o tamanho.
- `deve_mascarar_os_mesmos_emails_que_a_regra_anterior_em_textos_sorteados` (já verde, semente fixa, 20.000 textos) ·
  prova: equivalência com a expressão anterior · mata: qualquer mudança no que é e-mail.
- `deve_tratar_o_ponto_como_separador_de_blocos_de_cartao` (**D1**; 4 vermelhas, 3 já verdes) · prova: só pontos, ponto
  misturado, número antes, ponto final · mata: o código atual e exigir separador uniforme; as verdes (12 dígitos, IP,
  dois pontos seguidos) matam limiar menor e aceitar dois caracteres.
- `deve_deixar_como_esta_os_grupos_que_nao_sao_vizinhos` · linha `ponto` trocada por `barra` (**D1**).

## Pronto quando
- [x] `task test:filtro -- 'Mascara*Test'` sem falha (16 vermelhos em `expectativa_commit`: 9 de número, 3 de tempo,
  4 de ponto)
- [x] `task test`, `task test:it` e `task lint` verdes
- [x] `task mutation:diff` sem mutante sobrevivente em `Mascaramento`
- [x] mutantes manuais em `MascaraDeDetalhes` (o `mutation:diff` não cobre `shared.audit`) sem sobrevivente
- [x] Javadoc das duas classes e item do `TODO.md` atualizados

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou. 2026-12-25, working tree sobre `b8a585f`._

### Relatório mecânico

```
== M-0031-mascaramento-numero-tempo-e-ponto.md (em-execucao) desde b8a585f ==
  dentro do escopo: 3 arquivo(s)
    ✓ TODO.md
    ✓ backend/src/main/java/com/fintrack/shared/audit/MascaraDeDetalhes.java
    ✓ backend/src/main/java/com/fintrack/shared/logging/Mascaramento.java
  → CONFORME (mecânico)
```

### Suíte

- `task verify`: verde, 569 de unidade e 182 IT+E2E, gates do JaCoCo cumpridos (4 min 46 s, em paralelo com os
  mutantes e a sonda). Cobre `task test` e `task test:it`.
- `task lint` (clone com o working tree por cima): verde, 0 violações de Checkstyle e 0 do SpotBugs.
- `task mutation:diff` (mesmo clone): **24 de 24**, sem sobrevivente.
- Nenhum teste mudou depois de `b8a585f`.

### Mutantes manuais

Um a um, pelo `Edit` num clone no scratchpad, com `task test:filtro -- 'Mascara*Test'` (101 testes). `sha256` de partida,
igual ao do working tree (que não foi tocado): `MascaraDeDetalhes` `0e37e987…`, `Mascaramento` `d28e30ef…`. Os dois
voltaram a esses valores no fim, com 101 de 101 verdes. Uma restauração falhou no meio (o mutante sem o teste de fração
deixou um erro de compilação); foi vista pelo `sha256`, corrigida, e esse mutante e todos os de `Mascaramento` foram
repetidos.

| Arquivo | Mutante | Falhas | Quem matou |
|---|---|---|---|
| Detalhes | `scale() < 0` no lugar de `<= 0` | 9 | `…_mascarar_o_numero…` |
| Detalhes | sem `stripTrailingZeros` | 1 | `…_mascarar_o_numero…` |
| Detalhes | sem o `catch` | 2 erros | `…_manter_o_numero…` |
| Detalhes | regra de texto sobre o `toString` | 4 | `…_manter_…` (3), `…_mascarar_o_numero…` (1) |
| Detalhes | só `Long` | 7 | `…_mascarar_o_numero…` |
| Detalhes | precisão sem a escala | 4 | `…_manter_…` (3), `…_mascarar_…` (1) |
| Detalhes | sem o teste de fração | 1 | `…_manter_o_numero…` |
| Mascaramento | sem `\G` | 4 | `…_dois_emails…_colados`, `…_textos_sorteados` |
| Mascaramento | sem a borda de início (só `\G`) | 10 | os testes de e-mail |
| Mascaramento | sem o grupo de início, só `++` | 3 | `…_em_tempo_linear…` |
| Mascaramento | `+` no lugar de `++` | 0 | **equivalente**: a parte local não contém `@` e o início é ancorado, então recuar não muda o resultado nem a ordem do tempo |
| Mascaramento | ponto fora | 4 | `…_ponto_como_separador…` |
| Mascaramento | `% 4` fora | 3 | `…_manter_o_numero…` (pelo caminho dos números; no de texto a soma já é múltipla de 4) |

### Sondas (classe compilada do working tree)

- **E-mail, nova contra antiga:** 5,22 milhões de textos sorteados (2,49 milhões com e-mail, 1,04 milhão com dois ou
  mais, com acento, emoji, quebra de linha e U+0000): **0 diferenças**. Confere com o argumento: a busca antiga só podia
  casar no início do trecho ou onde o casamento anterior terminou.
- **Classe inteira contra a da `main`:** 218.000 textos; a nova não mostra nada que a antiga escondia.
- **Tempo:** 16 entradas hostis de 1 milhão de caracteres, todas abaixo de 900 ms, sem estouro de pilha.
- **`jsonb`:** conferido num contêiner descartável `postgres:17-alpine`, criado e parado por mim (não o
  `saldao-local-postgres-1`): `4.111111111111111E15` volta `4111111111111111`, e `1.00E+2147483650` é recusado
  (`value overflows numeric format`).

### Limites achados, fora do veredito

- `BigDecimal` de escala extrema (100 com escala `Integer.MIN_VALUE`) lança `ArithmeticException`. O `jsonb` já
  recusava esse valor, então a gravação falharia de todo modo.
- `Number` próprio com `toString()` nulo lança `NullPointerException`. Artificial.
- `BigInteger` gigante custa tempo quadrático na conversão para `BigDecimal`: 13 s com 100.001 dígitos, 94 s com
  300.001. Antes passava direto. Nenhum caminho de produção leva número do usuário ao `details` (só `roles`). Se algum
  dia levar, convém um teto de tamanho (`BigInteger.bitLength`) antes de converter.

### O diff contra o «O quê»

Faz o pedido e só ele. O «Como» falava em aplicar a regra ao inteiro escrito por extenso; o código conta os dígitos
(precisão menos escala) e usa `temTamanhoDeCartao`, partilhado com a regra de texto: mesmo resultado, sem escrever o
número, como o próprio «Como» pede para expoente enorme. O método público novo é o custo de partilhar entre os pacotes.
Javadoc das duas classes atualizado. O item do `TODO.md` descreve a mudança e segue aberto para o `/session-end` (o
texto ainda diz «falta o confronto»). `artefatos: []` confere (contrato e banco não mudam) e a regra 1 foi respeitada.

**Veredito: CONFORME**

- Commits: `b8a585f` (test(logging), expectativa) e `2788c49` (fix(logging), implementação). Fechada em 2026-12-25.
