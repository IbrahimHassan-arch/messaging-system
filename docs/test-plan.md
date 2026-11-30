# Test plan and demo script

Each row maps a requirement of the project sheet to a check you can run live in front of the examiner.

## Setup (once)

1. `docker compose -f infra/docker-compose.yml up -d rabbitmq`
2. IntelliJ: run **Run All Services** (or the four Application configs).
3. Windows Firewall: allow inbound TCP **8080** (see README). Find the laptop IP with `ipconfig` (IPv4 address of the Wi-Fi adapter).
4. Phone on the same Wi-Fi: open `http://<laptop-ip>:8080`. Laptop browser: `http://localhost:8080`.

## Requirement checks

| # | Requirement | Steps | Expected |
|---|---|---|---|
| 1 | Simultaneous clients | Log in as alice (laptop), bob (phone), carol (second laptop tab/private window) | `metrics.html` shows 3 active connections |
| 2 | Bi-directional messaging | Alice -> Bob, then Bob -> Alice | Both messages appear live on both devices, in order |
| 3 | Distinct chat logs | Alice has chats with Bob and Carol; open each | Logs are separate; Carol cannot see Alice-Bob (try `GET /api/conversations/{id}/messages` as Carol: 403) |
| 4 | Offline sync, no loss | Turn Wi-Fi off on Bob's phone. Alice sends 5 messages. Turn Wi-Fi on | Bob's chat shows all 5, in order, once each |
| 5 | Offline sending | On Bob's phone with Wi-Fi off send 2 messages (status "waiting for connection"). Turn Wi-Fi on | They are delivered once each; Alice sees them; no duplicates |
| 6 | No duplication on retry | `api.http` request 8 (same `clientMessageId` twice) | 201 then 200, same `messageId` |
| 7 | Graceful socket handling | Close the phone tab mid-chat; kill and restart the Real-time Gateway | Metrics connection count drops/recovers; clients reconnect on their own with no error dialogs |
| 8 | Broker outage | Stop RabbitMQ (`docker compose stop rabbitmq`), send 3 messages, start it again | Sends are acknowledged; `Outbox pending` rises on the metrics page, then returns to 0 and the messages appear live |
| 9 | Live server metrics | Open `http://localhost:8080/metrics.html` while chatting | Connections, per-session counts, latencies, outbox numbers update every 2 s |
| 10 | >= 2 protocols | Show Network tab: REST calls + the `/ws` WebSocket frames | Both visible |
| 11 | Security | Run `StompAuthChannelInterceptorTest` live (right-click > Run); optionally try `GET /api/conversations/{id}/membership` as a non-member | Non-members cannot subscribe, nobody can SEND to `/topic/...`, expired tokens are refused (403 from the membership endpoint) |

## Performance (3 metrics for the report)

```
java tools/Bench.java --messages 300 --concurrency 8
```

Produces: send latency over HTTP vs. STOMP ack latency (p50/p95/p99), end-to-end latency (send to live push on the receiver), throughput (HTTP concurrent vs. STOMP burst), and a correctness check (nothing lost, no duplicates, gapless sequences). Files land in `docs/performance-results/`. Run it 3 times and report the median run. Note the machine, Wi-Fi vs. localhost, and that everything runs on one laptop.

## Automated tests

| Module | Test | What it proves |
|---|---|---|
| identity-service | `AuthFlowTest` | Register, login and fetching the profile with the issued token |
| chat-core-service | `MessageServiceTest` | Gapless sequences under 20 concurrent senders; one row for 10 concurrent retries; non-member 403; cursor paging; private chat created once |
| chat-core-service | `OutboxPublisherTest` | Confirmed events are marked published; a broker outage keeps the event and schedules a retry |
| realtime-gateway | `StompAuthChannelInterceptorTest` | JWT required on CONNECT; no publishing to `/topic`; membership required to subscribe; expired token refused |
| realtime-gateway | `MessageEventListenerTest` | Event pushed once even if RabbitMQ redelivers; garbage goes to the DLQ |
| realtime-gateway | `LatencyWindowTest` | Percentile math of the metrics page |
| api-gateway | `GatewayRoutesTest` | Route table (REST and WebSocket) is registered |

Run all: `mvn test` (terminal) or right-click the project > Run Tests.

## Known limitations to mention honestly

- Tokens last 30 minutes and there is no refresh token: after expiry the client returns to the login screen.
- Group membership is checked when subscribing and on every send; a user removed from a group keeps an already-open subscription until reconnect (group editing is not implemented).
- New conversations created by someone else appear on the other user's device within about 8 seconds (polling), not instantly.
- If the broker was down, live events can arrive slightly out of order after recovery; clients sort by `serverSequence`.
- Single laptop, so the numbers measure software overhead, not real network or multi-machine scaling.
