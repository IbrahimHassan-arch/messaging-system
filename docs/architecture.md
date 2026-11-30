# Architecture

## The picture

```
 phone / laptop browser
        |  HTTP (REST)           WebSocket (STOMP)
        v                              v
 +---------------------------------------------+
 |  API Gateway :8080  (Spring Cloud Gateway)  |  serves the web client, routes /api/* and /ws
 +---------+------------------+----------------+
           |                  |
   /api/auth,/api/users   /api/conversations,/api/messages,/api/admin     /ws, /api/realtime
           v                  v                                   v
   Identity :8081      Chat Core :8082  ------ outbox ------>  RabbitMQ  --->  Real-time Gateway :8083
   users, BCrypt,      conversations, membership,   (fanout     (exchange          STOMP broker, JWT on CONNECT,
   JWT issuing         idempotent send, sequences,  chat.events) chat.events)      subscription checks, live push,
   H2/PostgreSQL       history/sync, outbox, metrics                              connection + latency metrics
                       H2/PostgreSQL                                     ^                |
                              ^                                          |   send via HTTP (user's JWT)
                              +------------------------------------------+----------------+
```

## One message, step by step

1. The sender's browser sends `SEND /app/chat.send {clientMessageId, conversationId, content}` over its WebSocket (or `POST /api/messages` when the socket is down).
2. The Real-time Gateway authenticates the frame (JWT from the CONNECT) and calls Chat Core `POST /api/messages` with the user's own token.
3. Chat Core, in **one database transaction**: checks membership, locks the conversation's counter row, looks up `(sender, clientMessageId)` (a retry returns the stored message), assigns the next `serverSequence`, inserts the message and an `outbox_events` row.
4. Only after the commit does the sender receive `ACCEPTED` on `/user/queue/acks`. (A message that was never committed is never acknowledged.)
5. Right after the commit Chat Core's outbox publisher sends the event to RabbitMQ exchange `chat.events` and waits for the broker's **publisher confirm**; only then is the row marked published. (A 500 ms poll retries anything that failed.)
6. Every Real-time Gateway instance has its own queue bound to the exchange. It drops events it has already pushed (`eventId`), and pushes the rest to `/topic/conversations.{id}`.
7. Every subscribed client (including the sender's other devices) receives the message. Clients dedupe by `serverSequence` / `messageId`.

## Why it is reliable

| Guarantee | Mechanism |
|---|---|
| No loss when a client is offline | History API with cursor (`after=<last serverSequence>`); the client syncs after every reconnect and when it sees a gap |
| No loss when the broker is down | The message and its event are committed together (outbox); the event waits in the database and is retried with backoff |
| No duplicates from client retries | `UNIQUE(sender_id, client_message_id)` + locked lookup; a retry returns HTTP 200 / `duplicate=true` |
| No duplicates from broker redelivery | Gateway remembers recent `eventId`s; clients ignore a `serverSequence` they already hold |
| Correct order | Per-conversation counter row locked with `SELECT ... FOR UPDATE`: sequence order = commit order. Clients sort by `serverSequence` |
| Distinct chat logs | A conversation id per chat; every read and write checks active membership in Chat Core |
| Spoofing impossible | Sender id = JWT subject only; clients cannot publish into `/topic/*` (interceptor only allows `/app/*`) |

## What happens when something dies

| Failure | Effect | Recovery |
|---|---|---|
| Phone loses Wi-Fi | Socket heartbeat fails; messages typed meanwhile wait in the local outbox | Reconnect with backoff, re-subscribe, resend queued messages (same `clientMessageId`), sync history |
| Real-time Gateway restarts | Sockets drop; its exclusive queue disappears | Clients reconnect and sync; nothing in the database is lost |
| RabbitMQ stops | Sends still succeed (stored + outbox); live push pauses | Outbox publisher retries; backlog flushes when the broker returns (dashboard shows `Outbox pending`) |
| Chat Core stops | Sends get `UNAVAILABLE` acks, REST returns 5xx | Client retries the same `clientMessageId`; no duplicate can result |
| Identity stops | New logins/user lookups fail; existing tokens keep working (verified locally) | Restart |

## Tier map (what is built, what is a deliberate next step)

| Tier | Status |
|---|---|
| 1: grading sheet (clients, bi-directional, offline sync, logs, metrics, protocols, features) | Built |
| 2: microservices + broker + observability | Built: 4 services, RabbitMQ with DLQ, outbox, Actuator/Micrometer, metrics page |
| 2+: Kafka, Redis presence/rate limiting, distributed tracing | Not built (see "Extending" below) |
| 3: Docker images for every service, Kubernetes, AWS, end-to-end encryption | Not built |

## Extending (good answers to "what would you do next?")

- **Docker/Kubernetes:** one Dockerfile per module (`eclipse-temurin:17-jre`, copy the Boot jar), add the services to `infra/docker-compose.yml`, then Helm/Kubernetes with one Deployment per service. The gateway already supports many instances (per-instance queue).
- **Kafka instead of RabbitMQ for the event log:** keep the outbox; replace the publisher with a `KafkaTemplate`, key by conversation id for per-conversation ordering, consumer groups per gateway instance. Benefit: replay and analytics.
- **Redis:** presence (`SETEX` with heartbeat), rate limiting at the API gateway, and a shared "recently delivered" set across gateway instances.
- **Security upgrades:** RS256 JWT with a published key (JWKS), refresh tokens, TLS at the gateway, per-conversation end-to-end encryption.
- **Observability:** Prometheus + Grafana scraping `/actuator/prometheus`, OpenTelemetry traces (the gateway already stamps `X-Request-Id`).
