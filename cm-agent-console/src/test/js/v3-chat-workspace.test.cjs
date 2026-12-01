const test = require("node:test");
const assert = require("node:assert/strict");

// 只替换布局边界所需的 DOM；真实适配模块负责移动节点，测试不重写其布局算法。
function fixture({version = "v3", page = "chatPage"} = {}) {
    const observers = [];
    class Element {
        constructor(tagName = "div", nodeType = 1) {
            this.tagName = tagName.toUpperCase(); this.nodeType = nodeType; this.parentNode = null;
            this.childNodes = []; this.attributes = new Map(); this.dataset = {}; this.listeners = new Map();
            this.style = {setProperty(name, value) {this[name] = value;}, removeProperty(name) {delete this[name];}}; this._hidden = false; this._text = "";
            this.classList = {
                add: (...names) => names.forEach(name => this.classes.add(name)),
                remove: (...names) => names.forEach(name => this.classes.delete(name)),
                contains: name => this.classes.has(name),
                toggle: (name, force) => { const next = force === undefined ? !this.classes.has(name) : force; if (next) this.classes.add(name); else this.classes.delete(name); return next; }
            };
            this.classes = new Set();
        }
        get ownerDocument() { return document; }
        get children() { return this.childNodes.filter(node => node.nodeType === 1); }
        get firstChild() { return this.childNodes[0] || null; }
        get nextSibling() { const siblings = this.parentNode?.childNodes || []; return siblings[siblings.indexOf(this) + 1] || null; }
        get parentElement() { return this.parentNode?.nodeType === 1 ? this.parentNode : null; }
        get isConnected() { return document.body === this || document.body.contains(this); }
        get id() { return this.attributes.get("id") || ""; }
        set id(value) { this.attributes.set("id", value); }
        get className() { return [...this.classes].join(" "); }
        set className(value) { this.classes = new Set(String(value).split(/\s+/).filter(Boolean)); }
        get hidden() { return this._hidden; }
        set hidden(value) { this._hidden = Boolean(value); }
        get textContent() { return this._text + this.childNodes.map(node => node.textContent).join(""); }
        set textContent(value) { this._text = String(value); this.replaceChildren(); }
        append(...nodes) { nodes.forEach(node => this.appendChild(node)); }
        appendChild(node) { node.remove(); node.parentNode = this; this.childNodes.push(node); return node; }
        prepend(...nodes) { for (const node of [...nodes].reverse()) this.insertBefore(node, this.firstChild); }
        insertBefore(node, reference) {
            if (reference == null) return this.appendChild(node);
            const index = this.childNodes.indexOf(reference);
            assert.notEqual(index, -1, "恢复位置必须属于原容器");
            node.remove(); node.parentNode = this; this.childNodes.splice(index, 0, node); return node;
        }
        removeChild(node) { const index = this.childNodes.indexOf(node); if (index !== -1) { this.childNodes.splice(index, 1); node.parentNode = null; } return node; }
        replaceChildren(...nodes) { for (const node of this.childNodes) node.parentNode = null; this.childNodes = []; this.append(...nodes); }
        remove() { this.parentNode?.removeChild(this); }
        replaceWith(...nodes) { const parent = this.parentNode; if (!parent) return; for (const node of nodes) parent.insertBefore(node, this); this.remove(); }
        before(...nodes) { const parent = this.parentNode; if (!parent) return; for (const node of nodes) parent.insertBefore(node, this); }
        after(...nodes) { const parent = this.parentNode; if (!parent) return; const next = this.nextSibling; for (const node of nodes) parent.insertBefore(node, next); }
        contains(node) { return this.childNodes.some(child => child === node || child.contains(node)); }
        setAttribute(name, value) {
            this.attributes.set(name, String(value));
            if (name === "class") this.className = value;
            if (name === "hidden") this.hidden = true;
            if (name.startsWith("data-")) this.dataset[name.slice(5).replace(/-([a-z])/g, (_, character) => character.toUpperCase())] = String(value);
        }
        getAttribute(name) { return this.attributes.has(name) ? this.attributes.get(name) : null; }
        removeAttribute(name) { this.attributes.delete(name); if (name === "hidden") this.hidden = false; }
        hasAttribute(name) { return this.attributes.has(name) || name === "hidden" && this.hidden; }
        matches(selector) {
            const choices = selector.split(",").map(value => value.trim());
            return choices.some(choice => {
                const last = choice.split(/\s+/).at(-1);
                const attributes = [...last.matchAll(/\[([^=\]]+)(?:=["']?([^\]"']+)["']?)?\]/g)];
                if (!attributes.every(([, name, value]) => value === undefined ? this.hasAttribute(name) : this.getAttribute(name) === value)) return false;
                const simple = last.replace(/\[[^\]]+\]/g, "");
                const id = simple.match(/#([\w-]+)/)?.[1]; if (id && this.id !== id) return false;
                if (![...simple.matchAll(/\.([\w-]+)/g)].every(([, name]) => this.classes.has(name))) return false;
                const tag = simple.match(/^[a-z][\w-]*/i)?.[0]; return !tag || this.tagName === tag.toUpperCase();
            });
        }
        closest(selector) { for (let node = this; node; node = node.parentNode) if (node.matches(selector)) return node; return null; }
        querySelectorAll(selector) { const matches = []; for (const child of this.childNodes) { if (child.nodeType === 1 && child.matches(selector)) matches.push(child); matches.push(...child.querySelectorAll(selector)); } return matches; }
        querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
        addEventListener(type, listener, options) {
            const callbacks = this.listeners.get(type) || []; callbacks.push(listener); this.listeners.set(type, callbacks);
            options?.signal?.addEventListener("abort", () => this.removeEventListener(type, listener), {once: true});
        }
        removeEventListener(type, listener) { this.listeners.set(type, (this.listeners.get(type) || []).filter(current => current !== listener)); }
        dispatchEvent(event) { for (const listener of this.listeners.get(event.type) || []) listener({...event, target: event.target || this}); }
        click() { if (!this.disabled) this.dispatchEvent({type: "click"}); }
        focus() { document.activeElement = this; }
        getClientRects() { return this.hidden ? [] : [{width: 100, height: 20}]; }
        cloneNode() { throw new Error("布局适配不能复制真实业务节点"); }
    }
    const docListeners = new Map();
    const document = {
        body: null, activeElement: null,
        createElement(tagName) { return new Element(tagName); },
        createComment(text) { const node = new Element("comment", 8); node._text = text; return node; },
        getElementById(id) { return this.body.id === id ? this.body : this.body.querySelector("#" + id); },
        querySelector(selector) { return this.body.matches(selector) ? this.body : this.body.querySelector(selector); },
        querySelectorAll(selector) { return this.body.querySelectorAll(selector); },
        addEventListener(type, listener, options) {
            const list = docListeners.get(type) || [];
            list.push({listener, capture: Boolean(options === true || options?.capture)});
            docListeners.set(type, list);
        },
        removeEventListener(type, listener) {
            docListeners.set(type, (docListeners.get(type) || []).filter(item => item.listener !== listener));
        },
        dispatchEvent(event) {
            const entries = docListeners.get(event.type) || [];
            const ordered = [...entries.filter(item => item.capture), ...entries.filter(item => !item.capture)];
            let stopped = false;
            const payload = {...event, target: event.target || this.body, stopPropagation() { stopped = true; event.stopPropagation?.(); }};
            for (const entry of ordered) {
                entry.listener(payload);
                if (stopped) break;
            }
        }
    };
    document.body = new Element("body");
    document.body.setAttribute("data-console-version", version); document.body.setAttribute("data-page", page);
    const add = (id, parent = document.body, tag = "div") => { const node = document.createElement(tag); node.id = id; parent.appendChild(node); return node; };
    const sidebar = add("v3WorkspaceNavigation"), contextPanel = add("v3ContextPanel");
    add("v3ContextTabs", contextPanel);
    add("v3WorkbenchNewTab", contextPanel, "button");
    const context = add("v3ContextBody", contextPanel), pageNode = add("chatPage");
    const ordinary = add("ordinaryChatMain", pageNode), sessions = add("chatSessionPanel", pageNode);
    const modeSwitch = add("chatModeSwitch", pageNode); modeSwitch.hidden = true;
    const client = add("v3OrdinaryClientContext", ordinary), workspace = add("v3OrdinaryWorkspaceContext", ordinary);
    const approval = add("chatApprovalRegion", ordinary), history = add("chatApprovalHistoryRegion", ordinary);
    approval.hidden = true; history.hidden = true;
    add("chatApprovalList", approval); add("chatApprovalHistoryList", history);
    add("chatConversationTitle", ordinary).textContent = "普通会话";
    add("chatLiveStatus", ordinary).textContent = "已就绪";
    const projectWorkspace = add("projectChatWorkspace", pageNode); projectWorkspace.hidden = true;
    const selector = add("v3ProjectSelectorNavigation", projectWorkspace);
    const projectMount = add("chatProjectConversationMount", projectWorkspace);
    class MutationObserver {
        constructor(callback) { this.callback = callback; this.active = false; this.observations = []; observers.push(this); }
        observe(target, options) { this.active = true; this.observations.push({target, options}); }
        disconnect() { this.active = false; }
    }
    const host = {document, MutationObserver, AbortController, Event: class {constructor(type) {this.type = type;}},
        setTimeout: callback => { callback(); return 1; }, clearTimeout() {}, requestAnimationFrame: callback => { callback(); return 1; }, cancelAnimationFrame() {}};
    return {document, host, add, sidebar, context, pageNode, ordinary, sessions, modeSwitch, client, workspace, approval, history, selector, projectWorkspace, projectMount, observers,
        flush() { for (const observer of observers) if (observer.active) observer.callback([{type: "attributes", attributeName: "hidden", target: projectWorkspace}]); }};
}

function adapterFor(dom) {
    const module = require("../../main/resources/META-INF/resources/console/v3/assets/chat-workspace.js");
    assert.equal(typeof module.createWorkspaceAdapter, "function", "布局模块须提供可隔离的实例工厂");
    return module.createWorkspaceAdapter({document: dom.document, host: dom.host});
}

function projectNodes(dom, label) {
    const root = dom.add("projectDevelopment", dom.projectMount);
    const navigation = dom.add("v3ProjectConversationNavigation", root);
    dom.add("projectDevelopmentHeading", navigation).textContent = label;
    dom.add("projectChatAgent", navigation);
    dom.add("projectConversationList", navigation);
    const body = dom.add("projectChatBody", root); body.hidden = true;
    dom.add("projectChatTitle", body).textContent = label + "会话";
    dom.add("projectRunStatus", body);
    const approval = dom.add("v3ProjectApprovalContext", body);
    dom.add("projectApprovalItems", approval);
    const operations = dom.add("v3ProjectOperationsContext", body);
    dom.add("projectCommandResults", operations);
    return {root, navigation, body, approval, operations};
}

test("V3 布局移动真实普通会话节点，保留身份、事件与业务 hidden 状态", () => {
    const dom = fixture(), adapter = adapterFor(dom);
    let clicks = 0; dom.sessions.addEventListener("click", () => clicks++);
    adapter.mount();
    assert.equal(dom.document.getElementById("chatSessionPanel"), dom.sessions);
    assert.ok(dom.sidebar.contains(dom.sessions));
    assert.ok(dom.sidebar.contains(dom.modeSwitch));
    assert.ok(dom.sidebar.contains(dom.selector));
    for (const node of [dom.client, dom.workspace, dom.approval, dom.history]) assert.ok(dom.context.contains(node));
    dom.sessions.dispatchEvent({type: "click"}); assert.equal(clicks, 1);
    assert.equal(dom.modeSwitch.hidden, true);
    assert.equal(dom.approval.hidden, true);
    assert.equal(dom.history.hidden, true);
    dom.sessions.hidden = true; dom.projectWorkspace.hidden = false; dom.flush();
    assert.equal(dom.sessions.hidden, true, "项目模式由共享业务逻辑决定会话导航是否可见");
    assert.equal(dom.projectWorkspace.hidden, false);
    adapter.dispose();
});

test("项目未选定时新会话保留抽屉并聚焦选择器", () => {
    const dom = fixture();
    const action = dom.add("v3NewConversation", dom.sidebar, "a");
    const selector = dom.add("chatProjectSelect", dom.selector, "select");
    let closeCount = 0;
    dom.host.CmAgentV3 = {closeNavigation: () => closeCount++};
    dom.projectWorkspace.hidden = false;
    const adapter = adapterFor(dom);
    adapter.mount();
    action.dispatchEvent({type: "click", preventDefault() {}});
    assert.equal(dom.document.activeElement, selector);
    assert.equal(closeCount, 0);
    adapter.dispose();
});

test("切换项目先还原被移出的导航和右栏，再克隆新项目，避免重复 ID", () => {
    const dom = fixture(), adapter = adapterFor(dom); adapter.mount();
    const first = projectNodes(dom, "项目甲");
    adapter.layoutHooks.afterProjectClone({mount: dom.projectMount, project: {id: "a"}});
    assert.ok(dom.sidebar.contains(first.navigation));
    assert.ok(dom.context.contains(first.approval));
    assert.ok(dom.context.contains(first.operations));
    assert.equal(first.body.hidden, true);
    adapter.layoutHooks.beforeProjectReplace({mount: dom.projectMount, projectId: "b"});
    assert.equal(first.navigation.parentNode, first.root);
    assert.equal(first.approval.parentNode, first.body);
    assert.equal(first.operations.parentNode, first.body);
    dom.projectMount.replaceChildren();
    const second = projectNodes(dom, "项目乙");
    adapter.layoutHooks.afterProjectClone({mount: dom.projectMount, project: {id: "b"}});
    for (const id of ["v3ProjectConversationNavigation", "projectChatAgent", "v3ProjectApprovalContext", "projectCommandResults"]) {
        assert.equal(dom.document.querySelectorAll("#" + id).length, 1, `${id} 必须只属于当前项目`);
    }
    assert.equal(dom.document.getElementById("v3ProjectConversationNavigation"), second.navigation);
    assert.equal(first.navigation.isConnected, false);
    adapter.dispose();
});

test("离页释放监听与观察器并按原顺序还原普通和项目节点", () => {
    const dom = fixture(), adapter = adapterFor(dom);
    const ordinaryOrder = [...dom.ordinary.children], pageOrder = [...dom.pageNode.children];
    adapter.mount(); const project = projectNodes(dom, "当前项目");
    adapter.layoutHooks.afterProjectClone({mount: dom.projectMount, project: {id: "current"}});
    assert.ok(dom.observers.some(observer => observer.active));
    adapter.dispose();
    assert.deepEqual(dom.ordinary.children, ordinaryOrder);
    assert.deepEqual(dom.pageNode.children, pageOrder);
    assert.equal(project.navigation.parentNode, project.root);
    assert.equal(project.approval.parentNode, project.body);
    assert.equal(project.operations.parentNode, project.body);
    assert.ok(dom.observers.every(observer => !observer.active));
    adapter.dispose();
    assert.deepEqual(dom.ordinary.children, ordinaryOrder, "重复释放不得再次移动或删除业务节点");
});

test("项目组件销毁钩子同步收回外移节点，不依赖异步观察器", () => {
    const dom = fixture(), adapter = adapterFor(dom); adapter.mount();
    const project = projectNodes(dom, "当前项目");
    adapter.layoutHooks.afterProjectClone({mount: dom.projectMount, project: {id: "current"}});
    adapter.layoutHooks.beforeDispose();
    assert.equal(project.navigation.parentNode, project.root);
    assert.equal(project.approval.parentNode, project.body);
    assert.equal(project.operations.parentNode, project.body);
    assert.equal(dom.document.querySelectorAll("#projectChatAgent").length, 1);
    adapter.dispose();
});

test("V2 或非聊天页不启动 V3 聊天布局，也不持有观察器", () => {
    for (const options of [{version: "v2"}, {page: "agentsPage"}]) {
        const dom = fixture(options), adapter = adapterFor(dom);
        adapter.mount();
        assert.equal(dom.sessions.parentNode, dom.pageNode);
        assert.equal(dom.client.parentNode, dom.ordinary);
        assert.ok(dom.observers.every(observer => !observer.active));
        adapter.dispose();
    }
});

test("离页后迟到的项目克隆钩子不能重新占用侧栏或上下文", () => {
    const dom = fixture(), adapter = adapterFor(dom); adapter.mount(); adapter.dispose();
    const project = projectNodes(dom, "迟到项目");
    adapter.layoutHooks.afterProjectClone({mount: dom.projectMount, project: {id: "late"}});
    dom.flush();
    assert.equal(project.navigation.parentNode, project.root);
    assert.equal(project.approval.parentNode, project.body);
    assert.equal(project.operations.parentNode, project.body);
    assert.equal(dom.sidebar.contains(project.navigation), false);
    assert.equal(dom.context.contains(project.approval), false);
});

test("右栏新标签可切换和关闭，文件标签复用参考目录真实节点", () => {
    const dom = fixture(), adapter = adapterFor(dom);
    adapter.mount();
    const get = id => dom.document.getElementById(id);
    const tabs = get("v3ContextTabs"), home = get("v3WorkbenchHome");
    assert.equal(home.hidden, false);
    const file = home.querySelector('[data-workbench-view="files"]');
    dom.context.dispatchEvent({type: "click", target: file});
    assert.equal(home.hidden, true);
    assert.equal(get("v3WorkbenchFiles").hidden, false);
    assert.ok(get("v3WorkbenchFiles").contains(dom.workspace));

    get("v3WorkbenchNewTab").dispatchEvent({type: "click"});
    assert.equal(tabs.children.length, 2);
    assert.equal(home.hidden, false);
    const blank = tabs.children[1].querySelector('[role="tab"]');
    tabs.dispatchEvent({type: "keydown", key: "ArrowLeft", target: blank, preventDefault() {}});
    assert.equal(tabs.children[0].querySelector('[role="tab"]').getAttribute("aria-selected"), "true");
    assert.equal(get("v3WorkbenchFiles").hidden, false);

    const fileClose = tabs.children[0].querySelector("[data-workbench-close]");
    tabs.dispatchEvent({type: "click", target: fileClose});
    assert.equal(tabs.children.length, 1);
    assert.equal(home.hidden, false);
    adapter.dispose();
    assert.equal(dom.workspace.parentNode, dom.ordinary);
});

test("搜索只提供 HTTP(S) 外链，项目切换后移除上一个项目的文件入口", () => {
    const dom = fixture(), adapter = adapterFor(dom);
    const source = dom.add("v3UnifiedProjectContext", dom.ordinary);
    const link = dom.add("v3UnifiedProjectFiles", source, "a");
    link.setAttribute("href", "/console/v3/projects.html?clientProjectId=device-demo");
    adapter.mount();
    const home = dom.document.getElementById("v3WorkbenchHome");
    const results = home.querySelector(".v3-workbench-search-results"), search = home.querySelector("input");
    const query = value => { search.value = value; search.dispatchEvent({type: "input"}); };

    query("README");
    assert.equal(results.querySelector("a").href, "/console/v3/projects.html?clientProjectId=device-demo#clientProjectSearchForm");
    source.hidden = true;
    dom.flush();
    assert.equal(results.querySelector("a"), null);

    query("https://example.com/docs");
    const external = results.querySelector("a");
    assert.equal(external.href, "https://example.com/docs");
    assert.equal(external.target, "_blank");
    assert.equal(external.rel, "noopener noreferrer");
    query("file:///workspace/README.md");
    assert.equal(results.querySelector("a"), null);
    assert.match(results.textContent, /HTTP 或 HTTPS/);
    adapter.dispose();
    assert.equal(link.parentNode, source);
});

test("新待审批到达后右栏打开原审批控件，再次观察不重复抢占", () => {
    const dom = fixture(), adapter = adapterFor(dom);
    let opened = 0;
    dom.host.CmAgentV3 = {openContext: () => opened++};
    adapter.mount();
    const get = id => dom.document.getElementById(id);
    dom.approval.hidden = false;
    dom.flush();
    assert.equal(opened, 1);
    assert.equal(get("v3WorkbenchApprovals").hidden, false);
    assert.ok(get("v3WorkbenchApprovals").contains(dom.approval));
    assert.ok(get("v3WorkbenchApprovals").contains(dom.history));
    dom.flush();
    assert.equal(opened, 1);
    adapter.dispose();
});

test("统一作用域驱动双槽位显隐、页内项目文件搜索与资源清理", () => {
    const dom = fixture();
    dom.add("v3UnifiedConversationNavigation", dom.sessions);
    const projectCtx = dom.add("v3UnifiedProjectContext", dom.ordinary);
    projectCtx.hidden = true;
    const projectLink = dom.add("v3UnifiedProjectFiles", projectCtx, "a");
    projectLink.setAttribute("href", "/console/v3/projects.html?projectId=proj-1");
    const focusedQueries = [];
    let visibleStates = [];
    let currentProject = null;
    dom.host.CmAgentV3ProjectFiles = {
        createPanel({container, variant = "project"}) {
            const browser = dom.document.createElement("section");
            browser.className = "v3-file-browser";
            const filter = dom.document.createElement("input");
            filter.id = variant === "workspace" ? "v3WorkspaceFileFilter" : "v3ProjectFileFilter";
            browser.append(filter);
            container.append(browser);
            return {
                setProject(project) { if (variant !== "workspace") currentProject = project; },
                hasActive() { return false; },
                setVisible(value) { if (variant !== "workspace") visibleStates.push(value); },
                focusSearch(query = "") { focusedQueries.push(query); filter.focus(); return true; },
                dispose() { browser.remove(); }
            };
        }
    };
    let opened = 0;
    dom.host.CmAgentV3 = {openContext: () => opened++};
    const adapter = adapterFor(dom);
    dom.document.body.dataset.chatScope = "ordinary";
    adapter.mount();
    const get = id => dom.document.getElementById(id);
    const filesSection = get("v3WorkbenchFiles");
    const projectSlot = filesSection.querySelector('[data-files-slot="project"]');
    const referenceSlot = filesSection.querySelector('[data-files-slot="reference"]');

    // 1. 普通会话：展示参考资料槽位、隐藏项目槽位和统一模式下的旧式占位链接。
    assert.equal(referenceSlot.hidden, false);
    assert.equal(projectSlot.hidden, true);
    assert.equal(filesSection.children[1].hidden, true, "统一模式应始终隐藏 legacyFiles");

    // 2. 切入项目会话：顶部分段标签在「项目文件」与「项目外参考」间切换，默认显示项目文件与底部紧凑状态条；新标签页“当前项目文件”在页内切到文件标签。
    const subtabs = get("v3FilesSubtabs");
    const dock = get("v3ExtraRefDock");
    assert.ok(subtabs);
    assert.ok(dock);
    assert.equal(subtabs.hidden, true, "普通会话不显示分段标签");
    assert.equal(dock.hidden, true, "普通会话不显示底部项目外参考状态条");
    dom.document.body.dataset.chatScope = "project-local";
    projectCtx.hidden = false;
    adapter.setFilesProject({id: "proj-1", source: "local", state: "ACTIVE"}, {});
    assert.equal(currentProject.id, "proj-1");
    assert.equal(subtabs.hidden, false);
    assert.equal(projectSlot.hidden, false);
    assert.equal(referenceSlot.hidden, true, "默认激活「项目文件」分组，避免双浏览器纵向堆叠");
    assert.equal(dock.hidden, false);

    // 点击分段标签与键盘方向键可在「项目文件」与「项目外参考」间切换。
    const refTabBtn = subtabs.querySelector('[data-files-tab="reference"]');
    const projTabBtn = subtabs.querySelector('[data-files-tab="project"]');
    subtabs.dispatchEvent({type: "click", target: refTabBtn});
    assert.equal(projectSlot.hidden, true);
    assert.equal(referenceSlot.hidden, false);
    assert.equal(dock.hidden, true);
    assert.equal(refTabBtn.getAttribute("aria-selected"), "true");
    subtabs.dispatchEvent({type: "keydown", key: "ArrowLeft", target: refTabBtn, preventDefault() {}});
    assert.equal(projectSlot.hidden, false);
    assert.equal(referenceSlot.hidden, true);
    assert.equal(projTabBtn.getAttribute("aria-selected"), "true");

    // 点击底部紧凑状态条可直接切到「项目外参考」。
    const dockBtn = dock.querySelector(".v3-extra-ref-dock-btn");
    dockBtn.dispatchEvent({type: "click"});
    assert.equal(referenceSlot.hidden, false);
    assert.equal(projectSlot.hidden, true);

    const home = get("v3WorkbenchHome");
    const projectResource = [...home.querySelectorAll("button")].find(btn => btn.textContent.includes("当前项目文件"));
    assert.ok(projectResource, "常用资源中的当前项目文件应为页内按钮而非外跳链接");
    dom.context.dispatchEvent({type: "click", target: projectResource});
    assert.equal(filesSection.hidden, false);
    assert.equal(projectSlot.hidden, false, "从常用资源「当前项目文件」进入时自动切回项目文件分组");
    assert.equal(visibleStates.at(-1), true);

    // 3. 工作台搜索在统一模式下只提供页内项目搜索并触发 focusSearch（不再外跳已下线的项目管理页），切回普通会话后移除项目搜索项。
    get("v3WorkbenchNewTab").dispatchEvent({type: "click"});
    const search = home.querySelector("input");
    const results = home.querySelector(".v3-workbench-search-results");
    search.value = "README";
    search.dispatchEvent({type: "input"});
    const inPlaceBtn = results.querySelector("[data-workbench-project-search]");
    assert.ok(inPlaceBtn);
    assert.equal(results.querySelector("a"), null, "统一模式下不应再渲染外跳项目管理页的搜索链接");
    dom.context.dispatchEvent({type: "click", target: inPlaceBtn});
    assert.deepEqual(focusedQueries, ["README"]);
    assert.equal(filesSection.hidden, false);
    assert.ok(opened >= 1);

    // 4. 注册项目设置回调后，工作台常用资源提供页内「当前项目设置」按钮且运行记录标签包含项目受控操作容器。
    let manageCalls = 0;
    adapter.setManageProjectHandler(() => { manageCalls += 1; });
    get("v3WorkbenchNewTab").dispatchEvent({type: "click"});
    const manageResource = home.querySelector("[data-workbench-project-manage]");
    assert.ok(manageResource);
    assert.equal(manageResource.hidden, false);
    dom.context.dispatchEvent({type: "click", target: manageResource});
    assert.equal(manageCalls, 1);
    assert.ok(adapter.getProjectOperationsContainer());
    assert.equal(adapter.getProjectOperationsContainer().hidden, false);
    adapter.setRunsLinkHref("/console/v3/runs.html?agentId=a1&runId=r1");
    assert.equal(get("v3ChatRuns").querySelector("a").href, "/console/v3/runs.html?agentId=a1&runId=r1");

    dom.document.body.dataset.chatScope = "ordinary";
    projectCtx.hidden = true;
    adapter.setFilesProject(null, {});
    assert.equal(referenceSlot.hidden, false);
    assert.equal(projectSlot.hidden, true);
    assert.equal(manageResource.hidden, true);
    assert.equal(adapter.getProjectOperationsContainer().hidden, true);
    get("v3WorkbenchNewTab").dispatchEvent({type: "click"});
    search.value = "README";
    search.dispatchEvent({type: "input"});
    assert.equal(results.querySelector("[data-workbench-project-search]"), null);
    assert.equal(results.querySelector("a"), null);

    adapter.dispose();
    assert.equal(dom.document.body.dataset.chatScope, undefined, "离页时应清理显式作用域属性");
});

test("输入栏文件弹出菜单按会话作用域和锁定态切换操作并支持键盘与外部关闭", () => {
    const dom = fixture();
    dom.add("v3UnifiedConversationNavigation", dom.sessions);
    const scopeName = dom.add("chatCurrentAgent", dom.ordinary, "span");
    scopeName.textContent = "独立会话";
    const summary = dom.add("chatWorkspaceSummary", dom.workspace, "strong");
    summary.textContent = "工作区：沿用 Agent 配置";
    const chooseBtn = dom.add("chatWorkspaceChoose", dom.workspace, "button");
    const reloadBtn = dom.add("chatWorkspaceReload", dom.workspace, "button");
    const newBtn = dom.add("chatWorkspaceNew", dom.workspace, "button");
    newBtn.hidden = true;
    const serverTab = dom.add("chatWorkspaceServer", dom.ordinary, "button");
    const computerTab = dom.add("chatWorkspaceComputer", dom.ordinary, "button");
    const composerBtn = dom.add("v3ComposerFiles", dom.ordinary, "button");
    const composerMenu = dom.add("v3ComposerFilesMenu", dom.ordinary, "div");
    composerMenu.hidden = true;
    const projectCtx = dom.add("v3UnifiedProjectContext", dom.ordinary);
    projectCtx.hidden = true;
    const projectLink = dom.add("v3UnifiedProjectFiles", projectCtx, "a");
    projectLink.setAttribute("href", "/console/v3/projects.html?projectId=aihub");

    const clicks = [];
    chooseBtn.addEventListener("click", () => clicks.push("choose"));
    serverTab.addEventListener("click", () => clicks.push("server"));
    computerTab.addEventListener("click", () => clicks.push("computer"));
    newBtn.addEventListener("click", () => clicks.push("new"));
    reloadBtn.addEventListener("click", () => clicks.push("reload"));
    const searchCalls = [];
    dom.host.CmAgentV3ProjectFiles = {
        createPanel() {
            return {
                setProject() {}, setVisible() {}, dispose() {},
                focusSearch(query = "") { searchCalls.push(query); return true; }
            };
        }
    };
    dom.host.CmAgentV3 = {openContext() {}};

    const adapter = adapterFor(dom);
    dom.document.body.dataset.chatScope = "ordinary";
    dom.workspace.dataset.workspaceState = "editable";
    adapter.mount();

    // 1. 普通会话首条消息前（可配置）：可直达从我的电脑导入，并自动收起菜单。
    composerBtn.dispatchEvent({type: "click"});
    assert.equal(composerMenu.hidden, false);
    assert.equal(composerBtn.getAttribute("aria-expanded"), "true");
    const importItem = composerMenu.querySelector('[data-composer-action="workspace-computer"]');
    assert.ok(importItem);
    composerMenu.dispatchEvent({type: "click", target: importItem});
    assert.deepEqual(clicks, ["choose", "computer"]);
    assert.equal(composerMenu.hidden, true);
    assert.equal(composerBtn.getAttribute("aria-expanded"), "false");

    // 2. 普通会话首条消息后（已锁定，D2）：不提供中途修改入口，仅展示查看与新会话换目录。
    dom.workspace.dataset.workspaceState = "locked";
    chooseBtn.disabled = true;
    newBtn.hidden = false;
    newBtn.disabled = false;
    dom.flush();
    composerBtn.dispatchEvent({type: "click"});
    assert.equal(composerMenu.querySelector('[data-composer-action="workspace-server"]'), null);
    assert.equal(composerMenu.querySelector('[data-composer-action="workspace-computer"]'), null);
    assert.match(composerMenu.textContent, /不允许中途更换/);
    const renewItem = composerMenu.querySelector('[data-composer-action="workspace-new"]');
    assert.ok(renewItem);
    composerMenu.dispatchEvent({type: "click", target: renewItem});
    assert.equal(clicks.at(-1), "new");

    // 3. Escape 在捕获阶段拦截，阻止先前注册在冒泡阶段的外层工作台监听器误关闭右栏并归还焦点。
    let bubbleEscapeTriggered = 0;
    dom.document.addEventListener("keydown", event => {
        if (!event.defaultPrevented && event.key === "Escape") bubbleEscapeTriggered++;
    });
    composerBtn.dispatchEvent({type: "click"});
    let prevented = false, stopped = false;
    dom.document.dispatchEvent({type: "keydown", key: "Escape", preventDefault() { prevented = true; }, stopPropagation() { stopped = true; }});
    assert.equal(prevented, true);
    assert.equal(stopped, true);
    assert.equal(bubbleEscapeTriggered, 0);
    assert.equal(composerMenu.hidden, true);
    assert.equal(dom.document.activeElement, composerBtn);

    // 4. 项目会话菜单（第三期）：两段式菜单同时提供项目文件与项目外额外参考资料操作，支持直达登记目录/导入与外部点击关闭。
    dom.document.body.dataset.chatScope = "project-local";
    dom.workspace.dataset.workspaceState = "editable";
    chooseBtn.disabled = false;
    scopeName.textContent = "aihub";
    projectCtx.hidden = false;
    dom.flush();
    composerBtn.dispatchEvent({type: "click"});
    assert.equal(composerBtn.getAttribute("aria-label"), "项目文件与资料");
    assert.doesNotMatch(composerMenu.textContent, /将在后续版本开放/);
    assert.match(composerMenu.textContent, /项目外额外参考资料/);
    assert.ok(composerMenu.querySelector('[data-composer-action="workspace-server"]'));
    assert.ok(composerMenu.querySelector('[data-composer-action="workspace-computer"]'));
    const searchItem = composerMenu.querySelector('[data-composer-action="project-search"]');
    assert.ok(searchItem);
    let managedCalls = 0;
    adapter.setManageProjectHandler(() => { managedCalls += 1; });
    composerBtn.dispatchEvent({type: "click"});
    composerBtn.dispatchEvent({type: "click"});
    const manageItem = composerMenu.querySelector('[data-composer-action="project-manage"]');
    assert.ok(manageItem);
    assert.equal(manageItem.tagName, "BUTTON");
    composerMenu.dispatchEvent({type: "click", target: manageItem});
    assert.equal(managedCalls, 1);
    assert.equal(composerMenu.hidden, true);
    composerBtn.dispatchEvent({type: "click"});
    composerMenu.dispatchEvent({type: "click", target: composerMenu.querySelector('[data-composer-action="project-search"]')});
    assert.deepEqual(searchCalls, [""]);
    assert.equal(composerMenu.hidden, true);
    // 项目会话通过分段切换呈现，默认显示项目文件与底部参考状态条，切到参考分组后显露项目外参考资料。
    assert.equal(dom.document.querySelector('[data-files-slot="project"]').hidden, false);
    assert.equal(dom.document.querySelector('[data-files-slot="reference"]').hidden, true);
    assert.equal(dom.document.getElementById("v3FilesSubtabs").hidden, false);

    // 5. 项目会话已附加项目外资料时：图标透出指示标记，菜单回显资料名称并提供查看与一键移除。
    let cleared = 0;
    adapter.setClearWorkspaceHandler(() => { cleared += 1; });
    dom.workspace.dataset.workspaceMode = "SELECTED";
    dom.workspace.dataset.workspaceName = "产品只读参考";
    dom.workspace.dataset.workspacePaused = "false";
    dom.workspace.dataset.workspaceDeferred = "false";
    dom.flush();
    assert.equal(composerBtn.dataset.hasExtraRef, "true");
    assert.match(composerBtn.getAttribute("aria-label"), /产品只读参考/);
    composerBtn.dispatchEvent({type: "click"});
    assert.match(composerMenu.textContent, /已选：产品只读参考/);
    const openRefItem = composerMenu.querySelector('[data-composer-action="workspace-open"]');
    assert.ok(openRefItem);
    composerMenu.dispatchEvent({type: "click", target: openRefItem});
    assert.equal(dom.document.querySelector('[data-files-slot="reference"]').hidden, false);
    assert.equal(dom.document.querySelector('[data-files-slot="project"]').hidden, true);
    composerBtn.dispatchEvent({type: "click"});
    const clearItem = composerMenu.querySelector('[data-composer-action="workspace-clear"]');
    assert.ok(clearItem);
    composerMenu.dispatchEvent({type: "click", target: clearItem});
    assert.equal(cleared, 1);

    // 5b. P2-2：已开始项目会话未附加资料且支持中途首次补绑时，子标签徽章、底部状态条与弹出菜单明确呈现“可补绑一次”。
    dom.workspace.dataset.workspaceMode = "NONE";
    dom.workspace.dataset.workspaceName = "";
    dom.workspace.dataset.workspaceState = "editable";
    dom.workspace.dataset.workspaceDeferred = "true";
    chooseBtn.disabled = false;
    dom.flush();
    const refSubtabBadge = dom.document.querySelector('[data-files-tab="reference"] .v3-files-subtab-badge');
    assert.equal(refSubtabBadge.textContent, "可补绑");
    assert.equal(refSubtabBadge.dataset.tone, "active");
    const dock = dom.document.getElementById("v3ExtraRefDock");
    assert.match(dock.textContent, /会话中途可补绑一次/);
    assert.match(dock.textContent, /去补绑/);
    composerBtn.dispatchEvent({type: "click"});
    assert.match(composerMenu.textContent, /可补绑一次/);
    assert.match(composerMenu.textContent, /补绑项目外登记目录/);
    assert.match(composerMenu.textContent, /从我的电脑导入并补绑/);
    composerBtn.dispatchEvent({type: "click"});

    // 历史原生无 Agent 项目会话进入 unsupported 时，项目菜单展示只读引导而不给误导性配置按钮。
    dom.workspace.dataset.workspaceMode = "NONE";
    dom.workspace.dataset.workspaceName = "";
    dom.workspace.dataset.workspaceState = "unsupported";
    dom.workspace.dataset.workspaceDeferred = "false";
    chooseBtn.disabled = true;
    dom.flush();
    composerBtn.dispatchEvent({type: "click"});
    assert.equal(composerMenu.querySelector('[data-composer-action="workspace-server"]'), null);
    assert.match(composerMenu.textContent, /暂不支持附加项目外资料/);

    dom.document.dispatchEvent({type: "click", target: dom.pageNode});
    assert.equal(composerMenu.hidden, true);

    adapter.dispose();
});

test("普通会话与项目会话接入 setWorkspaceFiles 与 setReferenceHandler 后支持双槽位搜索、引用桥接与同步释放", () => {
    const dom = fixture();
    dom.add("v3UnifiedConversationNavigation", dom.sessions);
    const summary = dom.add("chatWorkspaceSummary", dom.workspace, "strong");
    summary.textContent = "工作区：产品规范";
    const chooseBtn = dom.add("chatWorkspaceChoose", dom.workspace, "button");
    chooseBtn.disabled = true;
    const newBtn = dom.add("chatWorkspaceNew", dom.workspace, "button");
    newBtn.hidden = false;
    const composerBtn = dom.add("v3ComposerFiles", dom.ordinary, "button");
    const composerMenu = dom.add("v3ComposerFilesMenu", dom.ordinary, "div");
    composerMenu.hidden = true;

    const createdPanels = [];
    dom.host.CmAgentV3ProjectFiles = {
        createPanel({container, variant = "project", onReferenceFile}) {
            const browser = dom.document.createElement("section");
            browser.className = "v3-file-browser";
            const filter = dom.document.createElement("input");
            filter.id = variant === "workspace" ? "v3WorkspaceFileFilter" : "v3ProjectFileFilter";
            browser.append(filter);
            container.append(browser);
            let active = false;
            const record = {variant, visible: [], focused: [], disposed: false, onReferenceFile};
            createdPanels.push(record);
            return {
                setProject(project) { active = Boolean(project); },
                hasActive() { return active; },
                setVisible(value) { record.visible.push(value); },
                focusSearch(query = "") { record.focused.push(query); filter.focus(); return true; },
                dispose() { record.disposed = true; browser.remove(); }
            };
        }
    };
    dom.host.CmAgentV3 = {openContext() {}};

    const adapter = adapterFor(dom);
    const receivedRefs = [];
    adapter.setReferenceHandler(path => { receivedRefs.push(path); return {ok: true, added: true}; });
    dom.document.body.dataset.chatScope = "ordinary";
    dom.workspace.dataset.workspaceState = "locked";
    adapter.mount();
    assert.deepEqual(createdPanels.map(p => p.variant), ["project", "workspace"]);

    // 验证 project 预览面板的 onReferenceFile 正确桥接到注册回调。
    assert.deepEqual(createdPanels[0].onReferenceFile("docs/README.md"), {ok: true, added: true});
    assert.deepEqual(receivedRefs, ["docs/README.md"]);

    // 激活参考资料预览目标。
    adapter.setWorkspaceFiles({id: "conv-1:agent-1:SELECTED:ws-1:1:0", source: "workspace", endpoint: "/api/agents/agent-1/conversations/conv-1/workspace"}, {});

    // 1. 锁定态输入栏菜单升级为「浏览参考文件与资料状态」并提供「搜索参考文件」。
    composerBtn.dispatchEvent({type: "click"});
    assert.match(composerMenu.textContent, /浏览参考文件与资料状态/);
    const searchAction = composerMenu.querySelector('[data-composer-action="workspace-search"]');
    assert.ok(searchAction);
    composerMenu.dispatchEvent({type: "click", target: searchAction});
    assert.deepEqual(createdPanels[1].focused, [""]);
    assert.equal(dom.document.getElementById("v3WorkbenchFiles").hidden, false);
    assert.equal(createdPanels[1].visible.at(-1), true);

    // 2. 切入项目会话且有额外参考资料时，工作台新标签页同时提供项目文件与参考资料两个页内搜索入口。
    dom.document.body.dataset.chatScope = "project-local";
    dom.flush();
    dom.document.getElementById("v3WorkbenchNewTab").dispatchEvent({type: "click"});
    const home = dom.document.getElementById("v3WorkbenchHome");
    const search = home.querySelector("input");
    const results = home.querySelector(".v3-workbench-search-results");
    search.value = "spec";
    search.dispatchEvent({type: "input"});
    assert.ok(results.querySelector("[data-workbench-project-search]"));
    const wsSearchBtn = results.querySelector("[data-workbench-workspace-search]");
    assert.ok(wsSearchBtn);
    dom.context.dispatchEvent({type: "click", target: wsSearchBtn});
    assert.deepEqual(createdPanels[1].focused, ["", "spec"]);

    adapter.dispose();
    assert.deepEqual(createdPanels.map(p => p.disposed), [true, true]);
});
