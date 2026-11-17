# Decisões — Aircraft (A2)

| Decisão | Porquê |
|---|---|
| Dona de uma aeronave = hash da matrícula; de um modelo = hash do nome | Unicidade verificada localmente na dona; sem verificação nos pares |
| Modelos replicados em todas as instâncias de escrita pelos eventos `aircraft.model.*` (`ModelReplicaProjector`) | A dona de uma aeronave precisa do modelo localmente (`@ManyToOne`); só a dona do modelo aceita alterações, por isso não há conflitos |
| Payload dos eventos = `AircraftView` / `AircraftModelState` (estado completo) | Projeções idempotentes pela versão e tolerantes a reordenação |
| Projeções em MongoDB com o modelo desnormalizado (fabricante, alcance) | Uma leitura = um documento; atualização em lote quando as especificações mudam |
| Seeds: cada instância semeia só o que é seu e publica os eventos | As projeções de todas as instâncias ficam com a frota completa sem passos manuais |
| Timeout dos comandos 3 s no teste / 2 s por omissão → 202 | O pedido HTTP não fica preso quando a dona está em baixo; nada se perde (fila durável) |
| Perfis `command`/`query` excluem a BD do outro lado | A separação é implantação, não código (Desenho §5.2) |

---

## Decisões do A1 (histórico)

# Aircraft — decisões de desenho

Formato ADR simplificado: contexto, decisão, alternativas, consequências. Complementa o
[`docs/Arquitetura.md`](../../docs/Arquitetura.md) e o [`docs/DDD.md`](../../docs/DDD.md).

## D1. Bounded context Aircraft = modelos + aeronaves
- **Contexto:** no monólito, `aircraftmanagement` tinha `AircraftModel` e `Aircraft` (com `@ManyToOne` entre eles),
  e queries JPQL que faziam JOIN com `ScheduledFlight` (voos) e `FlightRoute` (rotas).
- **Decisão:** o componente fica com os dois agregados — `AircraftModel` e `Aircraft` — e com a associação entre
  eles (é interna ao contexto). Voos e rotas pertencem a outros componentes e só são acedidos pelas suas APIs.
- **Consequência:** os relatórios US203, US204 e US206 deixam de ser JOINs e passam a composição via API (D7).

## D2. Aeronaves particionadas (sharding) por réplica
- **Contexto:** decisão do grupo (2026-10-06): nos componentes de domínio, a escrita fica na réplica que a recebe e
  os GET sem o dado local são reencaminhados aos pares — é a estratégia 2 do enunciado.
- **Decisão:** cada aeronave vive só na réplica que a registou (`homeReplica`). A matrícula (`RegistrationNumber`,
  chave natural, igual em todas as réplicas) é a identidade e a chave de partição. Não há chave gerada pela BD.
- **Alternativa:** partição determinística por hash da matrícula (cada matrícula tem sempre a mesma réplica dona).
  Evitaria duplicados, mas obrigaria a reencaminhar escritas e a reequilibrar dados quando se acrescenta uma réplica.
- **Consequências:** escalabilidade horizontal da escrita e do armazenamento; se uma réplica cair, as suas aeronaves
  ficam indisponíveis até ela voltar (não se perdem: BD persistente) e as respostas passam a parciais (D5).

## D3. Modelos replicados em todas as réplicas (não particionados)
- **Contexto:** registar uma aeronave precisa do modelo (alcance, fabricante). Se os modelos estivessem particionados,
  cada registo poderia ter de ir à rede, e a `@ManyToOne` local deixava de ser possível.
- **Decisão:** replicação total dos modelos (poucos registos, muitas leituras, poucas escritas), com o mesmo
  mecanismo do Auth: propagação assíncrona com retry e backoff, **last-writer-wins** (`updatedAt` + `originReplica`)
  e **anti-entropia** no arranque e a cada 60 s. Se um modelo ainda não chegou a uma réplica, ela vai buscá-lo aos
  pares e guarda-o (*read repair*).
- **Revisão replicada:** o `If-Match` da US201 usa a `revision` (igual em todas as réplicas), e não o `@Version` do
  JPA (que é local a cada BD). O `@Version` continua a proteger escritas concorrentes dentro da mesma réplica.
- **Consequência:** o componente mostra as duas estratégias do enunciado — sharding (aeronaves) e replicação
  (modelos) — cada uma onde faz sentido.

## D4. Reencaminhamento P2P e agregação
- **GET de uma aeronave:** shard local → se não existir, pergunta a **todos os pares em paralelo** (threads virtuais)
  pela API interna `GET /internal/aircrafts/{reg}`; responde com o que encontrar. O cabeçalho `X-Served-By` diz que
  réplica tinha o dado.
- **Pesquisas/listas:** resultado local ∪ resultados dos pares, ordenados por matrícula; **a paginação é feita depois
  de agregar** (paginar antes daria páginas erradas).
- **Sem ciclos:** os pares respondem pela API `/internal/**`, que devolve só dados locais e nunca reencaminha. Assim
  é impossível r1 → r2 → r1, sem precisar de cabeçalhos de contagem de saltos.
- **Escritas que chegam à réplica errada:** a alteração de estado (US105) é reencaminhada para a réplica dona
  (`PATCH /internal/aircrafts/{reg}/status`). Se a dona a recusar (409 versão desatualizada), o erro chega ao cliente
  tal e qual. O cliente não precisa de saber onde está cada aeronave.

## D5. Disponibilidade primeiro (AP) e respostas parciais
- Cada pedido a um par tem prazo (ligação 1 s + leitura 2 s). Quem não responder fica em `X-Unavailable-Replicas`
  e a resposta leva `X-Partial-Result: true` — **responde-se com o que há em vez de falhar**.
- Um 404 com pares em baixo diz-o na mensagem e em `partial`/`unavailableReplicas` (a aeronave pode estar no shard
  que não respondeu).
- **Registo com um par em baixo:** a unicidade da matrícula é verificada nos pares antes de criar. Se algum par não
  responder, a aeronave é criada na mesma (AP) e a resposta traz `X-Uniqueness-Check: partial`. Se mais tarde
  existir a mesma matrícula em dois shards, todas as réplicas escolhem a mesma: a mais antiga (`createdAt`, desempate
  por réplica). **Trade-off assumido e documentado**: a alternativa (recusar com 503) seria escolher consistência
  em vez de disponibilidade para as escritas.

## D6. Tolerância a falhas
| Mecanismo | Onde | Efeito |
|-----------|------|--------|
| Timeouts curtos | `HttpClients` (1 s ligação, 2–3 s leitura) | um par lento não prende a réplica |
| Circuit breaker por destino | `CircuitBreaker` (3 falhas → aberto 15 s → meio-aberto) | não se espera pelo timeout de quem está em baixo; deixa recuperar |
| Retry com backoff exponencial | propagação de modelos (0,5 s, 1 s) | falhas transitórias resolvem-se sozinhas |
| Anti-entropia | modelos, a cada 60 s e no arranque | convergência depois de partições/falhas |
| Failover + round robin | chamadas a Routes e Flight Ops | qualquer réplica viva serve; carga distribuída |
| BD a falhar depressa | Hikari `connection-timeout=2s` → 503 + health DOWN | o cliente tenta outra réplica |
| Degradação graciosa | dependência toda em baixo → 503 com mensagem clara | nunca um 500 sem explicação |

## D7. Relatórios por composição via API
- **US203 (rotas compatíveis):** o Aircraft obtém a aeronave (local ou par), lê o alcance do modelo e os lugares da
  instância e pede ao Routes `GET /api/routes/compatible?range=&capacity=`.
- **US204 (top 5 modelos) e US206 (horas operacionais):** o Aircraft pede ao Flight Ops
  `GET /api/scheduled-flights/stats/by-aircraft` (voos e minutos por matrícula) e junta com a frota (todos os shards).
- **Alternativa:** manter uma cópia local dos voos atualizada por eventos — mais natural no Assignment 2 (mensagens).
- Contratos em [`docs/Contratos-API.md`](../../docs/Contratos-API.md).

## D8. Segurança
- **Utilizadores:** JWT emitido pelo Auth, validado localmente (HS256, emissor, validade); o papel vem do claim
  `role`. RBAC por URL num único sítio (`SecurityConfig`), com os papéis do PSOFT.
- **Serviços (pares e outros componentes):** papel `SERVICE`, obtido por **mTLS** (certificado de cliente com
  CN `aisafe-*`, assinado pela CA do projeto — decisão do grupo de 2026-10-06) ou, em desenvolvimento sem TLS, pela
  chave `X-Service-Key` (comparação em tempo constante). Com `REQUIRE_CLIENT_CERT=true` só o certificado é aceite.
- **Encriptação em trânsito:** HTTPS com TLS 1.3 (scripts com `-Tls`); `client-auth=want` para que os utilizadores
  entrem só com JWT e os serviços apresentem certificado.
- **Auditoria:** uma linha por pedido (quem, papel, método, recurso, resultado, duração, réplica) em
  `logs/audit-<réplica>.log`, com o `X-Request-Id`, que é propagado aos pares: o mesmo pedido pode ser seguido em
  todas as réplicas por onde passou.
- **Segredos** (JWT, BD, keystores) só por variáveis de ambiente (`infra/.env`, fora do Git).

## D9. Pequenas correções face ao monólito
- US102/US104/US105 aceitam também ATCC (o enunciado diz ATCC; o monólito só deixava BACKOFFICE).
- US204 aceita Backoffice e ATCC (o enunciado diz Backoffice; o monólito só ATCC).
- Matrícula normalizada para maiúsculas; capacidade máxima realista (≤ 1000 lugares).
- US203 deixa de carregar todas as rotas para memória sem limite: o Routes devolve só as compatíveis.
