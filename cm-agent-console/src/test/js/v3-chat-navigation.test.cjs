const test = require("node:test");
const assert = require("node:assert/strict");
const navigation = require("../../main/resources/META-INF/resources/console/v3/assets/chat-navigation.js");
const core = require("../../main/resources/META-INF/resources/assets/console-core.js");

test("会话相对时间按当地日期显示，跨日仍准确标记昨天", () => {
    const now = new Date(2026, 10, 23, 0, 10);
    assert.equal(navigation.threadAge(new Date(2026, 10, 22, 23, 45).toISOString(), now), "昨天");
    assert.equal(navigation.threadAge(new Date(2026, 10, 23, 0, 10).toISOString(), now), "刚刚");
    assert.equal(navigation.threadAge("无效时间", now), "");
});

test("项目和独立会话在同级按活动排序，关键词也可命中已经加载的项目会话", () => {
    const ordinary = {id: "ordinary", title: "整理周报", updatedAt: "2026-11-23T01:00:00Z"};
    const home = {id: "home", source: "local", name: "工作目录", updatedAt: "2026-11-23T03:00:00Z", matchedChild: true};
    const device = {id: "device", source: "client", name: "归档资料", updatedAt: "2026-11-23T02:00:00Z"};
    const rows = navigation.rootEntries([ordinary], [device, home]);
    assert.deepEqual(rows.map(row => row.project?.id || row.thread.id), ["home", "device", "ordinary"]);
    assert.deepEqual(navigation.rootEntries([ordinary], [device], "周报").map(row => row.thread.id), ["ordinary"]);
    assert.equal(navigation.rootEntries([ordinary], [home], "项目内会话")[0].project.id, "home");
});

test("同一项目选择另一台设备时只发送单轮设备授权，选择项目执行时才带项目操作方式", () => {
    const local = {id: "project", source: "local"};
    const device = {deviceId: "paired", mode: "ASK_ON_EFFECT", categories: ["COMMAND"]};
    assert.deepEqual(navigation.requestPayload("请整理", null, local, "ASK_ON_RISK"), {
        input: "请整理", localClient: null, useSelectedAgent: true, projectAuthorizationMode: "ASK_ON_RISK"
    });
    assert.deepEqual(navigation.requestPayload("请整理", device, local, "FULL_ACCESS"), {
        input: "请整理", localClient: device, useSelectedAgent: true
    });
    assert.deepEqual(navigation.headersFor(local), {"X-CM-Agent-Local-Project": "1"});
    assert.deepEqual(navigation.headersFor({id: "c", source: "client"}), {"X-CM-Agent-Client-Project": "1"});
    assert.throws(() => navigation.requestPayload("请整理", device, {source: "client"}, "FULL_ACCESS"), /已绑定/);
    assert.equal(navigation.conversationBase("a/b"), "/api/conversations/a%2Fb");
});

test("统一视图保留原会话不同 Agent 的已处理审批，仍排除其他会话和待处理项", () => {
    const first = {approvalId: "a", conversationId: "chat", runId: "r1", agentId: "A",
        status: "APPROVED", decidedAt: "2026-11-23T01:00:00Z", canDecide: true};
    const next = {...first, approvalId: "b", runId: "r2", agentId: "B", decidedAt: "2026-11-23T02:00:00Z"};
    const pending = {...first, approvalId: "p", status: "PENDING"};
    const other = {...first, approvalId: "c", conversationId: "other"};
    const rows = core.mergeApprovalHistory([first], [next, pending, other], "B", "chat", true);
    assert.deepEqual(rows.map(row => row.approvalId), ["b", "a"]);
    assert.ok(rows.every(row => row.canDecide === false));
    assert.deepEqual(core.mergeApprovalHistory([first], [next], "B", "chat").map(row => row.approvalId), ["b"]);
});
