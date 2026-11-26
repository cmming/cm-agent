ALTER TABLE conversations ALTER COLUMN agent_id DROP NOT NULL;
ALTER TABLE conversations ADD COLUMN source_kind VARCHAR(20) NOT NULL DEFAULT 'AGENT';
ALTER TABLE conversations ADD COLUMN project_id CHAR(36);
ALTER TABLE conversations ADD CONSTRAINT chk_conversation_chat_source CHECK (
    (source_kind='AGENT' AND agent_id IS NOT NULL AND project_id IS NULL)
    OR (source_kind='LOCAL_PROJECT' AND agent_id IS NULL AND project_id IS NOT NULL AND workspace_protocol=4)
    OR (source_kind='CLIENT_PROJECT' AND agent_id IS NULL AND project_id IS NOT NULL AND workspace_protocol=5)
);
COMMENT ON COLUMN conversations.agent_id IS '旧会话固定智能体标识，原生项目会话为空';
COMMENT ON COLUMN conversations.source_kind IS '会话归属类型，历史项目会话保留 AGENT 来源';
COMMENT ON COLUMN conversations.project_id IS '原生项目标识软引用，服务端按来源和租户校验';
ALTER TABLE runs ALTER COLUMN agent_id DROP NOT NULL;
ALTER TABLE runs ADD COLUMN source_kind VARCHAR(20) NOT NULL DEFAULT 'AGENT';
ALTER TABLE runs ADD COLUMN project_id CHAR(36);
ALTER TABLE runs ADD CONSTRAINT chk_run_chat_source CHECK (
    (source_kind='AGENT' AND agent_id IS NOT NULL AND project_id IS NULL)
    OR (source_kind='LOCAL_PROJECT' AND agent_id IS NULL AND project_id IS NOT NULL AND workspace_protocol=4 AND run_kind='NORMAL')
    OR (source_kind='CLIENT_PROJECT' AND agent_id IS NULL AND project_id IS NOT NULL AND workspace_protocol=5 AND run_kind='NORMAL')
);
COMMENT ON COLUMN runs.agent_id IS '旧运行固定智能体标识，原生项目运行为空';
COMMENT ON COLUMN runs.source_kind IS '运行归属类型，历史项目运行保留 AGENT 来源';
COMMENT ON COLUMN runs.project_id IS '原生项目标识软引用，服务端按来源和租户校验';
ALTER TABLE local_project_conversations ALTER COLUMN agent_id DROP NOT NULL;
COMMENT ON COLUMN local_project_conversations.agent_id IS '历史会话的智能体软引用，原生项目来源为空';
ALTER TABLE local_project_runs ALTER COLUMN agent_id DROP NOT NULL;
COMMENT ON COLUMN local_project_runs.agent_id IS '历史会话的智能体软引用，原生项目来源为空';
ALTER TABLE client_project_conversations ALTER COLUMN agent_id DROP NOT NULL;
COMMENT ON COLUMN client_project_conversations.agent_id IS '历史会话的智能体软引用，原生项目来源为空';
ALTER TABLE client_project_runs ALTER COLUMN agent_id DROP NOT NULL;
COMMENT ON COLUMN client_project_runs.agent_id IS '历史会话的智能体软引用，原生项目来源为空';
ALTER TABLE local_project_operations ALTER COLUMN agent_id DROP NOT NULL;
COMMENT ON COLUMN local_project_operations.agent_id IS '历史智能体标识，原生项目来源为空';
ALTER TABLE client_project_operations ALTER COLUMN agent_id DROP NOT NULL;
COMMENT ON COLUMN client_project_operations.agent_id IS '历史智能体标识，原生项目来源为空';
ALTER TABLE client_project_commands ALTER COLUMN agent_id DROP NOT NULL;
COMMENT ON COLUMN client_project_commands.agent_id IS '历史智能体标识，原生项目来源为空';
ALTER TABLE tool_approval_requests ALTER COLUMN agent_id DROP NOT NULL;
COMMENT ON COLUMN tool_approval_requests.agent_id IS '历史智能体标识，原生项目会话审批为空';
-- 旧脚本的任务形状约束未命名，按同时含任务类别及 Agent 列的表达式定位并校验唯一性。
DO $$
DECLARE constraint_name text;
BEGIN
    SELECT min(conname::text) INTO constraint_name FROM pg_constraint
    WHERE conrelid='client_project_tasks'::regclass AND contype='c'
      AND pg_get_constraintdef(oid) LIKE '%PLAN_CHANGE%'
      AND pg_get_constraintdef(oid) LIKE '%agent_id%';
    IF constraint_name IS NULL OR (SELECT count(*) FROM pg_constraint
        WHERE conrelid='client_project_tasks'::regclass AND contype='c'
          AND pg_get_constraintdef(oid) LIKE '%PLAN_CHANGE%'
          AND pg_get_constraintdef(oid) LIKE '%agent_id%') <> 1 THEN
        RAISE EXCEPTION '设备任务范围约束不唯一';
    END IF;
    EXECUTE format('ALTER TABLE client_project_tasks DROP CONSTRAINT %I', constraint_name);
END $$;
COMMENT ON COLUMN client_project_tasks.agent_id IS '历史模型任务的固定智能体标识，原生项目与浏览器任务为空';
ALTER TABLE client_project_tasks ADD CONSTRAINT chk_client_task_scope_v33 CHECK ((kind='SELECT_ROOT' AND project_id IS NULL AND run_id IS NULL AND agent_id IS NULL
            AND conversation_id IS NULL AND operation_id IS NULL AND command_id IS NULL)
        OR (kind IN ('LIST','READ','SEARCH') AND project_id IS NOT NULL AND run_id IS NULL
            AND agent_id IS NULL AND conversation_id IS NULL AND operation_id IS NULL
            AND command_id IS NULL)
        OR (kind='PLAN_CHANGE' AND project_id IS NOT NULL AND run_id IS NOT NULL
            AND conversation_id IS NOT NULL AND operation_id IS NULL
            AND command_id IS NULL)
        OR (kind='APPLY_CHANGE' AND project_id IS NOT NULL AND run_id IS NOT NULL
            AND conversation_id IS NOT NULL AND operation_id IS NOT NULL
            AND command_id IS NULL)
        OR (kind='LIST_TOOLCHAINS' AND project_id IS NOT NULL AND run_id IS NOT NULL
            AND conversation_id IS NOT NULL AND operation_id IS NULL
            AND command_id IS NULL)
        OR (kind='PLAN_COMMAND' AND project_id IS NOT NULL AND run_id IS NOT NULL
            AND conversation_id IS NOT NULL AND operation_id IS NULL
            AND command_id IS NULL)
        OR (kind IN ('RUN_COMMAND','COMMAND_STATUS','STOP_COMMAND')
            AND project_id IS NOT NULL AND run_id IS NOT NULL
            AND conversation_id IS NOT NULL AND operation_id IS NULL AND command_id IS NOT NULL));
