ALTER TABLE transactions
ALTER COLUMN request_hash
TYPE VARCHAR(64)
USING RTRIM(request_hash)::VARCHAR(64);