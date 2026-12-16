package com.cmagent.console;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class ConsoleResourceTest {
    @Test
    void 原生目录入口具备显式确认本地候选与独立系统通道() throws IOException {
        String chat = resource("META-INF/resources/console/v2/chat.html");
        assertThat(chat).contains("id=\"chatWorkspaceServer\"", "id=\"chatWorkspaceComputer\"", "id=\"chatNativeChoose\"",
                "id=\"chatNativeDirectoryInput\"", "webkitdirectory multiple", "id=\"chatNativeCandidates\"", "默认不勾选",
                "id=\"chatNativeStatus\" role=\"status\" aria-live=\"polite\"", "id=\"chatNativeCheck\"", "文件将离开电脑");
        String core = resource("META-INF/resources/assets/console-core.js");
        assertThat(core).contains("showDirectoryPicker({mode: \"read\"})", "input.click()", "operationCurrent()", "by-request/");
    }

    @Test
    /**
     * 验证方法名称所描述的业务行为。
     */
    void 控制台包含独立登录页和全部管理模块() throws IOException {
        String html = resource("META-INF/resources/index.html");

        assertThat(html)
                .contains("CM Agent 控制台")
                .contains("id=\"loginView\"", "id=\"consoleView\"", "id=\"loginForm\"")
                .contains("id=\"overviewPage\"", "id=\"agentsPage\"", "id=\"toolsPage\"")
                .contains("id=\"runsPage\"", "id=\"auditPage\"", "id=\"sidebarNav\"")
                .contains("/assets/console-core.js", "/assets/app.js")
                .doesNotContain("localStorage", "sessionStorage");
    }

    @Test
    /**
     * 验证 v2 使用带版本号的独立页面，并且每个管理页面只携带自身业务区域。
     */
    void v2控制台按版本号拆分为独立页面() throws IOException {
        String login = resource("META-INF/resources/console/v2/login.html");
        String overview = resource("META-INF/resources/console/v2/overview.html");
        String agents = resource("META-INF/resources/console/v2/agents.html");
        String modelConfigs = resource("META-INF/resources/console/v2/model-configs.html");
        String tools = resource("META-INF/resources/console/v2/tools.html");
        String skills = resource("META-INF/resources/console/v2/skills.html");
        String projects = resource("META-INF/resources/console/v2/projects.html");
        String skillsScript = resource("META-INF/resources/console/v2/assets/skills.js");
        String chat = resource("META-INF/resources/console/v2/chat.html");
        String runs = resource("META-INF/resources/console/v2/runs.html");
        String audit = resource("META-INF/resources/console/v2/audit.html");
        String localClient = resource("META-INF/resources/console/v2/local-client.html");
        String app = resource("META-INF/resources/assets/app.js");

        assertThat(login)
                .contains("data-console-version=\"v2\"", "id=\"loginForm\"", "/console/v1/", "skills.js?v=2.2.0")
                .doesNotContain("id=\"overviewPage\"", "id=\"agentsPage\"");
        assertThat(overview)
                .contains("data-page=\"overviewPage\"", "id=\"overviewPage\"", "id=\"overviewPrimaryAction\"", "配置首个模型", "完成首个 Agent")
                .doesNotContain("id=\"agentsPage\"", "id=\"toolsPage\"", "id=\"runsPage\"", "id=\"auditPage\"");
        assertThat(agents)
                .contains(
                        "data-page=\"agentsPage\"", "id=\"agentsPage\"", "id=\"agentForm\"",
                        "id=\"agentModelConfigId\"", "id=\"cancelAgentEditBtn\"", "模型必须从当前租户的模型配置中选择"
                )
                .doesNotContain("id=\"modelConfigsPage\"", "id=\"toolsPage\"", "id=\"runsPage\"", "id=\"auditPage\"");
        assertThat(modelConfigs)
                .contains("data-page=\"modelConfigsPage\"", "id=\"modelConfigsPage\"", "id=\"modelConfigForm\"")
                .contains("创建时必填。平台仅加密保存，不会在详情、列表或编辑表单中回显")
                .doesNotContain("id=\"agentsPage\"", "id=\"toolsPage\"", "id=\"runsPage\"", "id=\"auditPage\"");
        assertThat(tools)
                .contains(
                        "data-page=\"toolsPage\"", "id=\"toolsPage\"", "id=\"toolForm\"", "id=\"debugToolForm\"",
                        "id=\"startToolCreateBtn\"", "id=\"toolDetailPanel\"", "id=\"toolDetail\""
                )
                .doesNotContain("id=\"agentsPage\"", "id=\"runsPage\"", "id=\"auditPage\"");
        assertThat(skills)
                .contains(
                        "data-page=\"skillsPage\"", "id=\"skillsPage\"", "id=\"skillList\"", "id=\"skillDetail\"",
                        "class=\"management-detail-stack skills-detail-stack\"", "id=\"skillUploadForm\"",
                        "skills.js?v=2.2.0", "选择一个技能"
                )
                .doesNotContain("id=\"agentsPage\"", "id=\"toolsPage\"", "id=\"runsPage\"", "id=\"auditPage\"");
        assertThat(skillsScript).contains(
                "发布工作区", "指定版本试运行", "候选不会进入正式运行", "/trials", "/releases",
                "版本历史与回滚", "/rollbacks", "执行候选结构预检", "/preflights", "保存映射",
                "上传新版本", "expectedCandidateVersionId", "expectedPublishedVersionId");
        assertThat(chat)
                .contains(
                        "data-page=\"chatPage\"", "id=\"chatPage\"", "id=\"chatAgentSelect\"",
                        "id=\"chatConversationList\"", "id=\"chatMessageList\"", "id=\"chatApprovalRegion\"",
                        "id=\"chatApprovalList\"", "id=\"chatForm\"",
                        "实时查看回答、思考和工具调用", "执行过程仅展示模型提供的思考与脱敏工具摘要"
                )
                .doesNotContain("id=\"agentsPage\"", "id=\"toolsPage\"", "id=\"runsPage\"", "id=\"auditPage\"");
        assertThat(runs)
                .contains(
                        "data-page=\"runsPage\"", "id=\"runsPage\"", "id=\"runForm\"",
                        "runs-page", "实时调试工作台", "流式输出已就绪", "runs-output-panel"
                )
                .doesNotContain("id=\"agentsPage\"", "id=\"toolsPage\"", "id=\"auditPage\"");
        assertThat(audit)
                .contains("data-page=\"auditPage\"", "id=\"auditPage\"", "id=\"auditList\"")
                .doesNotContain("id=\"agentsPage\"", "id=\"toolsPage\"", "id=\"runsPage\"");
        assertThat(localClient)
                .contains("data-page=\"localClientPage\"", "id=\"localClientPage\"",
                        "id=\"localClientPairForm\"", "id=\"localClientDeviceList\"",
                        "id=\"localClientDeviceDetail\"", "每轮 Run", "不会自动重放",
                        "data-command-copy=\"localClientPairCommand\"", "data-command-copy=\"localClientRunCommand\"",
                        "--credential-backend system|password", "--password-stdin")
                .doesNotContain("id=\"agentsPage\"", "id=\"toolsPage\"", "id=\"runsPage\"", "id=\"auditPage\"");

        for (String page : new String[]{overview, agents, modelConfigs, tools, skills, chat, runs, audit, localClient}) {
            assertThat(page.indexOf("href=\"/console/v2/model-configs.html\""))
                    .isLessThan(page.indexOf("href=\"/console/v2/agents.html\""));
        }
        String[] navigationPages = {overview, agents, modelConfigs, tools, skills, projects, localClient, chat, runs, audit};
        String[] navigationTargets = {
                "overview.html", "model-configs.html", "agents.html", "tools.html", "skills.html",
                "projects.html", "local-client.html", "chat.html", "runs.html", "audit.html"
        };
        for (String page : navigationPages) {
            int navStart = page.indexOf("<nav id=\"sidebarNav\"");
            int navEnd = page.indexOf("</nav>", navStart);
            assertThat(navStart).isGreaterThanOrEqualTo(0);
            String navigation = page.substring(navStart, navEnd);
            int position = 0;
            for (String target : navigationTargets) {
                int next = navigation.indexOf("href=\"/console/v2/" + target + "\"", position);
                assertThat(next).as("导航顺序与入口 %s", target).isGreaterThanOrEqualTo(position);
                position = next + target.length();
            }
        }
        assertThat(app).contains(
                "loadModelConfigs(undefined, session)", "function updateOverviewOnboarding", "overviewPrimaryAction",
                "function renderToolDetail", "function showToolWorkspace", "startToolCreateBtn",
                "FOLLOW_PUBLISHED", "固定到历史发布版本", "expectedRevision",
                "loadLocalClientDevices", "confirmLocalClientPair", "selectedLocalClient"
        );
    }

    @Test
    /**
     * 验证 v2 以服务端 HttpOnly Cookie 为主，并使用不持久化的内存令牌兼容受限浏览器。
     */
    void v2跨页会话不在浏览器脚本中存储令牌() throws IOException {
        String app = resource("META-INF/resources/assets/app.js");
        String[] pages = {
                "login.html", "overview.html", "agents.html", "model-configs.html", "tools.html", "skills.html", "projects.html", "local-client.html", "chat.html", "runs.html", "audit.html"
        };

        assertThat(app)
                .contains("loadCurrentPage", "${consoleBasePath}/login.html", "/api/auth/logout", "clearServerSession")
                .contains("state.token = accessToken", "loadMultiPage", "new DOMParser()", "pushState")
                .contains("button[data-page]", "button[data-navigate]")
                .doesNotContain("document.querySelectorAll(\"[data-page]\")")
                .doesNotContain("CmAgentConsoleSession", "sessionStorage", "localStorage");
        for (String page : pages) {
            assertThat(resource("META-INF/resources/console/v2/" + page))
                    .contains("/assets/app.js?v=2.0.46", "/assets/console-core.js?v=2.0.19", "/assets/styles.css?v=2.0.17", "skill-artifacts.js?v=1.0.2", "skill-artifacts.css?v=1.0.0")
                    .contains("<link rel=\"icon\" href=\"/assets/icons/square.svg\" type=\"image/svg+xml\">")
                    .contains("/console/v2/assets/sandbox-endpoints.js?v=1.2.0", "/console/v2/assets/sandbox-endpoints.css?v=1.0.0")
                    .contains("/console/v2/assets/workbench.css?v=1.0.3")
                    .doesNotContain("session.js", "sessionStorage", "localStorage");
        }
    }

    @Test
    void 聊天工作区保留兼容入口并提供可达的输入阅读与历史控件() throws IOException {
        String chat = resource("META-INF/resources/console/v2/chat.html");
        assertThat(chat).contains(
                "id=\"newChatConversationTopBtn\" type=\"button\" hidden",
                "id=\"chatConversationSearch\"", "查找已加载会话", "最多加载 50 个",
                "id=\"chatLatestBtn\"", "id=\"chatSessionsToggle\"", "aria-controls=\"chatSessionPanel\"",
                "Enter 发送", "Shift+Enter 换行", "aria-describedby=\"chatInputHint\"",
                "id=\"chatApprovalHistoryToggle\"", "aria-controls=\"chatApprovalHistoryBody\"",
                "<span>停止本轮</span>", "<span>核对状态</span>");
        assertThat(chat).doesNotContain("id=\"chatMessageList\" class=\"chat-message-list\" aria-live=\"polite\"");
        assertThat(resource("META-INF/resources/console/v2/assets/multipage.css"))
                .contains("[data-page=\"chatPage\"] .workspace", ".chat-reading-region", "overflow-anchor: none", "data-sessions-open");
    }

    @Test
    /**
     * 验证方法名称所描述的业务行为。
     */
    void 控制台样式包含响应式和键盘焦点规则() throws IOException {
        String css = resource("META-INF/resources/assets/styles.css");

        assertThat(css)
                .contains(".sidebar", ".page-view", ".empty-state", ":focus-visible")
                .contains(".chat-execution-trace", ".chat-execution-step", ".chat-thinking-content", ".chat-tool-payloads")
                .contains("#toolsPage .management-grid { grid-template-columns: minmax(0, 1fr); }")
                .contains("#toolsPage .management-grid > * { width: 100%; grid-column: 1; }")
                .contains("@media (max-width: 900px)");

        String v2Css = resource("META-INF/resources/console/v2/assets/multipage.css");
        assertThat(v2Css)
                .contains("body[data-console-version=\"v2\"] .page-view", ".quick-action", ".stat-card::before")
                .contains(
                        "@media (max-width: 600px)",
                        "height: clamp(620px, calc(100vh - 196px), 760px)",
                        "body[data-console-version=\"v2\"] #auditPage .table-scroll",
                        "body[data-console-version=\"v2\"] .overview-grid,",
                        "body[data-console-version=\"v2\"] .chat-page"
                );
    }

    @Test
    /**
     * 验证方法名称所描述的业务行为。
     */
    void 控制台核心脚本可独立发布且不持久化令牌() throws IOException {
        String script = resource("META-INF/resources/assets/console-core.js");

        assertThat(script)
                .contains("CmAgentConsoleCore", "createApiClient", "appendCursorPage")
                .doesNotContain("localStorage", "sessionStorage");
    }

    @Test
    /**
     * 验证方法名称所描述的业务行为。
     */
    void 控制台编排认证和资源管理且安全渲染动态文本() throws IOException {
        String html = resource("META-INF/resources/index.html");
        String script = resource("META-INF/resources/assets/app.js");

        assertThat(html).contains(
                "id=\"agentForm\"", "id=\"agentList\"", "id=\"agentDetail\"",
                "id=\"toolForm\"", "id=\"toolList\"", "id=\"grantForm\"",
                "id=\"overviewAgentCount\"", "id=\"overviewToolCount\""
        );
        assertThat(script)
                .contains("/api/auth/login", "/api/auth/me", "/api/agents", "/api/model-configs", "/api/tools")
                .contains("loadInitialData", "logout", "resetSessionViews", "textContent")
                .doesNotContain("localStorage", "sessionStorage", ".innerHTML");
    }

    @Test
    void 模型配置页面支持安全的元数据增删改查() throws IOException {
        String html = resource("META-INF/resources/console/v2/model-configs.html");
        String script = resource("META-INF/resources/assets/app.js");

        assertThat(html).contains(
                "id=\"modelConfigList\"", "id=\"modelConfigDetail\"", "id=\"modelConfigForm\"",
                "value=\"OPENAI_COMPATIBLE\"", "value=\"DASHSCOPE_NATIVE\"",
                "id=\"cancelModelConfigEditBtn\"", "不要在地址中嵌入用户名、密码、Token 或 API Key",
                "id=\"modelConfigApiKey\"", "type=\"password\"", "不会在详情、列表或编辑表单中回显",
                "id=\"modelCatalogOptions\"", "id=\"discoverModelNamesBtn\"", "id=\"modelCatalogStatus\""
        ).doesNotContain("name=\"encryptedApiKey\"");
        assertThat(script)
                .contains("loadModelConfigs", "selectModelConfig", "submitModelConfig", "deleteModelConfig", "discoverModelCatalog")
                .contains("const method = editingId ? \"PUT\" : \"POST\"", "{method: \"DELETE\"}",
                        "if (apiKey) payload.apiKey = apiKey", "现有密钥不会回显", "/discover-models")
                .doesNotContain(".innerHTML");
    }

    @Test
    /**
     * 验证方法名称所描述的业务行为。
     */
    void 控制台展示运行详情和审计游标分页() throws IOException {
        String html = resource("META-INF/resources/index.html");
        String script = resource("META-INF/resources/assets/app.js");

        assertThat(html).contains(
                "id=\"runAgentSelect\"", "id=\"runConversationSelect\"", "id=\"newConversationBtn\"",
                "id=\"runForm\"", "id=\"runList\"",
                "id=\"runDetail\"", "id=\"runToolCalls\"", "id=\"loadMoreRunsBtn\"",
                "id=\"auditList\"", "id=\"loadMoreAuditBtn\""
        );
        assertThat(script)
                .contains("/runs", "/conversations", "/messages/stream", "/api/audit-events", "nextCursor")
                .contains(
                        "loadRunDetail", "loadAudit", "loadConversationMessages", "api.stream", "appendStreamingOutput",
                        "if (options.value !== undefined) node.value = String(options.value)",
                        "state.selectedConversationId = \"\"", "state.conversationAgentId = \"\"",
                        "renderMarkdown", "markdownFragment", "safeMarkdownLink", "markdown-output",
                        "renderToolCallPayload", "formatToolCallPayload", "tool-call-payloads"
                )
                .doesNotContain(".innerHTML");
    }

    @Test
    /**
     * 验证方法名称所描述的业务行为。
     */
    void Tool类型选项与后端枚举保持一致() throws IOException {
        String html = resource("META-INF/resources/index.html");

        assertThat(html)
                .contains("value=\"LOCAL\"", "value=\"MCP\"", "value=\"A2A\"", "value=\"HTTP\"");
    }

    @Test
    /**
     * 验证方法名称所描述的业务行为。
     */
    void 控制台提供HTTP配置MCP发布和受控调试入口() throws IOException {
        String html = resource("META-INF/resources/index.html");
        String core = resource("META-INF/resources/assets/console-core.js");
        String script = resource("META-INF/resources/assets/app.js");

        assertThat(html).contains(
                "id=\"httpConfigFields\"", "id=\"httpParameterEditor\"", "id=\"httpParameterList\"",
                "id=\"httpSecretHeaders\"", "Secret 引用", "id=\"toolMcpPublished\"",
                "id=\"debugToolForm\"", "id=\"debugInput\"", "id=\"debugResult\""
        ).doesNotContain("httpInputSchema", "httpParameterMappings")
                .contains("id=\"httpUrlTemplate\" type=\"text\"")
                .doesNotContain("id=\"httpUrlTemplate\" type=\"url\"");
        assertThat(core).contains(
                "parseJsonField", "canDebugTool", "buildHttpToolPayload",
                "createToolPublicationLock", "createLoadRevisionGate"
        );
        assertThat(script).contains(
                "/debug", "/mcp-publication", "publishMcpTool", "unpublishMcpTool", "debugTool",
                "textContent", "canDebugTool", "toolPublicationLock", "toolLoadRevision",
                "publicationButton.disabled", "completeWrite()",
                "tool.type === \"HTTP\" || tool.type === \"LOCAL\""
        ).doesNotContain(".innerHTML", "localStorage", "sessionStorage");
    }

    @Test
    /**
     * 验证 HTTP Tool 表单提供树形参数录入、扁平提交、根数组说明和安全提醒。
     */
    void HTTP工具表单提供分步样例和一键填入能力() throws IOException {
        String html = resource("META-INF/resources/index.html");
        String css = resource("META-INF/resources/assets/styles.css");
        String script = resource("META-INF/resources/assets/app.js");

        assertThat(html).contains(
                "id=\"fillHttpExampleBtn\"", "HTTP 配置填写指南", "查看地址样例",
                "id=\"httpParameterEditor\"", "id=\"httpParameterList\"", "id=\"addHttpParameterBtn\"",
                "页面按树形结构录入参数", "接口没有输入参数时可以保持为空", "添加顶层参数",
                "OBJECT 或 ARRAY 节点内添加子参数", "当前工具没有输入参数，可直接保存",
                "根数组", "查看 Secret 引用样例",
                "请勿填写、粘贴或展示 Token、API Key 等真实 Secret 值"
        );
        assertThat(css).contains(
                ".http-config-guide", ".http-form-field", ".field-step", ".field-example",
                ".parameter-card", ".parameter-grid", ".parameter-tree-node", ".parameter-children"
        );
        assertThat(script).contains(
                "HTTP_TOOL_FORM_EXAMPLE", "fillHttpToolExample", "api.example.com/orders/{orderId}",
                "secret/integration/orders-token", "addHttpParameter", "addHttpParameterChild",
                "renderHttpParameterTree", "collectHttpParameters",
                "BODY_ROOT", "填入示例会覆盖当前 HTTP 配置"
        ).doesNotContain(".innerHTML");
    }

    @Test
    /**
     * 验证方法名称所描述的业务行为。
     */
    void 控制台提供内置Local示例安装和运行时就绪提示() throws IOException {
        String html = resource("META-INF/resources/index.html");
        String core = resource("META-INF/resources/assets/console-core.js");
        String script = resource("META-INF/resources/assets/app.js");
        String renderTools = script.substring(script.indexOf("function renderTools"), script.indexOf("function nextParameterId"));

        assertThat(html).contains(
                "id=\"localExampleSection\"", "id=\"localExampleList\"", "id=\"localExampleStatus\"",
                "普通 LOCAL 工具表单只保存治理元数据"
        );
        assertThat(core).contains(
                "buildLocalExampleInstallPath", "formatJsonInput", "runtimeReady", "getSessionEpoch"
        );
        assertThat(script).contains(
                "/api/tools/local-examples", "loadLocalExamples", "installLocalExample",
                "调用/调试", "未注册执行器", "getSessionEpoch: () => sessionEpoch.capture()",
                "暂无 Tool，可点击注册 Tool 添加。",
                "每次重绘普通 Tool 后都恢复内置示例"
        ).doesNotContain(".innerHTML");
        assertThat(renderTools).contains("renderLocalExamples();");
    }

    /**
     * 验证或支持 {@code resource} 所描述的测试场景。
     *
     * @param path 测试辅助方法使用的 path 参数
     */
    @Test
    void 会话包含独立的只读审批历史及分页重试入口() throws IOException {
        String chat = resource("META-INF/resources/console/v2/chat.html");
        String app = resource("META-INF/resources/assets/app.js");
        assertThat(chat).contains("id=\"chatApprovalHistoryRegion\"", "id=\"chatApprovalHistoryList\"",
                "id=\"loadMoreApprovalHistoryBtn\"", "id=\"refreshApprovalHistoryBtn\"", "id=\"chatApprovalHistoryStatus\"");
        assertThat(app).contains("/approvals/history", "createApprovalHistoryGroup", "mergeApprovalHistory",
                "groupApprovalHistory", "article.dataset.runId = message.runId", "审批允许不等于工具执行成功");
    }

    @Test
    void 管理页将详情与双列表单放在连续右栏() throws IOException {
        for (String page : new String[]{"agents", "model-configs"}) {
            String html = resource("META-INF/resources/console/v2/" + page + ".html");
            assertThat(html).contains("class=\"management-detail-stack\"",
                    "class=\"management-form-grid\"", "class=\"management-field\"",
                    "class=\"management-field management-field-full\"");
        }
        String css = resource("META-INF/resources/console/v2/assets/multipage.css");
        assertThat(css).contains("grid-template-columns: 300px minmax(0, 1fr)",
                ".management-form-grid", "repeat(2, minmax(0, 1fr))");
    }

    @Test
    void v3各入口预载同一真实业务依赖并保留业务控件() throws IOException {
        String[] pages = {"login", "overview", "agents", "model-configs", "tools", "skills",
                "local-client", "chat", "runs", "audit", "settings"};
        assertThat(getClass().getClassLoader().getResourceAsStream("META-INF/resources/console/v3/projects.html"))
                .as("V3 独立项目管理页已按方案 A 下线，功能分别归位至侧栏、聊天工作台、运行记录和工具治理")
                .isNull();
        // V3 聊天的统一项目树取代了 V2 的模式切换和按 Agent 搜索；
        // V3 运行记录页下线了与聊天工作台重叠且不支持审批/停止的旧调试输入区，回归纯排障视图。其余共享绑定仍逐一检查。
        var replacedChatBindings = java.util.Set.of("chatModeSwitch", "chatModeOrdinary", "chatModeProject",
                "newChatConversationBtn", "chatConversationSearch", "chatConversationSearchHint");
        var replacedRunsBindings = java.util.Set.of("runsHeroTitle", "runConversationSelect",
                "newConversationBtn", "runForm", "runInput", "runBtn");
        var replacedSkillsBindings = java.util.Set.of("skillImport");
        Pattern identifiers = Pattern.compile("\\bid=\"([^\"]+)\"");
        for (String page : pages) {
            String workspace = resource("META-INF/resources/console/v3/" + page + ".html");
            assertThat(workspace).as("V3 页面 %s", page)
                    .contains("data-console-version=\"v3\"", "/assets/console-core.js?v=2.0.25",
                            "/assets/app.js?v=2.0.61", "/console/v2/assets/skills.js?v=2.2.0",
                            "/console/v2/assets/project-development.js?v=1.3.1",
                            "/console/v2/assets/local-projects.js?v=1.4.2",
                            "/console/v2/assets/client-projects.js?v=1.3.2",
                            "/console/v3/assets/workspace.js?v=3.2.1", "/console/v3/assets/chat-workspace.js?v=3.13.0",
                            "/console/v3/assets/project-file-preview.js?v=3.11.0",
                            "/console/v3/assets/project-operations.js?v=3.1.0",
                            "/console/v3/assets/chat-navigation.js?v=3.7.0",
                            "/console/v3/assets/system-settings.js?v=3.2.0")
                    .doesNotContain("localStorage", "sessionStorage", "模拟回答", "示例预览", "/console/v3/projects.html")
                    .doesNotContain("/console/v2/assets/multipage.css", "/console/v2/assets/sandbox-endpoints.css",
                            "/console/v2/assets/skill-artifacts.css", "/console/v2/assets/workbench.css",
                            "/console/v2/assets/local-projects.css", "/console/v2/assets/local-client.css");
            for (String stylesheet : new String[]{"compatibility.css", "workspace.css", "chat-workspace.css", "project-file-preview.css", "system-settings.css"}) {
                int position = workspace.indexOf("/console/v3/assets/" + stylesheet);
                assertThat(position).as("%s 的 %s 应在 head 预载", page, stylesheet)
                        .isGreaterThanOrEqualTo(0).isLessThan(workspace.indexOf("</head>"));
            }
            if ("chat".equals(page)) {
                assertThat(workspace).contains("id=\"v3UnifiedConversationNavigation\"", "id=\"v3NewConversation\"",
                        "id=\"v3FindConversation\"", "id=\"v3ContextTabs\"", "id=\"v3WorkbenchNewTab\"",
                        "id=\"v3ContextToggle\"", "id=\"v3ContextPanel\"",
                        "id=\"v3ComposerFilesMenu\"", "aria-haspopup=\"menu\"",
                        "id=\"v3WorkspaceLockBadge\"", "id=\"v3WorkspaceMeta\"",
                        "id=\"chatWorkspaceImport\"", "id=\"chatWorkspaceClear\"",
                        "id=\"chatWorkspaceSubtitle\"", "id=\"chatNativeDraftNote\"",
                        "id=\"chatNativeChooseFiles\"", "id=\"chatNativeFileInput\"",
                        "id=\"v3ExtraReferenceBar\"", "id=\"v3ExtraReferenceChip\"",
                        "id=\"v3ReferencedFilesBar\"", "id=\"v3ReferencedFilesList\"", "id=\"v3ReferencedFilesClear\"");
            } else if (!"login".equals(page)) {
                assertThat(workspace).as("V3 非聊天页 %s 不保留无效工作台控件和静态头像", page)
                        .doesNotContain("id=\"v3ContextToggle\"", "id=\"v3ContextPanel\"",
                                "class=\"user-avatar\"");
            }
            if ("local-client".equals(page)) {
                assertThat(workspace).doesNotContain("控制台服务已连接");
            }
            if ("tools".equals(page)) {
                assertThat(workspace).contains("id=\"projectToolCatalogSection\"", "id=\"installProjectToolsBtn\"",
                        "id=\"projectToolCatalogStatus\"");
            }
            if ("skills".equals(page)) {
                assertThat(workspace).contains("id=\"openSkillImportBtn\"", "id=\"skillImportDialog\"",
                        "id=\"importTabZip\"", "id=\"importTabCodex\"", "id=\"codexSkillList\"",
                        "id=\"skillSearchInput\"", "id=\"skillEnabledFilter\"", "id=\"skillConfirmDialog\"");
            }
            if ("runs".equals(page)) {
                assertThat(workspace)
                        .contains("id=\"runAgentSelect\"", "id=\"runFilterForm\"", "id=\"runList\"",
                                "id=\"runDetail\"", "id=\"runToolCalls\"", "href=\"/console/v3/chat.html\"")
                        .doesNotContain("id=\"runForm\"", "id=\"runInput\"", "id=\"runsHeroTitle\"",
                                "id=\"runConversationSelect\"");
            }
            if ("settings".equals(page)) {
                assertThat(workspace).contains("data-page=\"systemSettingsPage\"", "id=\"systemSettingsPage\"",
                        "id=\"settingsSummaryGrid\"", "id=\"settingsSearchInput\"", "id=\"settingsModeFilter\"",
                        "id=\"settingsCategoryNav\"", "id=\"settingsExecutionModeCard\"", "id=\"settingsItemList\"",
                        "id=\"settingsConfirmDialog\"", "id=\"settingsAuditReason\"");
                continue;
            }
            String original = resource("META-INF/resources/console/v2/" + page + ".html");
            Matcher identifier = identifiers.matcher(original);
            while (identifier.find()) {
                if ("chat".equals(page) && replacedChatBindings.contains(identifier.group(1))) {
                    continue;
                }
                if ("runs".equals(page) && replacedRunsBindings.contains(identifier.group(1))) {
                    continue;
                }
                if ("skills".equals(page) && replacedSkillsBindings.contains(identifier.group(1))) {
                    continue;
                }
                assertThat(workspace).as("%s 保留共享业务绑定 %s", page, identifier.group(1))
                        .contains("id=\"" + identifier.group(1) + "\"");
            }
        }
    }

    @Test
    void v3项目操作方式位于会话输入栏() throws IOException {
        String chat = resource("META-INF/resources/console/v3/chat.html");
        int start = chat.indexOf("<form id=\"chatForm\"");
        String composer = chat.substring(start, chat.indexOf("</form>", start));
        assertThat(composer).contains("id=\"v3UnifiedProjectModeRow\"",
                "for=\"v3UnifiedProjectMode\"", "id=\"v3UnifiedProjectMode\"",
                "value=\"ASK_ON_EFFECT\"", "value=\"ASK_ON_RISK\" selected", "value=\"FULL_ACCESS\"");
        assertThat(chat.indexOf("id=\"v3UnifiedProjectMode\""))
                .isEqualTo(chat.lastIndexOf("id=\"v3UnifiedProjectMode\""));
    }

    @Test
    void v3管理导航覆盖现有模块且外观层不新增演示数据源() throws IOException {
        String[] destinations = {"chat", "overview", "agents", "model-configs", "tools", "skills",
                "runs", "audit", "local-client", "settings"};
        String chat = resource("META-INF/resources/console/v3/chat.html");
        for (String destination : destinations) {
            assertThat(chat).contains("href=\"/console/v3/" + destination + ".html\"");
        }
        assertThat(chat).contains("href=\"/console/v3/settings.html\" data-require-permission=\"settings:read\" hidden");
        assertThat(chat).doesNotContain("href=\"/console/v3/projects.html\"");
        for (String script : new String[]{"workspace.js", "chat-workspace.js", "project-operations.js", "system-settings.js"}) {
            assertThat(resource("META-INF/resources/console/v3/assets/" + script))
                    .doesNotContain("localStorage", "sessionStorage", "simulationAnswer", "demo-run-", ".innerHTML");
        }
    }

    private String resource(String path) throws IOException {
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(path)) {
            assertThat(input).as("资源应存在：%s", path).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
