# Routes — decisões de desenho

Formato ADR simplificado (contexto, decisão, alternativas, consequências). As decisões transversais — resiliência
(timeouts, circuit breaker, failover), segurança (JWT, mTLS, auditoria) e AP com respostas parciais — são as mesmas
do Aircraft/Airports: ver [`../../aircraft-service/docs/Decisoes.md`](../../aircraft-service/docs/Decisoes.md)
(D4–D6, D8). Aqui ficam as específicas do Routes.

## D1. Bounded context Routes
- **Contexto:** no monólito, o pacote `flightroutes` tinha `FlightRoute` (com `@ManyToOne Airport` para origem e
  destino) e também `ScheduledFlight`; várias queries faziam JOIN com aeroportos e voos.
- **Decisão:** o componente fica com o agregado `FlightRoute` e o seu histórico (US110–US114, US209, US214–US216).
  Os voos agendados vão para o Flight Ops; os aeroportos são do Airports.
- **Referência por identidade:** a rota guarda só os códigos IATA (`originIata`, `destinationIata`) — deixa de haver
  `@ManyToOne` entre componentes, que exigiria uma BD partilhada.

## D2. Rotas particionadas por réplica (sharding), identidade UUID
- Cada rota vive só na réplica que a criou (`homeReplica`). A identidade e chave de partição é o `RouteId` (UUID
  gerado na réplica): não colide entre réplicas, ao contrário do `IDENTITY` da BD.
- GET por id e histórico → shard local; senão, todos os pares em paralelo (`X-Served-By`). Pesquisas, rede e
  estatísticas → local ∪ pares, com `X-Partial-Result` se algum par não responder.
- Alterações (US112) → executadas na réplica dona; noutra réplica são reencaminhadas (`PATCH /internal/routes/{id}`)
  e as recusas da dona (400/409) chegam ao cliente tal e qual.
- Contraste para a defesa: o Auth e os modelos do Aircraft são **replicados**; aeronaves, aeroportos e rotas são
  **particionados** — cada estratégia onde faz sentido.

## D3. Distância guardada na criação (snapshot)
- **Contexto:** a distância vem das coordenadas dos aeroportos, que pertencem ao Airports.
- **Decisão:** calcular uma vez, na criação (Haversine, como no monólito), com as coordenadas pedidas ao Airports, e
  guardar o valor na rota. Consultas, US215 e US216 não precisam do Airports.
- **Consequência:** se as coordenadas de um aeroporto mudassem, as rotas antigas mantinham a distância antiga —
  aceitável (coordenadas de aeroportos praticamente não mudam).

## D4. Criar rota exige o Airports (503) — consultas não
- **US110:** os dois aeroportos têm de existir (senão 422) e estar `OPERATIONAL` (422; regra do PSOFT "both airports
  must exist and be operational"). Sem o Airports não há coordenadas → **503**, a rota não é criada.
- **US209 / US216:** validam o aeroporto no Airports (404 se não existir), mas se o Airports estiver todo em baixo
  **respondem na mesma** com os dados das rotas — são leituras e preferimos disponibilidade (AP).
- **US214 por popularidade:** precisa do nº de voos do Flight Ops → Flight Ops em baixo dá **503** claro (um ranking
  sem contagens seria enganador, como na US210 do Airports). Ordenar por distância não depende do Flight Ops.

## D5. Unicidade origem-destino entre shards (AP)
- Não pode haver duas rotas com a mesma origem e destino (regra do monólito). É verificado no shard local
  (restrição única na BD) e nos pares antes de criar.
- Se um par não responder, a rota é criada na mesma e a resposta traz `X-Uniqueness-Check: partial`. Se mais tarde
  existir o mesmo par em dois shards, todas as réplicas mostram a mais antiga (`createdAt`, desempate pela réplica).
  Mesmo trade-off do Aircraft/Airports; a alternativa (503) escolheria consistência em vez de disponibilidade.

## D6. Rede de rotas = junção dos shards (US214–US216) e padrão Strategy
- No monólito eram queries numa só BD; agora a "rede" é o resultado agregado das rotas ativas de todas as réplicas.
- US216 (`MinStopsRouteSearch`, BFS) corre sobre essa rede: um itinerário pode ter pernas guardadas em réplicas
  diferentes (ex.: LIS→MAD na r1 + MAD→JFK na r2) — verificado no teste com duas réplicas.
- Mantém-se o padrão **Strategy** do monólito: `RouteSortStrategy` (popularity, distance) e `RouteSearchStrategy`.

## D7. Contratos para outros componentes
- `GET /api/routes/compatible` (Aircraft, US203) e `GET /api/routes/stats/by-airport` (Airports, US210) — os JOINs do
  monólito passaram a composição via API. Ver [`../../docs/Contratos-API.md`](../../docs/Contratos-API.md) §3.
- `GET /api/routes/{id}` serve também o Flight Ops (US212): requisitos, duração e aeroportos da rota.

## D8. Histórico como parte do agregado (US111)
- Cada alteração acrescenta uma entrada imutável (`RouteHistory`) com a data, a descrição e, só para os atributos que
  mudaram, o valor anterior e o novo (como na última versão do monólito). O histórico vive na réplica dona e é
  servido por reencaminhamento como qualquer GET.
- Mudar para o estado atual (ex.: desativar uma rota inativa) é um conflito (409), não uma alteração vazia.
