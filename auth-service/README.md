# Componente Auth — AISafe distribuído

Componente 6 de 6 (ver [`../docs/DDD.md`](../docs/DDD.md)). Responsável por **utilizadores, login e emissão de JWT**.
Os restantes componentes **não chamam o Auth em cada pedido**: validam o JWT localmente (segredo partilhado
HS256) e obtêm o papel do utilizador a partir do claim `role`.

- Decisões de desenho: [`docs/Decisoes.md`](docs/Decisoes.md)
- Modelo de domínio: [`docs/Auth-DM.puml`](docs/Auth-DM.puml)
- Diagramas de sequência: [`docs/SD-login.puml`](docs/SD-login.puml),
  [`docs/SD-criar-utilizador.puml`](docs/SD-criar-utilizador.puml),
  [`docs/SD-recuperacao-arranque.puml`](docs/SD-recuperacao-arranque.puml)

## Arquitetura interna (DDD)
```
pt.isep.sidis.aisafe.auth
├── domain/          SystemUser (aggregate root), Username (VO, id), Role, SystemUserRepository, exceções
├── application/     LoginService, UserManagementService, UserReplicationService, ReplicatedUserState
├── api/             AuthController, UserController, InternalReplicationController, DTOs, GlobalExceptionHandler
├── infrastructure/
│   ├── security/    JwtTokenProvider, JwtAuthenticationFilter, ServiceAuthenticationFilter (mTLS), SecurityConfig
│   ├── tls/         HttpClients (SSLContext com o certificado da réplica), TlsClientProperties
│   ├── audit/       AuditFilter, RequestIdFilter, AuditPrincipalCapture, MdcTaskDecorator
│   └── peers/       PeerClient (RestClient para as réplicas pares), ReplicaProperties
└── bootstrap/       UserBootstrapper (utilizadores iniciais, iguais em todas as réplicas)
```

## API
| Método | Path | Acesso | Descrição |
|--------|------|--------|-----------|
| POST | `/api/auth/login` | público | `{username, password}` → `{token, tokenType, username, role, expiresAt}` |
| POST | `/api/auth/users` | ADMIN | cria utilizador `{username, password, role}` → 201 (409 se já existe) |
| GET | `/api/auth/users` | ADMIN | lista utilizadores |
| GET | `/api/auth/users/{username}` | ADMIN | detalhe (404 se não existe) |
| PATCH | `/api/auth/users/{username}/status` | ADMIN | `{enabled: true/false}` — desativado não faz login |
| GET | `/internal/users` | SERVICE (certificado `aisafe-*`) | estado completo (usado pela anti-entropia dos pares) |
| PUT | `/internal/users/{username}` | SERVICE (certificado `aisafe-*`) | recebe o estado de um utilizador vindo de um par |
| GET | `/actuator/health` | público | `UP`/`DOWN` (inclui a BD) |
| — | `/swagger-ui.html` | público | documentação interativa |

Erros no formato RFC 9457 (`ProblemDetail`): 400 validação · 401 credenciais/token · 403 papel ·
404 · 409 duplicado/concorrência · 503 BD desta réplica indisponível.

**Claims do JWT:** `iss=aisafe-auth`, `sub=<username>`, `role=<ROLE>`, `iat`, `exp` (1h por omissão).

Utilizadores iniciais: `admin/admin123` (ADMIN), `atcc/atcc123`, `backoffice/bo123`,
`supervisor/sup123`, `technician/tech123`.

## Como correr (2 réplicas)
Pré-requisitos: **JDK 21**, **Docker Desktop** a correr.

```powershell
# 1. Configuração local (uma vez): copiar o modelo de variáveis
cd Projects/Assignment1/infra
copy .env.example .env

# 2. Bases de dados (um PostgreSQL por réplica)
docker compose up -d pg-auth-r1 pg-auth-r2

# 3. Certificados (uma vez por PC; só para o modo -Tls)
cd ..
.\infra\mtls\gerar-certificados.ps1

# 4. Réplicas — cada uma num terminal
.\scripts\run-auth.ps1 -Replica 1 -Tls   # https://localhost:8011  (sem -Tls: http + chave de serviço)
.\scripts\run-auth.ps1 -Replica 2 -Tls   # https://localhost:8012
```
Em Git Bash: `TLS=1 ./scripts/run-auth.sh 1` e `TLS=1 ./scripts/run-auth.sh 2`. O `scripts/deploy.ps1 -Tls`
arranca o Auth com TLS juntamente com os outros componentes.

Com TLS, o `curl` do Windows precisa de `--ssl-no-revoke --cacert infra/mtls/ca.crt` (ver `infra/mtls/README.md`).

| Réplica | App | BD (host) | Contentor |
|---------|-----|-----------|-----------|
| r1 | 8011 | 5411 | `pg-auth-r1` |
| r2 | 8012 | 5412 | `pg-auth-r2` |

### Variáveis de ambiente
| Variável | Omissão | Significado |
|----------|---------|-------------|
| `SERVER_PORT` | 8011 | porta HTTP |
| `REPLICA_ID` | auth-r1 | identificador da réplica (usado no desempate last-writer-wins) |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | r1 local | ligação ao PostgreSQL desta réplica |
| `PEERS` | vazio | URLs das réplicas pares, separadas por vírgula |
| `JWT_SECRET` | valor de dev | segredo HS256 (≥ 32 bytes), **igual em todos os componentes** |
| `JWT_EXPIRATION` | 1h | validade do token |
| `SERVICE_API_KEY` | valor de dev | chave para `/internal/**` — **só sem TLS** (desenvolvimento) |
| `TLS_ENABLED` | false | liga HTTPS (TLS 1.3) |
| `TLS_KEYSTORE` / `TLS_TRUSTSTORE` (+ `_PASSWORD`) | — | certificado da réplica e CA do projeto (`infra/mtls`) |
| `REQUIRE_CLIENT_CERT` | false | `true` → `/internal/**` só com certificado de cliente (mTLS) |
| `SYNC_INTERVAL` | 60s | intervalo da anti-entropia |

## Testes
```bash
./mvnw test        # 58 testes, H2 em memória (não precisa de Docker)
```
Unitários de domínio (`Username`, `SystemUser`/LWW), `JwtTokenProvider`, serviços de aplicação (Mockito),
testes de integração da API (`AuthApiIntegrationTest`: login, RBAC 401/403, criação, 409, 400, desativação,
API interna com/sem chave, health) e `ServiceAuthenticationFilterTest` (certificado do projeto → SERVICE,
CN estranho → anónimo, chave recusada quando o mTLS é obrigatório).

## Demonstração (verificada a 2026-09-28)
```bash
# login na r1 e guardar o token
TOKEN=$(curl -s -X POST localhost:8011/api/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin123"}' | sed 's/.*"token":"\([^"]*\)".*/\1/')

# criar utilizador na r2 com o token emitido pela r1 → login funciona na r1 (propagação)
curl -X POST localhost:8012/api/auth/users -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"username":"live.user","password":"secret123","role":"ATCC"}'
curl -X POST localhost:8011/api/auth/login -H 'Content-Type: application/json' -d '{"username":"live.user","password":"secret123"}'
```
Cenários verificados:
1. Utilizador criado na r2 → login na r1 funciona (propagação imediata).
2. Utilizador desativado na r1 → login na r2 devolve 401 (propagação de atualizações).
3. Utilizador criado na r1 **com a r2 desligada** → a propagação falha após 3 tentativas; ao arrancar,
   a r2 recupera-o por anti-entropia e o login funciona.
4. `docker compose stop pg-auth-r1` → r1 responde 503 em ~2 s e o health fica `DOWN`; a r2 continua a
   fazer login normalmente; ao repor a BD, a r1 recupera sozinha.
5. `/internal/users` sem chave → 401; com chave → 200.

### Verificado com HTTPS + mTLS (2026-10-14, r1 + r2 com `TLS=1`)
6. Login em `https://localhost:8011` → 200; o token é aceite pelo Aircraft em HTTPS (validação local do JWT).
7. Utilizador criado na r1 → login na r2 funciona: a propagação foi feita por mTLS. Com o mesmo `X-Request-Id`, a
   auditoria mostra `principal=admin[ADMIN]` na r1 e `principal=aisafe-auth-r1[SERVICE]` na r2.
8. `/internal/users` com `X-Service-Key` mas sem certificado → 401; HTTP na porta HTTPS → 400.
9. Login falhado → linha na auditoria com `principal=anonymous ... status=401`.
10. r2 parada, utilizador criado na r1, r2 arrancada → a anti-entropia por mTLS recupera-o (`1 user(s) created`).

## Auditoria
`logs/audit-auth-rN.log` (na pasta `auth-service/`, fora do Git): uma linha por pedido —
`requestId`, réplica, quem (`admin[ADMIN]`, `aisafe-auth-r2[SERVICE]`, `anonymous`), método, recurso, código, duração.
