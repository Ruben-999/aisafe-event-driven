# Flight Operations — decisões de desenho

Decisões próprias do componente Flight Operations. As decisões comuns (REST, mTLS, sharding, P2P via `/internal`,
respostas parciais, auditoria) estão em [`docs/Arquitetura.md`](../../docs/Arquitetura.md) e [`docs/DDD.md`](../../docs/DDD.md).

## D1. Bounded context Flight Operations
O voo agendado (`ScheduledFlight`) é a "operação de voo": junta uma aeronave (Aircraft) e uma rota (Routes) numa
data/hora. No monólito estava no mesmo pacote das rotas, com `@ManyToOne FlightRoute`; agora guarda só identidades
(matrícula, `routeId`) e um **snapshot** do que precisa (D2). É o dono dos dados de utilização das aeronaves e das
rotas, por isso expõe-nos aos outros componentes como contratos (D6).

## D2. Snapshot da rota e do modelo
Na criação copiam-se do Routes a origem, o destino e a **duração estimada**, e do Aircraft o **modelo**. Ganha-se:
- horas de voo (US204/US206, US222) e sobreposição calculadas **sem chamar o Routes**;
- um voo já agendado não muda se a rota for alterada depois (o voo foi planeado com aqueles dados).
Custo: se a duração da rota mudar, os voos antigos ficam com a antiga — é o comportamento desejado para um plano.

## D3. Sobreposição por intervalo, não por hora exata
O monólito só recusava outro voo da mesma aeronave à **mesma** data e hora. Com a duração no snapshot, a aeronave
fica ocupada em `[partida, partida + duração)` e recusa-se qualquer intervalo que se cruze (ex.: 08:00–08:55 e 08:30).
Intervalos semiabertos: partir à hora exata em que o voo anterior chega é permitido. Voos cancelados não ocupam.

## D4. Verificar a sobreposição em todos os shards — par em baixo → 503 (decisão do Ruben, 2026-10-14)
Os voos de uma aeronave podem estar em qualquer réplica (fica na que recebeu o pedido). Antes de gravar, pergunta-se a
todos os pares (`GET /internal/scheduled-flights?aircraft=`, em paralelo). Se algum não responder, **o voo não é
criado** e devolve-se 503 com `unavailableReplicas`.
- Porquê não "criar e assinalar" (como a unicidade de rotas no Routes)? Uma rota duplicada é um incómodo; uma
  aeronave em dois voos ao mesmo tempo é um erro operacional grave. Aqui escolhe-se **consistência** (CP nesta
  operação); todas as leituras (US213, por id, estatísticas) continuam **AP** com respostas parciais.
- **Limitação conhecida:** dois pedidos simultâneos para a mesma aeronave em réplicas diferentes podem passar os dois
  na verificação (janela de milissegundos). Evitá-la exigiria um lock distribuído ou um coordenador por aeronave — um
  ponto central (SPOF) contrário às decisões do grupo. Alternativa possível sem coordenador: particionar os voos por
  hash da matrícula (todas as escritas de uma aeronave na mesma réplica), mas uma réplica em baixo impediria agendar
  as suas aeronaves.

## D5. Validações remotas e o que acontece se um componente estiver em baixo
| Verificação | Componente | Falha → |
|-------------|------------|---------|
| aeronave existe / AVAILABLE / lugares / modelo | Aircraft `GET /api/aircrafts/{reg}` | 404 / 409 |
| alcance do modelo | Aircraft `GET /api/aircraft-models/{m}` | 422 |
| rota existe / ACTIVE / requisitos / duração | Routes `GET /api/routes/{id}` | 404 / 409 / 422 |
| aeroportos OPERATIONAL | Airports `GET /api/airports/{iata}` | 409 |
| **modelo certificado** em origem e destino (novo; apontado na análise do monólito) | Airports (`certifiedModels`) | 422 |
Qualquer destes componentes todo em baixo → **503** (sem os dados não se garante a regra). Nada é escrito noutros
componentes, por isso não há compensações (ao contrário das Sagas do Maintenance). O estado da aeronave não muda ao
agendar (como no monólito: o voo é futuro).

## D6. Estatísticas como contratos (substituem JOINs)
`stats/by-aircraft` (`{aircraftRegistration, flights, totalMinutes}`) e `stats/by-route` (`{routeId, flights}`).
Cada réplica agrega o seu shard (`/internal/.../stats/...`) e a que recebe o pedido soma — passam somas, não voos.
Par em baixo → resultado parcial assinalado (`X-Partial-Result`), e quem consome decide (o Routes ordena na mesma;
o Maintenance avalia por horas com o que tem). Cancelados não contam.

## D7. RBAC
Do PSOFT/monólito: criar e consultar voos só ATCC. As estatísticas também para BACKOFFICE e SERVICE (outros
componentes, por mTLS).
