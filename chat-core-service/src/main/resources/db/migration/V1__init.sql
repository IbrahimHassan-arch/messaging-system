CREATE TABLE conversations (
    id              UUID PRIMARY KEY,
    type            VARCHAR(10)  NOT NULL,
    name            VARCHAR(100),
    private_key     VARCHAR(80),
    created_by      UUID         NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    last_message_at TIMESTAMP WITH TIME ZONE,
    -- A private chat between two users is identified by "smallerId:largerId"; UNIQUE stops duplicates under races.
    CONSTRAINT uq_conversations_private_key UNIQUE (private_key)
);

CREATE TABLE conversation_participants (
    id              UUID PRIMARY KEY,
    conversation_id UUID        NOT NULL,
    user_id         UUID        NOT NULL,
    role            VARCHAR(10) NOT NULL,
    joined_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    left_at         TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_participants_conversation FOREIGN KEY (conversation_id) REFERENCES conversations (id),
    CONSTRAINT uq_participants UNIQUE (conversation_id, user_id)
);
CREATE INDEX idx_participants_user ON conversation_participants (user_id);

-- One row per conversation holding the last assigned sequence number.
-- Locking this row serializes sends within a conversation, so sequence order == commit order
-- (a plain DB sequence cannot guarantee that and could make clients skip messages during sync).
CREATE TABLE conversation_counters (
    conversation_id UUID PRIMARY KEY,
    last_seq        BIGINT NOT NULL,
    CONSTRAINT fk_counters_conversation FOREIGN KEY (conversation_id) REFERENCES conversations (id)
);

CREATE TABLE messages (
    id                UUID PRIMARY KEY,
    client_message_id UUID          NOT NULL,
    conversation_id   UUID          NOT NULL,
    sender_id         UUID          NOT NULL,
    content           VARCHAR(4000) NOT NULL,
    server_sequence   BIGINT        NOT NULL,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_messages_conversation FOREIGN KEY (conversation_id) REFERENCES conversations (id),
    -- idempotency: a retried send with the same client id can never create a second row
    CONSTRAINT uq_messages_idempotency UNIQUE (sender_id, client_message_id),
    -- also the index used by history/sync queries
    CONSTRAINT uq_messages_sequence UNIQUE (conversation_id, server_sequence)
);

-- Transactional outbox: written in the same transaction as the message.
-- A publisher (next phase) will send unpublished rows to RabbitMQ.
CREATE TABLE outbox_events (
    event_id        UUID PRIMARY KEY,
    aggregate_id    UUID          NOT NULL,
    event_type      VARCHAR(50)   NOT NULL,
    payload         VARCHAR(8000) NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at    TIMESTAMP WITH TIME ZONE,
    attempts        INT           NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_outbox_unpublished ON outbox_events (published_at, created_at);
