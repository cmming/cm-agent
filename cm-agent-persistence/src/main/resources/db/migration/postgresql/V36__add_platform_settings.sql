-- 平台级热生效系统配置覆盖与全局乐观锁元数据；仅保存受控白名单运行策略，不承载密钥、密码或宿主路径。
CREATE TABLE platform_settings_meta (
    id SMALLINT NOT NULL PRIMARY KEY,
    version BIGINT NOT NULL,
    updated_by VARCHAR(200) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT ck_platform_settings_meta_id CHECK (id = 1),
    CONSTRAINT ck_platform_settings_meta_version CHECK (version >= 0)
);
COMMENT ON TABLE platform_settings_meta IS '平台级热生效系统配置的全局乐观锁版本号与最近变更元数据，全局固定单行';
COMMENT ON COLUMN platform_settings_meta.id IS '固定单行主键，恒为 1，用于串行化并发配置写入行锁';
COMMENT ON COLUMN platform_settings_meta.version IS '全局单调递增的乐观锁版本号，初始值为 0';
COMMENT ON COLUMN platform_settings_meta.updated_by IS '最近一次提交平台系统配置变更的可信认证主体标识';
COMMENT ON COLUMN platform_settings_meta.updated_at IS '最近一次提交平台系统配置变更的服务端 UTC 时间';

INSERT INTO platform_settings_meta (id, version, updated_by, updated_at)
VALUES (1, 0, 'system:bootstrap', CURRENT_TIMESTAMP);

CREATE TABLE platform_setting_overrides (
    setting_key VARCHAR(160) NOT NULL PRIMARY KEY,
    value_json TEXT NOT NULL,
    updated_by VARCHAR(200) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL
);
COMMENT ON TABLE platform_setting_overrides IS '平台级白名单热生效系统配置的在线覆盖明细，未出现于本表的项沿用部署基线值';
COMMENT ON COLUMN platform_setting_overrides.setting_key IS '规范配置键，对应服务端白名单中的完整配置属性名';
COMMENT ON COLUMN platform_setting_overrides.value_json IS '序列化后的非敏感配置覆盖值 JSON 文本，严禁保存凭据或密钥';
COMMENT ON COLUMN platform_setting_overrides.updated_by IS '最近一次修改该配置覆盖项的可信认证主体标识';
COMMENT ON COLUMN platform_setting_overrides.updated_at IS '最近一次修改该配置覆盖项的服务端 UTC 时间';

CREATE INDEX idx_platform_setting_overrides_updated
    ON platform_setting_overrides (updated_at, setting_key);

-- 仅登记平台级配置权限定义，不向既有租户角色自动赋权，须由部署或外部身份系统显式分配。
INSERT INTO permissions (code, description) VALUES
    ('settings:read', '查看平台系统配置与脱敏运行诊断状态'),
    ('settings:write', '在线修改平台白名单热生效系统配置并恢复默认值');
