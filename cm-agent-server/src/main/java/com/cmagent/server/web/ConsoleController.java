package com.cmagent.server.web;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Controller
/** 提供轻量控制台静态页面入口，不承载业务数据和权限逻辑。 */
class ConsoleController {

    /**
     * 保留明确选择 v2 的访问入口。
     *
     * <p>显式版本路径独立于默认入口，保证已有 v2 书签继续进入同一版本。</p>
     */
    @GetMapping({"/console/v2", "/console/v2/"})
    ResponseEntity<Void> workspaceV2() {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/console/v2/login.html"))
                .build();
    }

    /**
     * 将默认入口和显式 v3 入口导向 v3 登录页。
     *
     * <p>使用临时重定向到固定的同源页面，以便默认版本后续还能调整。认证与业务请求继续由现有安全链处理。</p>
     */
    @GetMapping({"/", "/console", "/console/", "/console/v3", "/console/v3/"})
    ResponseEntity<Void> workspaceV3() {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/console/v3/login.html"))
                .build();
    }

    /**
     * 将 v3 已知短路径映射到对应的静态页面。
     *
     * <p>路由正则只接收固定页面名，不能根据任意客户端路径构造重定向，
     * 以免将此兼容入口扩展为开放重定向或静态资源代理。</p>
     * <p>显式声明路径变量名称，使未保留 Java 反射参数名的构建也能正确绑定。</p>
     *
     * @param page 已由路由白名单限定的页面名称
     * @return 指向同源 v3 HTML 的临时重定向
     */
    @GetMapping("/console/v3/{page:login|overview|agents|model-configs|tools|skills|local-client|chat|runs|audit|settings}")
    ResponseEntity<Void> workspaceV3Page(@PathVariable("page") String page) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/console/v3/" + page + ".html"))
                .build();
    }

    /**
     * 将已下线的 v3 独立项目管理页兼容跳转至统一聊天工作区。
     *
     * <p>V3 的项目管理、正文搜索、受控操作对账与工具目录登记已分别归位至侧栏项目菜单、
     * 聊天右侧工作台、运行记录页与工具治理页。本兼容入口仅在查询参数严格符合 UUID 格式时
     * 透传 {@code projectId} 或 {@code clientProjectId}，拒绝回显任意外部文本，防止开放重定向与标头注入。</p>
     *
     * @param projectId 可选的旧书签本机项目标识，非法值会被静默忽略
     * @param clientProjectId 可选的旧书签配对设备项目标识，仅在 {@code projectId} 为空或非法时生效
     * @return 指向同源 v3 聊天工作区的临时重定向
     */
    @GetMapping({"/console/v3/projects", "/console/v3/projects.html"})
    ResponseEntity<Void> retiredV3ProjectsPage(
            @RequestParam(name = "projectId", required = false) String projectId,
            @RequestParam(name = "clientProjectId", required = false) String clientProjectId
    ) {
        UUID validLocal = parseUuidOrNull(projectId);
        UUID validClient = validLocal == null ? parseUuidOrNull(clientProjectId) : null;
        String target = validLocal != null
                ? "/console/v3/chat.html?projectId=" + validLocal
                : validClient != null
                ? "/console/v3/chat.html?clientProjectId=" + validClient
                : "/console/v3/chat.html";
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(target))
                .build();
    }

    private static UUID parseUuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * 返回未改写的 v1 单页控制台资源。
     *
     * <p>该兼容入口刻意继续读取原始 {@code index.html}，后续版本升级不得删除或静默替换它。</p>
     */
    @GetMapping(value = {"/console/v1", "/console/v1/", "/console/v1/index.html"}, produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<Resource> legacyV1() {
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .body(new ClassPathResource("META-INF/resources/index.html"));
    }

}
