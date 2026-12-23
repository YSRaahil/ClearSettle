
-- ClearSettle V3: Add full refund support

ALTER TABLE transactions
    ADD COLUMN transaction_type VARCHAR(20)
        NOT NULL DEFAULT 'PAYMENT';

ALTER TABLE transactions
    ADD COLUMN original_transaction_id UUID;

ALTER TABLE transactions
    ADD COLUMN refund_reason VARCHAR(255);

ALTER TABLE transactions
    ADD CONSTRAINT fk_refund_original_transaction
        FOREIGN KEY (original_transaction_id)
        REFERENCES transactions(id);

ALTER TABLE transactions
    ADD CONSTRAINT uq_transaction_original_refund
        UNIQUE (original_transaction_id);

ALTER TABLE transactions
    ADD CONSTRAINT chk_transaction_type
        CHECK (transaction_type IN ('PAYMENT', 'REFUND'));

ALTER TABLE transactions
    ADD CONSTRAINT chk_refund_reference
        CHECK (
            (transaction_type = 'PAYMENT'
                AND original_transaction_id IS NULL)
            OR
            (transaction_type = 'REFUND'
                AND original_transaction_id IS NOT NULL)
        );
