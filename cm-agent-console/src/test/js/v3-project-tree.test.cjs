const test = require("node:test");
const assert = require("node:assert/strict");
const tree = require("../../main/resources/META-INF/resources/console/v3/assets/project-tree.js");

function fixture() {
    class Node {
        constructor() { this.children = []; this.attributes = {}; this.classList = {add() {}, remove() {}}; }
        get firstChild() { return this.children[0]; }
        append(...nodes) { this.children.push(...nodes); }
        prepend(node) { this.children.unshift(node); }
        replaceChildren(...nodes) { this.children = nodes; }
        setAttribute(name, value) { this.attributes[name] = value; }
        addEventListener(name, handler) { this[name] = handler; }
        remove() {}
    }
    const target = new Node();
    return {body: new Node(), createElement: () => new Node(), getElementById: () => target, target};
}

test("项目树切换设备项目并仅对当前项目展示会话", () => {
    const document = fixture(), calls = [];
    const view = tree.create({document, selectProject: (...args) => calls.push(args),
        selectConversation: id => calls.push(id), newConversation: () => calls.push("new")});
    const projects = [{id: "local", name: "本机", state: "ACTIVE"}, {id: "device", name: "设备", state: "ACTIVE", source: "client"}];
    view.render(projects, "local", [{id: "conversation", title: "项目任务"}], "conversation");
    const groups = document.target.children[0].children[2];
    assert.equal(groups.children[0].children[1].children[0].attributes["aria-pressed"], "true");
    groups.children[1].children[0].click();
    assert.deepEqual(calls, [["device", "client"]]);
    view.render(projects, "device", [], "");
    groups.children[1].children[1].children[0].click();
    assert.deepEqual(calls.at(-1), "new");
});

test("归档项目可展示历史会话但不提供新建操作", () => {
    const document = fixture();
    const view = tree.create({document, selectProject() {}, selectConversation() {}, newConversation() {}});
    view.render([{id: "archived", name: "归档项目", state: "ARCHIVED"}], "archived", [{id: "old", title: "历史"}]);
    const threads = document.target.children[0].children[2].children[0].children[1];
    assert.equal(threads.children.length, 1);
    assert.equal(threads.children[0].textContent, "历史");
});

test("搜索筛选已加载的项目及会话，并保留会话跳转", () => {
    const document = fixture(), opened = [];
    const view = tree.create({document, selectProject() {}, selectConversation: id => opened.push(id), newConversation() {}});
    view.render([{id: "project", name: "客户端", state: "ACTIVE"}],
        "project", [{id: "build", title: "构建配置"}, {id: "fix", title: "修复界面"}]);
    const [heading, search, groups] = document.target.children[0].children;
    assert.equal(heading.children[1].href, "/console/v3/projects.html");
    search.value = "修复";
    search.input();
    const threads = groups.children[0].children[1];
    assert.equal(threads.children.length, 1);
    threads.children[0].click();
    assert.deepEqual(opened, ["fix"]);
});
