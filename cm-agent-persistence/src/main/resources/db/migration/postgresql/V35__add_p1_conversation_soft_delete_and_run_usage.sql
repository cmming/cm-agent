ALTER TABLE conversations ADD COLUMN deleted_at TIMESTAMP;
COMMENT ON COLUMN conversations.deleted_at IS '会话软删除时间，为空表示正常可见，非空表示已软删除且保留历史关联外键';
CREATE INDEX idx_conversations_tenant_deleted_updated ON conversations (tenant_id, deleted_at, updated_at, id);

ALTER TABLE runs ADD COLUMN prompt_tokens INTEGER;
ALTER TABLE runs ADD COLUMN completion_tokens INTEGER;
ALTER TABLE runs ADD COLUMN total_tokens INTEGER;
COMMENT ON COLUMN runs.prompt_tokens IS '本轮模型调用累计输入 Token 数，供应商未返回或未完成调用时为空';
COMMENT ON COLUMN runs.completion_tokens IS '本轮模型调用累计输出 Token 数，供应商未返回或未完成调用时为空';
COMMENT ON COLUMN runs.total_tokens IS '本轮模型调用累计总 Token 数，供应商未返回或未完成调用时为空';
ALTER TABLE runs ADD CONSTRAINT chk_runs_token_usage_non_negative CHECK (
    (prompt_tokens IS NULL OR prompt_tokens >= 0)
    AND (completion_tokens IS NULL OR completion_tokens >= 0)
    AND (total_tokens IS NULL OR total_tokens >= 0)
);

CREATE INDEX idx_audit_events_tenant_status_time ON audit_events (tenant_id, status, created_at, id);
CREATE INDEX idx_runs_tenant_agent_status_started ON runs (tenant_id, agent_id, status, started_at, id);
