-- Workflow instance state extensions
ALTER TABLE file_receipt
    ADD COLUMN stage VARCHAR(50) DEFAULT 'RECEIVED',
    ADD COLUMN attempt INT NOT NULL DEFAULT 1,
    ADD COLUMN paused BOOLEAN DEFAULT FALSE,
    ADD COLUMN ignored BOOLEAN DEFAULT FALSE,
    ADD COLUMN force_complete BOOLEAN DEFAULT FALSE,
    ADD COLUMN last_error TEXT NULL,
    ADD COLUMN updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP;

CREATE INDEX idx_file_receipt_workflow_stage ON file_receipt(workflow, stage);
CREATE INDEX idx_file_receipt_correlation ON file_receipt(correlation_id);

-- Artifact store index
CREATE TABLE IF NOT EXISTS artifact_store_index (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    file_id BIGINT,
    stage VARCHAR(50),
    attempt INT NOT NULL,
    location VARCHAR(512),
    checksum VARCHAR(256),
    content_type VARCHAR(100),
    size_bytes BIGINT,
    created_at DATETIME,
    retention_at DATETIME,
    CONSTRAINT uk_artifact_attempt UNIQUE (file_id, stage, attempt),
    CONSTRAINT fk_artifact_file FOREIGN KEY (file_id) REFERENCES file_receipt(id)
);
CREATE INDEX idx_artifact_stage_attempt ON artifact_store_index(stage, attempt);

-- Manual action audit log
CREATE TABLE IF NOT EXISTS manual_action_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor VARCHAR(100),
    action VARCHAR(100),
    file_id BIGINT,
    trade_id BIGINT,
    reason TEXT,
    before_ref VARCHAR(255),
    after_ref VARCHAR(255),
    created_at DATETIME,
    approval_actor VARCHAR(100),
    approval_note VARCHAR(255),
    correlation_id VARCHAR(100),
    success BOOLEAN DEFAULT TRUE,
    CONSTRAINT fk_manual_file FOREIGN KEY (file_id) REFERENCES file_receipt(id)
);
CREATE INDEX idx_manual_action_file_action ON manual_action_audit(file_id, action);

-- Retry job queue
CREATE TABLE IF NOT EXISTS retry_job (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    file_id BIGINT,
    from_stage VARCHAR(50),
    to_stage VARCHAR(50),
    status VARCHAR(30),
    scheduled_for DATETIME,
    options_json LONGTEXT,
    created_at DATETIME,
    created_by VARCHAR(100),
    last_error TEXT,
    CONSTRAINT fk_retry_file FOREIGN KEY (file_id) REFERENCES file_receipt(id)
);
CREATE INDEX idx_retry_status_scheduled ON retry_job(status, scheduled_for);

-- Manual ACK overrides
CREATE TABLE IF NOT EXISTS ack_override (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    correlation_id VARCHAR(100),
    target VARCHAR(50),
    payload_json LONGTEXT,
    applied_at DATETIME,
    applied_by VARCHAR(100),
    file_id BIGINT,
    trade_ids TEXT,
    status VARCHAR(30),
    CONSTRAINT uk_ack_override UNIQUE (correlation_id, target),
    CONSTRAINT fk_ack_file FOREIGN KEY (file_id) REFERENCES file_receipt(id)
);
CREATE INDEX idx_ack_correlation ON ack_override(correlation_id);

-- Repair patch audit
CREATE TABLE IF NOT EXISTS repair_patch (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    scope VARCHAR(50),
    target_id VARCHAR(100),
    patch_type VARCHAR(30),
    patch_body LONGTEXT,
    applied_by VARCHAR(100),
    applied_at DATETIME,
    approved_by VARCHAR(100),
    dry_run BOOLEAN DEFAULT FALSE,
    before_ref VARCHAR(255),
    after_ref VARCHAR(255)
);
CREATE INDEX idx_repair_scope_target ON repair_patch(scope, target_id);
