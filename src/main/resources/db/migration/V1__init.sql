CREATE TABLE IF NOT EXISTS file_receipt (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    source_system VARCHAR(50),
    workflow VARCHAR(50),
    file_name VARCHAR(255),
    checksum VARCHAR(256) UNIQUE,
    s3_key VARCHAR(512),
    status VARCHAR(40),
    received_at DATETIME,
    transformed_key VARCHAR(512),
    direction VARCHAR(20),
    correlation_id VARCHAR(100),
    error TEXT,
    activiti_instance_id VARCHAR(100)
);

CREATE TABLE IF NOT EXISTS trade_type (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(100) UNIQUE,
    description VARCHAR(255),
    source VARCHAR(50),
    received_at DATETIME
);

CREATE TABLE IF NOT EXISTS workflow_instance (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    workflow_name VARCHAR(50),
    activiti_instance_id VARCHAR(100),
    business_key VARCHAR(100),
    status VARCHAR(30),
    started_at DATETIME,
    completed_at DATETIME,
    sla_due_at DATETIME
);

CREATE TABLE IF NOT EXISTS trade_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trade_id VARCHAR(100),
    type_code VARCHAR(100),
    status VARCHAR(30),
    payload LONGTEXT,
    file_id BIGINT,
    sent_at DATETIME,
    acked_at DATETIME,
    mx_correlation_id VARCHAR(100),
    CONSTRAINT fk_trade_file FOREIGN KEY (file_id) REFERENCES file_receipt(id)
);

CREATE TABLE IF NOT EXISTS alert (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    type VARCHAR(100),
    message TEXT,
    context TEXT,
    severity VARCHAR(30),
    status VARCHAR(30),
    created_at DATETIME,
    resolved_at DATETIME,
    correlation_id VARCHAR(100)
);

CREATE TABLE IF NOT EXISTS audit_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor VARCHAR(100),
    action VARCHAR(100),
    target_type VARCHAR(100),
    target_id VARCHAR(100),
    metadata LONGTEXT,
    created_at DATETIME
);
