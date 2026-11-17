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
