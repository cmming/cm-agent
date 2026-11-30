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

function serverSearchHarness(request) {
    let nextTimer = 0;
    const pendingTimers = new Map();
    const calls = [];
    const changes = [];
    const search = navigation.createServerConversationSearch({
        host: {
            setTimeout(callback) {
                const key = ++nextTimer;
                pendingTimers.set(key, callback);
                return key;
            },
            clearTimeout(key) { pendingTimers.delete(key); }
        },
        request(path) {
            const query = new URL(path, "http://example.test").searchParams.get("q");
            calls.push(query);
            return request(query);
        },
        changed() { changes.push(search.value()); }
    });
    return {search, calls, changes, flush() {
        const timers = [...pendingTimers.values()];
        pendingTimers.clear();
        return Promise.all(timers.map(callback => callback()));
    }};
}

test("普通会话搜索区分加载、失败和空结果，重试保留关键词与同号脱敏诊断", async () => {
    let attempts = 0;
    const h = serverSearchHarness(async () => {
        if (++attempts === 1) {
            throw Object.assign(new Error("https://private.example.test secret=fixture-only"), {
                status: 503, code: "SEARCH_UNAVAILABLE", errorId: "fixture-error-42"
            });
        }
        return {items: []};
    });
    h.search.search("  中文标题  ");
    assert.deepEqual(h.calls, []);
    assert.equal(h.search.value().status, "loading");
    await h.flush();
    assert.deepEqual(h.search.value(), {
        query: "中文标题", status: "failed", items: [],
        failure: "普通会话搜索失败。 错误码 SEARCH_UNAVAILABLE 错误编号 fixture-error-42"
    });
    await h.search.search(h.search.value().query, {retry: true});
    assert.deepEqual(h.calls, ["中文标题", "中文标题"]);
    assert.deepEqual(h.changes.map(state => state.status), ["loading", "failed", "loading", "loaded"]);
    assert.deepEqual(h.search.value(), {query: "中文标题", status: "loaded", items: [], failure: ""});
});

test("切换关键词或关闭弹框后，迟到响应和未触发的防抖搜索失效", async () => {
    let finishFirst;
    const last = {id: "current", title: "当前关键词命中"};
    const h = serverSearchHarness(query => query === "旧关键词"
        ? new Promise(resolve => { finishFirst = resolve; }) : Promise.resolve({items: [last]}));
    h.search.search("旧关键词");
    const first = h.flush();
    h.search.search("当前关键词");
    await h.flush();
    finishFirst({items: [{id: "stale", title: "旧结果"}]});
    await first;
    assert.deepEqual(h.search.value().items, [last]);
    h.search.search("即将关闭");
    h.search.reset();
    await h.flush();
    assert.deepEqual(h.calls, ["旧关键词", "当前关键词"]);
    assert.equal(h.search.value().status, "idle");
});

test("普通会话搜索拒绝原始响应及不符合格式的诊断字段", async () => {
    const h = serverSearchHarness(async () => {
        throw Object.assign(new Error("java.lang.IllegalStateException: /internal/path"), {
            status: 403, code: "https://private.example.test/raw", errorId: "Bearer fixture-secret"
        });
    });
    h.search.search("权限检查");
    await h.flush();
    assert.equal(h.search.value().failure, "当前账号无权搜索普通会话。");
});
