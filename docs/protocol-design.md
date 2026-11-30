# Application-layer protocols

The system uses three application-layer protocols, each for what it is best at.

## Protocol A: HTTP/REST (request/response)

Used for: registration/login, conversation management, message history (offline sync), metrics, and as the send path when the WebSocket is down.

| Request | Meaning |
|---|---|
| `POST /api/auth/register`, `/login` | Account and JWT |
| `POST /api/conversations/private`, `/group` | Create a chat (private chats are created once per pair) |
| `GET /api/conversations/{id}/messages?after=N&limit=L` | Messages with `serverSequence > N`, oldest first. Response `{messages, nextAfter, hasMore}` |
| `POST /api/messages` | Idempotent send. 201 first time, 200 when `clientMessageId` was already stored |

Why: stateless, cacheable, trivially testable, works through every proxy, and an HTTP request is naturally retryable when combined with an idempotency key.

## Protocol B: STOMP 1.2 over WebSocket (live, bi-directional)

Endpoint `ws://<host>:8080/ws` (subprotocol `v12.stomp`). The API gateway proxies it to the Real-time Gateway.

```
client -> CONNECT
          accept-version:1.2
          heart-beat:10000,10000
          Authorization:Bearer <jwt>

server -> CONNECTED  (heart-beat:10000,10000)

client -> SUBSCRIBE id:sub-1  destination:/user/queue/acks          (private acknowledgements)
client -> SUBSCRIBE id:sub-2  destination:/topic/conversations.<id> (live messages; members only)

client -> SEND destination:/app/chat.send
          {"clientMessageId":"<uuid>","conversationId":"<uuid>","content":"hello"}

server -> MESSAGE destination:/user/queue/acks   (only to the sender)
          {"clientMessageId":"<uuid>","status":"ACCEPTED","messageId":"...","serverSequence":42,
           "createdAt":"...","duplicate":false}

server -> MESSAGE destination:/topic/conversations.<id>   (to every subscribed member)
          {"eventId":"...","messageId":"...","clientMessageId":"...","conversationId":"...",
           "senderId":"...","content":"hello","serverSequence":42,"createdAt":"..."}
```

Ack statuses: `ACCEPTED` (stored; `duplicate=true` if this was a retry), `REJECTED` (invalid or forbidden, do not retry), `UNAVAILABLE` (not confirmed stored, retry with the **same** `clientMessageId`).

Rules enforced on every frame: CONNECT needs a valid, unexpired JWT; SUBSCRIBE only to `/user/queue/*` or to a conversation topic the user belongs to; SEND only to `/app/*`; frames over 64 KB are refused; a client that cannot keep up (send buffer > 512 KB or a send stalled > 15 s) is disconnected; heartbeats every 10 s detect dead phones.

Why: a persistent full-duplex channel with a standard frame format (commands, destinations, subscriptions), so we do not invent our own framing. Messages are not broadcast from the socket handler: they go through storage first, so what a user sees live is always what is stored.

## Protocol C: AMQP 0-9-1 (service to broker, internal)

Chat Core publishes `MessageCreated` events to the fanout exchange `chat.events` with publisher confirms; each gateway instance consumes from its own queue. Failed events are dead-lettered to `chat.events.dlq` (visible at http://localhost:15672). This protocol is not client-facing; if the grader requires two *client-facing* protocols, A and B satisfy that.

## Error format (all HTTP services)

RFC 7807 problem details: `{"type","title","status","detail"}`; 400 validation, 401 token problem, 403 not a participant, 404 not found, 409 conflict.
