package com.cmagent.server.config;

import com.cmagent.server.runtime.http.HttpToolProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DataSizeUnit;
import org.springframework.util.unit.DataSize;
import org.springframework.util.unit.DataUnit;

import java.time.Duration;
import java.util.Set;

/**
 * 模型目录发现的独立出站网络限制。
 *
 * <p>该配置复用 {@link HttpToolProperties} 的协议、主机、DNS 和响应大小校验规则，
 * 但不继承或复用动态 HTTP 工具的开关、Bean 身份或 Secret。模型发现会携带模型 API Key，因而默认只允许
 * 官方 OpenAI 与 DashScope 主机；接入自建网关前必须显式加入 {@code allowed-hosts}。</p>
 */
@ConfigurationProperties(prefix = "cm-agent.model-catalog-discovery")
public class ModelCatalogDiscoveryProperties {
    private static final int ABSOLUTE_MAX_MODELS = 500;
    private static final int ABSOLUTE_MAX_RESPONSE_BYTES = 262_144;

    /** 是否允许模型目录发现使用明文 HTTP；默认仅允许 HTTPS，生产 profile 强制禁止。 */
    private volatile boolean allowHttp;
    /** 允许携带模型凭据访问模型目录的精确供应商主机白名单。 */
    private volatile Set<String> allowedHosts = Set.of("api.openai.com", "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com");
    // 显式固定 DataUnit.BYTES 默认单位，保持旧纯数字字节配置（如 131072）向后兼容，同时支持 128KB 等带单位写法。
    /** 模型目录接口响应体允许读取的最大大小，默认 128KB（1024 进制，纯数字按字节解析）。 */
    @DataSizeUnit(DataUnit.BYTES)
    private volatile DataSize maxResponseBytes = DataSize.ofKilobytes(128);
    /** 单次模型目录发现请求的总超时时间，默认 5 秒。 */
    private volatile Duration timeout = Duration.ofSeconds(5);
    /** 单次解析并返回的最大模型候选数量，默认 200。 */
    private volatile int maxModels = 200;

    /**
     * @return 是否允许模型目录使用明文 HTTP；默认仅允许 HTTPS
     */
    public boolean isAllowHttp() {
        return allowHttp;
    }

    /**
     * @param allowHttp 是否允许明文 HTTP
     */
    public void setAllowHttp(boolean allowHttp) {
        this.allowHttp = allowHttp;
    }

    /**
     * @return 允许携带模型凭据访问的供应商主机白名单
     */
    public Set<String> getAllowedHosts() {
        return allowedHosts;
    }

    /**
     * @param allowedHosts 供应商主机白名单，将被复制为不可变集合
     */
    public void setAllowedHosts(Set<String> allowedHosts) {
        this.allowedHosts = Set.copyOf(allowedHosts == null ? Set.of() : allowedHosts);
    }

    /**
     * @return 模型目录响应的最大大小（支持 B/KB/MB 等 {@link DataSize} 格式，纯数字按字节解析）
     */
    public DataSize getMaxResponseBytes() {
        return maxResponseBytes;
    }

    /**
     * 返回校验后的模型目录响应最大字节数，供 HTTP 传输层精确限流。
     *
     * @return 最大响应字节数（1 到 262144 之间）
     */
    public int maxResponseBytes() {
        return Math.toIntExact(maxResponseBytes.toBytes());
    }

    /**
     * @param maxResponseBytes 响应最大大小，必须在 1 字节到 256KB（262144 字节）之间
     */
    public void setMaxResponseBytes(DataSize maxResponseBytes) {
        if (maxResponseBytes == null || maxResponseBytes.toBytes() < 1
                || maxResponseBytes.toBytes() > ABSOLUTE_MAX_RESPONSE_BYTES) {
            throw new IllegalArgumentException("模型目录发现 maxResponseBytes 必须在 1 到 262144 字节（256KB）之间");
        }
        this.maxResponseBytes = maxResponseBytes;
    }

    /**
     * @return 单次模型目录请求的总超时
     */
    public Duration getTimeout() {
        return timeout;
    }

    /**
     * 设置单次模型目录请求的总超时。
     *
     * <p>目录发现只用于显式表单操作，不应占用模型运行的长超时；同时沿用 HTTP 工具的
     * 100 毫秒至 30 秒绝对边界，避免配置无限等待。</p>
     *
     * @param timeout 请求超时，必须在 100 毫秒到 30 秒之间
     */
    public void setTimeout(Duration timeout) {
        if (timeout == null || timeout.compareTo(Duration.ofMillis(100)) < 0 || timeout.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("模型目录发现 timeout 必须在 100ms 到 30s 之间");
        }
        this.timeout = timeout;
    }

    /**
     * @return 单次响应最多返回并展示的模型数量
     */
    public int getMaxModels() {
        return maxModels;
    }

    /**
     * 设置单次响应最多返回并展示的模型数量。
     *
     * @param maxModels 最大数量，必须在 1 到 500 之间
     */
    public void setMaxModels(int maxModels) {
        if (maxModels < 1 || maxModels > ABSOLUTE_MAX_MODELS) {
            throw new IllegalArgumentException("模型目录发现 maxModels 必须在 1 到 500 之间");
        }
        this.maxModels = maxModels;
    }

    /**
     * 将独立配置转换为既有 URL 策略所需的只读安全参数。
     *
     * <p>不把本对象继承为 {@link HttpToolProperties}，避免 Spring 在动态 HTTP 工具注入时把模型
     * 目录配置识别为第二个候选 Bean；两种出站能力共享算法而不共享生命周期和开关。</p>
     *
     * @return 仅供 {@code HttpToolUrlPolicy} 使用的安全属性副本
     */
    public HttpToolProperties toUrlPolicyProperties() {
        HttpToolProperties properties = new HttpToolProperties();
        properties.setAllowHttp(allowHttp);
        properties.setAllowedHosts(allowedHosts);
        properties.setMaxResponseBytes(maxResponseBytes);
        properties.setMaxRedirects(0);
        return properties;
    }
}
