# Maintenance — decisões de desenho (A2)

| Decisão | Porquê |
|---|---|
| Registo de manutenção com Event Sourcing (event store próprio em PostgreSQL, JdbcTemplate) | Auditoria completa (aviação) e consultas temporais; a Saga é naturalmente uma sequência de eventos |
| Concorrência otimista por `UNIQUE(aggregate_id, version)` | Duas escritas a partir da mesma versão: a segunda falha (409) sem locks |
| Snapshot de 20 em 20 eventos | Reconstruir sem repetir todo o histórico (os registos têm poucos eventos, mas o mecanismo fica demonstrado) |
| Evento no event store = dados do evento; evento de integração = estado completo | O domínio guarda factos; os consumidores só precisam do último estado (idempotência pela versão) |
| Saga por coreografia; *holds* no Aircraft; timeout de 30 s | Sem orquestrador (SPOF); libertar nunca falha → conclusão sem compensação; o timeout evita pedidos pendurados e a Saga converge quando o Aircraft volta |
| Só a dona da matrícula age nos eventos da Saga (+ inbox) | Todas as instâncias recebem os eventos (pub/sub), mas o registo e a aeronave estão na dona |
| Cópias locais `aircraft_ref`/`model_ref` no lado de escrita | Validar a abertura e os templates sem chamar o Aircraft |
| Alertas US222 com cache Redis (30 s) invalidada por eventos | Dependem da hora atual: não podem ser só uma projeção |
| Replay da outbox (`POST /api/v1/admin/events/replay`) | Instâncias que começam a ouvir depois recuperam os eventos (ex. Maintenance arrancado depois do Aircraft) |

---

# Decisões do A1 (histórico)

# Maintenance — decisões de desenho

Decisões próprias do componente Maintenance. As decisões comuns (REST, mTLS, sharding, P2P via `/internal`,
respostas parciais, auditoria) estão em [`docs/Arquitetura.md`](../../docs/Arquitetura.md) e [`docs/DDD.md`](../../docs/DDD.md).

## D1. Bounded context Maintenance
O que é preciso fazer a cada aeronave (templates) e o que lhe foi feito (registos). Do Aircraft só se guardam
**identidades**: a matrícula no registo e os **nomes de modelo** a que um template se aplica. No monólito havia
`@ManyToOne Aircraft` e `@ManyToMany AircraftModel`; agora são referências por identidade validadas por REST
(database-per-service).

## D2. Templates replicados, registos particionados
| | Templates | Registos |
|-|-----------|----------|
| Volume | poucos (dezenas) | cresce sempre |
| Leitura | em cada registo novo e em cada cálculo de alertas | por aeronave, pesquisa, relatórios |
| Estratégia | **replicação total** + last-writer-wins + anti-entropia (igual ao Auth e aos modelos do Aircraft) | **sharding**: fica na réplica que o recebe (`homeReplica`) |

O id do template é derivado do **nome normalizado** (UUID v3 de `"template:" + nome`): o mesmo template criado em
duas réplicas tem o mesmo id, por isso convergem em vez de duplicar. Os templates do bootstrap têm
`updatedAt = EPOCH`, logo qualquer alteração real ganha-lhes.

## D3. Abrir manutenção é uma Saga (US115a)
Antes, o registo e o estado da aeronave estavam na mesma BD. Agora estão em componentes diferentes e não há
transação distribuída (2PC bloquearia com o Aircraft em baixo e criaria um coordenador). Saga orquestrada pelo
Maintenance, com passos locais e compensação:

1. **Validações sem efeitos**: aeronave existe (422), estado AVAILABLE ou UNDER_MAINTENANCE (409), template existe e
   aplica-se ao modelo (422). Aircraft em baixo aqui → 503 e **nada a compensar**.
2. **T1** grava o registo ONGOING (local).
3. **T2** `PATCH /api/aircrafts/{reg}/status UNDER_MAINTENANCE` com a versão lida (optimistic locking). Um 409 de
   versão volta a ler a aeronave e tenta **uma** vez mais. Se já estava UNDER_MAINTENANCE, T2 é dispensado.
4. Falha em T2 → **C1: o registo passa a CANCELLED** com o motivo, e a resposta é 503/409 com `recordId` e
   `compensation`. Não se apaga: fica o rasto da tentativa (auditoria).

Ordem escolhida (registo primeiro, aeronave depois): se T2 falhar, a compensação é local e não pode falhar por
causa da rede. A ordem inversa obrigaria a compensar no Aircraft (outro pedido remoto que também pode falhar).

## D4. Concluir manutenção é uma Saga na réplica dona (US119)
O pedido pode chegar a qualquer réplica; é reencaminhado à dona (comando `COMPLETE` via `/internal`). Exige
`If-Match` com a versão do registo (concorrência otimista, como no monólito).
- **T1** conclui o registo (notas, custo, duração real; por omissão a duração real = prevista).
- **T2** liberta a aeronave (`AVAILABLE`) **só se não houver outra manutenção em curso dessa aeronave em nenhum
  shard** (pergunta aos pares). Se um par não respondeu, **não arrisca**: deixa a aeronave em manutenção e
  devolve `UNCHANGED_PEERS_UNAVAILABLE`. Prefere-se uma aeronave parada a mais tempo a pô-la a voar com uma
  manutenção por acabar (segurança > disponibilidade).
- Falha em T2 → **C1: o registo é reaberto** (ONGOING) e responde 503; o técnico repete mais tarde.

## D5. `modelName` guardado no registo (snapshot)
US220 (custos por modelo) e US221 (turnaround por modelo) eram JOINs com Aircraft. Guardar o modelo na abertura
permite responder **sem chamar o Aircraft** — e a matrícula de uma aeronave não muda de modelo.

## D6. Alertas calculados no pedido (US222)
O monólito tinha um scheduler que gravava alertas. Com N réplicas, cada uma geraria os mesmos alertas (duplicados)
ou seria preciso eleger um líder (complexidade e outro ponto de falha). Em vez disso, os alertas são calculados
quando pedidos: frota do Aircraft × templates aplicáveis × última manutenção concluída (todos os shards). Vencido
se nunca feito, se passaram os dias do intervalo ou se voou as horas do intervalo. Horas de voo vêm do Flight Ops
(`stats/by-aircraft`); se estiver em baixo, avalia só os dias e assinala `flightHoursCheck: UNAVAILABLE`. Aeronaves
INACTIVE não geram alertas.

## D7. Degradação por operação
| Operação | Sem Aircraft | Sem Flight Ops | Sem um par |
|----------|--------------|----------------|------------|
| Abrir registo | 503 (nada gravado) | — | — |
| Concluir | 503 + registo reaberto | — | conclui; aeronave **não** libertada (assinalado) |
| Criar template | 503 (modelos por validar) | — | cria; par converge por anti-entropia |
| US116 por aeronave | responde na mesma (sem validar a matrícula) | — | parcial |
| Pesquisas / relatórios US117, US220, US221 | não precisam | — | parcial (`X-Partial-Result`) |
| Alertas US222 | 503 (sem frota) | só por dias, assinalado | parcial |

## D8. RBAC
Do PSOFT/monólito, corrigindo o papel inexistente `MAINTENANCE_MANAGER` para `MAINTENANCE_SUPERVISOR`:
abrir TECH/SUPERVISOR; concluir TECH; categorizar TECH/SUPERVISOR; em curso e turnaround SUPERVISOR; custos e horas
ATCC; alertas ATCC/SUPERVISOR; consultas TECH/SUPERVISOR/ATCC; templates criar TECH/BO, ler TECH/SUPERVISOR/BO.
