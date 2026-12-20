# ADRs do sistema-financeiro

Decisões de arquitetura e de produto deste repositório. Dono: `tech-lead`. Modelo:
[`0000-modelo.md`](0000-modelo.md). ADR aceito não se reescreve: decisão que mudou vira ADR novo que
supera o anterior.

| ADR | Decisão | Status |
|---|---|---|
| [0001](0001-fintrack-stack-e-arquitetura.md) | O FinTrack é um monólito modular hexagonal em Java 21/Spring Boot 4 com SPA React em `/frontend` (stack, módulos, DER, endpoints, integração bancária, fases e riscos) | aceito |
| [0002](0002-estrategia-de-testes.md) | A estratégia de testes do FinTrack é uma pirâmide com gates determinísticos no PR e sinais ruidosos no noturno (tipos de teste, endereço, limiares, convenções, instabilidade, estágios do CI, Fase 0) | aceito |
| [0003](0003-spa-servida-por-nginx-na-mesma-origem-da-api.md) | A SPA é servida por um contêiner `nginx-unprivileged` que faz proxy de `/api` para o `app`, na mesma origem (serviço `web`, 8º do compose; proxy do Vite em dev; CSP no nginx na Fase 5) | aceito |
