---
id: M-0026
titulo: Fazer o hook de segredos ver o que o gitleaks vê, pôr o task secrets no task check e rodar o gitleaks.sh no CI
origem: causa M-0025 R; decisão do gate da M-0025 (itens 2 e 3); pedido do Arthur («abre a M-0026») e respostas dele às perguntas P1 a P6
status: fechada
expectativa_commit: 38eb422
ultimo_commit: 42cfc02
arquivos:
  - .claude/hooks/check-secrets.py
  - Taskfile.yml
  - .github/workflows/ci.yml
  - README.md
  # Ampliado depois do gate (decisão do Arthur, 2026-12-22): o gitleaks.sh captura a saída do `task secrets` por pipe,
  # porque o `task` snap aninhado morre sem saída (código 201) com stdout em arquivo; e a regra 1 do 0000-modelo
  # (ADR aceito não se reescreve) troca a edição da linha 367 do ADR-0002 por um ADR-0005 curto.
  - tests/secrets/gitleaks.sh
  - docs/adr/0005-*.md
  - docs/adr/README.md
fora_do_escopo:
  - "BURACO DECLARADO, não commitado (P6): o `task secrets` continua a varrer só commits; o `check` antes do commit não vê o que ainda não entrou."
  - "BURACO DECLARADO: o hook continua a não olhar `.md` nem caminhos sintéticos (salvo os nomes de `sem_literal_em_lugar_nenhum`)."
  - .gitleaks.toml e .gitleaksignore: não mudam. O hook se alinha à allowlist, não o contrário.
  - .claude/hooks/config.json e _hooklib.py: nada a mudar neles.
  - docs/mudancas/M-0025-gitleaks-verde-no-pr-8.md: ficha fechada; a correção da causa fica registrada aqui.
  - .claude/commands/session-end.md: a linha 34 descreve o `task check` e já estava desatualizada antes desta ficha.
  - .claude/settings.json: o texto do autoMode sobre valores de teste é contexto do classificador, não a regra do hook.
  - docs/references/armadilhas-de-rota-e-contrato.md: o que diz sobre o hook continua verdadeiro.
  - docs/adr/0002-estrategia-de-testes.md: ADR aceito não se reescreve (regra 1 do 0000-modelo); o ADR-0005 o complementa.
  - Promover o ajuste do hook ao kit (desenho 0011): é da sessão de manutenção; aqui só o commit com `causa:`.
testes:
  - .claude/hooks/tests/run.sh
  - tests/taskfile/alvos.sh
  - backend/src/test/java/com/fintrack/build/WorkflowsCiTest.java
artefatos:
  # Caminho exato (confronto, 2026-12-22): o confrontar.py compara `artefatos:` literalmente, sem expandir glob.
  - docs/adr/0005-task-check-roda-o-task-secrets.md
  - README.md
regras: [1, 2, 3, 7]
---

## O quê

1. O `check-secrets.py` recusa valor literal sem prefixo liberado também quando a chave vem entre aspas (JSON, inclusive
   escapado ou em text block) e quando o valor vem sem aspas em YAML ou `.properties`.
2. O hook libera só os prefixos da `.gitleaks.toml` (`test`, `fake`, `dummy`, `exemplo`, `segredo`, sem diferenciar maiúsculas)
   e as formas dinâmicas.
3. `task check` roda o `task secrets`.
4. Existe `task secrets:test`, que roda o `tests/secrets/gitleaks.sh`, e o job `secrets` do CI o chama.

## Por quê

O `task secrets` do PR #8 achou duas senhas de exemplo que nada barrou antes (M-0025, causa `R`).

**A causa escrita na M-0025 estava errada.** A M-0025 (seção «Por quê») e o `TODO.md` dizem que o hook libera a linha pela
palavra da chave. O `PLACEHOLDER` (`check-secrets.py:48-53`) só olha o começo do **valor**. As duas linhas passaram porque o
`LITERAL` (`check-secrets.py:41-44`) não as enxergou: no controller a chave é JSON entre aspas, e no `api.yml` o valor é YAML sem
aspas. Medido rodando o hook com entradas montadas em tempo de execução.

Há, portanto, dois defeitos no hook:
- **1a:** as formas com chave entre aspas e YAML ou `.properties` sem aspas não são vistas (o que causou a M-0025).
- **1b:** valores que começam com palavras como o próprio nome da chave, `secret`, `demo` ou `qualquer` são liberados pelo hook,
  mas não estão na allowlist da `.gitleaks.toml`.

Além disso, o `task check` (`Taskfile.yml:25`) não roda o `task secrets`, e o `tests/secrets/gitleaks.sh` não é chamado por
alvo nem workflow algum.

## Como

1. `check-secrets.py`:
   - aceitar a aspa de fechamento da chave (simples, dupla ou escapada) antes de `:` ou `=`, sem tomar por chave um texto que
     só está num ternário;
   - em `.yml`, `.yaml` e `.properties`, julgar também o valor sem aspas. Não são literais: vazio, `${...}`, `$(...)`, mapa ou
     lista em linha, e nome de tipo (`string`, `text`). Palavra solta que não é tipo é literal;
   - em código (`.java`, `.ts`), valor sem aspas continua sem ser julgado (tipo e identificador);
   - `PLACEHOLDER`: os cinco prefixos, `${`, `process.env`, `import.meta.env`, `os.environ`, `useRuntimeConfig` e `<...>`;
   - atualizar a docstring do hook, que hoje descreve a lista larga.
2. `Taskfile.yml`: `task: secrets` em `check`; alvo novo `secrets:test`, com `desc`, rodando `bash tests/secrets/gitleaks.sh`.
   O script chama `task secrets`, então não entra nos `cmds` de `secrets` (recursão).
3. `ci.yml`: no job `secrets`, um passo `task secrets:test` depois do `task secrets`.
4. ADR-0005 (do `tech-lead`): complementa o ADR-0002 — `task check` passa a incluir `secrets`. O ADR-0002 não se reescreve (regra 1 do `0000-modelo`).
5. `README.md`: a linha do `task check` e a tabela de alvos (`secrets:test`).
6. Commit `fix(framework):` com `causa: M-0025 R` (desenho 0011; o ajuste do hook é candidato a subir ao kit).

O `task check` passa a exigir Docker (gitleaks em contêiner).

## Testes: o que cada um prova

**`.claude/hooks/tests/run.sh`** (nomes e valores montados em tempo de execução):

- «1a: chave entre aspas em .json» · prova: JSON é visto · mata: regex que não aceita a aspa da chave
- «1a: JSON em text block Java» · prova: o caso do controller do PR #8 · mata: detecção só no começo da linha ou só em `.json`
- «1a: JSON escapado em String Java» · prova: aspas com barra · mata: regex que aceita só a aspa crua
- «1a: chave entre aspas simples em objeto TS» · prova: aspas simples · mata: regex só com aspas duplas
- «1a: YAML sem aspas (o api.yml do PR #8)» · prova: o caso do contrato · mata: hook que segue exigindo aspas
- «1a: YAML sem aspas, outro nome e .yaml» · prova: os outros nomes e a outra extensão · mata: só o nome do PR #8 ou só `.yml`
- «1a: .properties sem aspas» · prova: `=` sem aspas · mata: só YAML
- «1a: lista de ambiente do compose» · prova: `- NOME=valor` · mata: só a forma `chave: valor`
- «valor do ambiente», «valor vazio» (chave entre aspas) · prova: não há literal · mata: acusar todo par com chave entre aspas
- «JSON escapado com prefixo liberado» · prova: o prefixo é lido depois da aspa escapada · mata: julgar o valor com a barra ou a aspa
- «valor é identificador», «tipo em TypeScript», «atribuição de identificador em Java» · prova: código não é literal · mata: julgar sem aspas em código
- «ternário de tipo de campo» · prova: texto entre aspas antes de `:` num ternário não é chave · mata: regex de chave sem olhar o que a precede
- «variável de ambiente», «substituição de comando», «chave sem valor», «mapa em linha», «nome de tipo» (YAML) · prova: os YAML
  que o repositório tem não são acusados · mata: todo valor não vazio é literal (um caso para cada exceção)
- «1a: .properties, frase sem aspas é prosa» · prova: a mensagem dos bundles `messages*.properties` não é acusada · mata:
  julgar todo valor sem aspas como literal (o mutante oposto, todo valor sem aspas é prosa, morre em «1a: .properties sem aspas»)
- «YAML sem aspas com prefixo liberado» · prova: o `api.yml` de hoje passa · mata: caminho sem aspas que ignora os prefixos
- «1b: prefixo X fora da .gitleaks.toml» (14 casos) · prova: cada palavra fora da allowlist é recusada · mata: manter aquela palavra no `PLACEHOLDER`
- «1b: a mesma lista vale no YAML sem aspas» · prova: uma lista só · mata: lista antiga no caminho novo
- «1b: prefixo X liberado» (7 casos) · prova: os cinco prefixos, sem diferenciar maiúsculas · mata: tirar um deles ou o `IGNORECASE`
- «1b: forma dinâmica X» (6 casos) · prova: referência ao ambiente continua liberada · mata: tirar a forma junto com as palavras

Pós-confronto 1 (casos do DIVERGE, no mesmo `run.sh`):

- «chave entre aspas com hífen no nome» e «… com ponto no nome» · prova: `-` e `.` fazem parte do nome da chave · mata: chave
  entre aspas que só aceita `\w`
- «chave entre aspas em item de lista YAML, valor sem aspas» e «fragmento JSON que começa na aspa da String Java» · prova: só o
  ternário é excluído · mata: exclusão larga demais (só `?` antes da chave deve excluir); «ternário de tipo de campo» segue `allow`
- «YAML, {noop} no valor não é mapa em linha» · prova: o formato de senha do Spring é literal · mata: todo valor começado por `{`
  tratado como mapa
- «YAML, mapa em linha sem espaço» · prova: a exceção do mapa sozinha, sem a ajuda da regra da prosa · mata: tirar a exceção do
  mapa (verde hoje, trava)
- «YAML sem aspas seguido de comentário» · prova: o comentário não faz parte do valor · mata: não cortar o `# comentário` (a
  linha viraria «prosa» e passaria; verde hoje, trava)
- «YAML com prefixo liberado seguido de comentário» · prova: comentário não gera falso positivo · mata: caminho que julga a linha
  com comentário sem olhar o prefixo; não mata o mutante do corte (verde hoje, trava)

**`tests/taskfile/alvos.sh`** (roda no `task test` por `ScriptsDeInfraTest` e `ScriptsNoAmbienteDeCiTest`):

- alvo `secrets:test` existe e tem `desc` · prova: o alvo novo · mata: alvo ausente ou sem `desc`
- `check` executa `[secrets]` · prova: defeito 2 · mata: `check` sem `secrets`
- `secrets:test` roda o `gitleaks.sh` · prova: defeito 3 · mata: alvo que não chama o script
- `check` não executa `[secrets:test]` · prova: P5 · mata: script de prova dentro do `check` (verde hoje, trava)
- `secrets` não roda o `gitleaks.sh` · prova: sem recursão · mata: script nos `cmds` de `secrets` (verde hoje, trava)

**`WorkflowsCiTest`**:

- `deve_provar_que_o_gitleaks_morde_no_mesmo_job_quando_o_job_secrets_e_lido` · prova: o CI chama `secrets:test` no job que roda
  `secrets` · mata: passo ausente ou posto em outro job

Na expectativa, o `tests/secrets/gitleaks.sh` só teve o cabeçalho atualizado. Depois do gate, passou a capturar a saída por pipe
(`task` snap aninhado) e, no caso da credencial, a exigir `leaks found` na saída: sair diferente de zero não prova que o
gitleaks rodou.

## Varredura do raio

- `grep -rn "check-secrets\|check_secrets\|gitleaks\.sh\|task secrets\|tests/secrets\|gitleaks" .` (sem `target`, `node_modules`,
  `.git`): `Taskfile.yml`, `ci.yml` e `README.md:63` (em `arquivos:`); `.gitleaks.toml`, `settings.json`, `armadilhas-de-rota-e-contrato.md:53`
  (fora, com motivo acima); `implementador.md`, ADR-0002, fichas M-0001 a M-0006 (história; o ADR-0002 não muda; o ADR-0005 o complementa).
- `grep -rn "password\|senha\|PLACEHOLDER\|task check" .claude docs/references README.md`: `README.md:36` (em `arquivos:`) e
  `session-end.md:34` (fora).
- Arquivos versionados fora de teste e `.md` com literal que a regra nova julgaria: só o exemplo do cadastro, que já tem o
  prefixo liberado. O resto são referências `${...}` e um mapa em linha no `schema.yml`.
- Quem roda o `alvos.sh`: `ScriptsDeInfraTest` e `ScriptsNoAmbienteDeCiTest` (não mudam).

## Pronto quando
- [ ] `task hooks:test` sem falha (o `run.sh`, o `escopo.sh` e o `camadas.sh`)
- [ ] `task test` verde (`WorkflowsCiTest`, `ScriptsDeInfraTest`, `ScriptsNoAmbienteDeCiTest`)
- [ ] `task secrets:test` verde (precisa de Docker)
- [ ] `task secrets` com «no leaks found», rodado depois do commit da expectativa e do commit da implementação
- [ ] `task check` e `task lint` verdes
- [ ] ADR-0005 aceito e `README.md` atualizado no mesmo commit
- [ ] job `secrets` do CI verde no PR, com os dois passos

## Buraco declarado

- Não commitado fica fora do `task secrets` (P6).
- Chaves como `..._file` em YAML (caminho de arquivo com senha) seriam acusadas pela regra nova; hoje não há nenhuma.
- Número ou booleano sem aspas em YAML não tem caso de teste: fica a critério da implementação.
- Regra da prosa (decisão do Arthur depois do gate, 2026-12-22): em `.yml`, `.yaml` e `.properties`, valor sem aspas com espaço
  é prosa, não literal. Uma senha com espaço e sem aspas passa pelo hook.
- O hook não passa a ser cópia do gitleaks: formato de credencial sem nome de chave continua só com o gitleaks.
- O `tests/secrets/gitleaks.sh` não foi executado nesta expectativa (ainda não há alvo do Taskfile para ele).

## Confronto
Feito pelo `qa-tester` em 2026-12-22, sobre o working tree não commitado da branch `m-0026` (contra `38eb422`).

### Mecânico (`task confrontar -- M-0026`)

Primeira passada: DIVERGE só em `docs/adr/0005-*.md` («artefato não mudou»). É defeito do coletor, não da mudança: o
`confrontar.py` faz `a not in tocados` em `artefatos:`, sem expandir glob (em `arquivos:` ele expande). Troquei o glob pelo
caminho exato. Segunda passada: **CONFORME (mecânico)**, 7 arquivos dentro do escopo, nenhum fora.

### Suíte

`task hooks:test` (114, 55 e 13, sem falha), `task test` (423, sem falha), `task lint`, `task secrets:test` (3 de 3),
`task secrets` («no leaks found», 45 commits) e `task check` (rc 0): verdes.

Vermelho em `38eb422` (cópia extraída por `git archive`): `run.sh` com 23 falhas, `alvos.sh` com 3, e 4 testes Java
(`ScriptsDeInfraTest` 1, `ScriptsNoAmbienteDeCiTest` 2, `WorkflowsCiTest` 1).

Testes alterados depois da expectativa (por mim, decisão do Arthur), e nenhum afrouxa: `run.sh` ganhou um caso `allow`
(frase em `.properties`); o `gitleaks.sh` captura por pipe e passou a exigir `leaks found` no caso da credencial.

### Mutantes (um por vez, pelo `Edit`; sha256 igual ao de antes depois de cada restauração; `git status` igual ao do início)

sha256 antes e depois: `check-secrets.py` `8d9c8c56…`, `Taskfile.yml` `9af2fcf4…`, `ci.yml` `32d781b6…`,
`gitleaks.sh` `db6f1756…`.

| Mutante | sha256 mutado | Quem matou |
|---|---|---|
| chave entre aspas não aceita | `f7865afc` | os 4 casos «1a» de chave entre aspas |
| `.yml`/`.yaml` sem aspas não julgado | `9e15a09f` | 3 casos «1a» YAML/compose e «1b: … YAML sem aspas» |
| ternário sem olhar o que precede | `d128843b` | «ternário de tipo de campo» |
| `demo` de volta ao `PLACEHOLDER` | `2c678b24` | «1b: prefixo demo» |
| sem `segredo` | `31d94398` | «1b: prefixo segredo liberado» e «placeholder em pt-BR» |
| sem `IGNORECASE` | `67e7b006` | «1b: prefixo TEST» e «Exemplo liberado» |
| todo valor sem aspas é prosa | `6f45c56f` | 3 casos «1a» YAML/compose, «.properties sem aspas» e «1b YAML» |
| frase com espaço é literal | `0e4f5dc5` | «.properties, frase sem aspas é prosa» |
| `SEM_ASPAS_INERTE` vazio | `3c5257d4` | só «substituição de comando no Taskfile» |
| `NOMES_DE_TIPO` vazio | `edb14d1e` | «YAML, nome de tipo» |
| comentário `# …` não cortado do valor | `16ef44f4` | **SOBREVIVEU** |
| `check` sem `secrets` | `8a6d974c` | `alvos.sh` (`ScriptsDeInfraTest`) |
| `check` com `secrets:test` | `0efaee69` | `alvos.sh` |
| `secrets:test` sem o script | `033b852b` | `alvos.sh` |
| `secrets:test` sem `desc` | `9efed072` | `alvos.sh` |
| script nos `cmds` de `secrets` | `dd990af2` | `alvos.sh` |
| CI sem o passo `secrets:test` | `a4f9259b` | `WorkflowsCiTest` |
| `gitleaks.sh` volta a capturar por arquivo | `9472a65f` | `task secrets:test` (3 falhas) |

Nenhum hook recusou mutante.

Dois buracos de teste, meus: (a) nenhum caso tem valor sem aspas seguido de comentário; o código está certo (bloqueia),
mas sem o corte a linha viraria «prosa» e passaria; (b) «mapa em linha» não prova mais a exceção dele, porque o caso tem
espaço e a regra da prosa o libera antes.

### Semântico (diff × «O quê» e «Pronto quando»)

Itens 2, 3 e 4 de «O quê»: cumpridos, e só eles. O item 1 foi cumprido só em parte. Medido rodando o hook com entradas
montadas em tempo de execução (todas liberadas):

1. **Chave entre aspas com `-` ou `.` no nome não é vista**: `"db-password": "…"` e `"spring.datasource.password": "…"`
   passam. A alternativa entre aspas exige `\w*` colado na aspa. Sem aspas a mesma chave é vista.
2. **A exclusão da chave entre aspas é mais larga que o ternário**: ela só conta depois de `{`, `,`, `(`, `[` ou no começo
   da linha. Passam `- "password": valor` em YAML e `String s = "\"password\": \"…\"";` (fragmento sem `{`). O «Como»
   pedia só não confundir com ternário.
3. **Valor sem aspas começado por `{` é tratado como mapa**: `password: {noop}…` (formato de senha do Spring) passa. O
   «Como» isenta mapa ou lista em linha, e isto não é nenhum dos dois.

Buracos já declarados e confirmados: senha com espaço e sem aspas passa. Número sem aspas é acusado.

A mais, em relação à expectativa original: a regra da prosa (decidida pelo Arthur, registrada em «Buraco declarado»);
tipos além de `string`/`text` em `NOMES_DE_TIPO` e `|`, `>` como inertes (razoáveis, não pedidos); `desc` do `check`; o
ajuste do `gitleaks.sh`.

Artefatos: ADR-0005 e `README.md` mudaram no lugar certo, e o índice de ADRs também. O ADR-0005 está como `aceito` e
atribui o aceite ao gate; o Arthur ainda vai confirmar se fica `aceito` ou `proposto`.

Regras: 1 (`Taskfile.yml` é a porta; o passo novo do CI é `task secrets:test`), 2 (o ADR-0002 não foi reescrito; o
ADR-0005 o complementa), 3 (o ajuste em `.claude/**` ainda pede o commit `fix(framework):` com `causa: M-0025 R`),
7 (nenhum segredo em literal; `task secrets` limpo nos commits).

Pendentes, por só se cumprirem depois: `task secrets` após o commit da implementação; ADR e `README.md` no mesmo commit;
job `secrets` do CI verde no PR.

### Veredito

**DIVERGE**: «O quê» item 1 incompleto (chave entre aspas com `-`/`.`; exclusão além do ternário; valor `{…}` tomado
por mapa).

### Causas propostas (quem confirma é o Arthur)

- Divergência 1: `I`, a regex ficou mais estreita que «quando a chave vem entre aspas»; `E` junto, nenhum caso tem `-` ou `.`.
- Divergência 2: `I`, a implementação trocou «não é ternário» por uma lista de caracteres anteriores; `E` junto, sem caso
  de chave em item de lista ou fragmento.
- Divergência 3: `I`, `{` como inerte é mais largo que «mapa em linha»; `E` junto, sem caso.
- Do ciclo, já resolvidas, para registro:
  - `E`: a expectativa mandava rodar o `gitleaks.sh` por `task` e não o executou; no `task` snap ele quebrava (mutante
    `9472a65f` reproduz).
  - `E`: a expectativa não previu os `messages*.properties`; a regra da prosa entrou na implementação (`I`), aprovada
    pelo Arthur depois.
  - `E`: os dois buracos de teste acima.
  - `R`: o `confrontar.py` não expande glob em `artefatos:` nem em `testes:` (fora desta ficha).

### Segundo confronto

Feito pelo `qa-tester` em 2026-12-22, depois da correção do DIVERGE, sobre o working tree não commitado (contra
`38eb422`). O Arthur confirmou o ADR-0005 como `aceito`: não há mais pendência de status.

#### Mecânico (`task confrontar -- M-0026`)

**CONFORME (mecânico)**: 7 arquivos dentro do escopo, nenhum fora.

#### Suíte

`task hooks:test` (122, 55 e 13, sem falha), `task test` (423, sem falha), `task lint`, `task secrets:test` e
`task check` (com `task secrets`: «no leaks found»): verdes. Os 5 casos `block` do «Pós-confronto 1», vermelhos no
primeiro confronto, estão verdes; os mutantes 1 a 3 abaixo os deixam vermelhos de novo. Os 8 casos são os descritos em
«Testes»; nenhum teste foi afrouxado.

#### Mutantes (só em `check-secrets.py`; um por vez, pelo `Edit`; rodados com `task hooks:test`)

sha256 antes e depois de cada restauração: `9b6538b7…`. No fim, os sha256 do `Taskfile.yml`, do `ci.yml`, do
`gitleaks.sh` e do `run.sh` e o `git status` eram os do início.

| Mutante | sha256 mutado | Quem matou |
|---|---|---|
| 1. chave entre aspas só `\w` | `73af5993` | «… com hífen no nome» e «… com ponto no nome» |
| 2. exclusão larga de volta (só conta depois de `{`, `,`, `(`, `[` ou no começo) | `56c8f7f7` | «item de lista YAML» e «fragmento JSON» |
| 3. qualquer `{` é mapa | `ead07312` | «`{noop}` no valor não é mapa em linha» |
| 4. comentário não cortado | `f688e182` | «YAML sem aspas seguido de comentário» |
| 5. sem `\[.*\]` | `52ce919a` | **SOBREVIVEU** |
| 6. sem o indicador de bloco | `83e350e1` | **SOBREVIVEU** (mutante equivalente) |
| 7. sem `case` na exclusão | `0e691d75` | **SOBREVIVEU** |
| regressão: chave entre aspas não aceita | `38e84822` | 8 casos «1a» de chave entre aspas |
| regressão: `.yml`/`.yaml` sem aspas não julgado | `51c9b9bd` | 7 casos «1a»/«1b» de YAML e compose |
| regressão: `demo` de volta ao `PLACEHOLDER` | `9fb2f856` | «1b: prefixo demo» |
| regressão: frase com espaço é literal | `bc65a5c9` | «.properties, frase sem aspas é prosa» |

- 5 é buraco meu: nenhum caso tem lista em linha sem espaço (as com espaço a regra da prosa já libera).
- 6 não tem como morrer: `[|>][-+]?` casa no máximo 2 caracteres, e `len(valor) >= 4` já os libera. É código sem efeito.
- 7: ver abaixo.

#### Análise

As três divergências do primeiro confronto estão corrigidas: chave entre aspas com `-` e `.`; item de lista YAML e
fragmento de String Java; `{noop}…`.

**`case "password":`** é acréscimo da implementação, sem pedido e sem teste, e não recomendo mantê-lo. Na prática não
protege de falso positivo algum: em `.java` e `.ts` o que vem depois de `case "password":` é um comando (`return`,
`break`), e valor sem aspas em código já não é julgado. Sem o `case`, `case "password": return "…";` e
`case "password": break;` continuam liberados (medido com o mutante 7); só muda `case "password": "…"`, que não é código
útil. Não escrevi caso para ele: o teste fixaria um comportamento que ninguém pediu. Sugestão: tirar o `\bcase` e a menção
no comentário antes do commit; mantê-lo não altera o veredito.

**Falso positivo da exclusão estreita**: a busca por `password`, `senha`, `secret` e `token` entre aspas seguidos de `:`
ou `=`, fora de testes e `.md`, acha só o exemplo do `CadastroController` (prefixo liberado) e o comentário do próprio
hook. A varredura dos arquivos com `tem_literal` dá 0 achados.

**Riscos que sobram** (não são divergência; nenhum arquivo de hoje os tem):

- pelo nome com `-` e `.`, que o item 1 pede, o hook agora acusa `"auth.password": "Senha"` (i18n) e
  `"js-tokens": "^4.0.0"` (`package.json`). Vai aparecer quando o `frontend/` nascer;
- ternário com o `?` no fim da linha anterior (`"password" : "text"` sozinho na linha) é acusado;
- `$VAR` sem chaves e `*âncora` sem aspas em YAML são acusados.

#### Veredito

**CONFORME**: «O quê» 1 a 4 cumpridos, com a ressalva do `case` (sobra sem efeito prático). Continuam pendentes, por só
se cumprirem depois: `task secrets` após o commit da implementação, ADR e `README.md` no mesmo commit e job `secrets` do
CI verde no PR.

#### Causas propostas (quem confirma é o Arthur)

- DIVERGE 1 (chave entre aspas com `-`/`.`), já proposta: `I`, a regex ficou mais estreita que o «O quê»; `E` junto,
  nenhum caso tinha `-` ou `.`. As divergências 2 e 3 seguem como propostas acima (`I`, com `E` junto).
- `case` sem pedido e sem teste: `I`; evidência: não está em «O quê» nem em «Como», e o mutante `0e691d75` sobrevive.
- `\[.*\]` sem teste: `E`; evidência: o mutante `52ce919a` sobrevive, e o «Como» pede lista em linha.

#### Depois do segundo confronto

- O `\bcase` saiu de `NAO_E_CHAVE_ENTRE_ASPAS` e do comentário, como o confronto recomendou (decisão do Arthur,
  2026-12-22); `task hooks:test` seguiu com 122, 55 e 13 ok.
- Causas confirmadas pelo Arthur: pendentes, para a sessão de manutenção.
