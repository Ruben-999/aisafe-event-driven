# Auth — AISafe A2 (replicação assíncrona por eventos AMQP)

Utilizadores, login e emissão de JWT (HS256, validado localmente pelos restantes 5 componentes). No A2, a replicação
entre `auth-r1` e `auth-r2` deixou de usar chamadas REST `/internal/users` + anti-entropia periódica do A1 e passou a
funcionar **exclusivamente por eventos AMQP** (`auth.user.changed`) sobre o cluster RabbitMQ.

Desenho geral: [`../docs/Desenho-Arquitetura.md`](../docs/Desenho-Arquitetura.md) (§4.1, §6.7) · eventos:
[`../docs/Eventos.md`](../docs/Eventos.md) · decisões: [`docs/Decisoes.md`](docs/Decisoes.md).

## Como funciona

```
 cliente ──HTTP──► auth-r1 ou auth-r2
                     │ POST /api/v1/auth/users  ou  PATCH /api/v1/auth/users/{u}/status
                     │ transação única: system_users + aisafe_outbox (PostgreSQL local)
                     ▼
                OutboxRelay ──► aisafe.events (routing key: auth.user.changed)
                                   │ (fila durável quorum por instância: auth-r1.events, auth-r2.events)
                                   ▼
                     UserReplicaEventHandler (Inbox idempotente + Last-Writer-Wins)
                                   │ se updatedAt mais recente (desempate por originInstance)
                                   ▼
                          PostgreSQL da outra instância
```

- **Sem CQRS:** o Auth não gere recursos de domínio do enunciado e tem um volume residual de escritas face às leituras
  (logins); mantém apenas PostgreSQL por instância (`pg-auth-r1` / `pg-auth-r2`), sem MongoDB nem Redis.
- **Replicação total com AP + LWW:** qualquer instância aceita criações/alterações de utilizadores e serve logins
  localmente. Conflitos concorrentes resolvem-se por `updatedAt` (truncado a microssegundos) com desempate
  determinístico por `originInstance`.
- **Recuperação de instâncias atrasadas / BD reconstruída:** a outbox preserva o histórico de eventos;
  `POST /api/v1/admin/events/replay` (papel `ADMIN`, executado automaticamente por `scripts/deploy.ps1`) republica os
  eventos `auth.user.changed` para que uma réplica que arrancou tarde ou perdeu a BD convirja.

## Arquitetura interna (DDD)
```
pt.isep.sidis.aisafe.auth
├── domain/          SystemUser (aggregate root + regra LWW), Username (VO, id), Role, SystemUserRepository, exceções
├── application/     LoginService, UserManagementService, UserEventPublisher, OutboxUserEventPublisher,
│                    UserEventPayload, UserReplicaEventHandler
├── api/             AuthController, UserController, DTOs, GlobalExceptionHandler
├── infrastructure/  security (JwtTokenProvider, JwtAuthenticationFilter, SecurityConfig), audit (AuditFilter,
│                    RequestIdFilter, AuditPrincipalCapture), AppConfig
└── bootstrap/       UserBootstrapper (5 utilizadores iniciais com updatedAt=EPOCH e origem "bootstrap")
```

## API (`/api/v1`)
| Método | Path | Acesso | Descrição |
|---|---|---|---|
| `POST` | `/api/v1/auth/login` | público | `{username, password}` → `{token, tokenType, username, role, expiresAt}` |
| `POST` | `/api/v1/auth/users` | `ADMIN` | cria utilizador `{username, password, role}` → `201` (`409` se já existe) e publica `auth.user.changed` |
| `GET` | `/api/v1/auth/users` | `ADMIN` | lista utilizadores locais |
| `GET` | `/api/v1/auth/users/{username}` | `ADMIN` | detalhe (`404` se não existe) |
| `PATCH` | `/api/v1/auth/users/{username}/status` | `ADMIN` | `{enabled: true\|false}` — desativado não faz login; publica `auth.user.changed` |
| `POST` | `/api/v1/admin/events/replay` | `ADMIN` | republica a outbox desta instância (`aisafe-messaging`) |
| `GET` | `/actuator/health`, `/actuator/info`, `/actuator/prometheus` | público | saúde da réplica/BD/broker e métricas |
| — | `/swagger-ui.html`, `/v3/api-docs` | público | OpenAPI |

Utilizadores iniciais (iguais em `auth-r1` e `auth-r2`): `admin/admin123` (`ADMIN`), `atcc/atcc123` (`ATCC`),
`backoffice/bo123` (`BACKOFFICE_OPERATOR`), `supervisor/sup123` (`MAINTENANCE_SUPERVISOR`),
`technician/tech123` (`MAINTENANCE_TECHNICIAN`).

## Correr (2 instâncias)
```powershell
cd infra; docker compose --profile infra --profile auth up -d; cd ..
.\scripts\run.ps1 -Service auth -Replica 1    # http://localhost:8011 (pg-auth-r1 :5411)
.\scripts\run.ps1 -Service auth -Replica 2    # http://localhost:8012 (pg-auth-r2 :5412)
```

| Instância | Porta HTTP | PostgreSQL (host) | Fila de eventos |
|---|---|---|---|
| `auth-r1` | `8011` | `5411` (`a2-pg-auth-r1`) | `auth-r1.events` |
| `auth-r2` | `8012` | `5412` (`a2-pg-auth-r2`) | `auth-r2.events` |

## Testes
- **Unitários e API (H2, sem Docker):** domínio (`Username`, `SystemUser`/LWW), `JwtTokenProvider`,
  `UserManagementServiceTest`, `UserReplicaEventHandlerTest` (LWW, desempate por instância, eventos antigos ignorados) e
  `AuthApiIntegrationTest` (login, RBAC, outbox transacional e consumo idempotente com LWW).
- **Integração com broker e BD reais (Testcontainers):** `AuthReplicationIntegrationTest` (publicação `auth.user.changed`
  via `OutboxRelay` no RabbitMQ e consumo de eventos remotos a partir de `aisafe.events`).

```powershell
.\mvnw.cmd -pl auth-service -am verify
```
