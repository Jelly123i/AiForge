CREATE TABLE IF NOT EXISTS sec_operation_audit (
    id VARCHAR(36) PRIMARY KEY,
    module VARCHAR(64) NOT NULL,
    action VARCHAR(64) NOT NULL,
    operator VARCHAR(100) NOT NULL,
    source_ip VARCHAR(64),
    target_id VARCHAR(160),
    result VARCHAR(32) NOT NULL,
    details TEXT,
    create_time TIMESTAMP NOT NULL
);

CREATE INDEX idx_operation_audit_time ON sec_operation_audit(create_time);
CREATE INDEX idx_operation_audit_target ON sec_operation_audit(target_id);
