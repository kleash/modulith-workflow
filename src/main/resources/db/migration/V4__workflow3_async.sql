ALTER TABLE file_receipt
    ADD COLUMN records_sent INT DEFAULT 0,
    ADD COLUMN records_acked INT DEFAULT 0,
    ADD COLUMN records_exported INT DEFAULT 0,
    ADD COLUMN exported_at DATETIME NULL,
    ADD COLUMN export_file_name VARCHAR(255),
    ADD COLUMN export_correlation_id VARCHAR(100),
    ADD COLUMN export_error TEXT,
    ADD COLUMN version BIGINT DEFAULT 0;

ALTER TABLE trade_record
    ADD COLUMN type_request_id VARCHAR(100),
    ADD COLUMN exported_at DATETIME,
    ADD COLUMN export_batch_id VARCHAR(255),
    ADD COLUMN last_error TEXT,
    ADD COLUMN version BIGINT DEFAULT 0;

CREATE TABLE trade_type_request (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    type_code VARCHAR(100) UNIQUE,
    request_id VARCHAR(100),
    status VARCHAR(30),
    created_at DATETIME,
    last_response_at DATETIME,
    message TEXT,
    version BIGINT DEFAULT 0
);
