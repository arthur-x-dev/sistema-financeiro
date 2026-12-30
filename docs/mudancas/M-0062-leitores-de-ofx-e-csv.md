---
id: M-0062
titulo: Ler extratos OFX e CSV em transações normalizadas e erros por linha
origem: docs/fases/fase-3.md, seção «M-0062», com a D7 e a seção 5.2; ADR-0001, seção 5 e nota da D2
status: fechada
# expectativa_commit: o hash do commit `test(...)`, preenchido ao commitar a expectativa.
expectativa_commit: 8ea5996
ultimo_commit: 89828f1
arquivos:
  - backend/src/main/java/com/fintrack/integrations/domain/statement/**
  - backend/src/main/java/com/fintrack/integrations/infrastructure/statement/**
  - backend/src/main/java/com/fintrack/integrations/domain/port/InvalidPayloadException.java   # só o motivo da recusa
  - docs/fases/fase-3.md   # ampliado em 2026-12-30: só a seção 8, com o que o confronto deixou para a M-0066 e a M-0071
fora_do_escopo:
  - "Rota, banco, fila, `api.yml`, `messages*.properties` e o texto de cada código para a pessoa: M-0071"
  - "`categories.domain.TextNormalizer`: não muda de lugar aqui (M-0066, decisão 12)"
  - "`pom.xml` e `Taskfile.yml`: o PIT já mede `integrations` inteiro (M-0059); nenhuma dependência nova, só o JDK"
  - "Bean Spring dos leitores: quem os instancia é a M-0071"
testes:
  - backend/src/test/java/com/fintrack/integrations/infrastructure/statement/Extratos.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/statement/OfxParserTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/statement/CsvParserTest.java
  - backend/src/test/java/com/fintrack/integrations/infrastructure/statement/ParsersPropriedadeTest.java
artefatos: []
regras: []
---

## O quê
Os bytes de um extrato OFX ou CSV viram a moeda, as transações no modelo único, com o mesmo id externo a cada leitura, e os erros
por linha (número e código, sem texto). O que não dá para ler por inteiro é recusado com um motivo. Sem rota, banco nem fila.

## Por quê
A importação (M-0071) e a ingestão (M-0066) dependem destes leitores (Fase 3, «M-0062»). Hoje não há porta `StatementParser` nem
leitor. Os bytes vêm de fora: entrada hostil, codificação errada e dado de pessoa.

Não há extrato real: os exemplos dos testes são **inventados**, na forma em que os bancos brasileiros costumam exportar, sem dado
de pessoa. Um extrato real por banco, sem dado pessoal, segue pedido ao Arthur.

## Como
### Tipos (Java puro, `domain.statement`)
- `StatementParser`: `boolean recognizes(byte[])` e `Statement parse(byte[], StatementContext)`.
- `StatementContext(accountId, currency, zone, csv)`: conta local, moeda dela, fuso da pessoa e o layout (nulo no OFX).
- `Statement(currency, items, errors)`, com `items` de `ExternalTransaction` (`externalAccountId` = `accountId` local, `POSTED`,
  na ordem do arquivo) e `LineError(line, code)`.
- `CsvLayout(separator, skipLines, dateColumn, dateFormat, descriptionColumn, decimalSeparator, amounts)`: `SEMICOLON`, `COMMA`
  ou `TAB`; 0 a 50 linhas puladas; colunas de 1 a 50, distintas; `DMY` (`dd/MM/yyyy`) ou `YMD` (`yyyy-MM-dd`); decimal `COMMA`
  ou `DOT`; `amounts` é `Signed(column, sign)`, com `NEGATIVE_IS_DEBIT` ou `NEGATIVE_IS_CREDIT`, ou
  `DebitCredit(debitColumn, creditColumn)`. Layout incoerente: `IllegalArgumentException`.
- `LineError.Code`: `LINE_TOO_LONG`, `MISSING_COLUMN`, `EXTRA_COLUMN`, `MALFORMED_QUOTE`, `INVALID_DATE`, `INVALID_AMOUNT`,
  `ZERO_AMOUNT`, `MISSING_DESCRIPTION`, `MISSING_ID`, `REPEATED_ID`, `FOREIGN_CURRENCY`.
- O arquivo inteiro cai com `InvalidPayloadException(Reason)`, sem causa: `TOO_LARGE`, `TOO_MANY_LINES`, `UNRECOGNIZED_FORMAT`,
  `TRUNCATED`, `FORBIDDEN_MARKUP`, `MISSING_ACCOUNT`, `MULTIPLE_ACCOUNTS`, `INVALID_CURRENCY`, `UNCLOSED_QUOTE`,
  `MISSING_LAYOUT`. O construtor sem argumento continua.

### Comum (`infrastructure.statement`, `OfxParser` e `CsvParser`)
- **Codificação:** bytes que são UTF-8 válido são UTF-8; o resto é windows-1252. O declarado no arquivo não decide. BOM sai.
- **Texto:** controle (com U+0000), surrogate, inversor de escrita e espaço de qualquer tipo viram um espaço só; apara; corta em
  100, sem partir par (a regra do `@NomeDeExibicao`). Sem nada visível, não há texto.
- **Valor:** nunca arredonda; casa além das da moeda só se for zero; até 15 dígitos inteiros (`numeric(19,4)`); zero é erro.
- **Data:** resolução estrita, ano de 1900 em diante. Data sem hora é o meio-dia no fuso da pessoa.
- **Tetos:** 5 MiB (5 242 880 bytes); 20 000 linhas; 4 096 caracteres por linha. Uma passada, sem expressão regular com repetição
  aninhada e sem recursão.
- Nada de log no leitor.

### OFX
- Leitor próprio de marcas, o mesmo para SGML (1.x) e XML (2.x): **nenhum analisador XML**. `<!DOCTYPE` ou `<!ENTITY` recusa o
  arquivo. Só as cinco entidades do XML e as numéricas, uma vez; CDATA e comentário são aceitos.
- `recognizes`: `OFXHEADER` ou `<OFX>` no começo. Sem `</OFX>`, `TRUNCATED`; sem `STMTRS` nem `CCSTMTRS`, `UNRECOGNIZED_FORMAT`.
- Conta: `BANKID` (vazio no cartão) e `ACCTID` só de `BANKACCTFROM`/`CCACCTFROM`. Vários extratos da mesma conta e moeda se
  juntam. Saldo (`LEDGERBAL`) não é lido.
- Moeda: `CURDEF`. Transação com `CURRENCY` é `FOREIGN_CURRENCY`; `ORIGCURRENCY` é aceita (já convertida).
- Transação: `DTPOSTED` (`AAAAMMDD[HHMMSS[.xxx]][[fuso:nome]]`; o número do fuso vale, e fora da faixa é data inválida, com ou sem hora; hora sem fuso é a da pessoa), `TRNAMT`
  (vírgula ou ponto, sem milhar; o sinal dá o sentido, `TRNTYPE` é ignorado), `FITID`, `MEMO` (descrição) e `NAME` ou
  `PAYEE/NAME` (estabelecimento, e descrição se não houver `MEMO`).
- «Linha» no OFX: o teto de 20 000 conta `STMTTRN`, o de 4 096 vale para cada `STMTTRN` (não para a linha física, que no SGML
  minificado é o arquivo), e `line` é a linha física em que ele abre.
- Id: SHA-256 em hexadecimal de `"ofx" \0 BANKID \0 ACCTID \0 FITID`. `FITID` repetido no arquivo com outro conteúdo (data, valor,
  textos) ganha `\0 n` (2, 3…, na ordem); repetido idêntico é `REPEATED_ID`.

### CSV
- `recognizes`: o que não é OFX. Sem layout, `MISSING_LAYOUT`. A moeda é a da conta.
- Aspas da RFC 4180, só no começo do campo; `""`; quebra de linha dentro delas. Texto depois de fechar: `MALFORMED_QUOTE`; aspas
  sem fim: `UNCLOSED_QUOTE`. Fim de linha `\r\n`, `\n` ou `\r`. `line` é a linha física em que o registro começa.
- `skipLines` conta linhas físicas. Registro vazio ou só de separadores é ignorado (e não conta no teto).
- Menos campos que a maior coluna usada: `MISSING_COLUMN`. Com linha pulada, a última é o cabeçalho, e campo **não vazio** além
  dele é `EXTRA_COLUMN`.
- Valor: sinal antes ou depois de `R$` opcional; milhar em grupos de três, com o separador que não é o decimal. Em débito/crédito,
  exatamente um dos dois (zero vale por vazio); o menos é tolerado no débito e é erro no crédito.
- Id: SHA-256 de `"csv" \0 accountId \0 AAAA-MM-DD (o dia escrito) \0 valor com as casas da moeda, sem sinal \0 DEBIT|CREDIT \0
  descrição normalizada \0 n`, com `n` = 1, 2… entre as linhas aceitas iguais nessa chave. A normalização parte da descrição já
  limpa e cortada: NFD, sem marca não espaçadora, minúsculas com `Locale.ROOT`, espaços reduzidos.

### Como a pessoa descobre o formato (D7)
Nada é adivinhado. O layout é o contrato: a M-0071 o documenta no `api.yml`, a tela mostra as primeiras linhas e pergunta, e um
layout errado volta como erro em toda linha, sem nada importado.

### O que as próximas fichas herdam
- **M-0066:** `FITID` reaproveitado em **outro** arquivo dá o mesmo id (é o hash do ADR): para arquivo, id existente não deve
  atualizar valor nem data. O texto do agregador precisa da mesma limpeza. Ao mover o `TextNormalizer`, o id do CSV **não** passa a
  depender dele sem conferir que nenhum id muda.
- **M-0071:** validar o layout na entrada (400); comparar a moeda; cortar os erros em 500; o teto de 5 MiB já é conferido aqui.

**Referência de implementação:** parcial, num clone descartado, só do OFX (codificação, SGML, propriedade), o risco que o vermelho
não mostra.

## Decisões para o gate
| # | Decisão | Recomendada (é a que os testes fixam) | Alternativa |
|---|---|---|---|
| 1 | Recusa do arquivo | a `InvalidPayloadException` da porta (o nome do ADR-0002 4.1) ganha `Reason` | exceção própria do leitor; ou a atual, sem motivo para o relatório |
| 2 | Codificação contra os bytes | os bytes: UTF-8 válido ou windows-1252 | confiar no cabeçalho |
| 3 | `TRNTYPE` contra o sinal | o sinal | o tipo, por lista |
| 4 | Data sem hora; hora sem fuso | meio-dia e hora no fuso da pessoa | meia-noite; GMT, como diz a especificação do OFX |
| 5 | `FITID` ausente | erro de linha | id derivado do conteúdo, fora do ADR |
| 6 | `FITID` repetido com outro conteúdo (IOF com o id da compra) | entra, com a ordem no hash; o idêntico é erro. **Estende** o hash do ADR só nas repetições | erro de linha em toda repetição: o ADR ao pé da letra, e o gasto fica de fora |
| 7 | Contas diferentes no mesmo arquivo | recusa o arquivo | ler só a primeira |
| 8 | Moeda ausente no OFX | recusa | presumir a da conta |
| 9 | «Linha» e tetos no OFX | por `STMTTRN`, em caracteres | linha física, que recusaria o SGML minificado |
| 10 | Colunas do CSV (D7) | por posição, com linhas a pular: serve sem cabeçalho e com preâmbulo | pelo nome no cabeçalho |
| 11 | Decimal e sinal (D7) | informados no layout; assim «1.234» é 1234 com vírgula decimal e erro com ponto | só o formato brasileiro |
| 12 | Normalização do id do CSV | própria e congelada no leitor, porque o id é persistido; `integrations` não pode usar `categories.domain` | mover já o `TextNormalizer` para `shared.text` (mais `categories/**`, PIT e `Taskfile.yml`) |
| 13 | Quem limpa e corta o texto | este leitor, antes do id | a M-0066, e o id usaria o texto sujo |
| 14 | Sem descrição | erro de linha | texto de preenchimento |
| 15 | Saldo do arquivo | não é lido: a M-0071 não o usa | levar no `Statement` |

**Gate de 2026-12-30:** a decisão 6 foi aprovada pelo Arthur, com nota no ADR-0001. As demais seguiram as recomendadas, sob a
autorização geral dele.

**Decisão 16, de 2026-12-30 (do 1º confronto, sob a autorização geral do Arthur): campos que formam o id.** `BANKID`, `ACCTID` e `FITID`
têm no máximo 255 caracteres, o teto do OFX para o maior deles, e não levam caractere de controle nem surrogate solto, conferidos depois
das entidades. `FITID` fora disso é `MISSING_ID`, erro da linha. `BANKID` ou `ACCTID` fora disso é `MISSING_ACCOUNT`, e o arquivo é
recusado. `BANKID` ausente continua valendo. Sem motivo novo: o campo que não serve conta como ausente.

## Pronto quando
- [x] os testes de `testes:` passam (vermelhos em `expectativa_commit`)
- [x] o mesmo arquivo lido duas vezes dá os mesmos ids, e nenhuma entrada gerada escapa dos dois desfechos, em menos de 1 s
- [x] `task test` e `task lint` verdes; `task mutation:diff` passa dos 70%

### Vermelho
`task test:filtro` sobre os testes novos: a compilação falha, porque `integrations.domain.statement`, os dois leitores e
`InvalidPayloadException.Reason` não existem. Os casos adversários têm prazo de 2 s (são 5 MiB), e os gerados, de 1 s.

### Varredura do raio
| Comando (na raiz) | Achou |
|---|---|
| `grep -rn "InvalidPayloadException"` em `backend/src`, `docs` | `BankConnectorException` (permits), `PortasDoConectorTest` (tipos e ausência de causa: o construtor novo cumpre) e `docs/integrations.md` (o uso do adaptador, que não muda) |
| `grep -rn "StatementParser\|domain\.statement\|infrastructure\.statement"` em `backend`, `Taskfile.yml`, `README.md`, `docs/security.md` | nada: pacotes novos |
| `grep -rn "resposta invalida do provedor" backend/src` | só a própria classe; nenhum teste compara o texto, que não muda |
| Regras que alcançam classe nova | ArchUnit (R1, R4, R14) e `SemMensagemSoltaTest` (literal sem acento em `src/main`) |

Nenhum comportamento antigo muda.

## Confronto
Confronto de 2026-12-30 sobre `8ea5996..9c54e7c`, por quem não escreveu a expectativa nem o código.

- `task confrontar -- M-0062`: CONFORME na parte mecânica (10 arquivos dentro do escopo).
- Suíte: `task test:filtro -- OfxParserTest,CsvParserTest,ParsersPropriedadeTest`, com os casos acrescentados aqui: **2 vermelhos**,
  os dois defeitos abaixo. `cover`, `mutation:diff`, `lint` e `api:check` ficam com quem chamou.
- O diff faz o **O quê**, e só isso: tipos, os dois leitores e o motivo na `InvalidPayloadException`. Sem rota, banco, log ou
  dependência.
- **Veredito: DIVERGE**

**Divergências** (causa proposta; a confirmação é do Arthur)

1. **Conta grande torna o tempo quadrático.** Os tetos de linha não alcançam `ACCTID` nem `BANKID`, e a conta inteira entra no hash
   de cada transação. Com 2 000 transações e `ACCTID` de 200 mil caracteres (0,3 MB de arquivo), 531 ms; com 10 000 e 1 milhão,
   passa de 2 s. Extrapolando, um arquivo dentro de 5 MiB ocupa uma thread por cerca de um minuto. Contraria o «Pronto quando» (menos
   de 1 s). Caso: `ParsersPropriedadeTest.deve_terminar_logo_com_conta_enorme_e_muitas_transacoes`. Causa: **I** (o prazo estava na
   ficha; os casos adversários da expectativa não cobriam a conta).
2. **Duas transações do mesmo extrato com o mesmo id.** `FITID` com U+0000 (`&#0;`) imita o número de ordem da repetição, e um
   surrogate solto (`&#xD800;`) vira «?» no hash. O mesmo vale para o U+0000 em `BANKID`/`ACCTID`. Só em arquivo hostil ou
   corrompido; na M-0066, uma das duas sumiria. Caso: `OfxParserTest.nao_deve_repetir_id_no_mesmo_extrato`. Causa: **E** (a ficha
   fixa o separador e não diz o que fazer com ele dentro do campo).

**Mutantes** (aplicados num clone, um por vez, com o `sha256sum` conferido depois)

| Mutante | Antes dos casos novos | Quem mata |
|---|---|---|
| duas casas fixas no valor | vivo | `deve_ler_o_valor_nas_casas_da_moeda` |
| repetição sem comparar o `NAME` | vivo | `deve_dar_outro_id_quando_a_repeticao_muda_so_a_data_ou_so_o_estabelecimento` |
| repetição sem comparar a data | vivo | o mesmo |
| `recognizes` sem pular comentário | vivo | `deve_reconhecer_ofx_depois_de_comentario` |
| fuso sem conferir o número (`NumberFormatException` escapa) | vivo | `nao_deve_aceitar_data_impossivel`, casos novos |
| `<?` sem fim, a leitura segue | vivo (o de `<!--` já caía) | `deve_tomar_por_cortado_o_arquivo_com_trecho_sem_fim` |
| `toLowerCase()` sem `Locale.ROOT` | morto | `deve_ignorar_caixa_acento_e_espacos_no_id_e_contar_cada_parte_da_chave` |

**Conferido por sonda, sem defeito:** entidade zero, de surrogate ou fora do Unicode no texto; CDATA, comentário e `<?` sem fim
(`TRUNCATED`); `STMTTRN` dentro de outro e conta depois das transações; arquivo vazio, só BOM e UTF-16 (recusa ou erro de linha);
5 MiB de `<STMTRS>`, `<STMTTRN>`, `&amp;`, `<a<`, aspas, linhas curtas ou vazias, cada um abaixo de 0,4 s; `−1,00`, `(1,00)`,
`1,00-` e `US$` são `INVALID_AMOUNT`, sem trocar o sinal; nada de dado do extrato em exceção ou `toString()`.

**Lacunas** (não reprovam; o que pede decisão é do Arthur)

- **`<!DOCTYPE` antes de `<OFX>`:** `recognizes` responde que não é OFX. A M-0071 escolhe o leitor pelo que a pessoa informa (sem
  layout, o `OfxParser`, que recusa com `FORBIDDEN_MARKUP`), e não só pelo `recognizes`. O mesmo vale para `<OFX >`.
- **Depois do primeiro `</OFX>` nada é lido:** dois arquivos concatenados perdem o segundo sem aviso.
- **`STMTTRN` de `INVSTMTRS`** num arquivo que também tem `STMTRS` entra na conta corrente, sem `MULTIPLE_ACCOUNTS`.
- **Cabeçalho com quebra de linha entre aspas:** conta a última linha física, e toda linha vira `EXTRA_COLUMN`. Preâmbulo sem
  cabeçalho dá o mesmo (a ficha diz que a última linha pulada é o cabeçalho). Nada é importado, e a M-0071 precisa dizer isso.
- **`R$` em conta de outra moeda** é aceito na moeda da conta.
- **`FITID` igual com textos que só diferem depois do 100º caractere** vira `REPEATED_ID`: o gasto fica de fora, com aviso. Aceitável.

### Segundo confronto

Confronto de 2026-12-30 sobre o conserto `ee3a610`.

- **Veredito: DIVERGE**, por um defeito que já existia em `9c54e7c` e que o primeiro confronto não viu. Os dois de antes estão
  consertados, e os casos deles passam.
- Suíte: `task test:filtro -- OfxParserTest,CsvParserTest,ParsersPropriedadeTest,ArchitectureRulesTest`, com um vermelho, o abaixo.

**Divergência** (causa proposta: **I**)

- **Repetições de um `FITID` com o mesmo `hashCode` tornam o tempo quadrático.** O conteúdo de cada repetição vai para um `HashSet`
  de um record que não é comparável, e textos feitos de «Aa» e «BB» têm o mesmo `hashCode`. São 20 000 `STMTTRN` em 1,8 MB: 7,7 s,
  contra 0,16 s com textos comuns. Contraria o «menos de 1 s». Caso:
  `ParsersPropriedadeTest.deve_terminar_logo_com_repeticoes_de_hash_igual_no_mesmo_fitid`.

**Decisão 16:** conferida à letra nos três campos (255 passa e 256 não, controle literal e por entidade, surrogate solto e em par,
banco ausente, campo repetido). Os cinco mutantes morrem: teto em 256, surrogate sem conferir, banco inválido como ausente,
controle por entidade aparado como espaço e a segunda ocorrência substituindo a primeira.

**Tempo em 5 MiB:** `BANKID`, `ACCTID` ou `CURDEF` gigantes, `STMTRS` aos milhares, um campo repetido milhões de vezes e
`STMTTRN` com campo longo ficam abaixo de 0,4 s.

**O aparo novo** (aceitável): `TRNAMT`, `DTPOSTED` e `CURDEF` com controle por entidade no fim, avanço de página ou espaço largo
(U+2003) passam a ser inválidos, com erro visível. O espaço que não quebra já não era aparado antes. CRLF e espaço comum no fim
continuam lidos, e os ids fixados pelos testes não mudaram.

**Lacuna:** o teto de 255 conta unidades UTF-16, e um caractere fora do plano básico vale dois.

### Terceiro confronto

Confronto de 2026-12-30 sobre o conserto `cc73e41`.

- **Veredito: DIVERGE**, por outro defeito que vem de `9c54e7c` e que os dois confrontos anteriores não viram. A colisão de hash
  está consertada, e o caso dela passa.
- Suíte: `task test:filtro -- OfxParserTest,CsvParserTest,ParsersPropriedadeTest,ArchitectureRulesTest`, com um vermelho, o abaixo.

**Divergência** (causa proposta: **I**)

- **Valor com milhares de casas zeradas torna o tempo quadrático em cada linha.** `Leitura.valor` chama `stripTrailingZeros()` sobre
  a fração como veio, e o JDK divide por dez um zero de cada vez. Com «1.» e 3 900 zeros por linha, até 5 MiB: 7,0 s no OFX e 6,8 s no
  CSV (cerca de 5 ms por linha). Contraria o «menos de 1 s». Caso:
  `ParsersPropriedadeTest.deve_terminar_logo_com_valores_de_milhares_de_casas_zeradas`.

**Colisão de hash:** com 20 000 itens, em `MEMO`, `NAME`, `FITID` e descrição do CSV, de 92 a 458 ms.

**Chave em texto:** equivalente ao record. Nenhum texto limpo tem U+0000 nem é vazio, data e valor têm uma escrita só, e a ordem da
repetição não mudou. Os quatro mutantes (chave sem a data, o valor, a descrição ou o nome) morrem; o do valor só morria depois de
`deve_comparar_a_repeticao_campo_a_campo`.

**Varredura de custo mais que linear:** buscas de marca, comentário, CDATA e `<?`; entidades; acúmulo e aparo de campo; conta de
linhas; mapas e conjuntos; hash do id; data e fuso; limpeza e normalização do texto; registros, aspas, milhar e valor do CSV. Fora o
valor, nada estourou nem pela leitura do código nem pelas sondas.

### Quarto confronto

Confronto de 2026-12-30 sobre o conserto `89828f1`.

- **Veredito: CONFORME**
- Suíte: `task test:filtro -- OfxParserTest,CsvParserTest,ParsersPropriedadeTest,ArchitectureRulesTest`, 154 verdes.
- **Tempo em 5 MiB:** «1.» com 3 900 zeros, ou 3 900 zeros e um «1», de 67 a 288 ms no OFX e no CSV (antes, 7,0 s e 6,8 s).
- **Equivalência:** a propriedade `deve_decidir_o_valor_como_a_regra_sobre_o_numero` e o caso das bordas comparam o resultado,
  inclusive a escala, com a regra escrita sobre o número, em moedas de zero, duas, três e quatro casas.
- **Mutantes, todos mortos:** fração sem aparar, inteiros sem aparar (só morria com os casos novos), 16 no lugar de 15 e `>=` no
  lugar de `>` nas casas.

**Suíte completa, loop principal (2026-12-30):** `task lint`, `task cover` (2800 testes de unidade e 978 de integração e E2E),
`task api:check` e `task mutation:diff` (279 de 299, 93%) verdes; `gitleaks` sobre o histórico, sem achado.
