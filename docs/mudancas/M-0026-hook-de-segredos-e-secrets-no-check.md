---
id: M-0026
titulo: Fazer o hook de segredos ver o que o gitleaks vê, pôr o task secrets no task check e rodar o gitleaks.sh no CI
origem: causa M-0025 R; decisão do gate da M-0025 (itens 2 e 3); pedido do Arthur («abre a M-0026») e respostas dele às perguntas P1 a P6
status: expectativa
expectativa_commit:
arquivos:
  - .claude/hooks/check-secrets.py
  - Taskfile.yml
  - .github/workflows/ci.yml
  - docs/adr/0002-estrategia-de-testes.md
  - README.md
fora_do_escopo:
  - "BURACO DECLARADO, não commitado (P6): o `task secrets` continua a varrer só commits; o `check` antes do commit não vê o que ainda não entrou."
  - "BURACO DECLARADO: o hook continua a não olhar `.md` nem caminhos sintéticos (salvo os nomes de `sem_literal_em_lugar_nenhum`)."
  - .gitleaks.toml e .gitleaksignore: não mudam. O hook se alinha à allowlist, não o contrário.
  - .claude/hooks/config.json e _hooklib.py: nada a mudar neles.
  - docs/mudancas/M-0025-gitleaks-verde-no-pr-8.md: ficha fechada; a correção da causa fica registrada aqui.
  - .claude/commands/session-end.md: a linha 34 descreve o `task check` e já estava desatualizada antes desta ficha.
  - .claude/settings.json: o texto do autoMode sobre valores de teste é contexto do classificador, não a regra do hook.
  - docs/references/armadilhas-de-rota-e-contrato.md: o que diz sobre o hook continua verdadeiro.
  - ADR-0002 fora da linha 367: a tabela de alvos e a linha S3 não ganham `secrets:test` nem a lista completa de prefixos.
  - Promover o ajuste do hook ao kit (desenho 0011): é da sessão de manutenção; aqui só o commit com `causa:`.
testes:
  - .claude/hooks/tests/run.sh
  - tests/taskfile/alvos.sh
  - backend/src/test/java/com/fintrack/build/WorkflowsCiTest.java
artefatos:
  - docs/adr/0002-estrategia-de-testes.md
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
4. ADR-0002, linha 367: `task check` passa a incluir `secrets` (edição do `tech-lead`, registrando que veio da M-0026).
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
- «YAML sem aspas com prefixo liberado» · prova: o `api.yml` de hoje passa · mata: caminho sem aspas que ignora os prefixos
- «1b: prefixo X fora da .gitleaks.toml» (14 casos) · prova: cada palavra fora da allowlist é recusada · mata: manter aquela palavra no `PLACEHOLDER`
- «1b: a mesma lista vale no YAML sem aspas» · prova: uma lista só · mata: lista antiga no caminho novo
- «1b: prefixo X liberado» (7 casos) · prova: os cinco prefixos, sem diferenciar maiúsculas · mata: tirar um deles ou o `IGNORECASE`
- «1b: forma dinâmica X» (6 casos) · prova: referência ao ambiente continua liberada · mata: tirar a forma junto com as palavras

**`tests/taskfile/alvos.sh`** (roda no `task test` por `ScriptsDeInfraTest` e `ScriptsNoAmbienteDeCiTest`):

- alvo `secrets:test` existe e tem `desc` · prova: o alvo novo · mata: alvo ausente ou sem `desc`
- `check` executa `[secrets]` · prova: defeito 2 · mata: `check` sem `secrets`
- `secrets:test` roda o `gitleaks.sh` · prova: defeito 3 · mata: alvo que não chama o script
- `check` não executa `[secrets:test]` · prova: P5 · mata: script de prova dentro do `check` (verde hoje, trava)
- `secrets` não roda o `gitleaks.sh` · prova: sem recursão · mata: script nos `cmds` de `secrets` (verde hoje, trava)

**`WorkflowsCiTest`**:

- `deve_provar_que_o_gitleaks_morde_no_mesmo_job_quando_o_job_secrets_e_lido` · prova: o CI chama `secrets:test` no job que roda
  `secrets` · mata: passo ausente ou posto em outro job

O `tests/secrets/gitleaks.sh` só teve o cabeçalho atualizado.

## Varredura do raio

- `grep -rn "check-secrets\|check_secrets\|gitleaks\.sh\|task secrets\|tests/secrets\|gitleaks" .` (sem `target`, `node_modules`,
  `.git`): `Taskfile.yml`, `ci.yml` e `README.md:63` (em `arquivos:`); `.gitleaks.toml`, `settings.json`, `armadilhas-de-rota-e-contrato.md:53`
  (fora, com motivo acima); `implementador.md`, ADR-0002, fichas M-0001 a M-0006 (história; do ADR só a linha 367 muda).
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
- [ ] ADR-0002 (linha 367) e `README.md` atualizados no mesmo commit
- [ ] job `secrets` do CI verde no PR, com os dois passos

## Buraco declarado

- Não commitado fica fora do `task secrets` (P6).
- Chaves como `..._file` em YAML (caminho de arquivo com senha) seriam acusadas pela regra nova; hoje não há nenhuma.
- Número ou booleano sem aspas em YAML não tem caso de teste: fica a critério da implementação.
- O hook não passa a ser cópia do gitleaks: formato de credencial sem nome de chave continua só com o gitleaks.
- O `tests/secrets/gitleaks.sh` não foi executado nesta expectativa (ainda não há alvo do Taskfile para ele).

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
