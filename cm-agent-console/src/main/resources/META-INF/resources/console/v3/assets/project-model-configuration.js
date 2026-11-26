(function (root, factory) {
    const exported = factory();
    if (typeof module === "object" && module.exports) module.exports = exported;
    else root.CmAgentV3ProjectModelConfiguration = exported;
})(typeof globalThis === "object" ? globalThis : this, function () {
    "use strict";

    function create({document, container, request, isCurrent, project, kind}) {
        const element = (tag, value) => {
            const node = document.createElement(tag);
            if (value) node.textContent = value;
            return node;
        };
        const panel = element("details");
        panel.className = "v3-project-model";
        const summary = element("summary", "项目聊天模型");
        const label = element("label", "模型配置");
        const select = element("select");
        const save = element("button", "保存模型"); save.type = "button";
        save.className = "button primary compact";
        const reload = element("button", "重新读取"); reload.type = "button";
        reload.className = "button ghost compact";
        const message = element("p"); message.className = "form-status";
        message.setAttribute("role", "status"); message.setAttribute("aria-live", "polite");
        label.append(select);
        panel.append(summary, label, save, reload, message);
        container.prepend(panel);
        const path = `/api/${kind === "client" ? "client-projects" : "projects"}/${encodeURIComponent(project.id)}/chat/configuration`;
        let active = true, revision = 0, version = null, models = [], busy = false;
        const valid = stamp => active && stamp === revision && isCurrent();
        const setMessage = (value, error = false) => { message.textContent = value; message.dataset.tone = error ? "error" : "neutral"; };
        const diagnostic = error => [error.code && `错误码：${error.code}`, error.errorId && `错误编号：${error.errorId}`].filter(Boolean).join("，");
        function controls(enabled) {
            select.disabled = !enabled || busy || project.state === "ARCHIVED";
            save.disabled = !enabled || busy || !select.value || project.state === "ARCHIVED";
        }
        async function load() {
            const stamp = ++revision;
            version = null; models = []; controls(false); reload.disabled = true;
            setMessage("正在读取项目模型配置…");
            try {
                const [configuration, available] = await Promise.all([request(path), request("/api/model-configs")]);
                if (!valid(stamp)) return;
                if (!configuration || !Number.isSafeInteger(configuration.version) || !Array.isArray(available)) throw new Error("模型配置数据格式无效，请刷新后重试。");
                version = configuration.version;
                models = available.filter(model => model.enabled === true);
                const placeholder = element("option", "请选择已启用的模型"); placeholder.value = "";
                select.replaceChildren(placeholder);
                for (const model of models) {
                    const option = element("option", model.displayName || model.modelName || "未命名模型");
                    option.value = model.id; select.append(option);
                }
                select.value = models.some(model => model.id === configuration.modelConfigId) ? configuration.modelConfigId : "";
                if (!models.length) { panel.open = true; setMessage("当前没有已启用的模型，请联系管理员在模型配置中添加并启用模型。", true); }
                else if (configuration.modelConfigId && !select.value) { panel.open = true; setMessage("项目原模型不可用，请选择已启用的模型并保存。", true); }
                else if (!configuration.modelConfigId) { panel.open = true; setMessage("请为项目选择模型并保存，然后发送任务。"); }
                else setMessage(project.state === "ARCHIVED" ? "已归档项目的模型配置仅供查看。" : "当前项目模型已配置；更改只影响后续运行。");
                controls(models.length > 0);
            } catch (error) {
                if (!valid(stamp)) return;
                panel.open = true;
                setMessage(error.status === 403 ? `无权读取项目模型配置，请联系管理员授予 model:read 权限并确认项目访问权限。${diagnostic(error)}` : `${error.message || "读取模型配置失败。"} 请重新读取。`, true);
            } finally { if (valid(stamp)) reload.disabled = false; }
        }
        select.addEventListener("change", () => controls(version !== null && models.length > 0));
        reload.addEventListener("click", () => { if (!busy) void load(); });
        save.addEventListener("click", async () => {
            if (busy || version === null || !select.value || project.state === "ARCHIVED") return;
            const stamp = revision;
            const payload = {modelConfigId: select.value, expectedVersion: version};
            busy = true; controls(false); reload.disabled = true; setMessage("正在保存项目模型…");
            try {
                const result = await request(path, {method: "PUT", body: JSON.stringify(payload)});
                if (!valid(stamp)) return;
                if (!Number.isSafeInteger(result?.version) || result.modelConfigId !== payload.modelConfigId) throw new Error("保存结果不完整。");
                version = result.version; setMessage("项目模型已保存，将用于后续运行。");
            } catch (error) {
                if (!valid(stamp)) return;
                version = null;
                const detail = error.status === 403 ? `无权修改项目模型，请联系管理员授予 project:manage 和 model:read 权限。${diagnostic(error)}`
                    : error.status === 409 ? `项目模型已被其他操作修改，请重新读取后再保存。${diagnostic(error)}`
                    : `${error.message || "保存结果未确认。"} 请重新读取后核对。`;
                setMessage(detail, true);
            } finally {
                if (valid(stamp)) { busy = false; reload.disabled = false; controls(version !== null && models.length > 0); }
            }
        });
        controls(false);
        return {load, dispose() { active = false; revision++; panel.remove(); }};
    }
    return {create};
});
