ALTER TABLE file_receipt ADD COLUMN records_processed INT DEFAULT 0;
ALTER TABLE file_receipt ADD COLUMN records_failed INT DEFAULT 0;
