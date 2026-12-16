package com.cmagent.server.config;

import com.cmagent.server.service.SkillPackageLimits;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;
import org.springframework.boot.convert.DataSizeUnit;
import org.springframework.util.unit.DataSize;
import org.springframework.util.unit.DataUnit;

import java.util.List;

/**
 * 技能上传和运行预算配置；部署值可在服务端明确规定的硬上限内调整。
 *
 * <p>限制不能由技能包元数据覆盖。默认值与硬上限分开：部署者可以收紧预算，
 * 或在硬上限内按实际包体量调整；超过硬上限仍拒绝启动，不能静默解除资源边界。</p>
 */
@ConfigurationProperties(prefix = "cm-agent.skills")
public class SkillProperties {

    // 使用 Spring DataSize 并显式标注 DataUnit.BYTES，确保无单位纯数字（如 4194304）继续按字节解析，
    // 同时支持 4MB / 32KB 等 1024 进制带单位写法；采用简单类名 DataSize.ofXxx(...) 确保
    // spring-boot-configuration-processor 静态提取带单位的默认值。
    /** 是否允许新增、更新、启用和绑定技能。 */
    private volatile boolean enabled;
    /** ZIP 内允许导入的文本资源扩展名白名单；沙箱启用时运行时自动补充允许 .py。 */
    private volatile List<String> allowedResourceTypes = List.of(
            ".md", ".txt", ".json", ".yaml", ".yml", ".csv");
    /** ZIP 上传默认 4MB，部署配置最多允许 16MB；解压后的总大小另行限制。 */
    @DataSizeUnit(DataUnit.BYTES)
    private volatile DataSize maxZipBytes = DataSize.ofMegabytes(4);
    /** ZIP 解压后全部文本文件的总大小上限，默认 4MB。 */
    @DataSizeUnit(DataUnit.BYTES)
    private volatile DataSize maxExpandedBytes = DataSize.ofMegabytes(4);
    /** ZIP 默认最多 256 个文件，部署配置最多允许 512 个文件。 */
    private volatile int maxFiles = 256;
    /** 单个技能 SKILL.md 指令正文的 UTF-8 大小上限，默认 32KB。 */
    @DataSizeUnit(DataUnit.BYTES)
    private volatile DataSize maxInstructionBytes = DataSize.ofKilobytes(32);
    /** 单资源默认 256KB，部署配置最多允许 1MB，不代表单 Run 的累计预算。 */
    @DataSizeUnit(DataUnit.BYTES)
    private volatile DataSize maxResourceBytes = DataSize.ofKilobytes(256);
    /** 技能包内单个资源相对路径的最大字符长度，默认 240。 */
    private volatile int maxPathLength = 240;
    /** 单个 Agent 最多可绑定的技能数量上限，默认 20。 */
    private volatile int maxBoundSkills = 20;
    /** 单次 Run 固定技能快照准备的文本总大小上限，默认 8MB。 */
    @DataSizeUnit(DataUnit.BYTES)
    private volatile DataSize maxRunBytes = DataSize.ofMegabytes(8);
    /** 单次 Run 累计加载技能正文或准备沙箱资源的尝试次数上限，默认 32。 */
    private volatile int maxLoadAttempts = 32;
    /** 单 Run 累计读取及沙箱准备预算默认与硬上限均为 16MB，重复准备仍累计扣减。 */
    @DataSizeUnit(DataUnit.BYTES)
    private volatile DataSize maxLoadedBytes = DataSize.ofMegabytes(16);
    /** 独立的执行策略；默认关闭，不由技能包修改。嵌套注解让元数据处理器展开独立类，不改变JVM配置绑定。 */
    @NestedConfigurationProperty
    private final SkillSandboxProperties sandbox = new SkillSandboxProperties();
    /** 从宿主机本地 Codex 技能目录只读导入的启动期配置；不纳入热生效。 */
    @NestedConfigurationProperty
    private final SkillCodexImportProperties codexImport = new SkillCodexImportProperties();

    /** @return 是否允许新增、更新、启用和绑定技能 */
    public boolean isEnabled() { return enabled; }
    /** @param enabled 是否启用技能写入能力 */
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    /** @return 部署或热配置原始声明的扩展名列表（不含沙箱隐式补入的 {@code .py}） */
    public List<String> getConfiguredAllowedResourceTypes() {
        return allowedResourceTypes;
    }

    /** @return ZIP 内允许的文本资源扩展名；沙箱启用时补入 {@code .py}，{@code SKILL.md} 始终保留 */
    public List<String> getAllowedResourceTypes() {
        if (!sandbox.isEnabled() || allowedResourceTypes.contains(".py")) return allowedResourceTypes;
        return java.util.stream.Stream.concat(allowedResourceTypes.stream(), java.util.stream.Stream.of(".py"))
                .toList();
    }
    /** @return 仅由部署环境绑定的沙箱配置 */
    public SkillSandboxProperties getSandbox() { return sandbox; }
    /** @return 仅在启动期绑定的本机 Codex 技能导入配置 */
    public SkillCodexImportProperties getCodexImport() { return codexImport; }
    /** @param allowedResourceTypes 部署环境显式允许的文本资源扩展名 */
    public void setAllowedResourceTypes(List<String> allowedResourceTypes) {
        this.allowedResourceTypes = List.copyOf(allowedResourceTypes);
    }
    /** @return ZIP 上传大小上限 */
    public DataSize getMaxZipBytes() { return maxZipBytes; }
    /** @return ZIP 上传精确字节上限 */
    public int maxZipBytes() { return toIntBytes("max-zip-bytes", maxZipBytes); }
    /** @param value ZIP 上传大小上限 */
    public void setMaxZipBytes(DataSize value) { this.maxZipBytes = value; }
    /** @return 解压文本总大小上限 */
    public DataSize getMaxExpandedBytes() { return maxExpandedBytes; }
    /** @return 解压文本精确总字节上限 */
    public int maxExpandedBytes() { return toIntBytes("max-expanded-bytes", maxExpandedBytes); }
    /** @param value 解压文本总大小上限 */
    public void setMaxExpandedBytes(DataSize value) { this.maxExpandedBytes = value; }
    /** @return 普通文件数量上限 */
    public int getMaxFiles() { return maxFiles; }
    /** @param value 普通文件数量上限 */
    public void setMaxFiles(int value) { this.maxFiles = value; }
    /** @return SKILL.md 大小上限 */
    public DataSize getMaxInstructionBytes() { return maxInstructionBytes; }
    /** @return SKILL.md 精确字节上限 */
    public int maxInstructionBytes() { return toIntBytes("max-instruction-bytes", maxInstructionBytes); }
    /** @param value SKILL.md 大小上限 */
    public void setMaxInstructionBytes(DataSize value) { this.maxInstructionBytes = value; }
    /** @return 单个资源大小上限 */
    public DataSize getMaxResourceBytes() { return maxResourceBytes; }
    /** @return 单个资源精确字节上限 */
    public int maxResourceBytes() { return toIntBytes("max-resource-bytes", maxResourceBytes); }
    /** @param value 单个资源大小上限 */
    public void setMaxResourceBytes(DataSize value) { this.maxResourceBytes = value; }
    /** @return 相对路径字符上限 */
    public int getMaxPathLength() { return maxPathLength; }
    /** @param value 相对路径字符上限 */
    public void setMaxPathLength(int value) { this.maxPathLength = value; }
    /** @return 单 Agent 绑定技能数量上限 */
    public int getMaxBoundSkills() { return maxBoundSkills; }
    /** @param value 单 Agent 绑定技能数量上限 */
    public void setMaxBoundSkills(int value) { this.maxBoundSkills = value; }
    /** @return 单 Run 准备的技能文本大小上限 */
    public DataSize getMaxRunBytes() { return maxRunBytes; }
    /** @return 单 Run 准备的技能文本精确字节上限 */
    public int maxRunBytes() { return toIntBytes("max-run-bytes", maxRunBytes); }
    /** @param value 单 Run 准备的技能文本大小上限 */
    public void setMaxRunBytes(DataSize value) { this.maxRunBytes = value; }
    /** @return 单 Run 累计读取尝试次数上限 */
    public int getMaxLoadAttempts() { return maxLoadAttempts; }
    /** @param value 单 Run 累计读取尝试次数上限 */
    public void setMaxLoadAttempts(int value) { this.maxLoadAttempts = value; }
    /** @return 单 Run 累计交付模型原文与准备沙箱资源的大小预算 */
    public DataSize getMaxLoadedBytes() { return maxLoadedBytes; }
    /** @return 单 Run 累计交付模型原文与准备沙箱资源的精确字节预算 */
    public int maxLoadedBytes() { return toIntBytes("max-loaded-bytes", maxLoadedBytes); }
    /** @param value 单 Run 累计交付模型原文与准备沙箱资源的大小预算 */
    public void setMaxLoadedBytes(DataSize value) { this.maxLoadedBytes = value; }

    /**
     * 校验数值限制处于 1 到服务端硬上限之间，并确认资源扩展名格式可安全用于后缀匹配。
     *
     * @throws IllegalStateException 任一限制为空、零、负数或超过服务端硬上限时抛出
     */
    public void validate() {
        sandbox.validate();
        codexImport.validate();
        if (allowedResourceTypes.isEmpty()) {
            throw new IllegalStateException("cm-agent.skills.allowed-resource-types 不能为空");
        }
        for (String resourceType : allowedResourceTypes) {
            if (resourceType == null || !resourceType.startsWith(".") || resourceType.length() < 2) {
                throw new IllegalStateException(
                        "cm-agent.skills.allowed-resource-types 必须是以点号开头的扩展名");
            }
        }
        checkBytes("max-zip-bytes", maxZipBytes, 16L * 1024 * 1024);
        checkBytes("max-expanded-bytes", maxExpandedBytes, 4L * 1024 * 1024);
        check("max-files", maxFiles, 512);
        checkBytes("max-instruction-bytes", maxInstructionBytes, 32L * 1024);
        checkBytes("max-resource-bytes", maxResourceBytes, 1024L * 1024);
        check("max-path-length", maxPathLength, 240);
        check("max-bound-skills", maxBoundSkills, 20);
        checkBytes("max-run-bytes", maxRunBytes, 8L * 1024 * 1024);
        check("max-load-attempts", maxLoadAttempts, 32);
        checkBytes("max-loaded-bytes", maxLoadedBytes, 16L * 1024 * 1024);
    }

    /** @return 供无落盘解析器使用的限制快照 */
    public SkillPackageLimits toPackageLimits() {
        return new SkillPackageLimits(
                maxZipBytes(), maxExpandedBytes(), maxFiles,
                maxInstructionBytes(), maxResourceBytes(), maxPathLength);
    }

    private static void check(String name, int value, int maximum) {
        if (value < 1 || value > maximum) {
            throw new IllegalStateException("cm-agent.skills." + name + " 必须在 1 到 " + maximum + " 之间");
        }
    }

    // 先以 long 字节数比较硬上限，防止超大 DataSize（如 3GB）强转 int 溢出绕过边界校验。
    private static void checkBytes(String name, DataSize value, long maximumBytes) {
        if (value == null || value.toBytes() < 1 || value.toBytes() > maximumBytes) {
            throw new IllegalStateException(
                    "cm-agent.skills." + name + " 必须在 1 到 " + maximumBytes + " 字节之间");
        }
    }

    private static int toIntBytes(String name, DataSize value) {
        if (value == null) {
            throw new IllegalStateException("cm-agent.skills." + name + " 不能为空");
        }
        return Math.toIntExact(value.toBytes());
    }
}
