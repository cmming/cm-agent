-- 放宽本机导入批次与单文件硬上限至 16 个文件（ordinal 0..15）、单文件 256 KiB、单批累计 512 KiB，
-- 与领域不变量 WorkspaceImportLimits 保持一致，不修改已发布 V23 迁移历史。
DO $$
DECLARE
    constraint_name TEXT;
BEGIN
    SELECT c.conname INTO constraint_name
    FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    WHERE n.nspname = current_schema()
      AND t.relname = 'workspace_imports'
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%total_bytes%'
    LIMIT 1;
    IF constraint_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE workspace_imports DROP CONSTRAINT %I', constraint_name);
    END IF;
END $$;

ALTER TABLE workspace_imports
    ADD CONSTRAINT chk_workspace_imports_version_total_bytes
        CHECK (version >= 1 AND total_bytes BETWEEN 1 AND 524288);
COMMENT ON COLUMN workspace_imports.total_bytes IS '预留明文字节（单批硬上限512KiB），实际密文删除后才归还配额';

DO $$
DECLARE
    constraint_name TEXT;
BEGIN
    SELECT c.conname INTO constraint_name
    FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    WHERE n.nspname = current_schema()
      AND t.relname = 'workspace_import_files'
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%size_bytes%'
    LIMIT 1;
    IF constraint_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE workspace_import_files DROP CONSTRAINT %I', constraint_name);
    END IF;
END $$;

ALTER TABLE workspace_import_files
    ADD CONSTRAINT chk_workspace_import_files_ordinal_size_bytes
        CHECK (ordinal BETWEEN 0 AND 15 AND size_bytes BETWEEN 1 AND 262144);
COMMENT ON COLUMN workspace_import_files.ordinal IS '固定清单顺序（0至15），用于重建相同摘要';
COMMENT ON COLUMN workspace_import_files.size_bytes IS '声明并须由实际读取复核的明文字节（单文件硬上限256KiB）';
