package com.cmagent.server.config;

import java.util.ArrayList;
import java.util.List;

/**
 * 从宿主机本地 Codex 技能目录受控读取技能的启动期配置。
 *
 * <p>读取根目录属于宿主机文件系统信任边界，因此本配置<strong>仅支持启动期绑定</strong>，
 * 禁止纳入平台热生效设置，避免租户管理员在运行期将读取根重定向到宿主机任意目录；
 * 生产类 Profile（{@code production}/{@code prod}/{@code supabase}）启用本能力时
 * 会由 {@link com.cmagent.server.security.ProfileSafetyValidator} 直接拒绝启动。</p>
 */
public class SkillCodexImportProperties {

    /** 单次扫描允许返回的最大技能条目数硬上限。 */
    public static final int MAX_LISTED_SKILLS_LIMIT = 500;

    /** 是否允许服务端从宿主机本地 Codex 技能目录只读扫描并导入候选技能；默认关闭。 */
    private boolean enabled = false;

    /** 可选的显式 Codex 技能根目录列表；留空时按 {@code $CODEX_HOME/skills} → {@code ${user.home}/.codex/skills} 解析。 */
    private List<String> roots = List.of();

    /** 单次列表扫描最多返回的技能数量上限，默认 100，硬上限 500。 */
    private int maxListedSkills = 100;

    /** @return 是否允许从本机 Codex 技能目录只读导入 */
    public boolean isEnabled() {
        return enabled;
    }

    /** @param enabled 是否启用本机 Codex 技能读取 */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** @return 显式配置的技能根目录列表；为空时回退默认 Codex 技能目录 */
    public List<String> getRoots() {
        return roots;
    }

    /** @param roots 显式配置的技能根目录列表 */
    public void setRoots(List<String> roots) {
        if (roots == null) {
            this.roots = List.of();
            return;
        }
        List<String> cleaned = new ArrayList<>(roots.size());
        for (String root : roots) {
            if (root != null && !root.isBlank()) {
                cleaned.add(root.trim());
            }
        }
        this.roots = List.copyOf(cleaned);
    }

    /** @return 单次扫描允许返回的最多技能数 */
    public int getMaxListedSkills() {
        return maxListedSkills;
    }

    /** @param maxListedSkills 单次扫描允许返回的最多技能数 */
    public void setMaxListedSkills(int maxListedSkills) {
        this.maxListedSkills = maxListedSkills;
    }

    /**
     * 校验 Codex 技能读取配置处于安全硬上限内。
     *
     * @throws IllegalStateException 限额超界时抛出
     */
    public void validate() {
        if (maxListedSkills < 1 || maxListedSkills > MAX_LISTED_SKILLS_LIMIT) {
            throw new IllegalStateException(
                    "cm-agent.skills.codex-import.max-listed-skills 必须在 1 到 "
                            + MAX_LISTED_SKILLS_LIMIT + " 之间");
        }
    }
}
