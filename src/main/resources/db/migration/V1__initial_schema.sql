-- ClearSettle V1: Initial relational schema
-- Existing tables are empty legacy tables from early development.

DROP TABLE IF EXISTS vector_store;
DROP TABLE IF EXISTS transactions;
DROP TABLE IF EXISTS wallets;
DROP TABLE IF EXISTS users;

-- Users and authentication
CREATE TABLE users (
    id UUID PRIMARY KEY,
    email VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL DEFAULT 'ROLE_USER',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_users_role
        CHECK (role IN ('ROLE_USER', 'ROLE_COMPLIANCE_OFFICER'))
);

-- One wallet per user
CREATE TABLE wallets (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL UNIQUE,
    balance NUMERIC(19,4) NOT NULL DEFAULT 0.0000,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_wallets_user
        FOREIGN KEY (user_id) REFERENCES users(id),

    CONSTRAINT chk_wallet_balance
        CHECK (balance >= 0)
);

-- Internal sandbox wallet transfers
CREATE TABLE transactions (
    id UUID PRIMARY KEY,
    sender_user_id UUID NOT NULL,
    receiver_user_id UUID NOT NULL,
    amount NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(20) NOT NULL DEFAULT 'INITIATED',
    idempotency_key VARCHAR(100) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_transactions_sender
        FOREIGN KEY (sender_user_id) REFERENCES users(id),

    CONSTRAINT fk_transactions_receiver
        FOREIGN KEY (receiver_user_id) REFERENCES users(id),

    CONSTRAINT uq_transaction_idempotency
        UNIQUE (sender_user_id, idempotency_key),

    CONSTRAINT chk_transaction_amount
        CHECK (amount > 0),

    CONSTRAINT chk_transaction_parties
        CHECK (sender_user_id <> receiver_user_id),

    CONSTRAINT chk_transaction_status
        CHECK (status IN (
            'INITIATED',
            'COMPLETED',
            'FLAGGED',
            'APPROVED',
            'REJECTED',
            'REFUNDED'
        ))
);

CREATE INDEX idx_transactions_sender_created
    ON transactions(sender_user_id, created_at DESC);

CREATE INDEX idx_transactions_receiver_created
    ON transactions(receiver_user_id, created_at DESC);

CREATE INDEX idx_transactions_status
    ON transactions(status);