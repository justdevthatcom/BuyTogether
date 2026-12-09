CREATE TABLE app_user (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL UNIQUE,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE email_login_code (
    email varchar(254) PRIMARY KEY,
    code_mac bytea NOT NULL,
    expires_at timestamptz NOT NULL,
    resend_after timestamptz NOT NULL,
    attempts_left integer NOT NULL CHECK (attempts_left BETWEEN 0 AND 5)
);
