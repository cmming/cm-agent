package com.cmagent.server.config;

import com.cmagent.server.service.SkillPackageLimits;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;

import java.util.List;

/**
 * 技能上传和运行预算配置；部署值可在服务端明确规定的硬上限内调整。
 *
 * <p>限制不能由技能包元数据覆盖。默认值与硬上限分开：部署者可以收紧预算，
 * 或在硬上限内按实际包体量调整；超过硬上限仍拒绝启动，不能静默解除资源边界。</p>
 */
@ConfigurationProperties(prefix = "cm-agent.skills")
public class SkillProperties {

    // 字节预算默认值使用整数字面量而非乘法表达式，确保 spring-boot-configuration-processor
    // 静态解析 AST 时能提取真实默认值，而不是回退为 0。
    /** 是否允许新增、更新、启用和绑定技能。 */
    private volatile boolean enabled;
    /** ZIP 内允许导入的文本资源扩展名白名单；沙箱启用时运行时自动补充允许 .py。 */
    private volatile List<String> allowedResourceTypes = List.of(
            ".md", ".txt", ".json", ".yaml", ".yml", ".csv");
    /** ZIP 上传默认 4 MiB，部署配置最多允许 16 MiB；解压后的总大小另行限制。 */
    private volatile int maxZipBytes = 4_194_304;
    /** ZIP 解压后全部文本文件的总字节上限，默认 4 MiB。 */
    private volatile int maxExpandedBytes = 4_194_304;
    /** ZIP 默认最多 256 个文件，部署配置最多允许 512 个文件。 */
    private volatile int maxFiles = 256;
    /** 单个技能 SKILL.md 指令正文的 UTF-8 字节上限，默认 32 KiB。 */
    private volatile int maxInstructionBytes = 32_768;
    /** 单资源默认 256 KiB，部署配置最多允许 1 MiB，不代表单 Run 的累计预算。 */
    private volatile int maxResourceBytes = 262_144;
    /** 技能包内单个资源相对路径的最大字符长度，默认 240。 */
    private volatile int maxPathLength = 240;
    /** 单个 Agent 最多可绑定的技能数量上限，默认 20。 */
    private volatile int maxBoundSkills = 20;
    /** 单次 Run 固定技能快照准备的文本总字节上限，默认 8 MiB。 */
    private volatile int maxRunBytes = 8_388_608;
    /** 单次 Run 累计加载技能正文或准备沙箱资源的尝试次数上限，默认 32。 */
    private volatile int maxLoadAttempts = 32;
    /** 单 Run 累计读取及沙箱准备预算默认与硬上限均为 16 MiB，重复准备仍累计扣减。 */
    private volatile int maxLoadedBytes = 16_777_216;
    /** 独立的执行策略；默认关闭，不由技能包修改。嵌套注解让元数据处理器展开独立类，不改变JVM配置绑定。 */
    @NestedConfigurationProperty
    private final SkillSandboxProperties sandbox = new SkillSandboxProperties();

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
    /** @param allowedResourceTypes 部署环境显式允许的文本资源扩展名 */
    public void setAllowedResourceTypes(List<String> allowedResourceTypes) {
        this.allowedResourceTypes = List.copyOf(allowedResourceTypes);
    }
    /** @return ZIP 上传字节上限 */
    public int getMaxZipBytes() { return maxZipBytes; }
    /** @param value ZIP 上传字节上限 */
    public void setMaxZipBytes(int value) { this.maxZipBytes = value; }
    /** @return 解压文本总字节上限 */
    public int getMaxExpandedBytes() { return maxExpandedBytes; }
    /** @param value 解压文本总字节上限 */
    public void setMaxExpandedBytes(int value) { this.maxExpandedBytes = value; }
    /** @return 普通文件数量上限 */
    public int getMaxFiles() { return maxFiles; }
    /** @param value 普通文件数量上限 */
    public void setMaxFiles(int value) { this.maxFiles = value; }
    /** @return SKILL.md 字节上限 */
    public int getMaxInstructionBytes() { return maxInstructionBytes; }
    /** @param value SKILL.md 字节上限 */
    public void setMaxInstructionBytes(int value) { this.maxInstructionBytes = value; }
    /** @return 单个资源字节上限 */
    public int getMaxResourceBytes() { return maxResourceBytes; }
    /** @param value 单个资源字节上限 */
    public void setMaxResourceBytes(int value) { this.maxResourceBytes = value; }
    /** @return 相对路径字符上限 */
    public int getMaxPathLength() { return maxPathLength; }
    /** @param value 相对路径字符上限 */
    public void setMaxPathLength(int value) { this.maxPathLength = value; }
    /** @return 单 Agent 绑定技能数量上限 */
    public int getMaxBoundSkills() { return maxBoundSkills; }
    /** @param value 单 Agent 绑定技能数量上限 */
    public void setMaxBoundSkills(int value) { this.maxBoundSkills = value; }
    /** @return 单 Run 准备的技能文本字节上限 */
    public int getMaxRunBytes() { return maxRunBytes; }
    /** @param value 单 Run 准备的技能文本字节上限 */
    public void setMaxRunBytes(int value) { this.maxRunBytes = value; }
    /** @return 单 Run 累计读取尝试次数上限 */
    public int getMaxLoadAttempts() { return maxLoadAttempts; }
    /** @param value 单 Run 累计读取尝试次数上限 */
    public void setMaxLoadAttempts(int value) { this.maxLoadAttempts = value; }
    /** @return 单 Run 累计交付模型原文与准备沙箱资源的字节预算 */
    public int getMaxLoadedBytes() { return maxLoadedBytes; }
    /** @param value 单 Run 累计交付模型原文与准备沙箱资源的字节预算 */
    public void setMaxLoadedBytes(int value) { this.maxLoadedBytes = value; }

    /**
     * 校验数值限制处于 1 到服务端硬上限之间，并确认资源扩展名格式可安全用于后缀匹配。
     *
     * @throws IllegalStateException 任一限制为零、负数或超过服务端硬上限时抛出
     */
    public void validate() {
        sandbox.validate();
        if (allowedResourceTypes.isEmpty()) {
            throw new IllegalStateException("cm-agent.skills.allowed-resource-types 不能为空");
        }
        for (String resourceType : allowedResourceTypes) {
            if (resourceType == null || !resourceType.startsWith(".") || resourceType.length() < 2) {
                throw new IllegalStateException(
                        "cm-agent.skills.allowed-resource-types 必须是以点号开头的扩展名");
            }
        }
        check("max-zip-bytes", maxZipBytes, 16 * 1024 * 1024);
        check("max-expanded-bytes", maxExpandedBytes, 4 * 1024 * 1024);
        check("max-files", maxFiles, 512);
        check("max-instruction-bytes", maxInstructionBytes, 32 * 1024);
        check("max-resource-bytes", maxResourceBytes, 1024 * 1024);
        check("max-path-length", maxPathLength, 240);
        check("max-bound-skills", maxBoundSkills, 20);
        check("max-run-bytes", maxRunBytes, 8 * 1024 * 1024);
        check("max-load-attempts", maxLoadAttempts, 32);
        check("max-loaded-bytes", maxLoadedBytes, 16 * 1024 * 1024);
    }

    /** @return 供无落盘解析器使用的限制快照 */
    public SkillPackageLimits toPackageLimits() {
        return new SkillPackageLimits(
                maxZipBytes, maxExpandedBytes, maxFiles,
                maxInstructionBytes, maxResourceBytes, maxPathLength);
    }

    private static void check(String name, int value, int maximum) {
        if (value < 1 || value > maximum) {
            throw new IllegalStateException("cm-agent.skills." + name + " 必须在 1 到 " + maximum + " 之间");
        }
    }
}
