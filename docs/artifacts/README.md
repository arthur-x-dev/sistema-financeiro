# Artefatos de rastreio

Arquivos que descrevem o produto para quem está do outro lado: rotas (`api.yml`), variáveis de ambiente
(`env.yml`), telas e os endpoints que elas chamam (`web.yml`). Cada artefato acompanha a sua fonte **no
mesmo commit**: mudou a rota, muda o `api.yml`.

## Estado

Nenhum artefato ainda: o produto não tem código. Quando a primeira ficha criar uma fonte que tem
artefato, o par entra em `artefatos` de `.claude/hooks/config.json`, e o `artifact-reminder.py` passa a
avisar quando a fonte muda sem o artefato.

## Dívida declarada

Os artefatos serão mantidos à mão até existir um gerador. Por isso o `artifact-reminder.py` só avisa e
não bloqueia: bloquear um artefato escrito à mão ensinaria a desligar o hook. Quando houver gerador,
o hook passa a bloquear (exit 2).
