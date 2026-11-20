# Pactos (contratos de eventos)

Ficheiros Pact (*message pacts*, especificação V3) dos eventos de [`docs/Eventos.md`](../../docs/Eventos.md): o
**consumidor** declara os campos de que precisa de cada evento e o **produtor** verifica que o payload que publica os
tem. Assim um produtor não pode mudar um evento e partir quem o consome sem que um teste falhe — e sem arrancar o
sistema (Desenho §8, §10). Não há Pact Broker: os ficheiros vivem aqui, no repositório.

## Pactos atuais

| Ficheiro | Consumidor → Produtor | Mensagens | Para quê (cópia local, Desenho §6.4) | Verificado pelo produtor |
|---|---|---|---|---|
| `routes-service-airports-service.json` | Routes → Airports | `an airport registered event`, `an airport closed event` | US110: existe, OPERATIONAL, coordenadas · US209/US216: catálogo | ✅ `AirportsProviderPactTest` |
| `airports-service-routes-service.json` | Airports → Routes | `a route created event` | US210: nº de rotas por aeroporto | ✅ `RoutesProviderPactTest` |
| `airports-service-aircraft-service.json` | Airports → Aircraft | `an aircraft model registered event` | US106a: o modelo existe e é desse fabricante | ⏳ falta o teste produtor no Aircraft |
| `routes-service-flight-operations-service.json` | Routes → Flight Ops | `a flight scheduled event` | US214: popularidade (voos por rota) | ⏳ falta o teste produtor no Flight Ops |

Os pactos ⏳ já foram verificados à mão contra os exemplos de `contracts/examples/` e contra o código dos produtores
(`AircraftModelState`, payload de `flightops.flight.*`); falta o teste automático do lado do produtor, que é do serviço
respetivo (ver «Como acrescentar um produtor»).

## Como funcionam os testes

- **Consumidor** (`<serviço>/src/test/.../contract/*ConsumerPactTest`): declara a mensagem com `MessagePactBuilder`
  (tipos e formatos, não valores fixos: `uuid`, `stringMatcher("[A-Z]{3}")`, `decimalType`, ...) e entrega-a ao
  **projetor real** do consumidor, verificando o que ele grava. O contrato descreve exatamente o que o código lê.
  Ao passar, escreve o pacto nesta pasta (`pact.rootDir`).
- **Produtor** (`*ProviderPactTest`, `@Provider` + `@PactFolder("../contracts/pacts")`): para cada mensagem de cada
  pacto em que é produtor, um método `@PactVerifyProvider("<descrição>")` constrói o payload com o **mesmo código** que a
  dona usa antes de gravar na outbox (`AirportEventPayload.of`, `RouteEventPayload.of`) a partir de um agregado real.
  O Pact compara-o com o pacto. `@IgnoreNoPactsToVerify`: sem pactos para esse produtor, não falha.
- Campos a mais no payload são permitidos (*tolerant reader*, `docs/Eventos.md`); campos em falta ou com outro tipo
  fazem o teste do produtor falhar.

```powershell
.\mvnw.cmd -pl airports-service,routes-service test '-Dtest=*PactTest' '-Dsurefire.failIfNoSpecifiedTests=false'
```
(Os testes Pact também correm no `.\mvnw.cmd verify` normal.)

## Como acrescentar um produtor (ex. Aircraft para `airports-service-aircraft-service.json`)
1. Dependência de teste `au.com.dius.pact.provider:junit5` (versão em `airports-service/pom.xml`).
2. Uma classe como `AirportsProviderPactTest` com `@Provider("aircraft-service")` e um método
   `@PactVerifyProvider("an aircraft model registered event")` que devolve
   `new MessageAndMetadata(json.writeValueAsBytes(AircraftModelState.of(modelo)), Map.of("eventType", "aircraft.model.registered"))`.
3. O nome do produtor tem de ser igual ao do pacto (`aircraft-service`, `flight-operations-service`).
