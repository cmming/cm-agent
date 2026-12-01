package com.cmagent.server.runtime;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.runtime.LocalProjectPathPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * 校验项目会话消息中附带的相对文件引用路径。
 *
 * <p>前端「引用到对话」只应向服务端传递当前项目内的相对路径定位提示；本组件不触碰磁盘、不预读文件内容、
 * 也不授予任何工具或文件读取权限。任何非法路径、目录遍历、受保护排除路径、越界数量或非项目会话传参
 * 均在进入运行前拒绝，并仅输出不含原始路径内容的脱敏诊断日志。</p>
 */
public final class ProjectFileReferenceValidator {
    /** 单轮消息允许引用的最大项目相对路径数量，避免提示词被过长路径清单污染。 */
    public static final int MAX_REFERENCED_PATHS = 8;

    private static final Logger log = LoggerFactory.getLogger(ProjectFileReferenceValidator.class);

    private ProjectFileReferenceValidator() {
    }

    /**
     * 校验并去重保序规范化本轮引用的项目相对路径。
     *
     * <p>调用方须先完成认证与会话归属核验；{@code principal} 与 {@code conversationId} 仅用于
     * 记录可检索的诊断上下文，绝不将原始非法路径写入日志或返回给前端。</p>
     *
     * @param rawPaths 请求体提交的原始路径列表，为空或 {@code null} 时返回空列表
     * @param projectContextActive 本轮是否实际绑定了受控项目上下文（本机项目或设备项目）
     * @param localClientSelected 本轮是否选择了配对设备模式（与项目上下文互斥）
     * @param principal 已认证可信主体，可为空（仅限无主体内部单测）
     * @param conversationId 当前会话标识，可为空
     * @param errorId 与请求关联的统一错误编号，为空时自动回退为 {@code -}
     * @return 规范化且去重保序的合法相对路径列表
     * @throws ResponseStatusException 当作用域不支持、数量超限或任一路径不合法/命中排除规则时抛出 400
     */
    public static List<String> validate(
            List<String> rawPaths,
            boolean projectContextActive,
            boolean localClientSelected,
            PrincipalRef principal,
            UUID conversationId,
            String errorId
    ) {
        if (rawPaths == null || rawPaths.isEmpty()) {
            return List.of();
        }
        String safeErrorId = errorId == null || errorId.isBlank() ? "-" : errorId;
        if (!projectContextActive || localClientSelected) {
            warn(safeErrorId, principal, conversationId, "NON_PROJECT_SCOPE", rawPaths.size());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "仅项目会话（未启用配对设备模式时）支持引用项目文件路径");
        }
        if (rawPaths.size() > MAX_REFERENCED_PATHS) {
            warn(safeErrorId, principal, conversationId, "TOO_MANY_PATHS", rawPaths.size());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "单次最多引用 " + MAX_REFERENCED_PATHS + " 个项目文件");
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String raw : rawPaths) {
            if (raw == null || raw.isBlank()) {
                warn(safeErrorId, principal, conversationId, "BLANK_PATH", rawPaths.size());
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "引用的项目文件路径不能为空");
            }
            String relative;
            try {
                // 严格复用项目统一路径策略：禁止绝对路径、.. 遍历、反斜杠、控制字符、超深路径及 Windows 保留设备名。
                relative = LocalProjectPathPolicy.requireRelative(raw.strip(), false);
            } catch (IllegalArgumentException invalid) {
                warn(safeErrorId, principal, conversationId, "INVALID_RELATIVE_PATH", rawPaths.size());
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "引用文件路径格式无效或包含不允许的目录遍历");
            }
            if (LocalProjectPathPolicy.excluded(relative)) {
                warn(safeErrorId, principal, conversationId, "EXCLUDED_PATH", rawPaths.size());
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "受保护或排除目录中的文件不允许引用到对话");
            }
            normalized.add(relative);
        }
        return List.copyOf(normalized);
    }

    private static void warn(String errorId, PrincipalRef principal, UUID conversationId, String reason, int count) {
        // 故意不记录原始路径字符串，避免探测请求将敏感文件名或畸形控制字符带入日志。
        log.warn("项目文件引用校验被拒绝。errorId={} operation=PROJECT_FILE_REFERENCE errorCode={} tenantId={} principalId={} resourceType=CONVERSATION resourceId={} reason={} count={}",
                errorId,
                ApiErrorCode.VALIDATION_FAILED.name(),
                principal == null ? "-" : principal.tenantId(),
                principal == null ? "-" : principal.principalId(),
                conversationId == null ? "-" : conversationId,
                reason,
                count);
    }
}
