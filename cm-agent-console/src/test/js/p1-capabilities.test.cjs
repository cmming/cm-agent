const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const core = require("../../main/resources/META-INF/resources/assets/console-core.js");
const resourcesRoot = path.join(__dirname, "../../main/resources/META-INF/resources");
const v3Dir = path.join(resourcesRoot, "console/v3");

test("审计与运行查询构造器正确编码筛选条件并转换时间参数", () => {
    const auditUrl = core.buildAuditQueryPath({
        limit: 20,
        cursor: "cur-1",
        status: "FAILED",
        eventType: "MODEL_CONFIG_TEST_CONNECTION",
        principalId: "admin",
        query: "err-42",
        from: "2026-11-25T08:00:00Z",
        to: "2026-11-25T09:00:00Z"
    });
    const parsedAudit = new URL(`http://localhost${auditUrl}`);
    assert.equal(parsedAudit.pathname, "/api/audit-events");
    assert.equal(parsedAudit.searchParams.get("limit"), "20");
    assert.equal(parsedAudit.searchParams.get("cursor"), "cur-1");
    assert.equal(parsedAudit.searchParams.get("status"), "FAILED");
    assert.equal(parsedAudit.searchParams.get("eventType"), "MODEL_CONFIG_TEST_CONNECTION");
    assert.equal(parsedAudit.searchParams.get("principalId"), "admin");
    assert.equal(parsedAudit.searchParams.get("query"), "err-42");
    assert.equal(parsedAudit.searchParams.get("from"), "2026-11-25T08:00:00.000Z");
    assert.equal(parsedAudit.searchParams.get("to"), "2026-11-25T09:00:00.000Z");

    const runUrl = core.buildRunQueryPath("agent/1", {
        limit: 20,
        status: "FAILED",
        query: "timeout"
    });
    const parsedRun = new URL(`http://localhost${runUrl}`);
    assert.equal(parsedRun.pathname, "/api/agents/agent%2F1/runs");
    assert.equal(parsedRun.searchParams.get("status"), "FAILED");
    assert.equal(parsedRun.searchParams.get("query"), "timeout");
});

test("耗时、Token 用量格式化与总览统计聚合逻辑准确", () => {
    assert.equal(core.formatDuration(null), "—");
    assert.equal(core.formatDuration(420), "420 ms");
    assert.equal(core.formatDuration(2350), "2.35 s");
    assert.equal(core.formatDuration(125000), "2m 5s");

    assert.equal(core.formatTokenUsage({}), "—");
    assert.equal(core.formatTokenUsage({promptTokens: 800, completionTokens: 440, totalTokens: 1240}), "1,240（输入 800 / 输出 440）");

    const summary = core.summarizeRunMetrics([
        {status: "SUCCEEDED", durationMillis: 1000, totalTokens: 500},
        {status: "SUCCEEDED", durationMillis: 3000, totalTokens: 700},
        {status: "FAILED", durationMillis: 2000, totalTokens: 100},
        {status: "RUNNING", durationMillis: null, totalTokens: null}
    ]);
    assert.equal(summary.count, 4);
    assert.equal(summary.terminalCount, 3);
    assert.equal(summary.succeededCount, 2);
    assert.equal(summary.successRateText, "67%");
    assert.equal(summary.avgDurationMillis, 2000);
    assert.equal(summary.totalTokens, 1300);
    assert.equal(summary.hasTokenData, true);
});

test("审计 CSV 导出包含 UTF-8 BOM、正确引号转义并中和公式注入前缀", () => {
    const csv = core.exportAuditToCsv([
        {
            id: "e1",
            eventType: "AGENT_RUN",
            resourceType: "RUN",
            resourceId: "r-1",
            status: "FAILED",
            principalId: "=CMD|' /C calc'!A0",
            message: "包含\"引号\"与,逗号",
            createdAt: "2026-11-25T09:00:00Z"
        }
    ]);
    assert.ok(csv.startsWith("\uFEFF事件ID,事件类型"));
    assert.match(csv, /'=CMD\|' \/C calc'!A0/);
    assert.match(csv, /"包含""引号""与,逗号"/);
});

test("会话导出 Markdown 保留对话轮次、文本块与脱敏工具名称", () => {
    const md = core.formatConversationMarkdown({
        title: "排查线上超时",
        scopeLabel: "独立会话",
        exportedAt: "2026/11/25 18:00:00",
        messages: [
            {
                role: "USER",
                createdAt: "2026-11-25T09:00:00Z",
                contentBlocks: [{type: "TEXT", text: "帮我检查日志"}]
            },
            {
                role: "ASSISTANT",
                senderName: "运维助手",
                createdAt: "2026-11-25T09:00:03Z",
                contentBlocks: [
                    {type: "TOOL_USE", toolName: "query_logs", text: "{\"secret\":\"masked\"}"},
                    {type: "TEXT", text: "已定位到超时原因：\n```java\nreturn 1;\n```"}
                ]
            }
        ]
    });
    assert.match(md, /^# 排查线上超时/m);
    assert.match(md, /## 用户/);
    assert.match(md, /## 运维助手/);
    assert.match(md, /> 调用工具：`query_logs`/);
    assert.match(md, /```java\nreturn 1;\n```/);
    assert.doesNotMatch(md, /masked/);
});

test("V3 控制台页面包含 P1 控件且核心脚本保持零 innerHTML 与零客户端持久化", () => {
    const chatHtml = fs.readFileSync(path.join(v3Dir, "chat.html"), "utf8");
    const modelConfigsHtml = fs.readFileSync(path.join(v3Dir, "model-configs.html"), "utf8");
    const auditHtml = fs.readFileSync(path.join(v3Dir, "audit.html"), "utf8");
    const runsHtml = fs.readFileSync(path.join(v3Dir, "runs.html"), "utf8");
    const overviewHtml = fs.readFileSync(path.join(v3Dir, "overview.html"), "utf8");

    assert.match(chatHtml, /id="chatExportMarkdownBtn"/);
    assert.match(modelConfigsHtml, /id="testModelConfigBtn"/);
    assert.match(modelConfigsHtml, /id="modelConnectivityStatus"/);
    assert.match(auditHtml, /id="auditFilterForm"/);
    assert.match(auditHtml, /id="exportAuditCsvBtn"/);
    assert.match(auditHtml, /id="exportAuditJsonBtn"/);
    assert.match(runsHtml, /id="runFilterForm"/);
    assert.match(overviewHtml, /id="overviewRunMetrics"/);
    assert.match(overviewHtml, /id="overviewTokenSummary"/);

    for (const rel of [
        "assets/app.js",
        "assets/console-core.js",
        "console/v3/assets/workspace.js",
        "console/v3/assets/chat-workspace.js"
    ]) {
        const source = fs.readFileSync(path.join(resourcesRoot, rel), "utf8");
        assert.doesNotMatch(source, /\.innerHTML\b/, `${rel} 不得使用 .innerHTML`);
        assert.doesNotMatch(source, /\blocalStorage\b|\bsessionStorage\b/, `${rel} 不得使用 localStorage/sessionStorage`);
    }

    const navSource = fs.readFileSync(path.join(v3Dir, "assets/chat-navigation.js"), "utf8");
    assert.match(navSource, /id="v3ConversationRenameDialog"/);
    assert.match(navSource, /id="v3ConversationDeleteDialog"/);
    assert.match(navSource, /method:\s*"PATCH"/);
    assert.match(navSource, /method:\s*"DELETE"/);
    assert.match(navSource, /&q=/);
});
