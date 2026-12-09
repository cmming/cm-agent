const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const settingsModule = require("../../main/resources/META-INF/resources/console/v3/assets/system-settings.js");
const resourcesRoot = path.join(__dirname, "../../main/resources/META-INF/resources");
const appSource = fs.readFileSync(path.join(resourcesRoot, "assets/app.js"), "utf8");

function makeNode(tag, attrs = {}) {
    const node = {
        tagName: tag.toUpperCase(),
        className: "",
        textContent: "",
        value: "",
        checked: false,
        disabled: false,
        hidden: false,
        open: false,
        type: "",
        title: "",
        placeholder: "",
        dataset: {},
        attrs: {},
        children: [],
        listeners: {},
        setAttribute(key, value) {
            this.attrs[key] = String(value);
            if (key.startsWith("data-")) {
                const camel = key.slice(5).replace(/-([a-z])/g, (_, ch) => ch.toUpperCase());
                this.dataset[camel] = String(value);
            }
        },
        getAttribute(key) {
            return this.attrs[key] ?? null;
        },
        addEventListener(name, fn) {
            this.listeners[name] ||= [];
            this.listeners[name].push(fn);
        },
        removeEventListener(name, fn) {
            if (!this.listeners[name]) return;
            this.listeners[name] = this.listeners[name].filter((item) => item !== fn);
        },
        dispatch(name, event = {}) {
            const payload = {target: this, preventDefault() {}, ...event};
            for (const fn of this.listeners[name] || []) {
                fn(payload);
            }
        },
        append(...items) {
            for (const item of items) {
                if (item != null) this.children.push(item);
            }
        },
        replaceChildren(...items) {
            this.children = [];
            this.append(...items);
        },
        querySelectorAll(selector) {
            const result = [];
            const walk = (root) => {
                for (const child of root.children || []) {
                    if (selector === "[data-mode-filter]" && Object.hasOwn(child.dataset || {}, "modeFilter")) {
                        result.push(child);
                    }
                    walk(child);
                }
            };
            walk(this);
            return result;
        },
        focus() {},
        showModal() { this.open = true; },
        close() { this.open = false; },
        ...attrs
    };
    return node;
}

function createFakeDom() {
    const ids = {};
    const modeFilter = makeNode("div");
    for (const mode of ["ALL", "HOT", "READONLY", "OVERRIDDEN"]) {
        const btn = makeNode("button", {dataset: {modeFilter: mode}});
        btn.setAttribute("aria-pressed", mode === "ALL" ? "true" : "false");
        modeFilter.append(btn);
    }
    const knownIds = [
        "settingsMetaRow", "settingsRefreshBtn", "settingsDiscardBtn", "settingsSaveBtn",
        "settingsPageFeedback", "settingsSummaryGrid", "settingsToolbar", "settingsSearchInput",
        "settingsWorkspaceBody", "settingsCategoryNav", "settingsMainPanel", "settingsSectionHead",
        "settingsExecutionModeCard", "settingsItemList", "settingsDirtyBar", "settingsDirtySummary",
        "settingsDirtyDiscardBtn", "settingsDirtyReviewBtn", "settingsConfirmDialog",
        "settingsConfirmForm", "settingsDiffBody", "settingsAuditReason", "settingsDialogStatus",
        "settingsReloadAfterConflictBtn", "settingsDialogCancelBtn", "settingsDialogSubmitBtn"
    ];
    for (const id of knownIds) {
        ids[id] = makeNode(id.includes("Dialog") && id.endsWith("Dialog") ? "dialog" : "div");
    }
    ids.settingsModeFilter = modeFilter;
    ids.settingsPageFeedback.hidden = true;
    ids.settingsDirtyBar.hidden = true;
    ids.settingsReloadAfterConflictBtn.hidden = true;
    return {
        ids,
        document: {
            getElementById: (id) => ids[id] || null,
            createElement: (tag) => makeNode(tag)
        }
    };
}

function sampleView(overrides = {}) {
    return {
        version: 3,
        activeProfiles: ["local"],
        strictProfile: false,
        persistenceMode: "MEMORY",
        persistenceSummary: "内存模式（重启后丢失）",
        writable: true,
        overriddenCount: 1,
        hotEditableCount: 3,
        updatedBy: "admin",
        updatedAt: "2026-12-01T08:00:00Z",
        executionMode: {
            currentMode: "react",
            configuredMode: "react",
            available: true,
            drained: false,
            nonTerminalRuns: 2,
            nonTerminalTrials: 0,
            checkpoints: 1
        },
        securityReadiness: {readyCount: 3, totalCount: 4, strictAuditEnabled: true},
        categories: [
            {id: "runtime", name: "运行时与审批", description: "运行时参数"},
            {id: "outbound", name: "出站网络与发现", description: "出站策略"},
            {id: "security", name: "安全密钥与认证", description: "安全诊断"}
        ],
        items: [
            {
                key: "cm-agent.agentscope.model-timeout",
                category: "runtime",
                label: "模型调用超时",
                description: "单次模型调用超时时间",
                valueType: "DURATION_SECONDS",
                applyMode: "HOT",
                editable: true,
                lockedByProfile: false,
                lockReason: "",
                unit: "秒",
                minValue: 5,
                maxValue: 300,
                constraintText: "硬限制：5 – 300 秒",
                baselineValue: 60,
                effectiveValue: 90,
                overridden: true,
                updatedBy: "admin",
                updatedAt: "2026-12-01T08:00:00Z"
            },
            {
                key: "cm-agent.http-tools.allow-http",
                category: "outbound",
                label: "允许明文 HTTP",
                description: "出站明文开关",
                valueType: "BOOLEAN",
                applyMode: "HOT",
                editable: false,
                lockedByProfile: true,
                lockReason: "严格生产 Profile 门禁已强制锁定关闭",
                unit: "",
                minValue: null,
                maxValue: null,
                constraintText: "生产门禁禁止开启",
                baselineValue: false,
                effectiveValue: false,
                overridden: false
            },
            {
                key: "cm-agent.security.jwt-secret",
                category: "security",
                label: "JWT 密钥",
                description: "根信任凭据",
                valueType: "READONLY_TEXT",
                applyMode: "READONLY_SECRET",
                editable: false,
                lockedByProfile: false,
                lockReason: "安全红线项仅支持只读脱敏诊断",
                unit: "",
                minValue: null,
                maxValue: null,
                constraintText: "永不回显",
                baselineValue: "已配置（密钥原文永不回显）",
                effectiveValue: "已配置（密钥原文永不回显）",
                overridden: false
            }
        ],
        ...overrides
    };
}

function findFirst(root, predicate) {
    if (!root) return null;
    if (predicate(root)) return root;
    for (const child of root.children || []) {
        const hit = findFirst(child, predicate);
        if (hit) return hit;
    }
    return null;
}

test("parseDraftValue 与 buildPendingChanges 严格执行范围校验与自动还原基线", () => {
    const numItem = sampleView().items[0];
    assert.equal(settingsModule.parseDraftValue(numItem, "4").ok, false);
    assert.equal(settingsModule.parseDraftValue(numItem, "301").ok, false);
    assert.equal(settingsModule.parseDraftValue(numItem, "12.5").ok, false);
    assert.deepEqual(settingsModule.parseDraftValue(numItem, "120"), {ok: true, value: 120});

    const listItem = {key: "hosts", valueType: "STRING_LIST", applyMode: "HOT", editable: true, baselineValue: [], effectiveValue: []};
    assert.deepEqual(settingsModule.parseDraftValue(listItem, "a.example.com\nb.example.com, c.example.com"), {
        ok: true,
        value: ["a.example.com", "b.example.com", "c.example.com"]
    });

    // 已覆盖项改回与基线一致时自动转换为 resetKeys，而不是写入冗余覆盖。
    const drafts = new Map([["cm-agent.agentscope.model-timeout", 60]]);
    const pending = settingsModule.buildPendingChanges(sampleView().items, drafts, new Set());
    assert.deepEqual(pending.updates, {});
    assert.deepEqual(pending.resetKeys, ["cm-agent.agentscope.model-timeout"]);
    assert.equal(pending.diffs.length, 1);
    assert.equal(pending.diffs[0].action, "RESET");
});

test("settings:write 可完成修改、确认弹窗校验必填原因并成功提交 PUT 更新快照", async () => {
    const dom = createFakeDom();
    const requests = [];
    const initial = sampleView();
    const updated = sampleView({
        version: 4,
        items: initial.items.map((item) => item.key === "cm-agent.agentscope.model-timeout"
            ? {...item, effectiveValue: 120, overridden: true}
            : item)
    });
    const page = settingsModule.createPage({
        api: {
            request: async (url, options = {}) => {
                requests.push({url, options});
                if (options.method === "PUT") return updated;
                return initial;
            }
        },
        document: dom.document,
        getSessionEpoch: () => 1,
        core: {formatDateTime: (v) => String(v)}
    });

    await page.mount();
    assert.equal(dom.ids.settingsExecutionModeCard.hidden, false);
    assert.equal(dom.ids.settingsSaveBtn.disabled, true);

    const numberInput = findFirst(dom.ids.settingsItemList, (node) => node.tagName === "INPUT" && node.type === "number");
    assert.ok(numberInput);
    numberInput.value = "120";
    numberInput.dispatch("input");

    assert.equal(dom.ids.settingsSaveBtn.disabled, false);
    assert.equal(dom.ids.settingsDirtyBar.hidden, false);

    dom.ids.settingsSaveBtn.dispatch("click");
    assert.equal(dom.ids.settingsConfirmDialog.open, true);
    assert.equal(dom.ids.settingsDiffBody.children.length, 1);

    // 空白原因被前端拦截，不发网络请求。
    dom.ids.settingsAuditReason.value = "   ";
    dom.ids.settingsConfirmForm.dispatch("submit");
    assert.equal(requests.length, 1);
    assert.equal(dom.ids.settingsDialogStatus.dataset.tone, "error");

    dom.ids.settingsAuditReason.value = "延长超时适配长上下文";
    dom.ids.settingsConfirmForm.dispatch("submit");
    await new Promise((resolve) => setImmediate(resolve));

    assert.equal(requests.length, 2);
    assert.equal(requests[1].url, "/api/system-settings");
    assert.equal(requests[1].options.method, "PUT");
    const sent = JSON.parse(requests[1].options.body);
    assert.equal(sent.expectedVersion, 3);
    assert.equal(sent.reason, "延长超时适配长上下文");
    assert.deepEqual(sent.updates, {"cm-agent.agentscope.model-timeout": 120});
    assert.equal(dom.ids.settingsConfirmDialog.open, false);
    assert.match(dom.ids.settingsPageFeedback.textContent, /v4/);
    page.dispose();
});

test("409 版本冲突保留草稿并展示重新加载入口，settings:read 降级只读，403 隐藏工作区", async () => {
    const dom = createFakeDom();
    let putCount = 0;
    const page = settingsModule.createPage({
        api: {
            request: async (_url, options = {}) => {
                if (options.method === "PUT") {
                    putCount += 1;
                    const err = new Error("请求失败(409)：系统配置已被其他操作更新（错误码：SYSTEM_SETTINGS_CONFLICT，错误编号：err-409-1）");
                    err.status = 409;
                    err.code = "SYSTEM_SETTINGS_CONFLICT";
                    throw err;
                }
                return sampleView();
            }
        },
        document: dom.document,
        getSessionEpoch: () => 1
    });

    await page.mount();
    const numberInput = findFirst(dom.ids.settingsItemList, (node) => node.tagName === "INPUT" && node.type === "number");
    numberInput.value = "150";
    numberInput.dispatch("input");
    dom.ids.settingsSaveBtn.dispatch("click");
    dom.ids.settingsAuditReason.value = "测试冲突处理";
    dom.ids.settingsConfirmForm.dispatch("submit");
    await new Promise((resolve) => setImmediate(resolve));

    assert.equal(putCount, 1);
    assert.equal(dom.ids.settingsConfirmDialog.open, true);
    assert.equal(dom.ids.settingsReloadAfterConflictBtn.hidden, false);
    assert.match(dom.ids.settingsDialogStatus.textContent, /err-409-1/);
    page.dispose();

    // 只读权限降级
    const roDom = createFakeDom();
    const roView = sampleView({
        writable: false,
        items: sampleView().items.map((item) => ({...item, editable: false, lockReason: "当前账号仅拥有 settings:read 只读权限"}))
    });
    const roPage = settingsModule.createPage({
        api: {request: async () => roView},
        document: roDom.document,
        getSessionEpoch: () => 1
    });
    await roPage.mount();
    assert.equal(roDom.ids.settingsSaveBtn.hidden, true);
    assert.equal(roDom.ids.settingsDiscardBtn.hidden, true);
    assert.match(roDom.ids.settingsPageFeedback.textContent, /只读诊断模式/);
    const roInput = findFirst(roDom.ids.settingsItemList, (node) => node.tagName === "INPUT" && node.type === "number");
    assert.equal(roInput.disabled, true);
    roPage.dispose();

    // 403 无权限隐藏主体区域并展示错误编号
    const deniedDom = createFakeDom();
    const deniedPage = settingsModule.createPage({
        api: {
            request: async () => {
                const err = new Error("请求失败(403)：无权访问系统配置（错误码：ACCESS_DENIED，错误编号：err-403-9）");
                err.status = 403;
                throw err;
            }
        },
        document: deniedDom.document,
        getSessionEpoch: () => 1
    });
    await deniedPage.mount();
    assert.equal(deniedDom.ids.settingsWorkspaceBody.hidden, true);
    assert.equal(deniedDom.ids.settingsToolbar.hidden, true);
    assert.match(deniedDom.ids.settingsPageFeedback.textContent, /err-403-9/);
    deniedPage.dispose();
});

test("V3 系统配置路由仅对 V3 开放、按 settings:read 控制侧栏显隐且样式无 V2 蓝色残留", () => {
    const header = appSource.slice(appSource.indexOf("const consoleVersion ="), appSource.indexOf("const HTTP_TOOL_FORM_EXAMPLE"));
    const v3Ctx = {document: {body: {dataset: {consoleVersion: "v3", page: "systemSettingsPage"}}}};
    vm.runInNewContext(`${header}\nthis.paths = multiPagePaths;`, v3Ctx);
    assert.equal(v3Ctx.paths.systemSettingsPage, "/console/v3/settings.html");

    const v2Ctx = {document: {body: {dataset: {consoleVersion: "v2", page: "overviewPage"}}}};
    vm.runInNewContext(`${header}\nthis.paths = multiPagePaths;`, v2Ctx);
    assert.equal(Object.hasOwn(v2Ctx.paths, "systemSettingsPage"), false);

    const v2Dir = path.join(resourcesRoot, "console/v2");
    assert.equal(fs.existsSync(path.join(v2Dir, "settings.html")), false, "V2 不应新增系统配置页");

    const css = fs.readFileSync(path.join(resourcesRoot, "console/v3/assets/system-settings.css"), "utf8");
    assert.doesNotMatch(
        css,
        /#(?:eef4ff|a9c4ef|2865d8|1e50b0|f2f6ff|172238|1b3558|1d426f)\b/i,
        "system-settings.css 不应引入 V2 蓝色硬编码"
    );
    // 单位下拉框必须显式覆写全局 select { width: 100% }，避免挤压数字输入框，并保留 V3 下拉箭头背景图。
    const selectRule = css.match(/select\.settings-unit-select\s*\{[^}]*\}/);
    assert.ok(selectRule, "应定义紧凑宽度的 select.settings-unit-select 样式");
    assert.match(selectRule[0], /\bwidth:\s*76px;/, "单位下拉框应显式固定宽度");
    assert.doesNotMatch(selectRule[0], /\bbackground:/, "不得用 background 简写覆盖 workspace.css 的下拉箭头背景图");
});

test("DATA_SIZE_BYTES 单位推断、换算校验与格式化全部按 1024 进制精确执行", () => {
    const kbMaxItem = {
        key: "cm-agent.workspace-context.max-file-bytes",
        valueType: "DATA_SIZE_BYTES",
        unit: "字节",
        minValue: 1,
        maxValue: 262144
    };
    const mbMaxItem = {
        key: "cm-agent.skills.max-zip-bytes",
        valueType: "DATA_SIZE_BYTES",
        unit: "字节",
        minValue: 1,
        maxValue: 16777216
    };

    // 上限不足 1MB 的配置不展示 MB 单位，避免无效选项。
    assert.deepEqual(settingsModule.allowedDataSizeUnits(kbMaxItem).map((u) => u.code), ["B", "KB"]);
    assert.deepEqual(settingsModule.allowedDataSizeUnits(mbMaxItem).map((u) => u.code), ["B", "KB", "MB"]);

    assert.equal(settingsModule.pickPreferredSizeUnit(16384, kbMaxItem), "KB");
    assert.equal(settingsModule.pickPreferredSizeUnit(4194304, mbMaxItem), "MB");
    assert.equal(settingsModule.pickPreferredSizeUnit(1500, kbMaxItem), "B");

    assert.equal(settingsModule.formatValue(kbMaxItem, 16384), "16 KB (16,384 字节)");
    assert.equal(settingsModule.formatValue(mbMaxItem, 4194304), "4 MB (4,194,304 字节)");
    assert.equal(settingsModule.formatValue(kbMaxItem, 1500), "1,500 字节");

    assert.deepEqual(settingsModule.parseDraftValue(kbMaxItem, "64", {unit: "KB"}), {ok: true, value: 65536});
    assert.deepEqual(settingsModule.parseDraftValue(mbMaxItem, "1.5", {unit: "MB"}), {ok: true, value: 1572864});
    assert.deepEqual(settingsModule.parseDraftValue(kbMaxItem, "1500", {unit: "B"}), {ok: true, value: 1500});
    assert.equal(settingsModule.parseDraftValue(kbMaxItem, "0.001", {unit: "KB"}).ok, false);
    assert.equal(settingsModule.parseDraftValue(kbMaxItem, "257", {unit: "KB"}).ok, false);
    assert.equal(settingsModule.parseDraftValue(kbMaxItem, "0", {unit: "KB"}).ok, false);
});

test("DATA_SIZE_BYTES 页面控件支持单位保值切换、纠错重校验并以精确字节提交", async () => {
    const dom = createFakeDom();
    const requests = [];
    const sizeItem = {
        key: "cm-agent.skills.max-zip-bytes",
        category: "runtime",
        label: "Skill ZIP 上传大小上限",
        description: "上传压缩包大小上限",
        valueType: "DATA_SIZE_BYTES",
        applyMode: "HOT",
        editable: true,
        lockedByProfile: false,
        lockReason: "",
        unit: "字节",
        minValue: 1,
        maxValue: 16777216,
        constraintText: "硬上限：1 B – 16 MB（16,777,216 字节）",
        baselineValue: 4194304,
        effectiveValue: 4194304,
        overridden: false
    };
    const initial = sampleView({items: [sizeItem]});
    const updated = sampleView({
        version: 4,
        items: [{...sizeItem, effectiveValue: 8388608, overridden: true}]
    });

    const page = settingsModule.createPage({
        api: {
            request: async (url, options = {}) => {
                requests.push({url, options});
                if (options.method === "PUT") return updated;
                return initial;
            }
        },
        document: dom.document,
        getSessionEpoch: () => 1
    });

    await page.mount();
    const input = findFirst(dom.ids.settingsItemList, (node) => node.tagName === "INPUT" && node.dataset.sizeInput === sizeItem.key);
    const select = findFirst(dom.ids.settingsItemList, (node) => node.tagName === "SELECT" && node.dataset.sizeUnit === sizeItem.key);
    assert.ok(input && select);
    assert.equal(select.value, "MB");
    assert.equal(input.value, "4");
    assert.equal(dom.ids.settingsSaveBtn.disabled, true);

    // 切换单位 MB -> KB 执行保值换算，不产生意外 dirty 状态。
    select.value = "KB";
    select.dispatch("change");
    assert.equal(input.value, "4096");
    assert.equal(dom.ids.settingsSaveBtn.disabled, true);

    // 在 MB 下误输入 256 触发越界，切回 KB 后自动重校验为合法 256 KB。
    select.value = "MB";
    select.dispatch("change");
    input.value = "256";
    input.dispatch("input");
    assert.equal(dom.ids.settingsSaveBtn.disabled, true);

    select.value = "KB";
    select.dispatch("change");
    assert.equal(dom.ids.settingsSaveBtn.disabled, false);

    // 切回 MB 并输入 8，提交精确字节 8388608，确认弹窗 Diff 展示可读格式。
    select.value = "MB";
    select.dispatch("change");
    input.value = "8";
    input.dispatch("input");
    assert.equal(dom.ids.settingsSaveBtn.disabled, false);

    dom.ids.settingsSaveBtn.dispatch("click");
    const diffRow = dom.ids.settingsDiffBody.children[0];
    assert.equal(diffRow.children[1].textContent, "4 MB (4,194,304 字节)");
    assert.equal(diffRow.children[2].textContent, "8 MB (8,388,608 字节)");

    dom.ids.settingsAuditReason.value = "放宽 Skill ZIP 上限至 8MB";
    dom.ids.settingsConfirmForm.dispatch("submit");
    await new Promise((resolve) => setImmediate(resolve));

    assert.equal(requests.length, 2);
    const sent = JSON.parse(requests[1].options.body);
    assert.deepEqual(sent.updates, {"cm-agent.skills.max-zip-bytes": 8388608});
    page.dispose();
});
