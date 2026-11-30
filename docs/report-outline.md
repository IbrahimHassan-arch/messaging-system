# 3-page report: outline with the facts already filled in

Fill the `[ ... ]` blanks with YOUR measurements and names. Do not copy numbers from anywhere else.

## Page 1: System and design

- **Overview** (3 sentences): a Spring Boot microservice system; laptop runs the services, phones connect over the same Wi-Fi to one public port (8080).
- **Architecture figure**: use the diagram in `docs/architecture.md`.
- **Protocols** (table): HTTP/REST (login, sync, fallback send), STOMP over WebSocket (live send/receive), AMQP (internal events). One line each on why.
- **Server socket handling**: STOMP heartbeats (10 s), frame size limit, slow-consumer disconnect, JWT on CONNECT, subscription authorization, reconnect with backoff on the client.
- **Additional features (x3 each)**: [ choose two and write what they are ]. Candidates that are already implemented: (1) group chats, (2) idempotent offline sending with a local outbox and automatic resend, (3) live server metrics dashboard.

## Page 2: Reliability and data

- **Offline sync**: cursor `after=<serverSequence>`, gapless per-conversation sequence (locked counter row), client sync after reconnect and on detecting a gap.
- **No loss / no duplication**: idempotency key `(sender, clientMessageId)`, outbox + publisher confirms, consumer dedupe by `eventId`.
- **Distinct chat logs**: conversation ids + membership checks on every read/write.
- **Failure table**: copy 3 rows from `docs/architecture.md`.

## Page 3: Performance and conclusions

- **Method**: `tools/Bench.java`, [ N ] messages, [ C ] threads, machine [ CPU/RAM ], [ localhost / Wi-Fi ].
- **Metric 1, latency**: HTTP send p50/p95 = [ ] / [ ] ms; STOMP send-to-ack p50/p95 = [ ] / [ ] ms.
- **Metric 2, end-to-end delivery latency** (send to live push on receiver): p50/p95 = [ ] / [ ] ms.
- **Metric 3, throughput**: HTTP concurrent [ ] msg/s vs. STOMP burst [ ] msg/s.
- **Correctness result** printed by the bench (`VERIFY ... PASS`): [ paste line ].
- **One chart**: bar chart of p50/p95 for the three latencies (spreadsheet from the CSV).
- **Limits and next steps**: single machine, no refresh tokens, polling for new conversations; next: Docker/Kubernetes, Kafka, Redis presence.

## GitHub contributions

Make each teammate own one area and commit under their own name: Identity (member 1), Chat Core (2), Real-time Gateway + API Gateway (3), Web client + benchmarks + docs (4). Small, frequent commits with clear messages show up in the contribution graph.
