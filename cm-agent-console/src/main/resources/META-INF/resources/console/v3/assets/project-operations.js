(function (root, factory) {
    const exported = factory();
    if (typeof module === "object" && module.exports) module.exports = exported;
    else root.CmAgentV3ProjectOperations = exported;
})(typeof globalThis === "object" ? globalThis : this, function () {
    "use strict";

    const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
    const STATE_LABELS = {
        PENDING: "待审批",
        APPROVED: "已允许",
        PARTIALLY_APPROVED: "部分允许",
        EXPIRED: "已过期",
        RUNNING: "运行中",
        WAITING_APPROVAL: "等待审批",
        PREPARED: "已准备",
        SUCCEEDED: "成功",
        FAILED: "失败",
        DENIED: "已拒绝",
        CANCELLED: "原意图已终结",
        CANCELLING: "正在停止",
        UNKNOWN: "结果未知"
    };

    const stateLabel = value => STATE_LABELS[value] || value || "待核对";

    function extractCommandIds(texts = []) {
        const ids = [];
        const seen = new Set();
        const pattern = /commandId=([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/gi;
        for (const text of texts || []) {
            if (typeof text !== "string" || !text) continue;
            for (const match of text.matchAll(pattern)) {
                const id = match[1];
                if (!seen.has(id)) {
                    seen.add(id);
                    ids.push(id);
                }
            }
        }
        return ids;
    }

    /**
     * 承载本地项目与已配对设备项目的受控操作查询、精确预览、命令输出/停止及 UNKNOWN 人工对账。
     *
     * <p>复用既有项目 API 与来源请求头，不在浏览器持久化任何命令输出或差异正文；
     * 切页、切换会话或注销时由调用方触发 {@code dispose()} 立即中止在途查询并清空缓存。</p>
     */
    function createPanel({document, host = globalThis, container, api, isCurrent = () => true, title = "项目受控操作与对账"}) {
        const el = (tag, text = "", className = "") => {
            const node = document.createElement(tag);
            if (text) node.textContent = text;
            if (className) node.className = className;
            return node;
        };
        const btn = (label, className, onClick) => {
            const node = el("button", label, className);
            node.type = "button";
            node.addEventListener("click", onClick);
            return node;
        };

        let active = true, revision = 0;
        let project = null, runIds = [], pendingRunIds = [], suggestedCommandIds = [];
        let lastClientCommand = null;
        const operations = new Map();
        const resolveLocks = new Map();
        const controllers = new Set();

        const valid = stamp => active && stamp === revision && isCurrent();
        const archived = () => project?.state === "ARCHIVED";
        const headersFor = target => target?.source === "client"
            ? {"X-CM-Agent-Client-Project": "1"}
            : {"X-CM-Agent-Local-Project": "1"};

        async function request(url, options = {}, target = project) {
            if (!active || !isCurrent()) throw new Error("当前视图已切换，请重新核对。");
            const controller = new host.AbortController();
            controllers.add(controller);
            try {
                return await api.request(url, {
                    ...options,
                    headers: {...options.headers, ...headersFor(target)},
                    signal: controller.signal
                });
            } finally {
                controllers.delete(controller);
            }
        }

        function abortAll() {
            controllers.forEach(controller => controller.abort());
            controllers.clear();
        }

        const rootNode = el("section", "", "v3-project-ops-panel");
        rootNode.setAttribute("aria-label", title);
        const header = el("div", "", "v3-project-ops-head");
        const heading = el("h4", title);
        const refreshBtn = btn("刷新操作状态", "button ghost compact", () => void refreshLocal(true));
        header.append(heading, refreshBtn);
        const intro = el("p", "", "field-help v3-project-ops-intro");
        const statusLine = el("p", "", "form-status v3-project-ops-status");
        statusLine.setAttribute("role", "status");
        statusLine.setAttribute("aria-live", "polite");
        const listHost = el("div", "", "v3-project-ops-list");
        const moreBtn = btn("读取其余已知运行", "button ghost compact", () => void refreshLocal(false));
        moreBtn.hidden = true;
        const clientBox = el("div", "", "v3-client-command-box");
        clientBox.hidden = true;
        rootNode.append(header, intro, statusLine, listHost, moreBtn, clientBox);
        container.replaceChildren(rootNode);

        function setStatus(message = "", tone = "neutral") {
            statusLine.textContent = message;
            statusLine.dataset.tone = tone;
        }

        function operationBase(runId, operationId, kind) {
            return `/api/projects/${encodeURIComponent(project.id)}/runs/${encodeURIComponent(runId)}/${kind}/${encodeURIComponent(operationId)}`;
        }

        function renderLocalOperations(stamp) {
            listHost.replaceChildren();
            const dev = host.CmAgentProjectDevelopment;
            if (!operations.size) {
                listHost.append(el("p", runIds.length
                    ? "已核对当前已知运行，暂未发现文件变更或命令操作。"
                    : "当前会话尚无项目运行记录；发起项目任务后可在此查看受控操作与命令输出。", "field-help"));
                return;
            }
            for (const [key, item] of operations) {
                const isCommand = item.kind !== "FILE_CHANGE";
                const card = el("article", "", "v3-project-op-card");
                const cardHead = el("div", "", "v3-project-op-head");
                cardHead.append(
                    el("strong", isCommand ? "命令执行" : "文件变更"),
                    el("span", stateLabel(item.state), `v3-op-badge v3-op-state-${String(item.state || "UNKNOWN").toLowerCase()}`)
                );
                card.append(cardHead);
                card.append(el("p", `运行 ${String(item.runId).slice(0, 8)} · 操作 ${String(item.operationId).slice(0, 8)} · 版本 ${item.version}`, "field-help"));
                if (item.notice) card.append(el("p", item.notice, "field-help"));
                if (archived()) {
                    listHost.append(card);
                    continue;
                }
                const feedback = el("p", "", "form-status");
                feedback.setAttribute("role", "status");
                const exact = el("div", "", "project-exact-preview");
                const actionRow = el("div", "", "v3-project-op-actions");
                const previewBtn = btn(isCommand ? "读取精确命令清单" : "读取精确差异", "button ghost compact", async () => {
                    if (!valid(stamp)) return;
                    exact.replaceChildren();
                    feedback.textContent = "正在读取精确预览…";
                    feedback.dataset.tone = "neutral";
                    try {
                        const result = await request(operationBase(item.runId, item.operationId, isCommand ? "commands" : "changes")
                            + (isCommand ? "?preview=true" : ""));
                        if (!valid(stamp)) return;
                        const ref = {operationId: item.operationId, version: item.version, digest: item.digest};
                        if (dev && (!dev.matchesPreview(ref, result) || !dev.completePreview(result, isCommand))) {
                            throw new Error("操作版本或预览不完整，请刷新操作列表核对。");
                        }
                        if (dev) dev.renderExactPreview(document, exact, result, isCommand);
                        else exact.append(el("pre", JSON.stringify(result, null, 2)));
                        feedback.textContent = "";
                    } catch (error) {
                        if (valid(stamp)) {
                            feedback.textContent = error.message;
                            feedback.dataset.tone = "error";
                        }
                    }
                });
                actionRow.append(previewBtn);

                if (isCommand) {
                    const outputPre = el("pre", item.output?.outputAvailable
                        ? `标准输出\n${item.output.stdout || ""}\n标准错误\n${item.output.stderr || ""}`
                        : "", "v3-project-op-output");
                    outputPre.hidden = !item.output?.outputAvailable;
                    let stopping = false;
                    let stopBtn = null;
                    const readStatus = async () => {
                        if (!valid(stamp)) return;
                        feedback.textContent = "正在核对命令状态与输出…";
                        feedback.dataset.tone = "neutral";
                        try {
                            const result = await request(operationBase(item.runId, item.operationId, "commands"));
                            if (!valid(stamp)) return;
                            item.output = result;
                            item.state = result.state || item.state;
                            feedback.textContent = `${stateLabel(result.state)} · 序号 ${result.sequence ?? "—"}${result.exitCode == null ? "" : ` · 退出码 ${result.exitCode}`}${result.truncated ? " · 输出已截断" : ""}`;
                            if (result.outputAvailable) {
                                outputPre.textContent = `标准输出\n${result.stdout || ""}\n标准错误\n${result.stderr || ""}`;
                                outputPre.hidden = false;
                            } else {
                                outputPre.hidden = true;
                            }
                            if (stopBtn) stopBtn.disabled = stopping || !["RUNNING", "PREPARED"].includes(result.state);
                        } catch (error) {
                            if (valid(stamp)) {
                                feedback.textContent = error.message;
                                feedback.dataset.tone = "error";
                            }
                        }
                    };
                    stopBtn = btn("停止这次命令", "button ghost compact", async () => {
                        if (stopping || !valid(stamp)) return;
                        stopping = true;
                        stopBtn.disabled = true;
                        try {
                            await request(`${operationBase(item.runId, item.operationId, "commands")}/cancel`, {method: "POST"});
                            if (valid(stamp)) {
                                feedback.textContent = "停止请求已提交，不代表进程已退出，请核对下方状态。";
                                feedback.dataset.tone = "neutral";
                                await readStatus();
                            }
                        } catch (error) {
                            if (valid(stamp)) {
                                feedback.textContent = `${error.message} 请查询原命令状态，不会重复发送停止请求。`;
                                feedback.dataset.tone = "error";
                            }
                        }
                    });
                    stopBtn.disabled = !["RUNNING", "PREPARED"].includes(item.state);
                    actionRow.append(btn("刷新状态与输出", "button ghost compact", () => void readStatus()), stopBtn);
                    card.append(actionRow, feedback, exact, outputPre);
                } else {
                    card.append(actionRow, feedback, exact);
                }

                if (item.state === "UNKNOWN") {
                    const reconcile = el("div", "", "v3-project-op-reconcile");
                    const ack = document.createElement("input");
                    ack.type = "checkbox";
                    ack.checked = false;
                    ack.disabled = resolveLocks.has(key);
                    const ackLabel = el("label", "", "v3-project-archive-confirm");
                    ackLabel.append(ack, el("span", "我已人工核对并接受可能已发生的副作用；仅终结原意图，不撤销或重放"));
                    const resolveBtn = btn("终结原意图", "button danger compact", async () => {
                        if (!valid(stamp) || !ack.checked || resolveLocks.has(key)) return;
                        resolveLocks.set(key, {phase: "SUBMITTING"});
                        resolveBtn.disabled = true;
                        ack.disabled = true;
                        feedback.textContent = "正在提交人工对账…";
                        feedback.dataset.tone = "neutral";
                        try {
                            await request(`${operationBase(item.runId, item.operationId, "operations")}/resolve-unknown`, {
                                method: "POST",
                                body: JSON.stringify({expectedVersion: item.version, acknowledgeExternalEffects: true})
                            });
                            if (!valid(stamp)) return;
                            resolveLocks.set(key, {phase: "UNKNOWN"});
                            if (!pendingRunIds.includes(item.runId)) pendingRunIds.unshift(item.runId);
                            await refreshLocal(false);
                        } catch (error) {
                            if (!valid(stamp)) return;
                            resolveLocks.set(key, {phase: "UNKNOWN"});
                            feedback.textContent = `${error.message} 收口结果尚未确认，请刷新操作状态核对，不会自动再次提交。`;
                            feedback.dataset.tone = "error";
                        }
                    });
                    resolveBtn.disabled = true;
                    ack.addEventListener("change", () => {
                        resolveBtn.disabled = !ack.checked || resolveLocks.has(key);
                    });
                    reconcile.append(ackLabel, resolveBtn);
                    card.append(reconcile);
                }
                listHost.append(card);
            }
        }

        async function refreshLocal(resetAll = false) {
            if (!project || project.source !== "local" || !active || !isCurrent()) return;
            const stamp = revision;
            if (resetAll) {
                pendingRunIds = [...runIds];
                operations.clear();
            }
            if (!pendingRunIds.length) {
                moreBtn.hidden = true;
                setStatus("");
                renderLocalOperations(stamp);
                return;
            }
            const batch = pendingRunIds.slice(0, 20);
            refreshBtn.disabled = true;
            moreBtn.disabled = true;
            setStatus("正在核对项目受控操作…");
            let failure = null;
            for (const runId of batch) {
                if (!valid(stamp)) return;
                const observedLocks = new Map(resolveLocks);
                try {
                    const list = await request(`/api/projects/${encodeURIComponent(project.id)}/runs/${encodeURIComponent(runId)}/operations?limit=100`);
                    if (!valid(stamp)) return;
                    if (!Array.isArray(list)) throw new Error("运行操作列表格式无效，请刷新核对。");
                    for (const item of list) {
                        if (!["COMMAND", "FILE_CHANGE"].includes(item.kind) || !item.operationId) continue;
                        const key = `${runId}/${item.operationId}`;
                        const observed = observedLocks.get(key);
                        if (observed?.phase === "UNKNOWN" && resolveLocks.get(key) === observed) {
                            resolveLocks.delete(key);
                        }
                        operations.set(key, {
                            runId,
                            operationId: item.operationId,
                            kind: item.kind,
                            version: item.version,
                            digest: item.digest,
                            state: item.state,
                            notice: item.notice,
                            output: operations.get(key)?.output
                        });
                    }
                    pendingRunIds = pendingRunIds.filter(id => id !== runId);
                } catch (error) {
                    if (!valid(stamp)) return;
                    failure ||= error;
                }
            }
            if (!valid(stamp)) return;
            refreshBtn.disabled = false;
            moreBtn.disabled = false;
            moreBtn.hidden = pendingRunIds.length === 0;
            setStatus(failure ? `部分操作未能读取：${failure.message}` : "", failure ? "error" : "neutral");
            renderLocalOperations(stamp);
        }

        function renderClientCommandBox(stamp) {
            clientBox.replaceChildren();
            lastClientCommand = null;
            if (!project || project.source !== "client") {
                clientBox.hidden = true;
                return;
            }
            clientBox.hidden = false;
            if (archived()) {
                clientBox.append(el("p", "已归档设备项目仅保留历史消息与审计，不开放实时命令查询或停止。", "field-help"));
                return;
            }
            const field = el("div", "", "v3-project-registration-field");
            const inputId = `v3ClientCmdInput_${stamp}`;
            const labelNode = el("label", "设备命令编号（UUID）");
            labelNode.setAttribute("for", inputId);
            const input = document.createElement("input");
            input.id = inputId;
            input.type = "text";
            input.maxLength = 36;
            input.autocomplete = "off";
            input.placeholder = "输入或选择已记录的 commandId";
            if (suggestedCommandIds.length) input.value = suggestedCommandIds[0];
            field.append(labelNode, input);
            if (suggestedCommandIds.length > 1) {
                const picker = el("div", "", "v3-project-op-chips");
                for (const id of suggestedCommandIds.slice(0, 8)) {
                    picker.append(btn(id.slice(0, 8), "button ghost compact", () => { input.value = id; }));
                }
                field.append(picker);
            }
            const msg = el("p", "", "form-status");
            msg.setAttribute("role", "status");
            const output = el("pre", "", "v3-project-op-output");
            output.hidden = true;
            const ack = document.createElement("input");
            ack.type = "checkbox";
            const ackLabel = el("label", "", "v3-project-archive-confirm");
            ackLabel.append(ack, el("span", "我已核对并接受可能发生的命令副作用；该确认不会释放项目隔离或重放命令"));
            const resolveBtn = btn("确认 UNKNOWN 对账", "button danger compact", async () => {
                if (!valid(stamp)) return;
                try {
                    const commandId = parseClientCommandId(input.value);
                    if (!lastClientCommand || lastClientCommand.commandId !== commandId || lastClientCommand.state !== "UNKNOWN") {
                        throw new Error("请先核对设备状态并确认该命令处于 UNKNOWN。");
                    }
                    if (!ack.checked) throw new Error("请先勾选接受可能发生的外部副作用。");
                    resolveBtn.disabled = true;
                    const value = await request(`/api/client-projects/${encodeURIComponent(project.id)}/commands/${encodeURIComponent(commandId)}/resolve-unknown`, {
                        method: "POST",
                        body: JSON.stringify({expectedVersion: lastClientCommand.version, acknowledgeExternalEffects: true})
                    });
                    if (!valid(stamp)) return;
                    lastClientCommand = value;
                    msg.textContent = "已记录 UNKNOWN 对账；项目隔离保持，只有可信退出证据或受控处理流程可以解除。";
                    msg.dataset.tone = "error";
                } catch (error) {
                    if (valid(stamp)) {
                        msg.textContent = error.message;
                        msg.dataset.tone = "error";
                    }
                } finally {
                    if (valid(stamp)) resolveBtn.disabled = false;
                }
            });

            const parseClientCommandId = raw => {
                const value = String(raw || "").trim();
                if (!UUID_PATTERN.test(value)) throw new Error("请输入有效的设备命令编号（UUID）。");
                return value;
            };
            const checkStatus = async () => {
                if (!valid(stamp)) return;
                try {
                    const commandId = parseClientCommandId(input.value);
                    msg.textContent = "正在请求目标电脑核对命令状态…";
                    msg.dataset.tone = "neutral";
                    const task = await request(`/api/client-projects/${encodeURIComponent(project.id)}/commands/${encodeURIComponent(commandId)}/status`, {method: "POST"});
                    if (!valid(stamp)) return;
                    if (host.CmAgentClientProjects?.waitForTask) {
                        await host.CmAgentClientProjects.waitForTask({
                            request: path => request(path),
                            task, host, valid: () => valid(stamp),
                            statusPath: id => `/api/client-projects/queries/${encodeURIComponent(id)}`
                        });
                    }
                    const command = await request(`/api/client-projects/${encodeURIComponent(project.id)}/commands/${encodeURIComponent(commandId)}`);
                    if (!valid(stamp)) return;
                    lastClientCommand = command;
                    output.hidden = false;
                    output.textContent = command.outputAvailable
                        ? `状态：${command.state} · 退出码：${command.exitCode ?? "未确认"}\n${command.stopRequested ? "已登记停止请求，仍需确认退出。\n" : ""}标准输出\n${command.stdout || ""}\n标准错误\n${command.stderr || ""}`
                        : `状态：${command.state} · 输出不可用${command.stopRequested ? " · 已登记停止请求" : ""}`;
                    msg.textContent = command.state === "SUCCEEDED" ? "命令已成功退出。"
                        : command.state === "UNKNOWN" ? "命令结果未知，请停止并人工核对，不能自动重放。"
                            : "命令尚未确认成功退出。";
                    msg.dataset.tone = command.state === "SUCCEEDED" ? "success" : command.state === "UNKNOWN" ? "error" : "neutral";
                } catch (error) {
                    if (valid(stamp)) {
                        msg.textContent = error.message;
                        msg.dataset.tone = "error";
                    }
                }
            };
            const stopCommand = async () => {
                if (!valid(stamp)) return;
                try {
                    const commandId = parseClientCommandId(input.value);
                    msg.textContent = "正在请求停止并等待设备受理…";
                    msg.dataset.tone = "neutral";
                    const task = await request(`/api/client-projects/${encodeURIComponent(project.id)}/commands/${encodeURIComponent(commandId)}/stop`, {method: "POST"});
                    if (!valid(stamp)) return;
                    if (host.CmAgentClientProjects?.waitForTask) {
                        await host.CmAgentClientProjects.waitForTask({
                            request: path => request(path),
                            task, host, valid: () => valid(stamp),
                            statusPath: id => `/api/client-projects/queries/${encodeURIComponent(id)}`
                        });
                    }
                    await checkStatus();
                } catch (error) {
                    if (valid(stamp)) {
                        msg.textContent = error.message;
                        msg.dataset.tone = "error";
                    }
                }
            };
            const actions = el("div", "", "v3-project-op-actions");
            actions.append(
                btn("核对设备状态", "button ghost compact", () => void checkStatus()),
                btn("请求停止", "button ghost compact", () => void stopCommand())
            );
            clientBox.append(field, actions, msg, output, ackLabel, resolveBtn);
        }

        function setContext({project: nextProject, runIds: nextRuns = [], commandIds = [], autoLoad = true} = {}) {
            abortAll();
            revision++;
            const stamp = revision;
            project = nextProject && nextProject.id && (nextProject.source === "local" || nextProject.source === "client")
                ? nextProject : null;
            runIds = [...new Set((nextRuns || []).filter(Boolean))];
            pendingRunIds = [...runIds];
            suggestedCommandIds = [...new Set((commandIds || []).filter(id => UUID_PATTERN.test(id)))];
            operations.clear();
            resolveLocks.clear();
            lastClientCommand = null;

            rootNode.hidden = !project;
            if (!project) {
                listHost.replaceChildren();
                clientBox.replaceChildren();
                moreBtn.hidden = true;
                setStatus("");
                return;
            }
            const isLocal = project.source === "local";
            refreshBtn.hidden = !isLocal;
            moreBtn.hidden = true;
            listHost.hidden = !isLocal;
            intro.textContent = isLocal
                ? "核对本机项目运行产生的文件变更与命令；原始输出按需读取，UNKNOWN 状态需人工核对后终结原意图。"
                : "固定工具链命令使用目标电脑显式配置的工具链；停止请求不保证立即退出，需持续核对状态。";
            if (isLocal) {
                clientBox.hidden = true;
                clientBox.replaceChildren();
                if (autoLoad) void refreshLocal(true);
                else renderLocalOperations(stamp);
            } else {
                listHost.replaceChildren();
                setStatus("");
                renderClientCommandBox(stamp);
            }
        }

        return {
            setContext,
            refresh: () => refreshLocal(true),
            dispose() {
                active = false;
                revision++;
                abortAll();
                operations.clear();
                resolveLocks.clear();
                lastClientCommand = null;
                rootNode.remove();
            }
        };
    }

    return {createPanel, extractCommandIds, stateLabel};
});
