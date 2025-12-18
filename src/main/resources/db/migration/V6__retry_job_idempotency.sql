ALTER TABLE retry_job
    ADD COLUMN idempotency_key VARCHAR(200);

CREATE UNIQUE INDEX uk_retry_job_idempotency ON retry_job(idempotency_key);
