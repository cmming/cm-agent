const test = require("node:test");
const assert = require("node:assert/strict");
const modelConfiguration = require("../../main/resources/META-INF/resources/console/v3/assets/project-model-configuration.js");

function fixture({kind = "local", projectState = "ACTIVE", request}) {
    class Node {
        constructor() { this.children = []; this.dataset = {}; this.value = ""; this.disabled = false; }
        append(...nodes) { this.children.push(...nodes); }
        prepend(...nodes) { this.children.unshift(...nodes); }
        replaceChildren(...nodes) { this.children = nodes; }
        setAttribute() {}
        addEventListener(type, handler) { this[type] = handler; }
        remove() { this.removed = true; }
    }
    const document = {createElement: () => new Node()}, container = new Node();
    const view = modelConfiguration.create({document, container, request, isCurrent: () => true,
        project: {id: "project", state: projectState}, kind});
    const panel = container.children[0];
    return {view, select: panel.children[1].children[0], save: panel.children[2], reload: panel.children[3], message: panel.children[4], panel};
}

test("本机项目保存模型时携带读取的版本", async () => {
    const calls = [];
    const f = fixture({request: async (url, options) => {
        calls.push([url, options]);
        if (url === "/api/model-configs") return [{id: "m1", displayName: "模型一", enabled: true}, {id: "m2", enabled: false}];
        if (options?.method === "PUT") return {modelConfigId: "m1", version: 3};
        return {modelConfigId: null, version: 2};
    }});
    await f.view.load();
    assert.equal(f.select.children.length, 2);
    assert.match(f.message.textContent, /选择模型/);
    f.select.value = "m1"; f.select.change();
    await f.save.click();
    assert.deepEqual(JSON.parse(calls.at(-1)[1].body), {modelConfigId: "m1", expectedVersion: 2});
    assert.equal(calls.at(-1)[0], "/api/projects/project/chat/configuration");
    assert.match(f.message.textContent, /已保存/);
});

test("设备项目无模型与无权限都提供可行动提示", async () => {
    const noModels = fixture({kind: "client", request: async url => url === "/api/model-configs" ? [] : {modelConfigId: null, version: 0}});
    await noModels.view.load();
    assert.equal(noModels.save.disabled, true);
    assert.match(noModels.message.textContent, /没有已启用.*管理员/);
    assert.equal(noModels.panel.open, true);
    const forbidden = fixture({kind: "client", request: async url => {
        assert.ok(url === "/api/model-configs" || url === "/api/client-projects/project/chat/configuration");
        throw Object.assign(new Error("拒绝"), {status: 403, code: "FORBIDDEN", errorId: "error-1"});
    }});
    await forbidden.view.load();
    assert.match(forbidden.message.textContent, /model:read/);
    assert.match(forbidden.message.textContent, /FORBIDDEN.*error-1/);
    assert.equal(forbidden.save.disabled, true);
});

test("保存版本冲突后必须重新读取，不能用旧版本重试", async () => {
    let saves = 0;
    const f = fixture({request: async (url, options) => {
        if (url === "/api/model-configs") return [{id: "m", enabled: true}];
        if (options?.method === "PUT") { saves++; throw Object.assign(new Error("冲突"), {status: 409}); }
        return {modelConfigId: "m", version: 1};
    }});
    await f.view.load(); await f.save.click(); await f.save.click();
    assert.equal(saves, 1);
    assert.match(f.message.textContent, /重新读取/);
    assert.equal(f.save.disabled, true);
});

test("归档项目不能保存模型，离开后迟到响应不写入", async () => {
    const archived = fixture({projectState: "ARCHIVED", request: async url => url === "/api/model-configs"
        ? [{id: "m", enabled: true}] : {modelConfigId: "m", version: 1}});
    await archived.view.load();
    assert.equal(archived.save.disabled, true);
    assert.match(archived.message.textContent, /仅供查看/);
    let finish;
    const pending = new Promise(resolve => { finish = resolve; });
    const f = fixture({projectState: "ARCHIVED", request: async url => url === "/api/model-configs" ? [{id: "m", enabled: true}] : pending});
    const loading = f.view.load();
    f.view.dispose(); finish({modelConfigId: "m", version: 1}); await loading;
    assert.equal(f.panel.removed, true);
    assert.equal(f.save.disabled, true);
});
