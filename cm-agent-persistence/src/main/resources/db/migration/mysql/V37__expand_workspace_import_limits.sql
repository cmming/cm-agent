-- 放宽本机导入批次与单文件硬上限至 16 个文件（ordinal 0..15）、单文件 256 KiB、单批累计 512 KiB，
-- 与领域不变量 WorkspaceImportLimits 保持一致，不修改已发布 V23 迁移历史。
SET @cm_workspace_import_total_check = (
    SELECT tc.CONSTRAINT_NAME
    FROM information_schema.TABLE_CONSTRAINTS tc
    JOIN information_schema.CHECK_CONSTRAINTS cc
      ON tc.CONSTRAINT_SCHEMA = cc.CONSTRAINT_SCHEMA
     AND tc.CONSTRAINT_NAME = cc.CONSTRAINT_NAME
    WHERE tc.TABLE_SCHEMA = DATABASE()
      AND tc.TABLE_NAME = 'workspace_imports'
      AND tc.CONSTRAINT_TYPE = 'CHECK'
      AND cc.CHECK_CLAUSE LIKE '%total_bytes%'
    LIMIT 1
);
SET @cm_workspace_import_total_sql = CONCAT(
    'ALTER TABLE workspace_imports DROP CHECK `', @cm_workspace_import_total_check, '`'
);
PREPARE cm_workspace_import_total_stmt FROM @cm_workspace_import_total_sql;
EXECUTE cm_workspace_import_total_stmt;
DEALLOCATE PREPARE cm_workspace_import_total_stmt;

ALTER TABLE workspace_imports
    ADD CONSTRAINT chk_workspace_imports_version_total_bytes
        CHECK (version >= 1 AND total_bytes BETWEEN 1 AND 524288);
ALTER TABLE workspace_imports
    MODIFY COLUMN total_bytes BIGINT NOT NULL
        COMMENT '预留明文字节（单批硬上限512KiB），实际密文删除后才归还配额';

SET @cm_workspace_import_file_check = (
    SELECT tc.CONSTRAINT_NAME
    FROM information_schema.TABLE_CONSTRAINTS tc
    JOIN information_schema.CHECK_CONSTRAINTS cc
      ON tc.CONSTRAINT_SCHEMA = cc.CONSTRAINT_SCHEMA
     AND tc.CONSTRAINT_NAME = cc.CONSTRAINT_NAME
    WHERE tc.TABLE_SCHEMA = DATABASE()
      AND tc.TABLE_NAME = 'workspace_import_files'
      AND tc.CONSTRAINT_TYPE = 'CHECK'
      AND cc.CHECK_CLAUSE LIKE '%size_bytes%'
    LIMIT 1
);
SET @cm_workspace_import_file_sql = CONCAT(
    'ALTER TABLE workspace_import_files DROP CHECK `', @cm_workspace_import_file_check, '`'
);
PREPARE cm_workspace_import_file_stmt FROM @cm_workspace_import_file_sql;
EXECUTE cm_workspace_import_file_stmt;
DEALLOCATE PREPARE cm_workspace_import_file_stmt;

ALTER TABLE workspace_import_files
    ADD CONSTRAINT chk_workspace_import_files_ordinal_size_bytes
        CHECK (ordinal BETWEEN 0 AND 15 AND size_bytes BETWEEN 1 AND 262144);
ALTER TABLE workspace_import_files
    MODIFY COLUMN ordinal INTEGER NOT NULL
        COMMENT '固定清单顺序（0至15），用于重建相同摘要';
ALTER TABLE workspace_import_files
    MODIFY COLUMN size_bytes INTEGER NOT NULL
        COMMENT '声明并须由实际读取复核的明文字节（单文件硬上限256KiB）';
