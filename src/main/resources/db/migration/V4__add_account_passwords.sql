ALTER TABLE app_user
    ADD COLUMN password_hash text,
    ADD COLUMN password_failed_attempts integer NOT NULL DEFAULT 0
        CHECK (password_failed_attempts BETWEEN 0 AND 4),
    ADD COLUMN password_retry_at timestamptz;
