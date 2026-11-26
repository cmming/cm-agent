-- MySQL 更改外键列前先移除并随后恢复约束，历史 Agent 引用仍由数据库保护。
ALTER TABLE conversations DROP FOREIGN KEY fk_conversations_agent;
ALTER TABLE conversations MODIFY COLUMN agent_id CHAR(36) NULL COMMENT '旧会话固定智能体标识，原生项目会话为空';
ALTER TABLE conversations ADD CONSTRAINT fk_conversations_agent FOREIGN KEY (agent_id, tenant_id) REFERENCES agent_definitions (id, tenant_id);
ALTER TABLE conversations ADD COLUMN source_kind VARCHAR(20) NOT NULL DEFAULT 'AGENT' COMMENT '会话归属类型，历史项目会话保留 AGENT 来源';
ALTER TABLE conversations ADD COLUMN project_id CHAR(36) NULL COMMENT '原生项目标识软引用，服务端按来源和租户校验';
ALTER TABLE conversations ADD CONSTRAINT chk_conversation_chat_source CHECK (
    (source_kind='AGENT' AND agent_id IS NOT NULL AND project_id IS NULL)
    OR (source_kind='LOCAL_PROJECT' AND agent_id IS NULL AND project_id IS NOT NULL AND workspace_protocol=4)
    OR (source_kind='CLIENT_PROJECT' AND agent_id IS NULL AND project_id IS NOT NULL AND workspace_protocol=5)
);
-- MySQL 更改外键列前先移除并随后恢复约束，历史 Agent 引用仍由数据库保护。
ALTER TABLE runs DROP FOREIGN KEY fk_runs_agent;
ALTER TABLE runs MODIFY COLUMN agent_id CHAR(36) NULL COMMENT '旧运行固定智能体标识，原生项目运行为空';
ALTER TABLE runs ADD CONSTRAINT fk_runs_agent FOREIGN KEY (agent_id, tenant_id) REFERENCES agent_definitions (id, tenant_id);
ALTER TABLE runs ADD COLUMN source_kind VARCHAR(20) NOT NULL DEFAULT 'AGENT' COMMENT '运行归属类型，历史项目运行保留 AGENT 来源';
ALTER TABLE runs ADD COLUMN project_id CHAR(36) NULL COMMENT '原生项目标识软引用，服务端按来源和租户校验';
ALTER TABLE runs ADD CONSTRAINT chk_run_chat_source CHECK (
    (source_kind='AGENT' AND agent_id IS NOT NULL AND project_id IS NULL)
    OR (source_kind='LOCAL_PROJECT' AND agent_id IS NULL AND project_id IS NOT NULL AND workspace_protocol=4 AND run_kind='NORMAL')
    OR (source_kind='CLIENT_PROJECT' AND agent_id IS NULL AND project_id IS NOT NULL AND workspace_protocol=5 AND run_kind='NORMAL')
);
ALTER TABLE local_project_conversations MODIFY COLUMN agent_id VARCHAR(36) NULL COMMENT '历史会话的智能体软引用，原生项目来源为空';
ALTER TABLE local_project_runs MODIFY COLUMN agent_id VARCHAR(36) NULL COMMENT '历史会话的智能体软引用，原生项目来源为空';
ALTER TABLE client_project_conversations MODIFY COLUMN agent_id VARCHAR(36) NULL COMMENT '历史会话的智能体软引用，原生项目来源为空';
ALTER TABLE client_project_runs MODIFY COLUMN agent_id VARCHAR(36) NULL COMMENT '历史会话的智能体软引用，原生项目来源为空';
ALTER TABLE local_project_operations MODIFY COLUMN agent_id VARCHAR(36) NULL COMMENT '历史智能体标识，原生项目来源为空';
ALTER TABLE client_project_operations MODIFY COLUMN agent_id VARCHAR(36) NULL COMMENT '历史智能体标识，原生项目来源为空';
ALTER TABLE client_project_commands MODIFY COLUMN agent_id VARCHAR(36) NULL COMMENT '历史智能体标识，原生项目来源为空';
-- MySQL 更改外键列前先移除并随后恢复约束，历史 Agent 引用仍由数据库保护。
ALTER TABLE tool_approval_requests DROP FOREIGN KEY fk_tool_approval_requests_agent;
ALTER TABLE tool_approval_requests MODIFY COLUMN agent_id CHAR(36) NULL COMMENT '历史智能体标识，原生项目会话审批为空';
ALTER TABLE tool_approval_requests ADD CONSTRAINT fk_tool_approval_requests_agent FOREIGN KEY (agent_id, tenant_id) REFERENCES agent_definitions (id, tenant_id);
-- V29 第四条检查约束为设备任务形状；其余类别和状态约束保持不变。
ALTER TABLE client_project_tasks DROP CHECK client_project_tasks_chk_4;
ALTER TABLE client_project_tasks MODIFY COLUMN agent_id VARCHAR(36) NULL COMMENT '历史模型任务的固定智能体标识，原生项目与浏览器任务为空';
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
