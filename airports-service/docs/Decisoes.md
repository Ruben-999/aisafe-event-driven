# Airports — decisões de desenho

Formato ADR simplificado. As decisões transversais (resiliência, segurança, AP) são as mesmas do Aircraft —
ver [`../../aircraft-service/docs/Decisoes.md`](../../aircraft-service/docs/Decisoes.md) (D4–D6, D8) — e aqui
ficam só as específicas do Airports.

## D1. Bounded context Airports
- **Contexto:** no monólito, o pacote `airports` tinha o agregado `Airport` com pistas, certificações de modelos,
  instalações, fotos, horário e contactos, e a estatística US210 fazia JOIN com a tabela de rotas.
- **Decisão:** o componente fica com o agregado `Airport` completo; tudo o que está dentro dele são value objects
  (coleções de elementos), alterados só através do `Airport`, que garante as invariantes: pelo menos uma pista,
  certificações e instalações sem repetição, transições de estado válidas.
- **Caminho uniformizado:** `/airports` (monólito) passa a `/api/airports`, como os restantes componentes.

## D2. Aeroportos particionados pelo código IATA
- Cada aeroporto vive na réplica que o registou (`homeReplica`); a identidade e chave de partição é o `IataCode`
  (natural, igual em todas as réplicas e em todos os componentes que referem aeroportos: Routes e Flight Ops).
- GET → shard local; senão, todos os pares em paralelo (`X-Served-By`). Pesquisas e agrupamentos → local ∪ pares.
- Registo → unicidade do IATA verificada nos pares; com um par em baixo cria na mesma e assinala
  (`X-Uniqueness-Check: partial`). Duplicado eventual → todas as réplicas escolhem o mais antigo.

## D3. Escritas como comandos executados na réplica dona (padrão Command)
- **Contexto:** o Airports tem cinco tipos de alteração (estado, certificação, instalação, foto, horário/contactos).
  Fazer um endpoint interno para cada um duplicaria código.
- **Decisão:** cada alteração é um `AirportCommand` (dados + `validate()` + `applyTo(Airport)`). Se o aeroporto não
  estiver no shard local, o mesmo comando é enviado aos pares por `POST /internal/airports/{iata}/commands`; só a
  dona o aplica (as outras respondem 404). Recusas da dona (409 transição inválida, duplicado) chegam ao cliente.
- **Consequências:** um só caminho de reencaminhamento, fácil de testar; o comando é validado na réplica de
  entrada (400 antes de qualquer pedido na rede).

## D4. Certificação validada no componente Aircraft
- **Contexto:** o monólito não validava se o modelo a certificar existia (`AddCertificationUseCaseImpl`).
- **Decisão:** antes de certificar, o Airports chama `GET /api/aircraft-models/{modelName}` no Aircraft (round robin
  entre réplicas, failover, circuit breaker) e confirma que existe e é do fabricante indicado. Não existe → 422;
  fabricante diferente → 422.
- **Aircraft todo em baixo → 503** (e não "certificar sem validar"): a certificação é uma operação administrativa
  rara e diz que um modelo pode operar num aeroporto — aqui preferimos correção a disponibilidade. Trade-off
  documentado; as leituras continuam disponíveis.
- A certificação guarda só a identidade do modelo (fabricante + nome), não uma cópia: o modelo pertence ao Aircraft.

## D5. US210 por composição via API
- O Routes devolve as contagens já agregadas (`GET /api/routes/stats/by-airport` → `[{iataCode, routeCount}]`,
  origem + destino) e o Airports junta-as com os aeroportos de todos os shards (os sem rotas aparecem com 0).
- Routes em baixo → 503 com mensagem clara (o ranking sem contagens não teria significado).

## D6. Validações acrescentadas ao monólito
- Fuso horário validado (`ZoneId`), coordenadas dentro dos limites, IATA aceite em minúsculas (normalizado).
- Tipos de instalação/contacto normalizados para maiúsculas (evita `gate` e `GATE` como duplicados diferentes).
- Certificação aceite também a ATCC (o enunciado do PSOFT diz "Backoffice Operator or ATCC").

---

# A2 — arquitetura assíncrona (CQRS + eventos)

> As decisões D1–D6 acima são do A1 (síncrono). As seguintes substituem as partes de comunicação e de dados; o domínio
> (agregado `Airport`, value objects, regras) mantém-se.

## A2-D1. CQRS com escrita na dona e leitura em todas as instâncias
- **Escrita:** o pedido chega a qualquer instância, que envia o comando `airports.airport.register` ou
  `airports.airport.change` para a dona do código IATA (`hash mod 2`, fila `airports.commands.<n>`). A dona grava o
  aeroporto e o evento na outbox na mesma transação. A unicidade do IATA é uma verificação local e exata.
- **Leitura:** projeção `airport_view` no MongoDB, alimentada por `airports.airport.*` de todas as instâncias. Acaba o
  *fan-out* e as respostas parciais do A1: qualquer instância tem a vista completa (com um pequeno atraso).
- **Dona em baixo:** `202` + estado do comando; o comando fica na fila durável e é aplicado quando ela voltar.

## A2-D2. Todas as alterações num só comando (`AirportCommand`)
- Mantém-se o padrão Command do A1 (D3): estado, certificação, instalação, foto e detalhes viajam no mesmo comando
  `airports.airport.change`, com `validate()` na instância de entrada (400 antes do broker) e `applyTo()` na dona.
- Um só evento `airports.airport.updated` com o estado completo + `change`, em vez de um evento por tipo: os
  consumidores (Routes, Flight Ops) fazem *upsert* do estado inteiro, por isso não precisam de saber o que mudou.
- O comando de registo leva pistas/instalações/fotos como registos simples (`AirportView.RunwayView`, ...) e não como
  objetos de domínio: os value objects validam no construtor e não são feitos para serialização.

## A2-D3. Certificação com a cópia local dos modelos (substitui D4)
- O Airports consome `aircraft.model.*` e guarda nome + fabricante em `aircraft_model_ref` (PostgreSQL, lado de
  escrita, porque serve para validar um comando).
- **Trade-off invertido em relação ao A1:** no A1, com o Aircraft em baixo a certificação dava 503 (CP). Agora valida
  sempre com a cópia local (AP): o risco é um modelo acabado de registar ainda não ter chegado (→ 422, repetir). Um
  modelo nunca é apagado no Aircraft, por isso a cópia só pode estar atrasada, nunca errada.

## A2-D4. US210 com a projeção local das rotas (substitui D5)
- `routes.route.*` → `route_ref` (MongoDB, lado de leitura): só id, origem, destino, estado e versão. A contagem
  (origem + destino, todas as rotas, a mesma regra do A1) é feita na leitura.
- Com o Routes em baixo o relatório continua a responder com os dados que já chegaram (no A1 dava 503).

## A2-D5. Dados iniciais pela dona
- Cada instância semeia só os aeroportos de que é dona e publica `airports.airport.registered`; o `deploy.ps1` faz o
  *replay* da outbox para os consumidores que arrancaram depois (Desenho §5.5).
