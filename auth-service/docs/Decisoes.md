# Auth — decisões de desenho

Cada decisão tem o contexto, a opção tomada, as alternativas e as consequências (formato ADR simplificado).

## D1. Componente próprio para autenticação
- **Contexto:** os utilizadores e o login não pertencem a nenhum dos 5 domínios de negócio (aeronaves,
  aeroportos, rotas, manutenção, voos).
- **Decisão:** componente Auth separado (bounded context de identidade).
- **Alternativa:** alojar o login num dos componentes de domínio → misturaria responsabilidades e esse
  componente passaria a ser crítico para todos.
- **Consequência:** mais um processo a replicar, mas fronteiras mais claras.

## D2. JWT com o papel no token, validado localmente
- **Contexto:** no monólito o filtro JWT carregava o utilizador da BD em cada pedido. Distribuído, os outros
  componentes não têm a BD de utilizadores, e chamar o Auth em cada pedido faria dele um **SPOF** e um
  estrangulamento.
- **Decisão:** o token leva `sub` (username) e `role`; é assinado com HS256 e um segredo partilhado
  (`JWT_SECRET`). Cada componente valida assinatura, emissor (`iss=aisafe-auth`) e validade, e constrói as
  autoridades a partir dos claims (`JwtAuthenticationFilter`, copiável para os outros componentes).
- **Alternativas:** *token introspection* (chamar o Auth em cada pedido) → SPOF e latência; RS256 com chave
  pública → melhor (os outros componentes não poderiam emitir tokens), fica como melhoria possível.
- **Consequências:** se o Auth estiver todo em baixo, quem já tem token continua a trabalhar; só novos logins
  falham. Desvantagem: um utilizador desativado mantém o token válido até expirar → validade curta (1h).

## D3. Identidade = username (chave natural)
- **Contexto:** o monólito usava `IDENTITY` (Long gerado pela BD). Com várias réplicas, cada BD geraria os
  seus próprios IDs → o mesmo número em réplicas diferentes seria de utilizadores diferentes.
- **Decisão:** o `username` (VO `Username`, normalizado em minúsculas, 3–30 caracteres) é a chave primária.
- **Consequência:** o mesmo utilizador tem a mesma identidade em todas as réplicas; os utilizadores do
  bootstrap são criados de forma idêntica em cada uma, sem conflitos.

## D4. Replicação total dos utilizadores (não sharding)
- **Contexto:** nos componentes de domínio os dados vão ser particionados com reencaminhamento de GETs
  entre pares. No Auth, o login tem de funcionar **em qualquer réplica** e a leitura de credenciais tem de ser
  local e rápida.
- **Decisão:** todas as réplicas guardam todos os utilizadores. Poucos dados, muito mais leituras (login) do
  que escritas (gestão de utilizadores) → a replicação total é barata.
- **Consequência:** qualquer réplica sozinha consegue servir todos os logins → sem SPOF.

## D5. Propagação assíncrona + last-writer-wins + anti-entropia (consistência eventual, AP)
- **Propagação:** após uma escrita local, a réplica responde ao cliente e **depois** envia o novo estado a
  cada par (`PUT /internal/users/{username}`), com retry e backoff exponencial (3 tentativas: 0,5 s, 1 s).
  Prioriza a **disponibilidade**: a escrita não falha só porque um par está em baixo.
- **Conflitos — last-writer-wins (LWW):** cada estado tem `updatedAt` e `originReplica`. Um estado recebido
  só substitui o local se for mais recente; em empate, ganha o maior `originReplica`, para que todas as
  réplicas decidam o mesmo. Os instantes são truncados a microssegundos (a precisão do PostgreSQL).
- **Anti-entropia:** no arranque e a cada `SYNC_INTERVAL` (60 s), a réplica pede `GET /internal/users` a
  cada par e aplica o LWW a tudo → recupera escritas que perdeu enquanto esteve em baixo ou cujas
  propagações falharam. É isto que **garante a convergência**.
- **Trade-offs (CAP):** entre uma escrita e a propagação, as réplicas podem divergir (ex.: um utilizador
  acabado de desativar ainda consegue fazer login na outra réplica durante alguns milissegundos, ou até à
  próxima anti-entropia se o par estava inacessível). Aceite para este domínio.
- **Limitação conhecida do LWW:** depende dos relógios das máquinas. Com as réplicas na mesma máquina, ou
  com NTP, é aceitável; relógios muito desalinhados poderiam fazer ganhar a escrita "errada". Alternativas
  mais robustas: relógios vetoriais / lógicos (Lamport).
- **Bootstrap:** os utilizadores iniciais têm `updatedAt = EPOCH` e origem `bootstrap`, por isso qualquer
  alteração real ganha-lhes sempre.

## D6. HTTPS e mTLS entre réplicas (atualizada 2026-10-14)
- **Contexto:** a primeira versão usava uma chave partilhada (`X-Service-Key`) em HTTP. O professor sublinhou que a
  segurança é fundamental e que a escolha tem de ser justificada; o grupo decidiu (2026-10-06) **mTLS** em todos
  os componentes.
- **Decisão:**
  - **HTTPS com TLS 1.3** em cada réplica (`server.ssl.*`), com o certificado da réplica (`auth-rN.p12`,
    `CN=aisafe-auth-rN`) assinado pela CA própria do projeto (`infra/mtls`).
  - **Entre réplicas, certificado de cliente obrigatório** (`REQUIRE_CLIENT_CERT=true`): o `ServiceAuthenticationFilter`
    só dá o papel `SERVICE` se o TLS validou o certificado contra a truststore (só a CA do projeto) e o CN começa por
    `aisafe-`. A chave de serviço deixa de ser aceite — fica apenas para desenvolvimento sem TLS.
  - O cliente das réplicas (`PeerClient` → `HttpClients`) apresenta o seu certificado e só confia em servidores
    assinados pela CA do projeto (autenticação **dos dois lados**).
  - `client-auth=want` (e não `need`): a mesma porta serve utilizadores (browser/Postman) que não têm certificado
    e entram com HTTPS + JWT; `/internal/**` continua fechado porque exige o papel SERVICE. Um JWT de utilizador,
    mesmo ADMIN, não dá acesso à API interna (403).
- **Porquê mTLS e não só a chave:** não há um segredo único que, copiado, permita fazer-se passar por qualquer
  serviço; cada réplica tem a sua identidade (aparece na auditoria); a mesma ligação encripta e autentica.
- **Custos:** gerir certificados (script `gerar-certificados`, validade de 1 ano) e o handshake TLS em cada ligação
  (latência pequena, ligações reutilizadas pelo `HttpClient`).
- Implementação igual à do Aircraft/Airports (classes portadas do Tomás), para o sistema ser uniforme.

## D9. Auditoria e identificador de pedido (2026-10-14)
- **Contexto:** o enunciado pede "access control and audit logging"; no Auth é onde a auditoria mais importa
  (tentativas de login, gestão de utilizadores).
- **Decisão:** uma linha por pedido em `logs/audit-<réplica>.log` (quem e com que papel, método, recurso, código
  HTTP, duração), incluindo **logins falhados (401)** e pedidos recusados (403). O `X-Request-Id` é reutilizado ou
  criado e propagado aos pares — também na replicação assíncrona (`MdcTaskDecorator`) — por isso criar um
  utilizador na r1 aparece com o mesmo id na auditoria da r1 (`admin[ADMIN]`) e da r2 (`aisafe-auth-r1[SERVICE]`).
- As passwords nunca são registadas (só método e recurso).

## D7. Uma BD PostgreSQL por réplica
- **Decisão:** `pg-auth-r1` e `pg-auth-r2` em contentores separados (`infra/docker-compose.yml`).
- **Porquê:** um servidor de BD partilhado pelas réplicas seria um SPOF e violaria o *database-per-service*.
- **Falhar depressa:** `hikari.connection-timeout=2s`. Se a BD de uma réplica cai, essa réplica responde
  **503** em ~2 s e o `/actuator/health` passa a `DOWN` → um cliente (ou outro componente) sabe que deve
  tentar outra réplica. Sem isto, os pedidos ficavam pendurados 30 s.

## D8. Lista estática de pares (A1 — substituída no A2)
- **Decisão (A1):** cada réplica conhece os pares pela variável `PEERS`.
- **Evolução no A2:** removida com a introdução do RabbitMQ — as réplicas já não se conhecem diretamente.

---

## Decisões específicas do Assignment 2

### A2-D1. Substituição da propagação HTTP + anti-entropia por eventos AMQP (`auth.user.changed`)
- **Contexto:** no A1, `UserReplicationService` propagava alterações por REST (`PUT /internal/users/{u}`) com mTLS e
  executava anti-entropia periódica (`GET /internal/users`). No A2, toda a comunicação entre serviços/instâncias é
  **exclusivamente assíncrona via AMQP**.
- **Decisão:**
  - `UserManagementService` grava o utilizador e o evento `auth.user.changed` na `aisafe_outbox` **na mesma transação**
    (`OutboxUserEventPublisher`), garantindo entrega *at-least-once*.
  - Cada instância consome `auth.user.changed` na sua fila durável quorum (`auth-r1.events`, `auth-r2.events`) através
    de `UserReplicaEventHandler`, com `Inbox` (efeito *exactly-once* por `eventId`) e resolução de conflitos **LWW**
    (`updatedAt`, desempate lexicográfico por `originInstance`).
  - Se uma instância estiver desligada, as mensagens acumulam-se na sua fila durável no cluster RabbitMQ; se arrancar
    com a BD vazia (ou antes de a fila existir), `POST /api/v1/admin/events/replay` republica a outbox da outra instância
    e o estado converge.
- **Alternativas:** manter `PeerClient` apenas no Auth (viola a regra "entre serviços só AMQP" e exige gerir topologia
  estática de pares); encaminhar comandos de escrita para uma dona única como nos serviços CQRS (desnecessário porque o
  Auth já suporta multi-escritor com LWW e beneficia de disponibilidade total mesmo com uma réplica parada).
- **Consequência:** desacoplamento total entre réplicas, fila durável substitui o retry/anti-entropia manual e mantém-se
  o modelo **AP + consistência eventual com LWW**.

### A2-D2. Sem CQRS (nem MongoDB/Redis) no `auth-service`
- **Contexto:** o enunciado pede CQRS para os recursos centrais de domínio (*aircraft & maintenance*, *airports & routes*,
  *flight operations*).
- **Decisão:** o Auth mantém uma única base de dados PostgreSQL por instância (`pg-auth-r1` / `pg-auth-r2`), sem modelo
  de leitura separado em MongoDB nem Redis.
- **Justificação:** os dados do Auth são pequenos e consultados por chave primária (`username` no login); separar um
  MongoDB de leitura para 1 tabela de utilizadores adicionaria complexidade operacional e 4 contentores extra sem ganho
  de escalabilidade nem valor arquitetural.

### A2-D3. Não ignorar eventos com o próprio `originInstance` quando o utilizador está ausente
- **Contexto:** num cenário de *replay* da outbox após perda da BD local de `auth-r1`, `auth-r2` pode republicar eventos
  cujo `originInstance` original foi `auth-r1`.
- **Decisão:** `UserReplicaEventHandler` consulta sempre a BD local; se o utilizador não existir, cria-o; se existir,
  aplica apenas se `existing.isOlderThan(incoming.updatedAt, incoming.originInstance)`.
- **Consequência:** o eco dos próprios eventos em funcionamento normal é inofensivo (ignorado por LWW) e o *replay*
  consegue reconstruir integralmente uma réplica que perdeu dados.
