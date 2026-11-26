ALTER TABLE runs ADD COLUMN conversation_execution_scope VARCHAR(20);
COMMENT ON COLUMN runs.conversation_execution_scope IS '按轮选择的执行范围，空值表示沿用旧入口，AGENT 表示 Agent 及已授权项目工具，PAIRED_DEVICE 表示本轮配对设备';
ALTER TABLE runs ADD CONSTRAINT chk_run_conversation_execution_scope CHECK (
    conversation_execution_scope IS NULL OR
    (run_kind = 'NORMAL' AND agent_id IS NOT NULL AND conversation_execution_scope IN ('AGENT', 'PAIRED_DEVICE'))
);
