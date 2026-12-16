package com.cmagent.server.service;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.SkillVersionView;
import com.cmagent.core.repository.SkillDefinitionRepository;
import com.cmagent.core.runtime.SkillAccessException;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.SkillProperties;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.web.SkillRequests;
import com.cmagent.server.web.SkillResponses;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 从宿主机本地 Codex 技能目录受控只读扫描、预检并导入候选技能的领域服务。
 *
 * <p>安全与治理边界：
 * <ol>
 *   <li>读取根目录仅来自启动期配置（{@code roots} 优先，否则 {@code $CODEX_HOME/skills}，
 *       最后回退 {@code ${user.home}/.codex/skills}），绝不接受客户端传入任意路径；</li>
 *   <li>遍历和读取全过程使用 {@link LinkOption#NOFOLLOW_LINKS}，并同时检查
 *       {@code isSymbolicLink() || isOther()} 以拦截 POSIX 符号链接与 Windows NTFS 联接点/重解析点；</li>
 *   <li>所有实际纳入导入的文件最终经 {@link SkillPackageParser#parseEntries} 走与 ZIP 上传同源的校验，
 *       被忽略的附属文件永不落库、不修改 {@code SKILL.md}，且不会读取超大忽略文件正文；</li>
 *   <li>响应、日志与审计仅包含受限相对 {@code sourceId} 与逻辑标签，严禁泄露宿主机绝对路径与文件正文。</li>
 * </ol>
 */
@Service
public class CodexSkillSourceService {

    private static final int MAX_SKILL_TREE_DEPTH = 16;
    private static final int MAX_SCAN_ENTRIES_FLOOR = 512;
    private static final Pattern SAFE_SEGMENT = Pattern.compile("^[A-Za-z0-9._-]+$");
    private static final Pattern ROOT_PREFIX = Pattern.compile("^r(\\d+):(.+)$");
    private static final Set<String> LOW_IMPACT_EXTENSIONS = Set.of(
            ".png", ".svg", ".jpg", ".jpeg", ".gif", ".webp", ".ico", ".bmp");
    private static final Set<String> LOW_IMPACT_FILENAMES = Set.of(
            "license", "license.txt", "license.md", "notice", "notice.txt", "copying", "copying.txt");
    private static final Set<String> HIGH_IMPACT_EXTENSIONS = Set.of(
            ".py", ".ts", ".tsx", ".mts", ".cts", ".mjs", ".ps1", ".bat", ".cmd",
            ".rb", ".go", ".rs", ".java", ".c", ".cpp", ".h", ".hpp",
            ".jar", ".exe", ".dll", ".so", ".dylib", ".wasm", ".bin");

    private final SkillProperties properties;
    private final SkillPackageParser parser;
    private final SkillDefinitionRepository definitions;
    private final SkillCandidateService candidates;
    private final AuditAppender audit;
    private final ErrorDiagnosticLogger diagnosticLogger;
    private final Supplier<String> codexHomeSupplier;
    private final Supplier<String> userHomeSupplier;

    /** 创建生产与测试上下文自动装配的 Codex 技能源服务。 */
    @Autowired
    public CodexSkillSourceService(
            SkillProperties properties,
            SkillPackageParser parser,
            SkillDefinitionRepository definitions,
            SkillCandidateService candidates,
            AuditAppender audit,
            ErrorDiagnosticLogger diagnosticLogger
    ) {
        this(properties, parser, definitions, candidates, audit, diagnosticLogger,
                () -> System.getenv("CODEX_HOME"),
                () -> System.getProperty("user.home"));
    }

    /** 供单元测试隔离环境变量与用户主目录的包级构造器。 */
    CodexSkillSourceService(
            SkillProperties properties,
            SkillPackageParser parser,
            SkillDefinitionRepository definitions,
            SkillCandidateService candidates,
            AuditAppender audit,
            ErrorDiagnosticLogger diagnosticLogger,
            Supplier<String> codexHomeSupplier,
            Supplier<String> userHomeSupplier
    ) {
        this.properties = Objects.requireNonNull(properties, "properties 不能为空");
        this.parser = Objects.requireNonNull(parser, "parser 不能为空");
        this.definitions = Objects.requireNonNull(definitions, "definitions 不能为空");
        this.candidates = Objects.requireNonNull(candidates, "candidates 不能为空");
        this.audit = Objects.requireNonNull(audit, "audit 不能为空");
        this.diagnosticLogger = Objects.requireNonNull(diagnosticLogger, "diagnosticLogger 不能为空");
        this.codexHomeSupplier = Objects.requireNonNull(codexHomeSupplier, "codexHomeSupplier 不能为空");
        this.userHomeSupplier = Objects.requireNonNull(userHomeSupplier, "userHomeSupplier 不能为空");
    }

    /**
     * 返回供控制台能力接口使用的本机 Codex 导入可用性投影。
     *
     * <p>此方法只探测已配置的逻辑根目录是否存在且为非符号链接目录，不扫描技能详情，也不返回宿主机绝对路径。</p>
     *
     * @return 脱敏的 Codex 导入能力视图
     */
    public SkillResponses.CodexImportCapabilities capabilities() {
        RootResolution resolution = resolveRoots();
        if (!properties.isEnabled()) {
            return new SkillResponses.CodexImportCapabilities(false, "当前服务端未开启技能写入功能", resolution.sourceLabel());
        }
        if (!properties.getCodexImport().isEnabled()) {
            return new SkillResponses.CodexImportCapabilities(false, "当前服务端未开启从本机 Codex 目录读取技能", resolution.sourceLabel());
        }
        if (resolution.roots().isEmpty()) {
            return new SkillResponses.CodexImportCapabilities(
                    false,
                    "未找到可读取的本机 Codex 技能目录（服务端需与 Codex 运行在同一台机器与用户下）",
                    resolution.sourceLabel());
        }
        return new SkillResponses.CodexImportCapabilities(true, "", resolution.sourceLabel());
    }

    /**
     * 受限扫描已配置的本机 Codex 技能目录并返回逐项预检清单。
     *
     * @param principal 已通过认证与 {@code skill:write} 授权的可信主体
     * @return 按分组与相对标识排序的技能预检列表
     */
    public SkillResponses.CodexSkillList list(PrincipalRef principal) {
        Objects.requireNonNull(principal, "principal 不能为空");
        requireEnabled();
        RootResolution resolution = resolveRoots();
        if (resolution.roots().isEmpty()) {
            throw unavailable("未找到可读取的本机 Codex 技能目录（服务端需与 Codex 同机运行）");
        }
        int maxListed = properties.getCodexImport().getMaxListedSkills();
        boolean multiRoot = resolution.roots().size() > 1;
        List<DiscoveredSkill> discovered = new ArrayList<>();
        boolean truncated = false;
        for (ResolvedRoot root : resolution.roots()) {
            if (discovered.size() >= maxListed) {
                truncated = true;
                break;
            }
            if (scanRoot(root, multiRoot, maxListed, discovered)) {
                truncated = true;
                break;
            }
        }
        discovered.sort(Comparator
                .comparing(DiscoveredSkill::group)
                .thenComparing(DiscoveredSkill::sourceId));
        SkillPackageLimits limits = properties.toPackageLimits();
        Set<String> allowedExtensions = normalizeAllowedExtensions();
        List<SkillResponses.CodexSkillItem> items = new ArrayList<>(discovered.size());
        for (DiscoveredSkill entry : discovered) {
            SkillInspection inspection = inspectSkill(principal, entry, limits, allowedExtensions);
            items.add(inspection.item());
        }
        return new SkillResponses.CodexSkillList(resolution.sourceLabel(), truncated, maxListed, items);
    }

    /**
     * 逐条核验并将选中的本机 Codex 技能导入为当前租户的默认停用候选技能。
     *
     * <p>单条失败不会回滚已成功导入的其他条目；每条均在导入瞬间重新读取磁盘内容并比对
     * {@code previewDigest}，防止预览与导入之间源文件变更导致意外入库。</p>
     *
     * @param principal 已通过认证与 {@code skill:write} 授权的可信主体
     * @param requests 经请求体校验的待导入条目（1 至 20 条）
     * @return 批量汇总与逐条结果
     */
    public SkillResponses.CodexImportBatchResult importSkills(
            PrincipalRef principal, List<SkillRequests.CodexImportItem> requests) {
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(requests, "requests 不能为空");
        requireEnabled();
        RootResolution resolution = resolveRoots();
        if (resolution.roots().isEmpty()) {
            throw unavailable("未找到可读取的本机 Codex 技能目录（服务端需与 Codex 同机运行）");
        }
        SkillPackageLimits limits = properties.toPackageLimits();
        Set<String> allowedExtensions = normalizeAllowedExtensions();
        boolean multiRoot = resolution.roots().size() > 1;

        List<SkillResponses.CodexImportItemResult> results = new ArrayList<>(requests.size());
        int createdCount = 0;
        int failedCount = 0;
        for (SkillRequests.CodexImportItem request : requests) {
            SkillResponses.CodexImportItemResult result = importSingle(
                    principal, resolution.roots(), multiRoot, request, limits, allowedExtensions);
            results.add(result);
            if ("CREATED".equals(result.status())) {
                createdCount++;
            } else {
                failedCount++;
            }
        }
        return new SkillResponses.CodexImportBatchResult(requests.size(), createdCount, failedCount, results);
    }

    private SkillResponses.CodexImportItemResult importSingle(
            PrincipalRef principal,
            List<ResolvedRoot> roots,
            boolean multiRoot,
            SkillRequests.CodexImportItem request,
            SkillPackageLimits limits,
            Set<String> allowedExtensions
    ) {
        String rawSourceId = request.sourceId() == null ? "" : request.sourceId().trim();
        String safeSourceId = sanitizeSourceIdForLog(rawSourceId);
        String errorId = UUID.randomUUID().toString();
        try {
            DiscoveredSkill target = resolveTargetSkill(roots, multiRoot, rawSourceId);
            SkillInspection inspection = inspectSkill(principal, target, limits, allowedExtensions);
            SkillResponses.CodexSkillItem item = inspection.item();
            if (item.status() == SkillResponses.CodexImportStatus.BLOCKED) {
                ApiErrorCode code = inspection.blockErrorCode() != null
                        ? inspection.blockErrorCode()
                        : (item.alreadyExists() ? ApiErrorCode.SKILL_CONFLICT : ApiErrorCode.SKILL_PACKAGE_INVALID);
                String reason = item.blockReasons().isEmpty() ? "该技能不满足导入条件" : item.blockReasons().getFirst();
                return failItem(principal, safeSourceId, item.name(), code, errorId, reason, null);
            }
            if (!Objects.equals(item.previewDigest(), request.previewDigest())) {
                return failItem(principal, safeSourceId, item.name(), ApiErrorCode.SKILL_CODEX_SOURCE_CHANGED, errorId,
                        "预览后源技能内容已变化，请重新刷新 Codex 列表后再导入", null);
            }
            if (item.status() == SkillResponses.CodexImportStatus.NEEDS_CONFIRMATION
                    && !request.confirmIgnoreUnsupported()) {
                return failItem(principal, safeSourceId, item.name(), ApiErrorCode.SKILL_RESOURCE_UNSUPPORTED, errorId,
                        "该技能包含不受支持的附属文件，请先查看清单并勾选确认忽略后再导入", null);
            }
            SkillVersionView created = candidates.createCandidate(principal, inspection.parsedPackage());
            // 来源追溯仅写入受限相对标识与计数统计，严禁记录宿主机绝对路径或文件正文。
            String auditMessage = String.format(
                    "已从本机 Codex 技能目录导入候选技能（sourceId=%s, group=%s, includedFiles=%d, ignoredFiles=%d）",
                    item.sourceId(), item.group().name(), item.includedFileCount(), item.ignoredFiles().size());
            audit.append(principal.tenantId(), principal.principalId(), "SKILL_CODEX_IMPORT",
                    "SKILL", created.definition().id().toString(), "SUCCEEDED", auditMessage);
            return new SkillResponses.CodexImportItemResult(
                    item.sourceId(),
                    "CREATED",
                    created.definition().id(),
                    created.definition().name(),
                    created.version().versionNo(),
                    item.ignoredFiles().size(),
                    null,
                    null,
                    item.ignoredFiles().isEmpty()
                            ? "已导入为未启用候选技能"
                            : "已忽略 " + item.ignoredFiles().size() + " 个不受支持文件并导入为未启用候选技能");
        } catch (SkillAccessException failure) {
            String failureErrorId = failure.errorId() == null || failure.errorId().isBlank()
                    ? errorId : failure.errorId();
            return failItem(principal, safeSourceId, null, failure.code(), failureErrorId,
                    failure.safeMessage(), null);
        } catch (RuntimeException failure) {
            return failItem(principal, safeSourceId, null, ApiErrorCode.INTERNAL_ERROR, errorId,
                    "导入 Codex 技能失败，请凭错误编号联系管理员排查", failure);
        }
    }

    private SkillResponses.CodexImportItemResult failItem(
            PrincipalRef principal,
            String safeSourceId,
            String skillName,
            ApiErrorCode code,
            String errorId,
            String safeMessage,
            Throwable unexpected
    ) {
        // 统一在最终条目边界记录一次结构化诊断日志，避免跨层重复打印堆栈或泄露宿主机路径。
        ErrorDiagnosticLogger.DiagnosticContext context = new ErrorDiagnosticLogger.DiagnosticContext(
                errorId, "skill-codex-import", code.name(),
                principal.tenantId().toString(), principal.principalId(),
                "-", "-", "-", "-", "codex-skill-source");
        if (unexpected != null) {
            diagnosticLogger.error(context, unexpected, "SKILL_CODEX_SOURCE", safeSourceId);
        } else {
            diagnosticLogger.error(context, safeMessage + "（sourceId=" + safeSourceId + "）");
        }
        return new SkillResponses.CodexImportItemResult(
                safeSourceId, "FAILED", null, skillName, null, 0, code, errorId, safeMessage);
    }

    private DiscoveredSkill resolveTargetSkill(List<ResolvedRoot> roots, boolean multiRoot, String rawSourceId) {
        if (rawSourceId.isBlank() || rawSourceId.length() > 240
                || rawSourceId.contains("\\") || rawSourceId.startsWith("/") || rawSourceId.endsWith("/")) {
            throw invalidSourceId();
        }
        int rootIndex = 0;
        String relative = rawSourceId;
        if (multiRoot) {
            var matcher = ROOT_PREFIX.matcher(rawSourceId);
            if (!matcher.matches()) {
                throw invalidSourceId();
            }
            try {
                rootIndex = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ex) {
                throw invalidSourceId();
            }
            relative = matcher.group(2);
        } else if (rawSourceId.contains(":")) {
            throw invalidSourceId();
        }
        if (rootIndex < 0 || rootIndex >= roots.size()) {
            throw invalidSourceId();
        }
        String[] segments = relative.split("/", -1);
        if (segments.length < 1 || segments.length > 2) {
            throw invalidSourceId();
        }
        for (String segment : segments) {
            if (segment.isBlank() || ".".equals(segment) || "..".equals(segment)
                    || !SAFE_SEGMENT.matcher(segment).matches()) {
                throw invalidSourceId();
            }
        }
        ResolvedRoot root = roots.get(rootIndex);
        Path current = root.realPath();
        for (String segment : segments) {
            current = current.resolve(segment);
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new SkillAccessException(ApiErrorCode.SKILL_NOT_FOUND,
                        "指定的 Codex 技能不存在或已被移除", UUID.randomUUID().toString(), false);
            }
            if (isSymlinkOrReparsePoint(current)) {
                throw new SkillAccessException(ApiErrorCode.SKILL_PACKAGE_INVALID,
                        "目标技能目录包含符号链接或重解析点，禁止读取", UUID.randomUUID().toString(), false);
            }
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                throw new SkillAccessException(ApiErrorCode.SKILL_PACKAGE_INVALID,
                        "指定的 Codex 技能路径不是目录", UUID.randomUUID().toString(), false);
            }
        }
        Path realSkillDir;
        try {
            realSkillDir = current.toRealPath();
        } catch (IOException ex) {
            throw unavailable("无法核验目标 Codex 技能目录");
        }
        if (!realSkillDir.startsWith(root.realPath()) || realSkillDir.equals(root.realPath())) {
            throw new SkillAccessException(ApiErrorCode.SKILL_PACKAGE_INVALID,
                    "目标技能目录超出允许的 Codex 根目录范围", UUID.randomUUID().toString(), false);
        }
        SkillResponses.CodexSkillGroup group = segments.length == 2 && ".system".equals(segments[0])
                ? SkillResponses.CodexSkillGroup.SYSTEM
                : SkillResponses.CodexSkillGroup.USER;
        String dirName = segments[segments.length - 1];
        return new DiscoveredSkill(rawSourceId, group, dirName, root.realPath(), realSkillDir);
    }

    private boolean scanRoot(
            ResolvedRoot root,
            boolean multiRoot,
            int maxListed,
            List<DiscoveredSkill> discovered
    ) {
        List<Path> level1 = listDirectChildrenSorted(root.realPath());
        for (Path child : level1) {
            if (discovered.size() >= maxListed) {
                return true;
            }
            if (isSymlinkOrReparsePoint(child) || !Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            String childName = child.getFileName().toString();
            if (!SAFE_SEGMENT.matcher(childName).matches()) {
                continue;
            }
            if (hasDirectRegularSkillMd(child)) {
                Path realChild = toVerifiedRealChild(root.realPath(), child);
                if (realChild != null) {
                    discovered.add(new DiscoveredSkill(
                            encodeSourceId(multiRoot, root.index(), childName),
                            SkillResponses.CodexSkillGroup.USER,
                            childName,
                            root.realPath(),
                            realChild));
                }
                continue;
            }
            // 仅在第一层目录自身不是技能时向下扫描一层（覆盖 .system/<name> 等受控两层结构）。
            List<Path> level2 = listDirectChildrenSorted(child);
            for (Path grandChild : level2) {
                if (discovered.size() >= maxListed) {
                    return true;
                }
                if (isSymlinkOrReparsePoint(grandChild) || !Files.isDirectory(grandChild, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                String grandName = grandChild.getFileName().toString();
                if (!SAFE_SEGMENT.matcher(grandName).matches()) {
                    continue;
                }
                if (!hasDirectRegularSkillMd(grandChild)) {
                    continue;
                }
                Path realGrandChild = toVerifiedRealChild(root.realPath(), grandChild);
                if (realGrandChild != null) {
                    SkillResponses.CodexSkillGroup group = ".system".equals(childName)
                            ? SkillResponses.CodexSkillGroup.SYSTEM
                            : SkillResponses.CodexSkillGroup.USER;
                    discovered.add(new DiscoveredSkill(
                            encodeSourceId(multiRoot, root.index(), childName + "/" + grandName),
                            group,
                            grandName,
                            root.realPath(),
                            realGrandChild));
                }
            }
        }
        return false;
    }

    private SkillInspection inspectSkill(
            PrincipalRef principal,
            DiscoveredSkill target,
            SkillPackageLimits limits,
            Set<String> allowedExtensions
    ) {
        List<String> blockReasons = new ArrayList<>();
        ApiErrorCode blockErrorCode = null;
        List<IgnoredEntry> ignoredEntries = new ArrayList<>();
        Map<String, byte[]> includedFiles = new LinkedHashMap<>();
        Set<String> caseInsensitivePaths = new HashSet<>();
        int maxScanEntries = Math.max(limits.fileCount() * 2, MAX_SCAN_ENTRIES_FLOOR);
        int scannedEntries = 0;
        long includedBytes = 0;
        int skillMdCount = 0;

        Deque<DirFrame> stack = new ArrayDeque<>();
        stack.push(new DirFrame(target.realDir(), "", 0));

        while (!stack.isEmpty() && blockReasons.isEmpty()) {
            DirFrame frame = stack.pop();
            if (frame.depth() > MAX_SKILL_TREE_DEPTH) {
                blockReasons.add("技能目录嵌套层级超过安全上限（" + MAX_SKILL_TREE_DEPTH + " 层）");
                blockErrorCode = ApiErrorCode.SKILL_PACKAGE_INVALID;
                break;
            }
            List<Path> children = listDirectChildrenSorted(frame.dir());
            for (Path child : children) {
                if (++scannedEntries > maxScanEntries) {
                    blockReasons.add("技能目录条目总数超过扫描上限（" + maxScanEntries + " 个）");
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_TOO_LARGE;
                    break;
                }
                BasicFileAttributes attrs;
                try {
                    attrs = Files.readAttributes(child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                } catch (IOException ex) {
                    blockReasons.add("技能目录包含不可读取的条目");
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_INVALID;
                    break;
                }
                // Windows NTFS 联接点与挂载点在 Java NIO 中 isSymbolicLink() 可能返回 false 但 isOther() 为 true，
                // 因此必须同时阻断两者，防止通过目录联接逃逸出 Codex 根目录。
                if (attrs.isSymbolicLink() || attrs.isOther()) {
                    blockReasons.add("技能目录包含符号链接或重解析点，出于安全策略禁止导入");
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_INVALID;
                    break;
                }
                String fileName = child.getFileName().toString();
                String relativePath = frame.relativePrefix().isEmpty()
                        ? fileName : frame.relativePrefix() + "/" + fileName;
                if (relativePath.length() > limits.pathLength() || hasUnsafePathChars(relativePath)) {
                    blockReasons.add("技能包含不安全或超长相对路径：" + truncatePathForMessage(relativePath));
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_INVALID;
                    break;
                }
                if (!caseInsensitivePaths.add(relativePath.toLowerCase(Locale.ROOT))) {
                    blockReasons.add("技能目录存在大小写冲突的路径：" + relativePath);
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_INVALID;
                    break;
                }
                if (attrs.isDirectory()) {
                    // 跳过常见巨型依赖或版本控制目录时仍按点目录/忽略处理，避免无界展开；
                    // 若普通子目录内含符号链接仍会在进入后立即被拦截。
                    stack.push(new DirFrame(child, relativePath, frame.depth() + 1));
                    continue;
                }
                if (!attrs.isRegularFile()) {
                    blockReasons.add("技能目录包含非普通文件条目");
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_INVALID;
                    break;
                }
                long fileSize = attrs.size();
                if ("SKILL.md".equals(relativePath) || relativePath.endsWith("/SKILL.md")) {
                    skillMdCount++;
                    if (skillMdCount > 1 || !"SKILL.md".equals(relativePath)) {
                        blockReasons.add("技能目录必须且只能在根目录包含一个 SKILL.md");
                        blockErrorCode = ApiErrorCode.SKILL_PACKAGE_INVALID;
                        break;
                    }
                    if (fileSize > limits.instructionBytes()) {
                        blockReasons.add("SKILL.md 超过大小上限（当前 " + formatBytes(fileSize)
                                + "，上限 " + formatBytes(limits.instructionBytes()) + "）");
                        blockErrorCode = ApiErrorCode.SKILL_PACKAGE_TOO_LARGE;
                        break;
                    }
                    byte[] bytes = readBoundedOrNull(child, limits.instructionBytes());
                    if (bytes == null) {
                        blockReasons.add("SKILL.md 无法读取或在读取过程中超过大小上限");
                        blockErrorCode = ApiErrorCode.SKILL_PACKAGE_TOO_LARGE;
                        break;
                    }
                    includedBytes += bytes.length;
                    if (includedBytes > limits.expandedBytes()) {
                        blockReasons.add("技能纳入导入的文本总大小超过上限（上限 " + formatBytes(limits.expandedBytes()) + "）");
                        blockErrorCode = ApiErrorCode.SKILL_PACKAGE_TOO_LARGE;
                        break;
                    }
                    includedFiles.put(relativePath, bytes);
                    continue;
                }

                // 点文件或不在当前扩展名白名单中的附属文件归入“需确认忽略”，不读取超大忽略文件正文。
                if (hasDotSegment(relativePath) || !isAllowedExtension(relativePath, allowedExtensions)) {
                    IgnoredClassification classified = classifyIgnoredFile(relativePath);
                    ignoredEntries.add(new IgnoredEntry(
                            new SkillResponses.CodexIgnoredFile(relativePath, fileSize, classified.impact(), classified.reason()),
                            attrs.lastModifiedTime().toMillis()));
                    continue;
                }
                if (includedFiles.size() >= limits.fileCount()) {
                    blockReasons.add("技能纳入导入的普通文件数超过上限（上限 " + limits.fileCount() + " 个）");
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_TOO_LARGE;
                    break;
                }
                if (fileSize > limits.resourceBytes()) {
                    blockReasons.add("资源文件 " + relativePath + " 超过单文件大小上限（当前 "
                            + formatBytes(fileSize) + "，上限 " + formatBytes(limits.resourceBytes()) + "）");
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_TOO_LARGE;
                    break;
                }
                byte[] bytes = readBoundedOrNull(child, limits.resourceBytes());
                if (bytes == null) {
                    blockReasons.add("资源文件 " + relativePath + " 无法读取或超过单文件大小上限");
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_TOO_LARGE;
                    break;
                }
                includedBytes += bytes.length;
                if (includedBytes > limits.expandedBytes()) {
                    blockReasons.add("技能纳入导入的文本总大小超过上限（上限 " + formatBytes(limits.expandedBytes()) + "）");
                    blockErrorCode = ApiErrorCode.SKILL_PACKAGE_TOO_LARGE;
                    break;
                }
                includedFiles.put(relativePath, bytes);
            }
        }

        if (blockReasons.isEmpty() && !includedFiles.containsKey("SKILL.md")) {
            blockReasons.add("技能目录缺少入口文件 SKILL.md");
            blockErrorCode = ApiErrorCode.SKILL_PACKAGE_INVALID;
        }

        ignoredEntries.sort(Comparator.comparing(entry -> entry.view().path()));
        List<SkillResponses.CodexIgnoredFile> ignoredViews = ignoredEntries.stream()
                .map(IgnoredEntry::view)
                .toList();

        ParsedSkillPackage parsed = null;
        String resolvedName = target.directoryName();
        String resolvedDescription = "";
        boolean alreadyExists = false;

        if (blockReasons.isEmpty()) {
            try {
                // 直接复用 ZIP 导入同源解析器，确保 frontmatter、依赖声明、UTF-8 编码和摘要完全一致。
                parsed = parser.parseEntries(includedFiles, limits);
                resolvedName = parsed.name();
                resolvedDescription = parsed.description();
                if (definitions.findByName(principal.tenantId(), parsed.name()).isPresent()) {
                    alreadyExists = true;
                    blockReasons.add("当前租户已存在同名技能“" + parsed.name() + "”，如需升级请在详情中使用“上传新版本”");
                    blockErrorCode = ApiErrorCode.SKILL_CONFLICT;
                }
            } catch (SkillAccessException ex) {
                blockReasons.add(ex.safeMessage());
                blockErrorCode = ex.code();
            }
        }

        SkillResponses.CodexImportStatus status;
        String previewDigest = "";
        if (!blockReasons.isEmpty() || parsed == null) {
            status = SkillResponses.CodexImportStatus.BLOCKED;
        } else {
            status = ignoredViews.isEmpty()
                    ? SkillResponses.CodexImportStatus.IMPORTABLE
                    : SkillResponses.CodexImportStatus.NEEDS_CONFIRMATION;
            previewDigest = computePreviewDigest(target.sourceId(), parsed.sha256(), ignoredEntries);
        }

        SkillResponses.CodexSkillItem item = new SkillResponses.CodexSkillItem(
                target.sourceId(),
                target.group(),
                target.directoryName(),
                resolvedName,
                resolvedDescription,
                status,
                alreadyExists,
                includedFiles.size(),
                includedBytes,
                ignoredViews,
                blockReasons,
                previewDigest);
        return new SkillInspection(item, parsed, blockErrorCode);
    }

    private RootResolution resolveRoots() {
        List<String> configured = properties.getCodexImport().getRoots();
        List<Path> candidatesPaths = new ArrayList<>();
        String label;
        if (configured != null && !configured.isEmpty()) {
            for (String item : configured) {
                if (item != null && !item.isBlank()) {
                    candidatesPaths.add(Path.of(item.trim()));
                }
            }
            label = candidatesPaths.size() > 1 ? "已配置的本机 Codex 技能目录" : "已配置的 Codex 技能目录";
        } else {
            String codexHome = codexHomeSupplier.get();
            if (codexHome != null && !codexHome.isBlank()) {
                candidatesPaths.add(Path.of(codexHome.trim(), "skills"));
                label = "$CODEX_HOME/skills";
            } else {
                String userHome = userHomeSupplier.get();
                if (userHome != null && !userHome.isBlank()) {
                    candidatesPaths.add(Path.of(userHome.trim(), ".codex", "skills"));
                }
                label = "~/.codex/skills";
            }
        }
        List<ResolvedRoot> usable = new ArrayList<>();
        for (Path raw : candidatesPaths) {
            try {
                if (!Files.exists(raw, LinkOption.NOFOLLOW_LINKS)
                        || isSymlinkOrReparsePoint(raw)
                        || !Files.isDirectory(raw, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                Path real = raw.toRealPath();
                usable.add(new ResolvedRoot(usable.size(), real));
            } catch (IOException ignored) {
                // 根目录不可访问时按不可用处理，不将异常中的绝对路径对外返回。
            }
        }
        return new RootResolution(label, List.copyOf(usable));
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new SkillAccessException(ApiErrorCode.SKILL_FEATURE_DISABLED,
                    "技能管理功能未开启", UUID.randomUUID().toString(), false);
        }
        if (!properties.getCodexImport().isEnabled()) {
            throw new SkillAccessException(ApiErrorCode.SKILL_FEATURE_DISABLED,
                    "从本机 Codex 目录读取技能功能未开启", UUID.randomUUID().toString(), false);
        }
    }

    private Set<String> normalizeAllowedExtensions() {
        return properties.getAllowedResourceTypes().stream()
                .map(type -> type.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static boolean hasDirectRegularSkillMd(Path directory) {
        Path skillMd = directory.resolve("SKILL.md");
        if (!Files.exists(skillMd, LinkOption.NOFOLLOW_LINKS) || isSymlinkOrReparsePoint(skillMd)) {
            return false;
        }
        return Files.isRegularFile(skillMd, LinkOption.NOFOLLOW_LINKS);
    }

    private static Path toVerifiedRealChild(Path realRoot, Path child) {
        try {
            Path real = child.toRealPath();
            return real.startsWith(realRoot) && !real.equals(realRoot) ? real : null;
        } catch (IOException ex) {
            return null;
        }
    }

    private static List<Path> listDirectChildrenSorted(Path dir) {
        List<Path> result = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path path : stream) {
                result.add(path);
            }
        } catch (IOException ex) {
            return List.of();
        }
        result.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return result;
    }

    private static boolean isSymlinkOrReparsePoint(Path path) {
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attrs.isSymbolicLink() || attrs.isOther();
        } catch (IOException ex) {
            return true;
        }
    }

    private static byte[] readBoundedOrNull(Path file, int maxBytes) {
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    return null;
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        } catch (IOException ex) {
            return null;
        }
    }

    private static boolean hasDotSegment(String relativePath) {
        for (String segment : relativePath.split("/", -1)) {
            if (segment.startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAllowedExtension(String relativePath, Set<String> allowedExtensions) {
        String lower = relativePath.toLowerCase(Locale.ROOT);
        return allowedExtensions.stream().anyMatch(lower::endsWith);
    }

    private static IgnoredClassification classifyIgnoredFile(String relativePath) {
        String lower = relativePath.toLowerCase(Locale.ROOT);
        int slash = lower.lastIndexOf('/');
        String fileName = slash >= 0 ? lower.substring(slash + 1) : lower;
        if (hasDotSegment(relativePath)) {
            return new IgnoredClassification(SkillResponses.CodexIgnoredImpact.LOW, "隐藏点文件或工具标记文件，不纳入技能包");
        }
        if (LOW_IMPACT_FILENAMES.contains(fileName)) {
            return new IgnoredClassification(SkillResponses.CodexIgnoredImpact.LOW, "许可证或声明文件，不纳入技能包");
        }
        int dot = fileName.lastIndexOf('.');
        String ext = dot > 0 ? fileName.substring(dot) : "";
        if (LOW_IMPACT_EXTENSIONS.contains(ext)) {
            return new IgnoredClassification(SkillResponses.CodexIgnoredImpact.LOW, "图标或图片资源，CM Agent 技能仅导入文本资源");
        }
        if (lower.startsWith("scripts/") || lower.startsWith("tests/") || lower.startsWith("bin/")
                || HIGH_IMPACT_EXTENSIONS.contains(ext) || ext.isEmpty()) {
            String reason = ext.equals(".py")
                    ? "Python 脚本（当前沙箱未启用，不在允许扩展名白名单内）；忽略后可能导致技能引用的脚本缺失"
                    : "脚本、源码或无扩展名可执行文件，不在允许文本白名单内；忽略后可能导致指令引用的步骤不完整";
            return new IgnoredClassification(SkillResponses.CodexIgnoredImpact.HIGH, reason);
        }
        return new IgnoredClassification(SkillResponses.CodexIgnoredImpact.HIGH, "不在服务端允许的文本扩展名白名单内");
    }

    private static String computePreviewDigest(String sourceId, String parsedSha256, List<IgnoredEntry> ignoredEntries) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateDigest(digest, "codex-preview-v1");
            updateDigest(digest, sourceId);
            updateDigest(digest, parsedSha256);
            for (IgnoredEntry entry : ignoredEntries) {
                updateDigest(digest, entry.view().path());
                updateDigest(digest, Long.toString(entry.view().byteLength()));
                updateDigest(digest, Long.toString(entry.lastModifiedMillis()));
                updateDigest(digest, entry.view().impact().name());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JDK 缺少 SHA-256", ex);
        }
    }

    private static void updateDigest(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static String encodeSourceId(boolean multiRoot, int rootIndex, String relative) {
        return multiRoot ? "r" + rootIndex + ":" + relative : relative;
    }

    private static boolean hasUnsafePathChars(String relativePath) {
        if (relativePath.contains("\\") || relativePath.contains(":")
                || relativePath.startsWith("/") || relativePath.endsWith("/")) {
            return true;
        }
        for (int i = 0; i < relativePath.length(); i++) {
            char ch = relativePath.charAt(i);
            if (ch < 0x20 || ch == 0x7f) {
                return true;
            }
        }
        for (String segment : relativePath.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static String sanitizeSourceIdForLog(String raw) {
        if (raw == null || raw.isBlank()) {
            return "-";
        }
        String cleaned = raw.replaceAll("[^A-Za-z0-9._:/-]", "_");
        return cleaned.length() > 120 ? cleaned.substring(0, 120) : cleaned;
    }

    private static String truncatePathForMessage(String value) {
        return value.length() > 80 ? value.substring(0, 80) + "..." : value;
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        if (bytes >= 1024L) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return bytes + " B";
    }

    private static SkillAccessException unavailable(String safeMessage) {
        return new SkillAccessException(ApiErrorCode.SKILL_CODEX_SOURCE_UNAVAILABLE,
                safeMessage, UUID.randomUUID().toString(), false);
    }

    private static SkillAccessException invalidSourceId() {
        return new SkillAccessException(ApiErrorCode.SKILL_PACKAGE_INVALID,
                "无效的 Codex 技能标识", UUID.randomUUID().toString(), false);
    }

    private record ResolvedRoot(int index, Path realPath) {
    }

    private record RootResolution(String sourceLabel, List<ResolvedRoot> roots) {
    }

    private record DiscoveredSkill(String sourceId, SkillResponses.CodexSkillGroup group,
                                   String directoryName, Path rootPath, Path realDir) {
    }

    private record DirFrame(Path dir, String relativePrefix, int depth) {
    }

    private record IgnoredClassification(SkillResponses.CodexIgnoredImpact impact, String reason) {
    }

    private record IgnoredEntry(SkillResponses.CodexIgnoredFile view, long lastModifiedMillis) {
    }

    private record SkillInspection(SkillResponses.CodexSkillItem item, ParsedSkillPackage parsedPackage,
                                   ApiErrorCode blockErrorCode) {
    }
}
