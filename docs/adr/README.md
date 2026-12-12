# ADRs do sistema-financeiro

Decisões de arquitetura e de produto deste repositório. Dono: `tech-lead`. Modelo:
[`0000-modelo.md`](0000-modelo.md). ADR aceito não se reescreve: decisão que mudou vira ADR novo que
supera o anterior.

| ADR | Decisão | Status |
|---|---|---|
| [0001](0001-fintrack-stack-e-arquitetura.md) | O FinTrack é um monólito modular hexagonal em Java 21/Spring Boot 4 com SPA React em `/frontend` (stack, módulos, DER, endpoints, integração bancária, fases e riscos) | aceito |
| [0002](0002-estrategia-de-testes.md) | A estratégia de testes do FinTrack é uma pirâmide com gates determinísticos no PR e sinais ruidosos no noturno (tipos de teste, endereço, limiares, convenções, instabilidade, estágios do CI, Fase 0) | aceito |
