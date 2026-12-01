package com.cmagent.core.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlatformSettingsDomainTest {

    @Test
    void 覆盖记录校验键值边界并拒绝非法输入() {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        PlatformSettingOverride override = new PlatformSettingOverride(
                " cm-agent.agentscope.model-timeout ", "90", " admin ", now);
        assertThat(override.settingKey()).isEqualTo("cm-agent.agentscope.model-timeout");
        assertThat(override.updatedBy()).isEqualTo("admin");

        assertThatThrownBy(() -> new PlatformSettingOverride(" ", "90", "admin", now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlatformSettingOverride("k".repeat(161), "90", "admin", now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlatformSettingOverride("k", " ", "admin", now))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 全局快照维护防御拷贝与键一致性() {
        Instant now = Instant.parse("2026-12-01T00:00:00Z");
        PlatformSettingOverride override = new PlatformSettingOverride(
                "cm-agent.http-tools.enabled", "true", "ops", now);
        Map<String, PlatformSettingOverride> mutable = new LinkedHashMap<>();
        mutable.put(override.settingKey(), override);

        PlatformSettingsState state = new PlatformSettingsState(1L, "ops", now, mutable);
        mutable.clear();
        assertThat(state.overrides()).containsKey("cm-agent.http-tools.enabled");

        assertThatThrownBy(() -> new PlatformSettingsState(-1L, "ops", now, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlatformSettingsState(1L, "ops", now, Map.of("wrong-key", override)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 排空诊断快照准确反映空闲与降级状态() {
        assertThat(new ExecutionModeDrainSnapshot("harness", 0, 0, 0, true).isDrained()).isTrue();
        assertThat(new ExecutionModeDrainSnapshot("harness", 1, 0, 0, true).isDrained()).isFalse();
        assertThat(ExecutionModeDrainSnapshot.unavailable("react").isDrained()).isFalse();
        assertThatThrownBy(() -> new ExecutionModeDrainSnapshot("react", -1, 0, 0, true))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
