-- The phone line: Twilio's id for each call, its recording, ready texts, and customers who replied STOP.
ALTER TABLE call_record ADD COLUMN provider_sid VARCHAR(64);
ALTER TABLE call_record ADD COLUMN recording VARCHAR(200);
ALTER TABLE orders ADD COLUMN ready_sms_at BIGINT;
ALTER TABLE customer ADD COLUMN sms_opt_out BOOLEAN NOT NULL DEFAULT FALSE;
