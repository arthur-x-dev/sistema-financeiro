---
id: M-0037
titulo: Reforçar os testes dos mutantes sobreviventes e alcançar `users` e `shared` no teste de mutação
origem: pedido do Arthur em 2026-12-29 (TODO.md: reforços da M-0011 e da M-0014; PIT fora de `shared` e `users`)
status: expectativa
expectativa_commit:
arquivos:
  - backend/pom.xml            # só a configuração do pitest-maven
  - Taskfile.yml               # só o filtro de pacotes do mutation:diff
  - docs/adr/0002-*.md         # só a nota do alcance do PIT, pelo tech-lead (gate)
fora_do_escopo:
  - código de produção (nenhum defeito achado; os reforços nascem verdes)
  - limites (mutationThreshold 70, gates do JaCoCo) e o alvo que o PIT já media em `auth` e `shared.logging`
  - cobrir adaptadores JDBC com unidade
testes:
  - backend/src/test/java/com/fintrack/build/PitAlcanceTest.java   # o único vermelho
artefatos: []
regras: [1]
---

## O quê
O `task mutation` (noturno) e o `task mutation:diff` (PR) passam a medir `shared.paging`, `shared.problem`,
`shared.audit` e `users`, deixando fora só os adaptadores JDBC e a fiação dos pacotes novos; e os mutantes que
sobreviveram na M-0004, M-0011, M-0014 e M-0015 passam a morrer.

## Por quê
- O gate de PR não vê `users` nem três pacotes de `shared` (`Taskfile.yml`, filtro do `mutation:diff`; declarado na
  M-0004, M-0005, M-0013, M-0014, M-0015).
- `TODO.md`: 6 mutantes da M-0011, a guarda do `concluir` e o laço do pedido (M-0014); M-0004, mutantes 20 e 21; M-0015,
  4 sobreviventes da validação dos tetos.

## Como
1. `pom.xml`, `pitest-maven`: em `targetClasses`, somar `com.fintrack.shared.paging.*`, `…shared.problem.*`,
   `…shared.audit.*` e `com.fintrack.users.*`; criar `excludedClasses` com `com.fintrack.users.*Jdbc*`,
   `com.fintrack.users.infrastructure.UsersConfig*`, `com.fintrack.shared.audit.*Jdbc*` e
   `com.fintrack.shared.audit.*Config*`.
2. `Taskfile.yml`, `mutation:diff`: o filtro vira
   `^com\.fintrack\.(auth|users|shared\.(money|logging|paging|problem|audit)|transactions\.domain|budgets\.domain|integrations\.domain)\.`

A M-0040 também mexe no `Taskfile.yml`: só o filtro é desta ficha.

## Medições
A base desta ficha inclui a M-0016 e a M-0033 (586fa9d). As linhas de "hoje" foram medidas antes delas, em 23e6b5c, e
não foram repetidas; a linha "depois" é da base atual. PIT uma vez cada, nesta máquina (12 núcleos, carregada por outras fichas; o
tempo é o do Maven, sem a fila).

| Recorte | Tempo | Mutantes mortos | Sem cobertura |
|---|---|---|---|
| `shared.paging` | 1 min 03 | 28/28 (100%) | 0 |
| `shared.problem` | 1 min 54 | 80/88 (91%) | 1 |
| `shared.audit` | 41 s | 30/39 (77%) | 8 |
| `users` | 3 min 08 | 149/288 (52%) | 132 |
| `users.api` / `users.application` / `users.infrastructure` | (no de cima) | 44/52, 89/99, 8/120 | |
| alvo de hoje mais os quatro, sem exclusão | 7 min 57 | 581/828 (70,17%) | 221 |
| depois, em 586fa9d: a proposta (com exclusão) e os testes desta ficha | 8 min 47 | 616/737 (84%) | 100 |

No "depois", por pacote: `shared.audit` 30/32, `shared.paging` 28/28, `shared.problem` 82/89, `users` 172/203 (85%).
Essa linha é anterior aos testes de `ListUsersService` e `AdminUsersController` (M-0016). Só as duas classes, pelo
`mutation:diff` com a proposta aplicada: antes 0/5 e 0/17; depois 5/5 e 17/17 (22/22, 54 s). Por soma, sem remedir o
alvo inteiro, `users` vai a 194/203 e o total a 638/737. `UserDirectoryJdbc` cai na exclusão `users.*Jdbc*`; os pacotes
`admin` entram pelo `users.*`.

Sem a exclusão o noturno passaria por 0,17 ponto, e um adaptador novo o deixaria vermelho; `users` sozinho reprovaria.

## Testes
Reforço (nascem verdes; o que os prova é o mutante da tabela):

| Caso | prova · mata |
|---|---|
| `ValidadeDoTokenDeRedefinicaoIT` | no instante do prazo o token é vencido · `>=` no lugar de `>` |
| `ForgotPasswordLogTest` (2) | falha do envio e do banco: só a classe no log, e não sobe · exceção no log; tarefa sem captura |
| `ChavesDoLimiteTest` | «İ» cai na mesma cota · `String.toLowerCase` |
| `FilaDeEnvioTest` | 2 threads + 100 na fila, e o seguinte é recusado · `CallerRunsPolicy`, fila sem limite |
| `ConclusaoDeExportacaoIT` (3) | só o pendente é concluído ou falha · sem o `throw`; `update` sem filtro de `PENDING` |
| `PedidoDeExportacaoNoLacoTest` | pendente atendido no meio: insere de novo · tentativa única |
| `NegadoSemCredencialTest` (2) | anônimo volta ao filtro (401) · sem o relançamento; só o nulo |
| `ParametrosNomeadosNasMensagensTest` (6) | `{value}`, `{min}`, `{max}` nos dois bundles · tradução sem o parâmetro |
| `TetosDasCotasTest` (4) | teto zero derruba a partida, um é aceito · conferência removida; fronteira |
| `RegisterUserServiceTest` (3) | o cadastro no caso de uso (0/10 no PIT antes) · sem trava, sem ADMIN, sem consentimento, evento na transação, e-mail digitado na resposta |
| `DadosForaDoToStringTest` (9) | dado fora do `toString` · `toString` do record ou vazio |
| `ListUsersServiceTest` (4) | filtros e pedido repassados; trilha sem o texto buscado; sem trilha não há lista · filtro perdido, texto na trilha, falha engolida |
| `AdminUsersWebTest` (18) | ordem padrão com `sort` vazio, filtros, limites de página e de busca, corpo · `sort` sem padrão, `>=` no teto da busca, nulo na primeira posição, status sem caixa |

Gate (vermelho): `PitAlcanceTest` (26 casos, 17 vermelhos hoje; os 9 verdes guardam o que não pode mudar: o que o gate
já media e o que não pode ser excluído).

Mutantes aplicados um a um num clone, com `sha256` igual antes e depois: 20 de 20 mortos (`i6`, `u6`, `u7`, `u7b`,
`u15`, `i12`, os três da guarda do `concluir`, o laço, os dois do 401 de anônimo, o `{value}`, os cinco dos tetos e a resposta do
cadastro com o e-mail digitado); no
gate, a exclusão larga demais (`com.fintrack.*Jdbc*`) derruba o `PitAlcanceTest`. Os mutantes
do `toString` e os demais de `RegisterUserService` não foram aplicados à mão; o PIT depois dá `users.application` 99/99.
Os 19 primeiros foram aplicados em 23e6b5c e não repetidos.

## Decisões

**Gate de 2026-12-29:** o Arthur aprovou ampliar o alcance, com nota no ADR-0002; as demais seguiram as recomendadas, sob a autorização geral dele.

1. Os quatro pacotes entram no gate de PR (recomendada) → só no noturno. O `mutation:diff` mede só o que mudou, e cada
   recorte leva de 40 s a 3 min; o `users` inteiro é o teto.
2. Excluir `*Jdbc*` e a fiação dos pacotes novos (recomendada) → medir tudo, com noturno em 70,17% e PR reprovado por
   qualquer mudança num adaptador. Não baixa limite: esses pacotes não eram medidos. `auth.*Jdbc` continua como está.
3. Argon2 e os dois jobs de `users.infrastructure` ficam dentro (recomendada) → excluir `users.infrastructure` inteiro.
4. Nada fica só no noturno: o alvo dos dois é o mesmo.

Efeito a aceitar: quem mudar sozinha uma classe que hoje está abaixo de 70% terá de escrever o teste dela
(`DataExportController` e `DataExportResponse` 0/2, `MeResponse` 1/2, `TextoEstrito` 2/3).

## O que a ficha não cobre
- `shared.web` (o `TextoDeEntrada` da M-0033) continua fora do PIT: não está entre os pacotes desta ficha.
- Adaptadores JDBC: só os `*IT` os provam, sem mutação. Em `auth`, onde já eram medidos, nada muda.
- `sort=` em branco (M-0004): falta decisão, não teste. As promessas das linhas 117, 156, 160 e 174 da M-0004: ficha
  fechada, não foi reescrita.
- Lotes com `= any(array(...))` sem teste (M-0009, m10 a m12); relógio fora da atualização no bloqueio (M-0010, aceito).
- Buracos dos hooks (M-0026, M-0039): são de `.claude/hooks/tests`, fora da suíte.
- IDN e senha em bytes (M-0006): pedem decisão sobre o comportamento.
- Não medido: o tempo no runner do CI; o PIT sobre o código das M-0032 e M-0034, que correm em paralelo e podem
  mudar os números.

## Pronto quando
- [ ] `task test:filtro -- PitAlcanceTest` passa (vermelho em `expectativa_commit`)
- [ ] `task test` e `task lint` verdes
- [ ] `task mutation` termina com BUILD SUCCESS, limite 70
- [ ] `task mutation:diff` num ramo que só muda um `*Jdbc` de `users` termina com BUILD SUCCESS (medido com a proposta
      aplicada no clone, em 586fa9d, com `UserDirectoryJdbc`: «no mutations found», BUILD SUCCESS)

## Confronto
_Preenchido pelo `qa-tester` depois do diff. Nunca por quem implementou._
