const test = require("node:test");
const assert = require("node:assert/strict");
const {createReader, checkedChunk, failureText} = require("../../main/resources/META-INF/resources/console/v3/assets/project-file-preview.js");
const client = require("../../main/resources/META-INF/resources/console/v2/assets/client-projects.js");

const local = {id: "project-a", source: "local", state: "ACTIVE"};
const device = {id: "device-project", source: "client", state: "ACTIVE"};
const localHeaders = {"X-CM-Agent-Local-Project": "1"};
const deviceHeaders = {"X-CM-Agent-Client-Project": "1"};
const requestId = "00000000-0000-4000-8000-000000000021";
const host = {crypto: {randomUUID: () => requestId}, setTimeout};
const bounds = () => ({signal: new AbortController().signal, isCurrent: () => true});
const chunk = {path: "README.md", content: "示例正文", offset: 0, nextOffset: 12,
    totalBytes: 24, hasMore: true, sha256: "a".repeat(64)};

test("本机目录、文本与文件名搜索沿用同源只读接口和来源标头", async () => {
    const calls = [], gate = bounds();
    const reader = createReader({project: local, headers: localHeaders, request: async (url, options) => calls.push({url, options})});
    await reader.list("模块 A", "请求/游标", gate);
    await reader.read("模块 A/README.md", 12, gate);
    await reader.search("README 修改", gate);
    assert.deepEqual(calls.map(call => new URL(call.url, "http://test.invalid").pathname), [
        "/api/projects/project-a/files", "/api/projects/project-a/text", "/api/projects/project-a/search"
    ]);
    const params = calls.map(call => new URL(call.url, "http://test.invalid").searchParams);
    assert.deepEqual(Object.fromEntries(params[0]), {path: "模块 A", limit: "100", cursor: "请求/游标"});
    assert.deepEqual(Object.fromEntries(params[1]), {path: "模块 A/README.md", offset: "12", maxBytes: "65536"});
    assert.deepEqual(Object.fromEntries(params[2]), {query: "README 修改", content: "false"});
    for (const {options} of calls) {
        assert.equal(options.method, undefined);
        assert.equal(options.signal, gate.signal);
        assert.deepEqual(options.headers, localHeaders);
    }
});

test("配对设备只提交带原请求号的读取任务并复用轮询", async () => {
    const calls = [];
    const reader = createReader({project: device, headers: deviceHeaders, host, client, request: async (url, options) => {
        calls.push({url, options});
        return options.method === "POST"
            ? {requestId, expiresAt: new Date(Date.now() + 5000).toISOString()}
            : {requestId, state: "SUCCEEDED", output: chunk};
    }});
    assert.deepEqual(await reader.read("README.md", 0, bounds()), chunk);
    assert.deepEqual(calls.map(call => call.url), [
        "/api/client-projects/device-project/queries", "/api/client-projects/queries/" + requestId
    ]);
    assert.deepEqual(JSON.parse(calls[0].options.body), {
        requestId, kind: "READ", path: "README.md", cursor: "", limit: 100,
        offset: 0, maxBytes: 65536, query: "", content: false
    });
    assert.ok(calls.every(call => call.options.headers === deviceHeaders));
});

test("设备回执编号不一致或项目已切换时不会继续查询", async () => {
    for (const mismatch of [true, false]) {
        let calls = 0;
        const reader = createReader({project: device, headers: deviceHeaders, client, host,
            request: async () => {
                calls++;
                return {requestId: mismatch ? "other" : requestId, expiresAt: new Date(Date.now() + 5000).toISOString()};
            }});
        const expected = mismatch ? /原请求编号/ : /工作区已离开/;
        await assert.rejects(reader.list("", "", {...bounds(), isCurrent: () => false}), expected);
        assert.equal(calls, 1);
    }
});

test("设备查询失败保留回执关联编号，忽略不可显示的响应正文", async () => {
    const id = "00000000-0000-4000-8000-000000000022";
    const reader = createReader({project: device, request: async (_, options) => options.method === "POST"
        ? {requestId, expiresAt: new Date(Date.now() + 5000).toISOString()}
        : {requestId, state: "FAILED", errorCode: "CLIENT_PROJECT_QUERY_FAILED", errorId: id,
            error: "不应显示的内部路径和错误正文"}, headers: deviceHeaders, client, host});
    await assert.rejects(reader.list("", "", bounds()), error => {
        const message = failureText(error, "文件列表读取");
        assert.match(message, /配对设备未完成本次读取/);
        assert.ok(message.includes(id));
        assert.doesNotMatch(message, /不应显示/);
        return true;
    });
});

test("继续读取须命中相同路径、偏移和完整文件摘要", () => {
    assert.equal(checkedChunk(chunk, "README.md", 0, null), chunk);
    const next = {...chunk, offset: 12, nextOffset: 24, hasMore: false};
    assert.equal(checkedChunk(next, "README.md", 12, chunk), next);
    assert.throws(() => checkedChunk({...next, sha256: "b".repeat(64)}, "README.md", 12, chunk),
        error => error.code === "FILE_PREVIEW_VERSION_CHANGED");
    for (const bad of [{...chunk, path: "elsewhere"}, {...chunk, nextOffset: 0}]) {
        assert.throws(() => checkedChunk(bad, "README.md", 0, null),
            error => error.code === "FILE_PREVIEW_INVALID_TEXT");
    }
});

test("权限错误保留服务端的编号但不显示原始错误文本", () => {
    const error = Object.assign(new Error("internal URL, fixture sensitive message and stack"), {
        status: 403, code: "PROJECT_FILE_ACCESS_DENIED", errorId: "file-denied-01"
    });
    const text = failureText(error, "文件预览");
    assert.match(text, /没有权限/);
    assert.match(text, /PROJECT_FILE_ACCESS_DENIED.*file-denied-01/);
    assert.doesNotMatch(text, /internal|sensitive|stack/);
});
