ALTER TABLE identity_users
    ADD COLUMN login_id VARCHAR(128),
    ADD COLUMN password_hash VARCHAR(255);

CREATE UNIQUE INDEX uq_identity_users_login_id_lower
    ON identity_users (LOWER(login_id))
    WHERE login_id IS NOT NULL;
