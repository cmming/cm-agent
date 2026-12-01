const test = require("node:test");
const assert = require("node:assert/strict");
const ops = require("../../main/resources/META-INF/resources/console/v3/assets/project-operations.js");
const development = require("../../main/resources/META-INF/resources/console/v2/assets/project-development.js");

function createFakeDom() {
    class FakeEl {
        constructor(tag = "div") {
            this.tagName = tag.toUpperCase();
            this.children = [];
            this.attributes = new Map();
            this.dataset = {};
            this.listeners = new Map();
            this.className = "";
            this.hidden = false;
            this.disabled = false;
            this.checked = false;
            this.type = "";
            this.value = "";
            this._text = "";
            this.parentNode = null;
        }
        get textContent() {
            return this._text + this.children.map(c => c.textContent).join("");
        }
        set textContent(val) {
            this._text = String(val ?? "");
            this.children = [];
        }
        setAttribute(k, v) { this.attributes.set(k, String(v)); }
        getAttribute(k) { return this.attributes.get(k) ?? null; }
        append(...nodes) {
            for (const n of nodes) {
                if (!n) continue;
                n.parentNode = this;
                this.children.push(n);
            }
        }
        replaceChildren(...nodes) {
            this.children = [];
            this._text = "";
            this.append(...nodes);
        }
        remove() {
            if (!this.parentNode) return;
            this.parentNode.children = this.parentNode.children.filter(c => c !== this);
            this.parentNode = null;
        }
        addEventListener(type, fn) {
            const list = this.listeners.get(type) || [];
            list.push(fn);
            this.listeners.set(type, list);
        }
        dispatchEvent(event) {
            for (const fn of this.listeners.get(event.type) || []) fn({target: this, ...event});
        }
        click() { if (!this.disabled) this.dispatchEvent({type: "click"}); }
        findAll(predicate) {
            const out = [];
            const walk = node => {
                for (const c of node.children) {
                    if (predicate(c)) out.push(c);
                    walk(c);
                }
            };
            walk(this);
            return out;
        }
    }
    const container = new FakeEl("div");
    const document = {createElement: tag => new FakeEl(tag)};
    return {document, container, FakeEl};
}

const flush = () => new Promise(resolve => setTimeout(resolve, 10));

test("extractCommandIds 从审批和工具摘要提取去重后的设备命令编号", () => {
    const id1 = "00000000-0000-4000-8000-000000000101";
    const id2 = "00000000-0000-4000-8000-000000000102";
    assert.deepEqual(ops.extractCommandIds([
        `项目命令 commandId=${id1} version=1 digest=${"a".repeat(64)}`,
        `重复 commandId=${id1}`,
        `另一项 commandId=${id2} version=2`
    ]), [id1, id2]);
});

test("本机项目受控操作支持查询、命令输出刷新、停止以及 UNKNOWN 人工对账与锁定", async () => {
    const {document, container} = createFakeDom();
    const calls = [];
    const opId = "00000000-0000-4000-8000-000000000201";
    const runId = "00000000-0000-4000-8000-000000000202";
    const digest = "b".repeat(64);
    let opState = "UNKNOWN";
    let failResolveOnce = true;

    const api = {
        async request(url, options = {}) {
            calls.push({url, method: options.method || "GET", headers: options.headers, body: options.body});
            if (url.endsWith("/operations?limit=100")) {
                return [{operationId: opId, kind: "COMMAND", version: 2, digest, state: opState, notice: "需人工核对"}];
            }
            if (url.endsWith(`/commands/${opId}`)) {
                return {state: "RUNNING", sequence: 3, exitCode: null, outputAvailable: true, stdout: "out-line", stderr: ""};
            }
            if (url.endsWith(`/commands/${opId}/cancel`)) {
                return {state: "CANCELLING"};
            }
            if (url.endsWith(`/operations/${opId}/resolve-unknown`)) {
                if (failResolveOnce) {
                    failResolveOnce = false;
                    throw new Error("网络断开");
                }
                opState = "CANCELLED";
                return {operationId: opId, state: "CANCELLED", version: 3};
            }
            throw new Error(`unexpected ${url}`);
        }
    };

    const panel = ops.createPanel({
        document,
        host: {AbortController, CmAgentProjectDevelopment: development},
        container,
        api
    });
    panel.setContext({
        project: {id: "proj-1", name: "测试项目", source: "local", state: "ACTIVE"},
        runIds: [runId],
        autoLoad: true
    });
    await flush();

    assert.equal(calls[0].url, `/api/projects/proj-1/runs/${runId}/operations?limit=100`);
    assert.deepEqual(calls[0].headers, {"X-CM-Agent-Local-Project": "1"});

    const buttons = () => container.findAll(n => n.tagName === "BUTTON");
    const checkboxes = () => container.findAll(n => n.tagName === "INPUT" && n.type === "checkbox");

    // 1. 刷新命令输出后展示标准输出，且激活停止按钮。
    const statusBtn = buttons().find(b => b.textContent === "刷新状态与输出");
    assert.ok(statusBtn);
    statusBtn.click();
    await flush();
    assert.match(container.textContent, /out-line/);

    const stopBtn = buttons().find(b => b.textContent === "停止这次命令");
    assert.equal(stopBtn.disabled, false);
    stopBtn.click();
    await flush();
    assert.equal(calls.filter(c => c.url.endsWith("/cancel")).length, 1);
    assert.equal(stopBtn.disabled, true, "单次停止点击后应保持防重锁");

    // 2. UNKNOWN 对账必须先勾选确认框；网络失败保持锁定，必须通过权威刷新后才能重新提交。
    const resolveBtn = buttons().find(b => b.textContent === "终结原意图");
    const ack = checkboxes()[0];
    assert.equal(resolveBtn.disabled, true);
    ack.checked = true;
    ack.dispatchEvent({type: "change"});
    assert.equal(resolveBtn.disabled, false);

    resolveBtn.click();
    await flush();
    assert.match(container.textContent, /不会自动再次提交/);
    assert.equal(resolveBtn.disabled, true);

    // 刷新操作状态后解除网络未知锁，再次提交成功并更新为已终结。
    await panel.refresh();
    await flush();
    const ack2 = checkboxes()[0];
    const resolveBtn2 = buttons().find(b => b.textContent === "终结原意图");
    ack2.checked = true;
    ack2.dispatchEvent({type: "change"});
    resolveBtn2.click();
    await flush();
    const resolveCalls = calls.filter(c => c.url.endsWith("/resolve-unknown"));
    assert.equal(resolveCalls.length, 2);
    assert.deepEqual(JSON.parse(resolveCalls[1].body), {expectedVersion: 2, acknowledgeExternalEffects: true});
    assert.match(container.textContent, /原意图已终结/);
    panel.dispose();
});

test("归档本机项目仅展示只读操作元数据，不暴露停止或人工对账按钮", async () => {
    const {document, container} = createFakeDom();
    const opId = "00000000-0000-4000-8000-000000000301";
    const runId = "00000000-0000-4000-8000-000000000302";
    const panel = ops.createPanel({
        document,
        host: {AbortController, CmAgentProjectDevelopment: development},
        container,
        api: {
            async request() {
                return [{operationId: opId, kind: "COMMAND", version: 1, digest: "c".repeat(64), state: "UNKNOWN"}];
            }
        }
    });
    panel.setContext({
        project: {id: "proj-arch", name: "归档项目", source: "local", state: "ARCHIVED"},
        runIds: [runId],
        autoLoad: true
    });
    await flush();
    const labels = container.findAll(n => n.tagName === "BUTTON").map(b => b.textContent);
    assert.equal(labels.includes("终结原意图"), false);
    assert.equal(labels.includes("停止这次命令"), false);
    assert.equal(labels.includes("刷新状态与输出"), false);
    panel.dispose();
});

test("配对设备项目支持命令状态核对、停止与 UNKNOWN 对账", async () => {
    const {document, container} = createFakeDom();
    const cmdId = "00000000-0000-4000-8000-000000000401";
    const calls = [];
    const panel = ops.createPanel({
        document,
        host: {
            AbortController,
            CmAgentClientProjects: {async waitForTask() { return {state: "SUCCEEDED"}; }}
        },
        container,
        api: {
            async request(url, options = {}) {
                calls.push({url, method: options.method || "GET", headers: options.headers, body: options.body});
                if (url.endsWith("/status") || url.endsWith("/stop")) {
                    return {requestId: "task-1", expiresAt: new Date(Date.now() + 5000).toISOString()};
                }
                if (url.endsWith(`/commands/${cmdId}`)) {
                    return {commandId: cmdId, version: 4, state: "UNKNOWN", outputAvailable: false, stopRequested: true};
                }
                if (url.endsWith("/resolve-unknown")) {
                    return {commandId: cmdId, version: 5, state: "UNKNOWN"};
                }
                throw new Error(`unexpected ${url}`);
            }
        }
    });
    panel.setContext({
        project: {id: "cp-1", name: "win-box", source: "client", state: "ACTIVE"},
        commandIds: [cmdId],
        autoLoad: true
    });
    await flush();

    const buttons = () => container.findAll(n => n.tagName === "BUTTON");
    buttons().find(b => b.textContent === "核对设备状态").click();
    await flush();
    assert.equal(calls[0].url, `/api/client-projects/cp-1/commands/${cmdId}/status`);
    assert.deepEqual(calls[0].headers, {"X-CM-Agent-Client-Project": "1"});
    assert.match(container.textContent, /命令结果未知/);

    const ack = container.findAll(n => n.tagName === "INPUT" && n.type === "checkbox")[0];
    ack.checked = true;
    buttons().find(b => b.textContent === "确认 UNKNOWN 对账").click();
    await flush();
    const resolveCall = calls.find(c => c.url.endsWith("/resolve-unknown"));
    assert.ok(resolveCall);
    assert.deepEqual(JSON.parse(resolveCall.body), {expectedVersion: 4, acknowledgeExternalEffects: true});
    assert.match(container.textContent, /已记录 UNKNOWN 对账/);
    panel.dispose();
});
