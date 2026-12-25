-- BankShield tables. Runs automatically on the demo H2 database.
-- On Oracle, a DBA runs this script once in BankShield's own schema (not the FLEXCUBE schema).
CREATE TABLE bs_customer (customer_id VARCHAR(64) NOT NULL PRIMARY KEY, payment_limit DECIMAL(16,2) NOT NULL, disabled_channels VARCHAR(100), usual_city VARCHAR(64));
CREATE TABLE bs_blocked_beneficiary (beneficiary_token VARCHAR(64) NOT NULL PRIMARY KEY, reason VARCHAR(200));
CREATE TABLE bs_beneficiary (customer_id VARCHAR(64) NOT NULL, beneficiary_token VARCHAR(64) NOT NULL, first_seen TIMESTAMP NOT NULL, PRIMARY KEY (customer_id, beneficiary_token));
CREATE TABLE bs_device (customer_id VARCHAR(64) NOT NULL, device_id VARCHAR(128) NOT NULL, first_seen TIMESTAMP NOT NULL, PRIMARY KEY (customer_id, device_id));
CREATE TABLE bs_history (customer_id VARCHAR(64) NOT NULL, amount DECIMAL(16,2) NOT NULL, pay_hour DECIMAL(5,2) NOT NULL, paid_at TIMESTAMP NOT NULL);
CREATE INDEX ix_bs_history ON bs_history (customer_id, paid_at);
CREATE TABLE bs_payment (
  payment_id VARCHAR(64) NOT NULL PRIMARY KEY, customer_id VARCHAR(64) NOT NULL, channel VARCHAR(20) NOT NULL, rail VARCHAR(10) NOT NULL,
  amount DECIMAL(16,2) NOT NULL, currency VARCHAR(3) NOT NULL, debit_token VARCHAR(64) NOT NULL, beneficiary_token VARCHAR(64) NOT NULL,
  beneficiary_added_at TIMESTAMP, requested_at TIMESTAMP NOT NULL, device_id VARCHAR(128), city VARCHAR(64), remote_access INTEGER NOT NULL,
  request_hash VARCHAR(64) NOT NULL, decision VARCHAR(10) NOT NULL, score INTEGER, signals VARCHAR(2000), rule_version VARCHAR(20) NOT NULL,
  status VARCHAR(20) NOT NULL, case_action VARCHAR(20), case_by VARCHAR(100), case_reason VARCHAR(500), cbs_reference VARCHAR(100), updated_at TIMESTAMP NOT NULL);
CREATE INDEX ix_bs_payment_status ON bs_payment (status, updated_at);
CREATE INDEX ix_bs_payment_benef ON bs_payment (beneficiary_token, requested_at);
CREATE TABLE bs_audit (seq DECIMAL(19) NOT NULL PRIMARY KEY, at_millis DECIMAL(19) NOT NULL, actor VARCHAR(100) NOT NULL, payment_id VARCHAR(64) NOT NULL, event VARCHAR(700) NOT NULL, prev_hash VARCHAR(64) NOT NULL, hash VARCHAR(64) NOT NULL);
CREATE TABLE bs_audit_head (id INTEGER NOT NULL PRIMARY KEY, seq DECIMAL(19) NOT NULL, hash VARCHAR(64) NOT NULL);
INSERT INTO bs_audit_head (id, seq, hash) VALUES (1, 0, '0000000000000000000000000000000000000000000000000000000000000000');
