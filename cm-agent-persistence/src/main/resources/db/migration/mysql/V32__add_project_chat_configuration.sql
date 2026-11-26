CREATE TABLE project_chat_configurations (
    tenant_id CHAR(36) NOT NULL COMMENT '项目归属租户标识',
    owner_id VARCHAR(255) NOT NULL COMMENT '项目所有者标识，读取时逐字校验',
    project_kind VARCHAR(16) NOT NULL COMMENT '项目来源，LOCAL 为服务端本机，CLIENT 为配对设备',
    project_id CHAR(36) NOT NULL COMMENT '项目软引用，服务端按来源和所有者核验',
    model_config_id CHAR(36) NOT NULL COMMENT '同租户模型配置标识',
    version BIGINT NOT NULL COMMENT '模型配置版本，用于并发更新和运行快照核对',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '配置创建时间',
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '配置最后更新时间',
    PRIMARY KEY (tenant_id, project_kind, project_id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (model_config_id, tenant_id) REFERENCES model_configs(id, tenant_id),
    CHECK (project_kind IN ('LOCAL', 'CLIENT')),
    CHECK (version >= 1)
) COMMENT='项目聊天模型配置，项目标识按来源指向本机或设备项目';
