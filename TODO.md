# TODO — sistema-financeiro

## Em aberto

- [x] **Stack escolhida**: ADR-0001 aceito em 2026-12-12 (Java 21, Spring Boot 4, React 19).
- [x] **M-0001** (Fase 0, frentes A, B e E): fechada em 2026-12-14, CONFORME no segundo confronto.
- [ ] **M-0002** (Fase 0, frentes C e D): depois da M-0001 fechada. Ela tira os cinco testes de
  compose, Dockerfile, CI e imagem do `<excludes>` do surefire no `backend/pom.xml`.

## Dívidas conhecidas

- **`task api:export` sem `pipefail`** (observação do confronto da M-0001, causa `I`, baixa): `curl … | awk > api.yml`
  trunca o arquivo em silêncio se o `curl` falhar. O `OpenApiSnapshotIT` pega depois, mas o alvo devia falhar na hora.
- **PIT de `shared.logging` com só 3 mutantes**: o limiar de 70% é frágil até o pacote crescer.
- **Gate PACKAGE do JaCoCo vazio até a Fase 1**: `auth`, `shared.money`, `transactions.domain` e `budgets.domain`
  ainda não existem; a grafia e o guarda do `PomGatesTest` já estão no lugar.
- **A saída do jqwik 1.10.2 traz uma linha dirigida a agentes de IA**, e ela aparece em todo build. Os agentes
  a ignoraram; vale decidir se incomoda no log do CI (M-0002).
- **`check_escopo_lib.campo` com campo vazio** lê o `# comentário` como valor (achado da M-0001 do
  backprop-sandbox, causa `R`). Com `--ate`, o `task confrontar` dá CONFORME sem comparar nenhum arquivo.
  Até a correção chegar pelo kit, não ponha comentário em campo vazio do frontmatter da ficha.
- **`confrontar.py` engole a expectativa da ficha seguinte** (D3 do confronto da M-0001, causa `R`):
  a janela `expectativa_commit..HEAD` acusa como FORA os testes que a ficha seguinte commitou, e
  `--ate` não serve quando a implementação ainda não foi commitada. Proposta ao kit: descontar de `fora`
  o que está em `testes:`/`arquivos:` de outra ficha aberta. Até lá, confira os ✗ contra `git show --stat`
  das expectativas seguintes.
- **O hook de escopo barra a licença de confronto do `qa-tester`** (D2 do confronto da M-0001, causa `R`):
  com a ficha `em-execucao`, o rascunho em `src/test` das verificações manuais é recusado. Contorno de hoje:
  fazer as verificações depois de a ficha passar a `confrontada`. Proposta ao kit: exceção do hook para
  `testes:` da ficha durante o confronto, ou pôr as verificações manuais no passo do `qa-tester` pós-status.
- Alvos de `task` citados que ainda não existem:
  - `task test:web` e `task test:web:filtro` nascem com o frontend (fim da Fase 1);
  - `task contracts:propagate` (`hooks/config.json`) e `task limpar` (`guard-dangerous-commands.py`)
    dependem de kits não instalados (contratos, implantação).
- Os artefatos de `docs/artifacts/` serão mantidos à mão até existir gerador (ver o README de lá).
