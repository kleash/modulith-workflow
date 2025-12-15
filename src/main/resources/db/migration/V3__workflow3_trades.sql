ALTER TABLE trade_record ADD COLUMN status_message VARCHAR(255);
CREATE UNIQUE INDEX uk_trade_id ON trade_record(trade_id);
