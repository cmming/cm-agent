(function (root, factory) {
    const api = factory();
    if (typeof module === "object" && module.exports) module.exports = api;
    if (root) root.CmAgentSkills = api;
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
    function createRequestScope(getSessionEpoch) {
        let revision = 0;
        return {
            issue(key) { return {key, revision: ++revision, session: getSessionEpoch()}; },
            isCurrent(ticket) { return ticket && ticket.revision === revision && ticket.session === getSessionEpoch(); },
            invalidate() { revision += 1; }
        };
    }

    function canPublishTrial(trial, candidateVersionId, mappingRevision) {
        return Boolean(trial && trial.status === "PASSED" && trial.qualifiesRelease
            && trial.versionId === candidateVersionId && trial.mappingRevision === mappingRevision);
    }

    function eligibleTrialAgents(agents) {
        return (Array.isArray(agents) ? agents : [])
            .filter((agent) => agent && agent.enabled && typeof agent.id === "string" && agent.id.length > 0);
    }

    function runStatusLabel(status) {
        return ({
            RUNNING: "运行中",
            WAITING_APPROVAL: "等待审批",
            SUCCEEDED: "成功",
            FAILED: "失败",
            DENIED: "已拒绝"
        })[status] || status || "未知";
    }

    function trialStatusLabel(status) {
        return ({
            RUNNING: "试运行进行中",
            WAITING_APPROVAL: "等待审批",
            PASSED: "试运行通过，可作为发布依据",
            NOT_TRIGGERED: "运行完成，但未读取目标技能",
            FAILED: "试运行失败"
        })[status] || "试运行状态未知";
    }

    function versionStateLabel(state) {
        return ({CANDIDATE: "待验证候选", CURRENT_PUBLISHED: "当前正式版本",
            PREVIOUSLY_PUBLISHED: "曾发布，可回滚", UNPUBLISHED_HISTORY: "未发布历史"})[state] || "未知版本状态";
    }

    function preflightStatusLabel(status) {
        return ({
            PASSED: "结构预检通过",
            PASSED_WITH_WARNINGS: "结构预检通过（含可选依赖告警）",
            FAILED: "结构预检未通过"
        })[status] || "结构预检状态未知";
    }

    function preflightItemStatusLabel(status) {
        return ({
            READY: "已就绪",
            OPTIONAL_WARNING: "可选依赖告警",
            MAPPING_MISSING: "缺少工具映射",
            TOOL_UNAVAILABLE: "映射工具不可用",
            GRANT_MISSING: "缺少 Agent 工具授权"
        })[status] || "状态未知";
    }

    function formatBytes(bytes) {
        if (!Number.isFinite(bytes) || bytes < 0) return "";
        if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
        if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`;
        return `${bytes} B`;
    }

    function formatCapabilitySummary(caps) {
        if (!caps) return "";
        if (caps.enabled === false) {
            return "当前服务端已关闭技能写入功能（cm-agent.skills.enabled=false），仅保留只读查询。";
        }
        const parts = [];
        if (Number.isFinite(caps.maxZipBytes)) parts.push(`ZIP 上限 ${formatBytes(caps.maxZipBytes)}`);
        if (Number.isFinite(caps.maxFiles)) parts.push(`最多 ${caps.maxFiles} 个文件`);
        if (Number.isFinite(caps.maxInstructionBytes)) parts.push(`SKILL.md 上限 ${formatBytes(caps.maxInstructionBytes)}`);
        if (Number.isFinite(caps.maxResourceBytes)) parts.push(`单资源上限 ${formatBytes(caps.maxResourceBytes)}`);
        if (Array.isArray(caps.allowedExtensions) && caps.allowedExtensions.length) {
            parts.push(`允许扩展名：${caps.allowedExtensions.join("、")}`);
        }
        return parts.join("；") + (parts.length ? "。" : "");
    }

    function validateZipFileClient(file, caps) {
        if (!file) return "请选择 ZIP 技能包。";
        const name = typeof file.name === "string" ? file.name.trim() : "";
        if (name && !name.toLowerCase().endsWith(".zip")) {
            return "技能包必须是 .zip 文件，未发起上传。";
        }
        if (caps && Number.isFinite(caps.maxZipBytes) && Number.isFinite(file.size) && file.size > caps.maxZipBytes) {
            return `所选 ZIP 超过服务端大小上限（当前 ${formatBytes(file.size)}，上限 ${formatBytes(caps.maxZipBytes)}），未发起上传。`;
        }
        return "";
    }

    function codexStatusLabel(status) {
        return ({
            IMPORTABLE: "可直接导入",
            NEEDS_CONFIRMATION: "需确认忽略",
            BLOCKED: "不可导入"
        })[status] || "状态未知";
    }

    function diffStateLabel(state) {
        return ({
            ADDED: "新增",
            REMOVED: "删除",
            CHANGED: "已变更",
            UNCHANGED: "未变化"
        })[state] || "未知";
    }

    // 恢复展示只读取权威状态；批准或网络断线均不能触发再次提交或自动执行工具。
    async function loadTrialState(request, skillId, runId) {
        const base = `/api/skills/${encodeURIComponent(skillId)}/trials/${encodeURIComponent(runId)}`;
        const trial = await request(base);
        const approval = await request(`${base}/approvals/current`);
        return {trial, approval};
    }

    function createSkillPage({api, getSessionEpoch, getPermissions, document, artifacts}) {
        const scope = createRequestScope(getSessionEpoch);
        let selectedId = "";
        let selectedMappingRevision = null;
        let uploadBusy = false;
        let capabilities = null;
        let capabilitiesLoaded = false;
        let listQuery = {q: "", enabled: "", page: 0, size: 50, total: 0};
        let searchTimer = null;
        const viewStateBySkill = new Map();
        const getViewState = (skillId) => {
            if (!viewStateBySkill.has(skillId)) {
                viewStateBySkill.set(skillId, {trialInput: "", trialAgentId: "", upgradeOpen: false, historyOpen: false, previewPath: ""});
            }
            return viewStateBySkill.get(skillId);
        };
        const confirmAction = ({title, message, confirmLabel = "确认", danger = false}) => {
            const dialog = v3Node("skillConfirmDialog");
            const titleNode = v3Node("skillConfirmTitle");
            const msgNode = v3Node("skillConfirmMessage");
            const cancelBtn = v3Node("skillConfirmCancelBtn");
            const okBtn = v3Node("skillConfirmOkBtn");
            if (!dialog || !titleNode || !msgNode || !cancelBtn || !okBtn) {
                if (typeof window !== "undefined" && typeof window.confirm === "function") {
                    return Promise.resolve(Boolean(window.confirm(message)));
                }
                return Promise.resolve(true);
            }
            titleNode.textContent = title || "请确认操作";
            msgNode.textContent = message || "";
            okBtn.textContent = confirmLabel;
            okBtn.dataset.danger = danger ? "true" : "false";
            return new Promise((resolve) => {
                let settled = false;
                const finish = (accepted) => {
                    if (settled) return;
                    settled = true;
                    cancelBtn.removeEventListener?.("click", onCancel);
                    okBtn.removeEventListener?.("click", onOk);
                    dialog.removeEventListener?.("cancel", onCancel);
                    if (dialog.open && typeof dialog.close === "function") dialog.close();
                    else dialog.open = false;
                    resolve(accepted);
                };
                const onCancel = () => finish(false);
                const onOk = () => finish(true);
                cancelBtn.addEventListener("click", onCancel);
                okBtn.addEventListener("click", onOk);
                dialog.addEventListener("cancel", onCancel);
                if (typeof dialog.showModal === "function") {
                    if (!dialog.open) dialog.showModal();
                } else {
                    dialog.open = true;
                }
            });
        };
        let codexState = {loaded: false, loading: false, importing: false, list: null, selected: new Set(), confirmed: new Set()};
        const byId = (id) => document.getElementById(id);
        // 兼容测试简化 DOM 与 V2 页面：仅当元素明确具备真实标签名或显式标记时视作 V3 专属节点存在。
        const v3Node = (id) => {
            const node = byId(id);
            return node && (node.tagName || node._v3) ? node : null;
        };
        const canWriteSkills = () => getPermissions().includes("skill:write") && (!capabilities || capabilities.enabled !== false);
        const status = (message, tone = "neutral") => {
            const node = byId("skillPageStatus");
            node.textContent = message || "";
            node.dataset.tone = tone;
        };
        const setZipDialogStatus = (message, tone = "neutral") => {
            const node = v3Node("skillZipImportStatus");
            if (!node) return;
            node.textContent = message || "";
            node.dataset.tone = tone;
        };
        const applyCapabilityUi = () => {
            const hint = v3Node("skillCapabilityHint");
            if (hint) {
                hint.textContent = capabilities ? formatCapabilitySummary(capabilities) : "";
                hint.dataset.tone = capabilities && capabilities.enabled === false ? "error" : "neutral";
            }
            const writeAllowed = canWriteSkills();
            const uploadForm = byId("skillUploadForm");
            if (uploadForm) {
                uploadForm.querySelectorAll("input, button").forEach((node) => {
                    node.disabled = uploadBusy || !writeAllowed;
                });
            }
            const openBtn = v3Node("openSkillImportBtn");
            if (openBtn) {
                openBtn.disabled = !getPermissions().includes("skill:write");
                openBtn.title = !getPermissions().includes("skill:write")
                    ? "当前账号缺少 skill:write 权限"
                    : capabilities && capabilities.enabled === false
                        ? "服务端已关闭技能写入功能（点击查看说明）"
                        : "打开导入弹窗";
            }
            const labelNode = v3Node("codexSourceLabel");
            if (labelNode && capabilities?.codexImport?.sourceLabel) {
                labelNode.textContent = capabilities.codexImport.sourceLabel;
            }
            if (capabilities && capabilities.enabled === false) {
                status("当前服务端已关闭技能写入功能，仅保留只读查询。", "neutral");
            }
        };
        const loadCapabilities = async () => {
            if (capabilitiesLoaded) return capabilities;
            const session = getSessionEpoch();
            try {
                const loaded = await api.request("/api/skills/capabilities");
                if (session !== getSessionEpoch()) return null;
                capabilities = loaded;
                capabilitiesLoaded = true;
                applyCapabilityUi();
                return loaded;
            } catch (_error) {
                // 能力接口不可用时不阻断主页面与 ZIP 上传。
                return null;
            }
        };
        const text = (tag, value, className) => {
            const node = document.createElement(tag); node.textContent = value; if (className) node.className = className; return node;
        };
        const statusBadge = (enabled) => {
            const badge = text("span", enabled ? "已启用" : "未启用", "skill-state-badge");
            badge.dataset.state = enabled ? "enabled" : "disabled";
            return badge;
        };
        const selectListItem = (id) => {
            byId("skillList").querySelectorAll(".resource-item").forEach((item) => {
                const active = item.dataset.skillId === id;
                item.classList.toggle("active", active);
                item.setAttribute("aria-pressed", String(active));
            });
        };
        const buildSkillListUrl = () => {
            const q = listQuery.q.trim();
            const enabled = listQuery.enabled;
            const page = Math.max(0, Number(listQuery.page) || 0);
            const size = Number(listQuery.size) || 50;
            if (!q && !enabled && page === 0 && size === 50) return "/api/skills?page=0&size=50";
            const params = new URLSearchParams();
            if (q) params.set("q", q);
            if (enabled === "true" || enabled === "false") params.set("enabled", enabled);
            params.set("page", String(page));
            params.set("size", String(size));
            return `/api/skills?${params.toString()}`;
        };
        const renderPagination = (total, page, size, count) => {
            const bar = v3Node("skillListPagination");
            const prev = v3Node("skillPrevPageBtn");
            const next = v3Node("skillNextPageBtn");
            const summaryNode = v3Node("skillPageSummary");
            if (!bar || !prev || !next || !summaryNode) return;
            const knownTotal = Number.isFinite(total) ? total : count;
            const totalPages = Math.max(1, Math.ceil(knownTotal / Math.max(1, size)));
            const show = knownTotal > size || page > 0;
            bar.hidden = !show;
            if (!show) return;
            summaryNode.textContent = `第 ${page + 1} / ${totalPages} 页（共 ${knownTotal} 项）`;
            prev.disabled = page <= 0;
            next.disabled = page + 1 >= totalPages;
        };
        async function reload() {
            const ticket = scope.issue("list");
            status("正在加载技能…");
            try {
                const page = await api.request(buildSkillListUrl());
                if (!scope.isCurrent(ticket)) return;
                const items = Array.isArray(page?.items) ? page.items : Array.isArray(page) ? page : [];
                const total = Number.isFinite(page?.total) ? page.total : items.length;
                const pageIndex = Number.isFinite(page?.page) ? page.page : listQuery.page;
                const pageSize = Number.isFinite(page?.size) ? page.size : listQuery.size;
                listQuery.total = total;
                listQuery.page = pageIndex;
                const list = byId("skillList"); list.replaceChildren();
                if (!items.length) {
                    const empty = document.createElement("div"); empty.className = "skill-list-empty";
                    if (listQuery.q.trim() || listQuery.enabled) {
                        empty.append(text("strong", "没有匹配的技能"), text("p", "请调整搜索关键词或状态筛选条件。"));
                        const reset = text("button", "清空筛选", "button ghost compact");
                        reset.type = "button";
                        reset.addEventListener("click", () => {
                            listQuery.q = ""; listQuery.enabled = ""; listQuery.page = 0;
                            const s = v3Node("skillSearchInput"); if (s) s.value = "";
                            const f = v3Node("skillEnabledFilter"); if (f) f.value = "";
                            void reload();
                        });
                        empty.append(reset);
                    } else {
                        empty.append(text("strong", "尚未导入技能"), text("p", v3Node("openSkillImportBtn") ? "点击上方“导入技能”，上传 ZIP 或从 Codex 读取后开始核验与发布。" : "展开下方“导入新技能”，上传 ZIP 后开始核验与发布。"));
                    }
                    list.append(empty);
                }
                items.forEach((skill) => {
                    const button = document.createElement("button"); button.type = "button"; button.className = "resource-item skill-resource-item";
                    button.dataset.skillId = skill.id || ""; button.setAttribute("aria-pressed", String(skill.id === selectedId));
                    if (skill.id === selectedId) button.classList.add("active");
                    const heading = document.createElement("span"); heading.className = "skill-resource-heading";
                    heading.append(text("strong", skill.name || "未命名技能"), statusBadge(skill.enabled));
                    button.append(heading, text("span", skill.description || "未提供技能说明", "skill-resource-description"),
                        text("span", `${skill.versionNo ? `v${skill.versionNo} · ` : ""}${skill.candidateVersionId ? "有候选待验证" : skill.publishedVersionId ? "已正式发布" : "尚未发布"}`, "skill-list-version"));
                    button.addEventListener("click", () => select(skill.id, {userTriggered: true})); list.append(button);
                });
                renderPagination(total, pageIndex, pageSize, items.length);
                status("");
                return ticket;
            } catch (error) { if (scope.isCurrent(ticket)) status(error.message, "error"); }
        }
        async function select(id, options = {}) {
            selectedId = id; selectedMappingRevision = null; selectListItem(id); const ticket = scope.issue("detail");
            byId("skillDetail").replaceChildren(text("p", "正在加载技能详情…", "empty-state"));
            try {
                const skill = await api.request(`/api/skills/${encodeURIComponent(id)}`);
                if (!scope.isCurrent(ticket)) return;
                const summary = skill.summary || skill;
                const detail = byId("skillDetail"); detail.classList.add("skill-detail-content"); detail.replaceChildren();
                const backToList = text("button", "← 返回技能列表", "button ghost compact skill-back-to-list");
                backToList.type = "button";
                backToList.addEventListener("click", () => {
                    const list = byId("skillList");
                    if (list && typeof list.scrollIntoView === "function") list.scrollIntoView({behavior: "smooth", block: "start"});
                    const active = list?.querySelector?.(".resource-item.active") || byId("refreshSkillsBtn");
                    if (active && typeof active.focus === "function") active.focus();
                });
                const header = document.createElement("div"); header.className = "skill-detail-header";
                const titleHeading = text("h2", summary.name || "技能详情");
                titleHeading.tabIndex = -1;
                const title = document.createElement("div"); title.append(titleHeading, text("p", summary.description || "未提供描述"));
                header.append(title, statusBadge(summary.enabled));
                const metadata = document.createElement("dl"); metadata.className = "skill-detail-metadata";
                metadata.append(text("dt", "当前查看版本"), text("dd", summary.versionNo ? `v${summary.versionNo}` : "版本信息不可用"), text("dt", "使用状态"), text("dd", summary.enabled
                    ? summary.publishedVersionId ? "已启用；正式运行按 Agent 绑定策略使用已发布版本" : "已启用但尚未发布，暂不能用于正式运行"
                    : "停用后不可绑定或读取"));
                if (Number.isFinite(skill.boundAgentCount)) {
                    metadata.append(text("dt", "已绑定 Agent"), text("dd", skill.boundAgentCount > 0 ? `${skill.boundAgentCount} 个 Agent 正在绑定` : "暂无 Agent 绑定"));
                }
                detail.append(backToList, header, metadata);
                if (options.userTriggered && typeof window !== "undefined" && Number.isFinite(window.innerWidth) && window.innerWidth <= 900) {
                    if (typeof detail.scrollIntoView === "function") detail.scrollIntoView({behavior: "smooth", block: "start"});
                    if (typeof titleHeading.focus === "function") titleHeading.focus({preventScroll: true});
                }
                const skillView = getViewState(id);
                let resolvedCandidateLabel = summary.candidateVersionId ? "当前候选" : "";
                let resolvedPublishedLabel = summary.publishedVersionId ? "当前正式版本" : "";
                const boundNotice = Number.isFinite(skill.boundAgentCount) && skill.boundAgentCount > 0
                    ? ` 当前有 ${skill.boundAgentCount} 个 Agent 绑定此技能。` : "";
                if (getPermissions().includes("skill:write")) {
                    const upgrade = document.createElement("details"); upgrade.className = "skill-upgrade";
                    if (options.preserveUi && skillView.upgradeOpen) upgrade.open = true;
                    upgrade.addEventListener("toggle", () => { skillView.upgradeOpen = Boolean(upgrade.open); });
                    upgrade.append(text("summary", "上传新版本"));
                    const form = document.createElement("form"); form.className = "skill-version-upload-form";
                    const label = text("label", "新版本 ZIP 技能包");
                    const file = document.createElement("input"); file.type = "file"; file.accept = ".zip,application/zip"; file.required = true;
                    label.append(file);
                    const capText = capabilities ? ` ${formatCapabilitySummary(capabilities)}` : "";
                    const help = text("p", `包内 SKILL.md 的 name 必须保持为 ${summary.name || "当前技能名称"}。上传只形成候选，原正式版本继续使用。${summary.candidateVersionId ? "新内容会替换当前候选，此前试运行不能用于发布新候选。" : "验证并发布后，新建运行才会按绑定策略使用它。"}${capText}`, "field-help");
                    const submit = text("button", "上传为候选版本", "button primary"); submit.type = "submit";
                    const refresh = text("button", "刷新技能详情", "button ghost"); refresh.type = "button";
                    if (capabilities && capabilities.enabled === false) { file.disabled = true; submit.disabled = true; }
                    refresh.addEventListener("click", () => { if (!uploadBusy) select(id, {preserveUi: true}); });
                    const actions = document.createElement("div"); actions.className = "skill-upload-actions"; actions.append(submit, refresh);
                    const result = text("p", "", "form-status"); result.setAttribute("aria-live", "polite");
                    form.append(label, help, actions, result); upgrade.append(form); detail.append(upgrade);
                    form.addEventListener("submit", async (event) => {
                        event.preventDefault();
                        if (uploadBusy || !scope.isCurrent(ticket) || !canWriteSkills()) return;
                        const selectedFile = file.files?.[0];
                        if (!selectedFile) { result.textContent = "请选择新版本 ZIP 技能包。"; result.dataset.tone = "error"; return; }
                        const clientError = validateZipFileClient(selectedFile, capabilities);
                        if (clientError) { result.textContent = clientError; result.dataset.tone = "error"; return; }
                        const body = new FormData(); body.append("file", selectedFile, selectedFile.name);
                        // 双指针来自当前详情快照，不能在发送前悄悄刷新，避免覆盖其他管理员刚上传或发布的版本。
                        if (summary.candidateVersionId) body.append("expectedCandidateVersionId", summary.candidateVersionId);
                        if (summary.publishedVersionId) body.append("expectedPublishedVersionId", summary.publishedVersionId);
                        uploadBusy = true; submit.disabled = true; file.disabled = true; refresh.disabled = true;
                        submit.textContent = "正在上传…"; result.textContent = "正在上传候选版本，请稍候。"; result.dataset.tone = "neutral";
                        try {
                            const updated = await api.request(`/api/skills/${encodeURIComponent(id)}/versions`, {method: "POST", body});
                            if (!scope.isCurrent(ticket)) return;
                            const next = updated.summary || updated;
                            const unchanged = next.candidateVersionId === summary.candidateVersionId && next.publishedVersionId === summary.publishedVersionId;
                            const message = unchanged ? "内容与现有版本一致，未新增版本。" : "新候选已上传；请完成依赖预检、试运行和发布。原正式版本未变更。";
                            const listTicket = await reload();
                            if (!scope.isCurrent(listTicket)) return;
                            const detailTicket = await select(id, {preserveUi: true});
                            if (scope.isCurrent(detailTicket)) status(message, "success");
                        } catch (error) {
                            if (!scope.isCurrent(ticket)) return;
                            result.textContent = `${error.message} ${error.code === "SKILL_CANDIDATE_CONFLICT" ? "请刷新技能详情，核对最新候选与正式版本后重新选择 ZIP。" : "文件已保留；请核对原因后重试。若连接中断，请先刷新详情确认上传结果。"}`;
                            result.dataset.tone = "error";
                        } finally {
                            uploadBusy = false; submit.disabled = false; file.disabled = false; refresh.disabled = false; submit.textContent = "上传为候选版本";
                        }
                    });
                }
                const release = document.createElement("section"); release.className = "skill-release-workspace";
                release.append(text("h3", "发布工作区"), text("p", "按“依赖预检 → 指定版本试运行 → 人工发布”推进；候选不会进入正式运行。", "field-help"));
                const pointers = document.createElement("dl"); pointers.className = "skill-release-pointers";
                const candidate = text("dd", summary.candidateVersionId ? "正在读取版本号…" : "当前没有候选");
                const published = text("dd", summary.publishedVersionId ? "正在读取版本号…" : "尚未发布");
                pointers.append(text("dt", "候选版本"), candidate, text("dt", "正式版本"), published);
                release.append(pointers);

                // 版本差异对比视图：复用 /versions/diff，所有文本严格通过 textContent 渲染。
                const diffBox = document.createElement("section");
                diffBox.className = "skill-diff-panel";
                diffBox.hidden = true;
                let diffRequestSeq = 0;
                const showVersionDiff = async (fromVersionId, toVersionId, headingText) => {
                    const reqSeq = ++diffRequestSeq;
                    diffBox.hidden = false;
                    diffBox.replaceChildren(text("h4", headingText), text("p", "正在加载版本差异…", "field-help"));
                    try {
                        const diff = await api.request(`/api/skills/${encodeURIComponent(id)}/versions/diff?fromVersionId=${encodeURIComponent(fromVersionId)}&toVersionId=${encodeURIComponent(toVersionId)}`);
                        if (!scope.isCurrent(ticket) || reqSeq !== diffRequestSeq) return;
                        diffBox.replaceChildren();
                        const diffHead = document.createElement("div"); diffHead.className = "skill-diff-head";
                        const closeDiff = text("button", "收起差异", "button ghost compact"); closeDiff.type = "button";
                        closeDiff.addEventListener("click", () => { diffBox.hidden = true; });
                        diffHead.append(text("h4", headingText), closeDiff);
                        diffBox.append(diffHead);
                        const inst = diff?.instruction || {state: "UNCHANGED", fromText: "", toText: ""};
                        const instBlock = document.createElement("div"); instBlock.className = "skill-diff-entry";
                        const instBadge = text("span", diffStateLabel(inst.state), "codex-status-badge");
                        instBadge.dataset.diffState = inst.state || "";
                        const instTitle = document.createElement("div"); instTitle.className = "skill-diff-entry-head";
                        instTitle.append(text("strong", "SKILL.md 指令正文"), instBadge);
                        instBlock.append(instTitle);
                        if (inst.state === "UNCHANGED") {
                            instBlock.append(text("p", "指令正文未发生变化。", "field-help"));
                        } else {
                            const cols = document.createElement("div"); cols.className = "skill-diff-columns";
                            const fromWrap = document.createElement("div"); fromWrap.append(text("small", "基准版本"), text("pre", inst.fromText || "（空）", "skill-trial-output"));
                            const toWrap = document.createElement("div"); toWrap.append(text("small", "目标版本"), text("pre", inst.toText || "（空）", "skill-trial-output"));
                            cols.append(fromWrap, toWrap);
                            instBlock.append(cols);
                        }
                        diffBox.append(instBlock);
                        const resDiffs = Array.isArray(diff?.resources) ? diff.resources : [];
                        const counts = {ADDED: 0, CHANGED: 0, REMOVED: 0, UNCHANGED: 0};
                        resDiffs.forEach((entry) => { if (counts[entry.state] !== undefined) counts[entry.state] += 1; });
                        diffBox.append(text("p", `受控资源差异：新增 ${counts.ADDED} · 变更 ${counts.CHANGED} · 删除 ${counts.REMOVED} · 未变化 ${counts.UNCHANGED}`, "field-help"));
                        resDiffs.filter((entry) => entry.state !== "UNCHANGED").forEach((entry) => {
                            const details = document.createElement("details"); details.className = "skill-diff-resource";
                            const sum = document.createElement("summary");
                            sum.textContent = `${entry.path} · ${diffStateLabel(entry.state)}`;
                            details.append(sum);
                            const cols = document.createElement("div"); cols.className = "skill-diff-columns";
                            if (entry.state !== "ADDED") {
                                const fromWrap = document.createElement("div"); fromWrap.append(text("small", "基准版本"), text("pre", entry.fromText || "（空）", "skill-trial-output"));
                                cols.append(fromWrap);
                            }
                            if (entry.state !== "REMOVED") {
                                const toWrap = document.createElement("div"); toWrap.append(text("small", "目标版本"), text("pre", entry.toText || "（空）", "skill-trial-output"));
                                cols.append(toWrap);
                            }
                            details.append(cols);
                            diffBox.append(details);
                        });
                    } catch (error) {
                        if (!scope.isCurrent(ticket) || reqSeq !== diffRequestSeq) return;
                        diffBox.replaceChildren(text("h4", headingText), text("p", `差异读取失败：${error.message}`, "form-status"));
                    }
                };
                if (summary.candidateVersionId && summary.publishedVersionId && summary.candidateVersionId !== summary.publishedVersionId) {
                    const diffActions = document.createElement("div"); diffActions.className = "skill-preflight-actions";
                    const compareBtn = text("button", "查看候选与正式版本差异", "button ghost"); compareBtn.type = "button";
                    compareBtn.addEventListener("click", () => void showVersionDiff(
                            summary.publishedVersionId, summary.candidateVersionId,
                            `差异对比：${resolvedPublishedLabel} → ${resolvedCandidateLabel}`));
                    diffActions.append(compareBtn);
                    release.append(diffActions);
                }
                release.append(diffBox);

                const dependencies = document.createElement("div"); dependencies.className = "skill-dependency-summary";
                dependencies.append(text("strong", "依赖映射"), text("p", "正在读取当前候选的工具依赖。", "field-help")); release.append(dependencies);
                const depStatus = text("p", "", "form-status skill-inline-status"); depStatus.setAttribute("aria-live", "polite");
                release.append(depStatus);

                const history = document.createElement("details"); history.className = "skill-version-history";
                if (options.preserveUi && skillView.historyOpen) history.open = true;
                history.addEventListener("toggle", () => { skillView.historyOpen = Boolean(history.open); });
                history.append(text("summary", "版本历史与回滚"), text("p", "回滚会重新发布历史版本，只影响之后按跟随策略创建的 Run。", "field-help"));
                const historyStatus = text("p", "", "form-status skill-inline-status"); historyStatus.setAttribute("aria-live", "polite");
                const historyList = document.createElement("ul"); historyList.className = "skill-dependency-list";
                historyList.append(text("li", "正在加载版本历史…"));
                history.append(historyList, historyStatus); release.append(history);

                const loadDependencies = async () => {
                    try {
                        const view = await api.request(`/api/skills/${encodeURIComponent(id)}/dependencies`);
                        if (!scope.isCurrent(ticket)) return;
                        selectedMappingRevision = view.revision;
                        const rows = document.createElement("ul"); rows.className = "skill-dependency-list";
                        const entries = Array.isArray(view?.items) ? view.items : [];
                        if (!entries.length) rows.append(text("li", "此版本未声明工具依赖。"));
                        let tools = [];
                        let toolsTruncated = false;
                        if (getPermissions().includes("skill:write") && entries.length) {
                            const page = await api.request("/api/tools?page=0&size=100");
                            if (!scope.isCurrent(ticket)) return;
                            const allItems = Array.isArray(page?.items) ? page.items : [];
                            tools = allItems.filter((item) => item.enabled);
                            toolsTruncated = Number.isFinite(page?.total) && page.total > allItems.length;
                        }
                        entries.forEach((entry) => {
                            const row = document.createElement("li");
                            const latestState = entry.status ? ` · ${preflightItemStatusLabel(entry.status)}` : "";
                            const detailNote = entry.message ? `（${entry.message}）` : entry.description ? `（${entry.description}）` : "";
                            row.append(text("span", `${entry.logicalKey} · ${entry.required ? "必需" : "可选"} · ${entry.mappedToolId ? "已映射" : "等待映射"}${latestState}${detailNote}`));
                            if (getPermissions().includes("skill:write")) {
                                const toolSelect = document.createElement("select"); toolSelect.className = "inline-select";
                                const placeholder = document.createElement("option"); placeholder.value = ""; placeholder.textContent = tools.length ? "选择已启用工具" : "没有可映射的已启用工具"; toolSelect.append(placeholder);
                                tools.forEach((tool) => {
                                    const option = document.createElement("option");
                                    option.value = tool.id;
                                    const typePart = tool.type ? ` [${tool.type}]` : "";
                                    const shortId = tool.id ? ` (${String(tool.id).slice(0, 8)})` : "";
                                    option.textContent = `${tool.name || tool.id}${typePart}${shortId}`;
                                    toolSelect.append(option);
                                });
                                toolSelect.value = entry.mappedToolId || "";
                                const save = document.createElement("button"); save.type = "button"; save.className = "button ghost"; save.textContent = "保存映射";
                                save.addEventListener("click", async () => {
                                    if (!toolSelect.value) { depStatus.textContent = "请选择一个已启用工具后再保存映射。"; depStatus.dataset.tone = "error"; status("请选择一个已启用工具后再保存映射。", "error"); return; }
                                    save.disabled = true; depStatus.textContent = "正在保存依赖映射…"; depStatus.dataset.tone = "neutral";
                                    try {
                                        await api.request(`/api/skills/${encodeURIComponent(id)}/dependencies/${encodeURIComponent(entry.logicalKey)}`, {method: "PUT", body: JSON.stringify({toolId: toolSelect.value, expectedRevision: view.revision})});
                                        const msg = "依赖映射已保存；此前试运行需要重新执行。";
                                        status(msg, "success");
                                        await select(id, {preserveUi: true});
                                    } catch (error) { depStatus.textContent = error.message; depStatus.dataset.tone = "error"; status(error.message, "error"); } finally { save.disabled = false; }
                                });
                                row.append(toolSelect, save);
                            }
                            rows.append(row);
                        });
                        const depNodes = [text("strong", "依赖映射"), rows];
                        if (toolsTruncated) {
                            depNodes.push(text("p", "当前仅展示前 100 个已启用工具；如需排查更多工具请前往「工具治理」页。", "field-help"));
                        } else if (getPermissions().includes("skill:write") && entries.length && tools.length === 0) {
                            const hint = document.createElement("p"); hint.className = "field-help";
                            hint.append(text("span", "当前租户暂无已启用工具，请先前往 "), Object.assign(document.createElement("a"), {href: "tools.html", textContent: "工具治理"}), text("span", " 创建并启用工具。"));
                            depNodes.push(hint);
                        }
                        dependencies.replaceChildren(...depNodes);
                    } catch (error) {
                        if (scope.isCurrent(ticket)) dependencies.replaceChildren(text("strong", "依赖映射"), text("p", error.message, "field-help"));
                    }
                };
                const loadVersions = async () => {
                    try {
                        const versions = await api.request(`/api/skills/${encodeURIComponent(id)}/versions`);
                        if (!scope.isCurrent(ticket)) return;
                        [[candidate, summary.candidateVersionId, true], [published, summary.publishedVersionId, false]].forEach(([node, versionId, isCand]) => {
                            if (!versionId) return;
                            const version = versions.find((item) => item.versionId === versionId);
                            const labelText = version ? `v${version.versionNo}` : "版本号不可用";
                            node.textContent = labelText;
                            node.title = versionId;
                            if (isCand) resolvedCandidateLabel = labelText;
                            else resolvedPublishedLabel = labelText;
                        });
                        historyList.replaceChildren();
                        if (!versions.length) historyList.append(text("li", "尚无版本历史。"));
                        versions.forEach((version) => {
                            const row = document.createElement("li");
                            row.append(text("span", `v${version.versionNo} · ${versionStateLabel(version.state)}`));
                            if (summary.publishedVersionId && version.versionId !== summary.publishedVersionId) {
                                const diffBtn = text("button", "与正式版对比", "button ghost compact"); diffBtn.type = "button";
                                diffBtn.addEventListener("click", () => void showVersionDiff(
                                        summary.publishedVersionId, version.versionId,
                                        `差异对比：${resolvedPublishedLabel} → v${version.versionNo}`));
                                row.append(diffBtn);
                            }
                            if (version.state === "PREVIOUSLY_PUBLISHED" && getPermissions().includes("skill:write")) {
                                const rollback = document.createElement("button"); rollback.type = "button"; rollback.className = "button ghost"; rollback.textContent = "回滚到此版本";
                                rollback.addEventListener("click", async () => {
                                    const confirmed = await confirmAction({
                                        title: "确认回滚并重新发布历史版本",
                                        message: `确认将技能回滚并重新发布 v${version.versionNo} 吗？回滚只影响之后按跟随策略创建的 Run。${boundNotice}`,
                                        confirmLabel: `确认回滚到 v${version.versionNo}`
                                    });
                                    if (!confirmed || !scope.isCurrent(ticket)) return;
                                    rollback.disabled = true; historyStatus.textContent = "正在执行回滚…"; historyStatus.dataset.tone = "neutral";
                                    try {
                                        await api.request(`/api/skills/${encodeURIComponent(id)}/rollbacks`, {method: "POST", body: JSON.stringify({targetVersionId: version.versionId, expectedPublishedVersionId: summary.publishedVersionId})});
                                        const msg = `已重新发布 v${version.versionNo}。`;
                                        status(msg, "success"); await reload(); await select(id, {preserveUi: true});
                                    } catch (error) { historyStatus.textContent = error.message; historyStatus.dataset.tone = "error"; status(error.message, "error"); } finally { rollback.disabled = false; }
                                });
                                row.append(rollback);
                            }
                            historyList.append(row);
                        });
                    } catch (error) {
                        if (!scope.isCurrent(ticket)) return;
                        if (summary.candidateVersionId) candidate.textContent = "版本信息读取失败";
                        if (summary.publishedVersionId) published.textContent = "版本信息读取失败";
                        historyList.replaceChildren(text("li", `版本历史读取失败：${error.message}`));
                    }
                };
                if (summary.candidateVersionId && getPermissions().includes("skill:write")) {
                    const preflight = document.createElement("div"); preflight.className = "skill-preflight-actions";
                    const check = document.createElement("button"); check.type = "button"; check.className = "button ghost"; check.textContent = "执行候选结构预检";
                    const result = document.createElement("p"); result.className = "form-status"; result.setAttribute("aria-live", "polite");
                    const preflightItems = document.createElement("ul"); preflightItems.className = "skill-preflight-items"; preflightItems.hidden = true;
                    check.addEventListener("click", async () => {
                        check.disabled = true; result.textContent = "正在验证候选版本依赖…"; result.dataset.tone = "neutral";
                        preflightItems.replaceChildren(); preflightItems.hidden = true;
                        try {
                            const checked = await api.request(`/api/skills/${encodeURIComponent(id)}/preflights?versionId=${encodeURIComponent(summary.candidateVersionId)}&scope=STRUCTURAL`, {method: "POST"});
                            if (!scope.isCurrent(ticket)) return;
                            const statusCode = preflightStatus(checked);
                            if (statusCode === "PASSED") {
                                result.textContent = "结构预检通过。";
                                result.dataset.tone = "success";
                            } else if (statusCode === "PASSED_WITH_WARNINGS") {
                                result.textContent = `${preflightStatusLabel(statusCode)}，请核对下方明细后继续。`;
                                result.dataset.tone = "neutral";
                            } else {
                                result.textContent = `${preflightStatusLabel(statusCode)}。请按下方明细修复失败项后重新执行。`;
                                result.dataset.tone = "error";
                            }
                            const items = Array.isArray(checked?.items) ? checked.items : [];
                            if (items.length) {
                                items.forEach((item) => {
                                    const li = document.createElement("li");
                                    li.className = "skill-preflight-item";
                                    li.dataset.status = item.status || "";
                                    const reason = item.message ? `：${item.message}` : "";
                                    const trace = item.errorId ? `（错误编号：${item.errorId}）` : "";
                                    li.textContent = `${item.logicalKey || "未命名依赖"} · ${item.required ? "必需" : "可选"} · ${preflightItemStatusLabel(item.status)}${reason}${trace}`;
                                    preflightItems.append(li);
                                });
                                preflightItems.hidden = false;
                            }
                        } catch (error) {
                            if (!scope.isCurrent(ticket)) return;
                            result.textContent = error.message; result.dataset.tone = "error";
                        } finally { check.disabled = false; }
                    });
                    preflight.append(check, result, preflightItems); release.append(preflight);
                }
                if (summary.candidateVersionId && getPermissions().includes("skill:write")) {
                    const trial = document.createElement("form"); trial.className = "skill-trial-form";
                    trial.append(text("h4", "指定版本试运行"), text("p", "使用真实 Agent、模型和工具治理链路；工具可能产生真实副作用。", "field-help"));
                    const agentLabel = text("label", "目标 Agent");
                    const agentSelect = document.createElement("select"); agentSelect.required = true; agentSelect.setAttribute("aria-label", "目标 Agent");
                    const agentPlaceholder = document.createElement("option"); agentPlaceholder.value = ""; agentPlaceholder.disabled = true; agentPlaceholder.selected = true;
                    agentPlaceholder.textContent = "正在加载可用 Agent…"; agentSelect.append(agentPlaceholder); agentSelect.disabled = true;
                    agentLabel.append(agentSelect);
                    const agentHelp = text("p", "仅显示当前租户已启用的 Agent。", "field-help"); agentHelp.setAttribute("aria-live", "polite");
                    const inputLabel = text("label", "测试输入"); const input = document.createElement("textarea"); input.required = true; input.placeholder = "描述希望模型使用此技能完成的任务";
                    if (options.preserveUi && skillView.trialInput) input.value = skillView.trialInput;
                    input.addEventListener("input", () => { skillView.trialInput = input.value; });
                    inputLabel.append(input);
                    agentSelect.addEventListener("change", () => { skillView.trialAgentId = agentSelect.value; });
                    const run = document.createElement("button"); run.type = "submit"; run.className = "button primary"; run.textContent = "开始试运行"; run.disabled = true;
                    const result = document.createElement("p"); result.className = "form-status"; result.setAttribute("aria-live", "polite");
                    const preview = document.createElement("section"); preview.className = "skill-trial-preview";
                    const publishActions = document.createElement("div"); publishActions.className = "skill-preflight-actions";
                    preview.setAttribute("aria-label", "试运行结果预览");
                    const renderTrialPreview = (trialResponse) => {
                        const data = trialResponse && trialResponse.preview;
                        preview.replaceChildren();
                        if (!data) return;
                        preview.append(text("h5", "运行结果"));
                        preview.append(text("p", `${trialStatusLabel(trialResponse.status)} · Run：${runStatusLabel(data.status)}`, "field-help"));
                        preview.append(text("h6", "最终输出"));
                        preview.append(text("pre", data.output || (data.status === "WAITING_APPROVAL" ? "当前运行等待审批，完成后会更新输出。" : "本次运行没有文本输出。"), "skill-trial-output"));
                        if (trialResponse.runId && artifacts) {
                            const files = document.createElement("section");
                            preview.append(files);
                            artifacts.mount(files, `/api/skills/${encodeURIComponent(selectedId)}/trials/${encodeURIComponent(trialResponse.runId)}/artifacts`);
                        }
                        if (data.errorMessage) {
                            const error = text("p", data.errorMessage, "form-status");
                            error.dataset.tone = "error";
                            preview.append(error);
                        }
                        const toolCalls = Array.isArray(data.toolCalls) ? data.toolCalls : [];
                        preview.append(text("h6", `工具调用（${toolCalls.length}）`));
                        if (toolCalls.length === 0) {
                            preview.append(text("p", data.status === "WAITING_APPROVAL" ? "审批完成前暂无已记录的工具调用摘要。" : "本次运行没有已记录的工具调用。", "field-help"));
                        }
                        toolCalls.forEach((call) => {
                            const item = document.createElement("details"); item.className = "skill-trial-tool-preview";
                            const summary = document.createElement("summary");
                            const duration = Number.isFinite(call.durationMillis) ? ` · ${call.durationMillis} ms` : "";
                            summary.textContent = `${call.toolName || "工具"} · ${runStatusLabel(call.status)} · ${call.authorized ? "已授权" : "未授权"}${duration}`;
                            item.append(summary);
                            if (call.inputSummary) item.append(text("pre", `输入摘要：${call.inputSummary}`, "skill-trial-output"));
                            if (call.outputSummary) item.append(text("pre", `输出摘要：${call.outputSummary}`, "skill-trial-output"));
                            if (call.errorMessage) item.append(text("p", call.errorMessage, "field-help"));
                            preview.append(item);
                        });
                    };
                    const approvalPanel = document.createElement("div"); approvalPanel.className = "skill-trial-approval";
                    const trialStorageKey = `cm-agent.skill-trial.${id}`;
                    const trialStorage = typeof window !== "undefined" ? window.sessionStorage : null;
                    let currentTrialRunId = "";
                    let approvalBusy = false;
                    let trialStateRevision = 0;
                    const refreshTrial = document.createElement("button"); refreshTrial.type = "button"; refreshTrial.className = "button ghost"; refreshTrial.textContent = "刷新试运行状态"; refreshTrial.hidden = true;
                    const renderApproval = (approval) => {
                        approvalPanel.replaceChildren();
                        if (!approval) return;
                        const ui = globalThis.CmAgentConsoleCore.approvalUiState(approval);
                        approvalPanel.append(text("h5", `高风险工具审批 · ${ui.label}`), text("p", ui.message, "field-help"));
                        if (approval.status === "PENDING") approvalPanel.append(text("p", `审批将在 ${new Date(approval.expiresAt).toLocaleString()} 前有效。`, "field-help"));
                        const decisions = [];
                        (approval.items || []).forEach((item) => {
                            const row = document.createElement("label"); row.className = "skill-approval-item";
                            const select = document.createElement("select"); select.className = "inline-select";
                            select.disabled = !ui.editable;
                            const placeholder = document.createElement("option"); placeholder.value = ""; placeholder.textContent = "请选择允许或拒绝";
                            const allow = document.createElement("option"); allow.value = "APPROVE"; allow.textContent = "允许";
                            const deny = document.createElement("option"); deny.value = "DENY"; deny.textContent = "拒绝";
                            select.append(placeholder, allow, deny);
                            select.value = item.decision || "";
                            row.append(text("span", `${item.toolName || "工具"}：${item.inputSummary || "无参数摘要"}`), select);
                            decisions.push({itemId: item.itemId, select}); approvalPanel.append(row);
                        });
                        if (!ui.editable) return;
                        const submit = document.createElement("button"); submit.type = "button"; submit.className = "button primary"; submit.textContent = "提交审批决定";
                        const approvalResult = document.createElement("p"); approvalResult.className = "form-status"; approvalResult.setAttribute("aria-live", "polite");
                        submit.addEventListener("click", async () => {
                            if (approvalBusy || !scope.isCurrent(ticket) || !globalThis.CmAgentConsoleCore.approvalUiState(approval).editable) return;
                            const items = decisions.map((entry) => ({itemId: entry.itemId, decision: entry.select.value}));
                            if (items.some((entry) => !entry.decision)) { approvalResult.textContent = "请为全部工具调用选择允许或拒绝。"; approvalResult.dataset.tone = "error"; return; }
                            approvalBusy = true; submit.disabled = true; refreshTrial.disabled = true;
                            trialStateRevision += 1;
                            decisions.forEach((entry) => { entry.select.disabled = true; });
                            approvalResult.textContent = "正在提交决定；批准不代表工具执行成功，请勿重复提交。";
                            try {
                                const resumed = await api.request(`/api/skills/${encodeURIComponent(id)}/trials/${encodeURIComponent(approval.runId)}/approvals/${encodeURIComponent(approval.approvalId)}/decisions`, {method: "POST", body: JSON.stringify({expectedVersion: approval.version, items})});
                                if (!scope.isCurrent(ticket)) return;
                                const updated = resumed.trial;
                                renderTrialPreview(updated);
                                result.textContent = updated.qualifiesRelease ? `试运行已通过（Run ${updated.runId.slice(0, 8)}），可以发布。` : `试运行结果：${trialStatusLabel(updated.status)}。`;
                                result.dataset.tone = updated.qualifiesRelease ? "success" : "neutral";
                                renderApproval(resumed.nextApproval);
                            } catch (error) {
                                if (!scope.isCurrent(ticket)) return;
                                // POST 失败可能只是响应丢失；先删除旧操作入口，再以 GET 确认结果，禁止直接重放。
                                renderApproval(null);
                                result.textContent = error.message; result.dataset.tone = "error";
                                try {
                                    await refreshCurrentTrial();
                                    if (scope.isCurrent(ticket)) { result.textContent = `${error.message} ${result.textContent}`; result.dataset.tone = "error"; }
                                }
                                catch (refreshError) { if (scope.isCurrent(ticket)) result.textContent = `${error.message} ${refreshError.message} 尚未确认结果，请刷新状态后再操作。`; }
                            } finally { approvalBusy = false; refreshTrial.disabled = false; }
                        });
                        approvalPanel.append(submit, approvalResult);
                    };
                    const loadCurrentApproval = async (tested) => {
                        const revision = ++trialStateRevision;
                        const approval = await api.request(`/api/skills/${encodeURIComponent(id)}/trials/${encodeURIComponent(tested.runId)}/approvals/current`);
                        if (!scope.isCurrent(ticket) || revision !== trialStateRevision) return;
                        renderApproval(approval);
                    };
                    const refreshCurrentTrial = async () => {
                        // 发布入口只对应当前展示的合格试运行；查询或新 TEST 开始后不能残留上一轮按钮。
                        publishActions.replaceChildren();
                        const revision = ++trialStateRevision;
                        const loaded = await loadTrialState((url) => api.request(url), id, currentTrialRunId);
                        if (!scope.isCurrent(ticket) || revision !== trialStateRevision) return;
                        renderTrialPreview(loaded.trial); renderApproval(loaded.approval);
                        result.textContent = `试运行结果：${trialStatusLabel(loaded.trial.status)}。`;
                        result.dataset.tone = loaded.trial.qualifiesRelease ? "success" : "neutral";
                        if (trialStorage && !["WAITING_APPROVAL", "RUNNING"].includes(loaded.trial.status)) trialStorage.removeItem(trialStorageKey);
                    };
                    refreshTrial.addEventListener("click", async () => {
                        if (approvalBusy || !currentTrialRunId || !scope.isCurrent(ticket)) return;
                        approvalBusy = true; refreshTrial.disabled = true; renderApproval(null);
                        try { await refreshCurrentTrial(); }
                        catch (error) { if (scope.isCurrent(ticket)) { result.textContent = `${error.message} 尚未确认结果，请刷新状态后再操作。`; result.dataset.tone = "error"; } }
                        finally { approvalBusy = false; refreshTrial.disabled = false; }
                    });
                    trial.append(agentLabel, agentHelp, inputLabel, run, refreshTrial, result, preview, approvalPanel, publishActions);
                    const permissions = getPermissions();
                    const loadTrialAgents = async () => {
                        if (!permissions.includes("agent:read")) {
                            agentPlaceholder.textContent = "当前账号无法读取 Agent 列表";
                            agentHelp.textContent = "选择试运行 Agent 需要 agent:read 权限；启动试运行还需要 agent:run。";
                            agentHelp.dataset.tone = "error";
                            return;
                        }
                        if (!permissions.includes("agent:run")) {
                            agentPlaceholder.textContent = "当前账号无试运行权限";
                            agentHelp.textContent = "当前账号缺少 agent:run 权限，无法启动试运行。";
                            agentHelp.dataset.tone = "error";
                            return;
                        }
                        try {
                            const agents = await api.request("/api/agents");
                            if (!scope.isCurrent(ticket)) return;
                            const available = eligibleTrialAgents(agents);
                            agentSelect.replaceChildren();
                            agentPlaceholder.textContent = available.length ? "请选择已启用的 Agent" : "没有已启用的 Agent";
                            agentSelect.append(agentPlaceholder);
                            available.forEach((agent) => {
                                const option = document.createElement("option");
                                option.value = agent.id;
                                option.textContent = `${agent.name || "未命名 Agent"} · ${agent.modelName || "未配置模型"}`;
                                agentSelect.append(option);
                            });
                            if (options.preserveUi && skillView.trialAgentId && available.some((agent) => agent.id === skillView.trialAgentId)) {
                                agentSelect.value = skillView.trialAgentId;
                            }
                            agentSelect.disabled = available.length === 0;
                            run.disabled = available.length === 0;
                            agentHelp.textContent = available.length
                                ? "试运行将使用所选 Agent 的模型配置和现有工具授权。"
                                : "请先创建并启用 Agent，再返回此处试运行。";
                        } catch (error) {
                            if (!scope.isCurrent(ticket)) return;
                            agentPlaceholder.textContent = "Agent 列表加载失败";
                            agentSelect.replaceChildren(agentPlaceholder);
                            agentSelect.disabled = true;
                            agentHelp.textContent = `无法加载 Agent 列表：${error.message}。请刷新技能详情后重试。`;
                            agentHelp.dataset.tone = "error";
                        }
                    };
                    void loadTrialAgents();
                    trial.addEventListener("submit", async (event) => {
                        event.preventDefault();
                        if (!agentSelect.value) { agentHelp.textContent = "请选择一个已启用的 Agent。"; agentHelp.dataset.tone = "error"; return; }
                        trialStateRevision += 1; renderApproval(null); publishActions.replaceChildren();
                        run.disabled = true; result.textContent = "正在执行 TEST Run…"; preview.replaceChildren();
                        try {
                            const tested = await api.request(`/api/skills/${encodeURIComponent(id)}/trials`, {method: "POST", body: JSON.stringify({versionId: summary.candidateVersionId, agentId: agentSelect.value, input: input.value.trim()})});
                            if (!scope.isCurrent(ticket)) return;
                            currentTrialRunId = tested.runId; refreshTrial.hidden = false;
                            renderTrialPreview(tested);
                            result.textContent = tested.qualifiesRelease ? `试运行已通过（Run ${tested.runId.slice(0, 8)}），可以发布。` : `试运行结果：${trialStatusLabel(tested.status)}。目标技能必须实际读取后才能发布。`;
                            result.dataset.tone = tested.qualifiesRelease ? "success" : "neutral";
                            if (tested.status === "WAITING_APPROVAL") {
                                if (trialStorage) trialStorage.setItem(trialStorageKey, tested.runId);
                                await loadCurrentApproval(tested);
                            } else {
                                if (trialStorage) trialStorage.removeItem(trialStorageKey);
                                renderApproval(null);
                            }
                            if (canPublishTrial(tested, summary.candidateVersionId, selectedMappingRevision)) {
                                const publish = document.createElement("button"); publish.type = "button"; publish.className = "button ghost"; publish.textContent = "发布当前候选";
                                const publishStatus = text("p", "", "form-status skill-inline-status"); publishStatus.setAttribute("aria-live", "polite");
                                publish.addEventListener("click", async () => {
                                    const confirmed = await confirmAction({
                                        title: "确认发布候选版本",
                                        message: `确认将候选版本（${resolvedCandidateLabel}）发布为正式版本${summary.publishedVersionId ? `（替换 ${resolvedPublishedLabel}）` : ""}吗？发布后新建正式 Run 将按 Agent 绑定策略解析版本。${boundNotice}`,
                                        confirmLabel: "确认发布"
                                    });
                                    if (!confirmed || !scope.isCurrent(ticket)) return;
                                    publish.disabled = true; publishStatus.textContent = "正在发布候选版本…"; publishStatus.dataset.tone = "neutral";
                                    try {
                                        await api.request(`/api/skills/${encodeURIComponent(id)}/releases`, {method: "POST", body: JSON.stringify({candidateVersionId: summary.candidateVersionId, expectedPublishedVersionId: summary.publishedVersionId || null, qualifyingTrialRunId: tested.runId})});
                                        status("候选版本已发布；新建正式 Run 将按绑定策略解析版本。", "success");
                                        await reload(); await select(id, {preserveUi: true});
                                    } catch (error) { publishStatus.textContent = error.message; publishStatus.dataset.tone = "error"; status(error.message, "error"); } finally { publish.disabled = false; }
                                }); publishActions.append(publish, publishStatus);
                            }
                        } catch (error) { result.textContent = error.message; result.dataset.tone = "error"; } finally { run.disabled = false; }
                    });
                    if (trialStorage) {
                        const previousRunId = trialStorage.getItem(trialStorageKey);
                        if (previousRunId) {
                            currentTrialRunId = previousRunId; refreshTrial.hidden = false;
                            refreshCurrentTrial().catch((error) => {
                                if (!scope.isCurrent(ticket)) return;
                                // 查询失败保留 Run 标识，刷新与断线恢复只重查，不重复发起 TEST 或旧决定。
                                result.textContent = `${error.message} 请刷新试运行状态确认结果。`; result.dataset.tone = "error";
                            });
                        }
                    }
                    if (!currentTrialRunId && permissions.includes("agent:read")) {
                        // 完成的 TEST 不依赖浏览器存储；刷新/跨页导航只查询当前主体的最新固定版本。
                        api.request(`/api/skills/${encodeURIComponent(id)}/trials/latest?versionId=${encodeURIComponent(summary.candidateVersionId)}`).then(async (latest) => {
                            if (!latest?.runId || !scope.isCurrent(ticket) || currentTrialRunId) return;
                            currentTrialRunId = latest.runId; refreshTrial.hidden = false;
                            await refreshCurrentTrial();
                        }).catch((error) => {
                            if (scope.isCurrent(ticket)) {result.textContent = `${error.message} 最近试运行读取失败，请刷新状态。`; result.dataset.tone = "error";}
                        });
                    }
                    release.append(trial);
                }
                detail.append(release);
                if (artifacts && !getPermissions().includes("skill:write") && getPermissions().includes("agent:read")) {
                    const versionId = summary.candidateVersionId || summary.publishedVersionId;
                    if (versionId) {
                        const recent = document.createElement("section"); recent.className = "detail-section"; detail.append(recent);
                        api.request(`/api/skills/${encodeURIComponent(id)}/trials/latest?versionId=${encodeURIComponent(versionId)}`).then((latest) => {
                            if (!scope.isCurrent(ticket) || !latest?.runId) return;
                            recent.append(text("h4", "最近试运行"), text("p", `试运行结果：${trialStatusLabel(latest.status)}。`, "field-help"));
                            const files = document.createElement("div"); recent.append(files);
                            artifacts.mount(files, `/api/skills/${encodeURIComponent(id)}/trials/${encodeURIComponent(latest.runId)}/artifacts`);
                        }).catch((error) => {if (scope.isCurrent(ticket)) recent.append(text("p", error.message, "form-status"));});
                    }
                }
                const resourceSection = document.createElement("section"); resourceSection.className = "skill-resource-section";
                const resourceHeader = document.createElement("div"); resourceHeader.className = "skill-resource-header";
                const initialPaths = [{path: "SKILL.md", mediaType: "text/markdown", byteLength: typeof skill.content === "string" ? skill.content.length : null}, ...(skill.resources || [])];
                const resourceHeading = document.createElement("div");
                const resourceSubtitle = text("p", `正在查看${summary.candidateVersionId ? "候选" : "正式"}版本${summary.versionNo ? ` v${summary.versionNo}` : ""}，共 ${initialPaths.length} 个受控文件。`, "field-help");
                resourceHeading.append(text("h3", "受控资源"), resourceSubtitle);
                resourceHeader.append(resourceHeading);
                let activeResourceVersionId = summary.currentVersionId;
                let activeResourcePaths = initialPaths;
                let resourceRequestSeq = 0;
                let currentPreviewText = "";
                let currentPreviewPath = "";
                const resourceControls = document.createElement("div"); resourceControls.className = "skill-resource-controls";
                const resourceFilter = document.createElement("input");
                resourceFilter.type = "search"; resourceFilter.className = "skill-resource-filter";
                resourceFilter.placeholder = "按路径筛选受控资源…"; resourceFilter.setAttribute("aria-label", "筛选受控资源");
                resourceFilter.hidden = initialPaths.length <= 6;
                resourceControls.append(resourceFilter);
                const resourceSplit = document.createElement("div"); resourceSplit.className = "skill-resource-split";
                const resourceActions = document.createElement("div"); resourceActions.className = "skill-resource-actions";
                const previewPane = document.createElement("div"); previewPane.className = "skill-resource-preview-pane";
                const previewBar = document.createElement("div"); previewBar.className = "skill-resource-preview-head";
                const previewPathLabel = text("code", "选择左侧文件预览内容", "skill-resource-preview-path");
                const copyBtn = text("button", "复制内容", "button ghost compact"); copyBtn.type = "button"; copyBtn.disabled = true;
                copyBtn.addEventListener("click", async () => {
                    if (!currentPreviewText) return;
                    try {
                        if (typeof navigator !== "undefined" && navigator.clipboard?.writeText) {
                            await navigator.clipboard.writeText(currentPreviewText);
                            copyBtn.textContent = "已复制";
                            setTimeout(() => { if (scope.isCurrent(ticket)) copyBtn.textContent = "复制内容"; }, 1600);
                        }
                    } catch (_error) { copyBtn.textContent = "复制失败"; }
                });
                previewBar.append(previewPathLabel, copyBtn);
                const resources = document.createElement("div");
                resources.id = "skillResourceContent";
                previewPane.append(previewBar, resources);
                resourceSplit.append(resourceActions, previewPane);

                const showPreview = (pathLabel, content, sizeHint) => {
                    currentPreviewPath = pathLabel;
                    skillView.previewPath = pathLabel;
                    currentPreviewText = content || "";
                    previewPathLabel.textContent = sizeHint ? `${pathLabel}（${sizeHint}）` : pathLabel;
                    copyBtn.disabled = !currentPreviewText;
                    copyBtn.textContent = "复制内容";
                    resources.replaceChildren(text("pre", currentPreviewText, "skill-resource-preview"));
                };
                const loadResourceContent = async (resource, button) => {
                    const reqSeq = ++resourceRequestSeq;
                    resourceActions.querySelectorAll("button").forEach((item) => {
                        const isSelected = item === button;
                        item.classList.toggle("active", isSelected);
                        item.setAttribute("aria-pressed", String(isSelected));
                    });
                    if (resource.path === "SKILL.md" && activeResourceVersionId === summary.currentVersionId && typeof skill.content === "string") {
                        showPreview("SKILL.md", skill.content, Number.isFinite(resource.byteLength) ? formatBytes(resource.byteLength) : "");
                        return;
                    }
                    previewPathLabel.textContent = `正在加载 ${resource.path}…`;
                    copyBtn.disabled = true;
                    resources.replaceChildren(text("p", "正在加载资源内容…", "empty-state"));
                    try {
                        const value = await api.request(`/api/skills/${encodeURIComponent(id)}/versions/${encodeURIComponent(activeResourceVersionId)}/resources?path=${encodeURIComponent(resource.path)}`);
                        if (!scope.isCurrent(ticket) || reqSeq !== resourceRequestSeq) return;
                        const sizeHint = Number.isFinite(resource.byteLength) ? formatBytes(resource.byteLength) : "";
                        showPreview(resource.path, value.content || "", sizeHint);
                    } catch (error) {
                        if (!scope.isCurrent(ticket) || reqSeq !== resourceRequestSeq) return;
                        currentPreviewText = "";
                        previewPathLabel.textContent = resource.path;
                        resources.replaceChildren(text("p", error.message, "empty-state"));
                    }
                };
                const renderResourceButtons = () => {
                    const needle = (resourceFilter.value || "").trim().toLowerCase();
                    const filtered = needle
                        ? activeResourcePaths.filter((entry) => entry.path.toLowerCase().includes(needle))
                        : activeResourcePaths;
                    resourceActions.replaceChildren();
                    if (!filtered.length) {
                        resourceActions.append(text("p", "没有匹配的资源路径。", "empty-state"));
                        return;
                    }
                    filtered.forEach((resource) => {
                        const button = document.createElement("button");
                        button.type = "button";
                        button.className = "skill-resource-link";
                        const isActive = resource.path === currentPreviewPath;
                        button.classList.toggle("active", isActive);
                        button.setAttribute("aria-pressed", String(isActive));
                        button.append(text("span", resource.path, "skill-resource-link-path"));
                        if (Number.isFinite(resource.byteLength) && resource.byteLength > 0) {
                            button.append(text("small", formatBytes(resource.byteLength), "skill-resource-link-size"));
                        }
                        button.addEventListener("click", () => void loadResourceContent(resource, button));
                        resourceActions.append(button);
                    });
                };
                resourceFilter.addEventListener("input", renderResourceButtons);
                if (summary.candidateVersionId && summary.publishedVersionId && summary.candidateVersionId !== summary.publishedVersionId) {
                    const versionSwitch = document.createElement("select");
                    versionSwitch.className = "inline-select skill-resource-version-select";
                    versionSwitch.setAttribute("aria-label", "切换查看的资源版本");
                    const candOpt = document.createElement("option"); candOpt.value = summary.candidateVersionId; candOpt.textContent = "查看候选版本资源";
                    const pubOpt = document.createElement("option"); pubOpt.value = summary.publishedVersionId; pubOpt.textContent = "查看正式版本资源";
                    versionSwitch.append(candOpt, pubOpt);
                    versionSwitch.value = activeResourceVersionId;
                    versionSwitch.addEventListener("change", async () => {
                        activeResourceVersionId = versionSwitch.value;
                        const isCandidate = activeResourceVersionId === summary.candidateVersionId;
                        if (isCandidate) {
                            activeResourcePaths = initialPaths;
                        } else {
                            // 复用现有 diff 接口反推正式版本资源清单，无需额外后端接口。
                            try {
                                const diffData = await api.request(`/api/skills/${encodeURIComponent(id)}/versions/diff?fromVersionId=${encodeURIComponent(summary.publishedVersionId)}&toVersionId=${encodeURIComponent(summary.candidateVersionId)}`);
                                if (!scope.isCurrent(ticket)) return;
                                const pubResources = (diffData?.resources || [])
                                    .filter((entry) => entry.state !== "ADDED")
                                    .map((entry) => ({path: entry.path, mediaType: "text/plain"}));
                                activeResourcePaths = [{path: "SKILL.md", mediaType: "text/markdown"}, ...pubResources];
                            } catch (_error) {
                                activeResourcePaths = [{path: "SKILL.md", mediaType: "text/markdown"}];
                            }
                        }
                        resourceFilter.value = "";
                        resourceFilter.hidden = activeResourcePaths.length <= 6;
                        resourceSubtitle.textContent = `正在查看${isCandidate ? "候选" : "正式"}版本，共 ${activeResourcePaths.length} 个受控文件。`;
                        currentPreviewPath = "";
                        renderResourceButtons();
                        const firstBtn = resourceActions.querySelector("button");
                        if (firstBtn) void loadResourceContent(activeResourcePaths[0], firstBtn);
                    });
                    resourceHeader.append(versionSwitch);
                }
                renderResourceButtons();
                const restoredResource = options.preserveUi && skillView.previewPath
                    ? initialPaths.find((entry) => entry.path === skillView.previewPath)
                    : null;
                if (restoredResource && restoredResource.path !== "SKILL.md") {
                    const targetBtn = Array.from(resourceActions.querySelectorAll("button"))
                        .find((btn) => btn.textContent.includes(restoredResource.path));
                    if (targetBtn) void loadResourceContent(restoredResource, targetBtn);
                } else if (typeof skill.content === "string" && skill.content.length > 0) {
                    currentPreviewPath = "SKILL.md";
                    renderResourceButtons();
                    showPreview("SKILL.md", skill.content, formatBytes(skill.content.length));
                }
                resourceSection.append(resourceHeader, resourceControls, resourceSplit); detail.append(resourceSection);
                if (getPermissions().includes("skill:write")) {
                    const actions = document.createElement("div"); actions.className = "skill-detail-actions";
                    const toggleStatus = text("p", "", "form-status skill-inline-status"); toggleStatus.setAttribute("aria-live", "polite");
                    const toggle = document.createElement("button");
                    toggle.type = "button"; toggle.className = "button ghost";
                    toggle.textContent = summary.enabled ? "停用技能" : "启用技能";
                    if (capabilities && capabilities.enabled === false && !summary.enabled) toggle.disabled = true;
                    toggle.addEventListener("click", async () => {
                        if (summary.enabled) {
                            const confirmed = await confirmAction({
                                title: "确认停用技能",
                                message: `${boundNotice ? boundNotice.trim() + " " : ""}停用后会递增访问纪元并永久撤销旧运行快照，后续运行不可再绑定或读取此技能，确认停用吗？`,
                                confirmLabel: "确认停用",
                                danger: true
                            });
                            if (!confirmed || !scope.isCurrent(ticket)) return;
                        }
                        toggle.disabled = true; toggleStatus.textContent = summary.enabled ? "正在停用…" : "正在启用…"; toggleStatus.dataset.tone = "neutral";
                        try {
                            await api.request(`/api/skills/${encodeURIComponent(id)}/enabled`, {
                                method: "PUT", body: JSON.stringify({enabled: !summary.enabled})
                            });
                            status(summary.enabled ? "技能已停用，后续运行不能再绑定或读取。" : "技能已启用。", "success");
                            await reload(); await select(id, {preserveUi: true});
                        } catch (error) { toggleStatus.textContent = error.message; toggleStatus.dataset.tone = "error"; status(error.message, "error"); }
                        finally { toggle.disabled = false; }
                    });
                    actions.append(toggleStatus, toggle); detail.append(actions);
                }
                // 依赖映射与版本历史在骨架与默认资源挂载后并行拉取，消除串行请求瀑布。
                await Promise.all([loadDependencies(), loadVersions()]);
                return ticket;
            } catch (error) { if (scope.isCurrent(ticket)) { byId("skillDetail").classList.remove("skill-detail-content"); byId("skillDetail").replaceChildren(text("p", error.message, "empty-state")); } }
        }
        async function upload(event) {
            event.preventDefault();
            if (!getPermissions().includes("skill:write")) { setZipDialogStatus("没有导入技能的权限。", "error"); return status("没有导入技能的权限。", "error"); }
            if (capabilities && capabilities.enabled === false) { setZipDialogStatus("当前服务端已关闭技能写入功能。", "error"); return status("当前服务端已关闭技能写入功能。", "error"); }
            if (uploadBusy) return;
            const file = byId("skillFile").files[0];
            if (!file) { setZipDialogStatus("请选择 ZIP 技能包。", "error"); return status("请选择 ZIP 技能包。", "error"); }
            const clientError = validateZipFileClient(file, capabilities);
            if (clientError) { setZipDialogStatus(clientError, "error"); return status(clientError, "error"); }
            const form = new FormData(); form.append("file", file, file.name);
            const ticket = scope.issue("import");
            const controls = byId("skillUploadForm").querySelectorAll("input, button");
            uploadBusy = true; controls.forEach((node) => { node.disabled = true; });
            setZipDialogStatus("正在导入技能包…", "neutral");
            status("正在导入技能包…");
            try {
                const created = await api.request("/api/skills", {method: "POST", body: form});
                if (!scope.isCurrent(ticket)) return;
                const listTicket = await reload();
                if (!scope.isCurrent(listTicket)) return;
                const id = (created.summary || created).id;
                const detailTicket = id ? await select(id) : listTicket;
                if (scope.isCurrent(detailTicket)) {
                    byId("skillFile").value = "";
                    setZipDialogStatus("", "neutral");
                    const dialog = v3Node("skillImportDialog");
                    if (dialog && dialog.open && typeof dialog.close === "function") dialog.close();
                    status("技能已导入为未启用候选；请核验、试运行并发布。", "success");
                }
            } catch (error) {
                if (scope.isCurrent(ticket)) {
                    const msg = `${error.message}${error.code === "SKILL_CONFLICT" ? " 如需升级，请选择已有技能并使用“上传新版本”。" : ""}`;
                    setZipDialogStatus(msg, "error");
                    status(msg, "error");
                }
            } finally { uploadBusy = false; controls.forEach((node) => { node.disabled = !canWriteSkills(); }); }
        }
        const updateCodexSubmitState = () => {
            const submit = v3Node("codexImportSubmitBtn");
            const summary = v3Node("codexSelectionSummary");
            if (!submit || !summary) return;
            const items = Array.isArray(codexState.list?.items) ? codexState.list.items : [];
            const selectedItems = items.filter((item) => codexState.selected.has(item.sourceId));
            const unconfirmed = selectedItems.filter((item) => item.status === "NEEDS_CONFIRMATION" && !codexState.confirmed.has(item.sourceId));
            if (codexState.importing) {
                submit.disabled = true;
                submit.textContent = "正在导入…";
                summary.textContent = "正在逐条核验并导入所选 Codex 技能，请勿重复提交。";
                return;
            }
            submit.textContent = selectedItems.length ? `导入所选技能（${selectedItems.length}）` : "导入所选技能";
            submit.disabled = !canWriteSkills() || selectedItems.length === 0 || unconfirmed.length > 0 || selectedItems.length > 20;
            if (selectedItems.length > 20) {
                summary.textContent = "单次最多导入 20 个 Codex 技能，请减少勾选数量。";
            } else if (unconfirmed.length > 0) {
                summary.textContent = `已选 ${selectedItems.length} 项，其中 ${unconfirmed.length} 项包含不受支持文件，请先勾选对应“确认忽略”选项。`;
            } else if (selectedItems.length > 0) {
                summary.textContent = `已选择 ${selectedItems.length} 项，导入后均创建为默认停用的候选技能。`;
            } else {
                summary.textContent = "勾选要导入的技能；含不受支持文件的技能须确认忽略后方可导入。";
            }
        };
        const renderCodexSkillCard = (item) => {
            const card = document.createElement("article");
            card.className = "codex-skill-card";
            card.dataset.status = item.status || "";
            const header = document.createElement("div");
            header.className = "codex-skill-card-head";
            const selectLabel = document.createElement("label");
            selectLabel.className = "codex-skill-check";
            const checkbox = document.createElement("input");
            checkbox.type = "checkbox";
            checkbox.disabled = item.status === "BLOCKED" || codexState.importing || !canWriteSkills();
            checkbox.checked = codexState.selected.has(item.sourceId);
            checkbox.addEventListener("change", () => {
                if (checkbox.checked) codexState.selected.add(item.sourceId);
                else codexState.selected.delete(item.sourceId);
                updateCodexSubmitState();
            });
            selectLabel.append(checkbox, text("strong", item.name || item.directoryName || item.sourceId));
            const badge = text("span", codexStatusLabel(item.status), "codex-status-badge");
            badge.dataset.status = item.status || "";
            header.append(selectLabel, badge);
            card.append(header);
            if (item.description) card.append(text("p", item.description, "codex-skill-desc"));
            const metaText = item.status === "BLOCKED"
                ? `来源：${item.sourceId}`
                : `来源：${item.sourceId} · 纳入 ${item.includedFileCount} 个文本文件（${formatBytes(item.includedBytes)}）`;
            card.append(text("p", metaText, "field-help codex-skill-meta"));
            const ignored = Array.isArray(item.ignoredFiles) ? item.ignoredFiles : [];
            if (ignored.length) {
                const hasHigh = ignored.some((entry) => entry.impact === "HIGH");
                const details = document.createElement("details");
                details.className = "codex-ignored-details";
                if (hasHigh) details.open = true;
                details.append(text("summary", `将被忽略的不受支持文件（${ignored.length} 个${hasHigh ? " · 含高影响脚本/源码" : ""}）`));
                if (hasHigh) {
                    const warn = text("p", "注意：包含脚本、源码或无扩展名文件，忽略后技能指令引用的步骤可能不完整。", "codex-high-impact-warning");
                    details.append(warn);
                }
                const ul = document.createElement("ul");
                ul.className = "codex-ignored-list";
                ignored.forEach((entry) => {
                    const li = document.createElement("li");
                    const impactTag = text("span", entry.impact === "HIGH" ? "高影响" : "低影响", "codex-impact-badge");
                    impactTag.dataset.impact = entry.impact || "LOW";
                    li.append(impactTag, text("code", entry.path), text("span", `（${formatBytes(entry.byteLength)}）· ${entry.reason}`));
                    ul.append(li);
                });
                details.append(ul);
                card.append(details);
                if (item.status === "NEEDS_CONFIRMATION") {
                    const confirmLabel = document.createElement("label");
                    confirmLabel.className = "codex-confirm-ignore";
                    const confirmBox = document.createElement("input");
                    confirmBox.type = "checkbox";
                    confirmBox.disabled = codexState.importing || !canWriteSkills();
                    confirmBox.checked = codexState.confirmed.has(item.sourceId);
                    confirmBox.addEventListener("change", () => {
                        if (confirmBox.checked) codexState.confirmed.add(item.sourceId);
                        else codexState.confirmed.delete(item.sourceId);
                        updateCodexSubmitState();
                    });
                    confirmLabel.append(confirmBox, text("span", `我已核对并确认忽略以上 ${ignored.length} 个不受支持文件（不入库，不改写 SKILL.md）`));
                    card.append(confirmLabel);
                }
            }
            const reasons = Array.isArray(item.blockReasons) ? item.blockReasons : [];
            if (reasons.length) {
                const ul = document.createElement("ul");
                ul.className = "codex-block-reasons";
                reasons.forEach((reason) => ul.append(text("li", reason)));
                card.append(ul);
            }
            return card;
        };
        const renderCodexList = () => {
            const container = v3Node("codexSkillList");
            const statusNode = v3Node("codexSourceStatus");
            const labelNode = v3Node("codexSourceLabel");
            if (!container || !statusNode) return;
            container.replaceChildren();
            if (!getPermissions().includes("skill:write")) {
                statusNode.textContent = "当前账号缺少 skill:write 权限，无法从 Codex 读取或导入技能。";
                statusNode.dataset.tone = "error";
                updateCodexSubmitState();
                return;
            }
            if (capabilities && capabilities.enabled === false) {
                statusNode.textContent = "当前服务端已关闭技能写入功能，暂不支持导入。";
                statusNode.dataset.tone = "error";
                updateCodexSubmitState();
                return;
            }
            if (capabilities?.codexImport && !capabilities.codexImport.available) {
                statusNode.textContent = `${capabilities.codexImport.reason || "当前实例未开放从本机 Codex 目录读取技能。"} 您仍可切换至“上传 ZIP 包”导入技能。`;
                statusNode.dataset.tone = "neutral";
                updateCodexSubmitState();
                return;
            }
            if (!codexState.list) {
                updateCodexSubmitState();
                return;
            }
            if (labelNode && codexState.list.sourceLabel) labelNode.textContent = codexState.list.sourceLabel;
            const items = Array.isArray(codexState.list.items) ? codexState.list.items : [];
            if (!items.length) {
                statusNode.textContent = "未在 Codex 技能目录中发现包含 SKILL.md 的技能。";
                statusNode.dataset.tone = "neutral";
                updateCodexSubmitState();
                return;
            }
            statusNode.textContent = `已扫描 ${items.length} 个 Codex 技能${codexState.list.truncated ? `（已达单次展示上限 ${codexState.list.maxListedSkills} 个）` : ""}。`;
            statusNode.dataset.tone = "neutral";
            const userItems = items.filter((item) => item.group !== "SYSTEM");
            const systemItems = items.filter((item) => item.group === "SYSTEM");
            if (userItems.length) {
                const section = document.createElement("section");
                section.className = "codex-group-section";
                section.append(text("h3", `用户技能（${userItems.length}）`));
                userItems.forEach((item) => section.append(renderCodexSkillCard(item)));
                container.append(section);
            }
            if (systemItems.length) {
                const sysDetails = document.createElement("details");
                sysDetails.className = "codex-system-group";
                sysDetails.append(text("summary", `Codex 系统内置技能 .system（${systemItems.length}，默认折叠）`));
                systemItems.forEach((item) => sysDetails.append(renderCodexSkillCard(item)));
                container.append(sysDetails);
            }
            updateCodexSubmitState();
        };
        const loadCodexSkills = async (force = false) => {
            const statusNode = v3Node("codexSourceStatus");
            const refreshBtn = v3Node("refreshCodexSkillsBtn");
            if (!statusNode) return;
            await loadCapabilities();
            if (!getPermissions().includes("skill:write")
                    || (capabilities && capabilities.enabled === false)
                    || (capabilities?.codexImport && !capabilities.codexImport.available)) {
                renderCodexList();
                return;
            }
            if (codexState.loading || (codexState.loaded && !force)) return;
            const session = getSessionEpoch();
            codexState.loading = true;
            if (refreshBtn) refreshBtn.disabled = true;
            statusNode.textContent = "正在扫描本机 Codex 技能目录…";
            statusNode.dataset.tone = "neutral";
            try {
                const list = await api.request("/api/skills/codex-source/skills");
                if (session !== getSessionEpoch()) return;
                codexState.list = list;
                codexState.loaded = true;
                codexState.selected = new Set();
                codexState.confirmed = new Set();
                renderCodexList();
            } catch (error) {
                if (session !== getSessionEpoch()) return;
                codexState.list = null;
                codexState.loaded = false;
                const container = v3Node("codexSkillList");
                if (container) container.replaceChildren();
                statusNode.textContent = error.message;
                statusNode.dataset.tone = "error";
                updateCodexSubmitState();
            } finally {
                codexState.loading = false;
                if (refreshBtn) refreshBtn.disabled = false;
            }
        };
        const submitCodexImport = async () => {
            const resultsBox = v3Node("codexImportResults");
            const statusNode = v3Node("codexSourceStatus");
            if (!resultsBox || codexState.importing || !canWriteSkills()) return;
            const items = Array.isArray(codexState.list?.items) ? codexState.list.items : [];
            const payloadItems = items
                .filter((item) => codexState.selected.has(item.sourceId))
                .map((item) => ({
                    sourceId: item.sourceId,
                    previewDigest: item.previewDigest,
                    confirmIgnoreUnsupported: item.status === "NEEDS_CONFIRMATION" && codexState.confirmed.has(item.sourceId)
                }));
            if (!payloadItems.length) return;
            const session = getSessionEpoch();
            codexState.importing = true;
            updateCodexSubmitState();
            resultsBox.replaceChildren();
            try {
                const response = await api.request("/api/skills/codex-source/imports", {
                    method: "POST",
                    body: JSON.stringify({items: payloadItems})
                });
                if (session !== getSessionEpoch()) return;
                const summaryLine = text("p", `导入完成：成功 ${response.createdCount} 项，失败 ${response.failedCount} 项。`, "form-status");
                summaryLine.dataset.tone = response.failedCount === 0 ? "success" : response.createdCount > 0 ? "neutral" : "error";
                const ul = document.createElement("ul");
                ul.className = "codex-result-list";
                (response.items || []).forEach((entry) => {
                    const li = document.createElement("li");
                    li.dataset.status = entry.status || "";
                    const trace = entry.errorId ? `（错误码：${entry.errorCode || "ERROR"}，错误编号：${entry.errorId}）` : "";
                    li.textContent = `${entry.skillName || entry.sourceId} · ${entry.status === "CREATED" ? `成功 v${entry.versionNo || 1}` : "失败"}：${entry.message}${trace}`;
                    ul.append(li);
                });
                resultsBox.append(summaryLine, ul);
                if (response.createdCount > 0) {
                    const firstCreated = (response.items || []).find((entry) => entry.status === "CREATED" && entry.skillId);
                    const listTicket = await reload();
                    if (firstCreated && scope.isCurrent(listTicket)) {
                        await select(firstCreated.skillId);
                    }
                    status(`已从 Codex 导入 ${response.createdCount} 个未启用候选技能${response.failedCount ? `（${response.failedCount} 个失败，详见导入弹窗）` : "；请核验、试运行并发布。"}`, response.failedCount ? "neutral" : "success");
                    // 重新扫描列表以更新已导入条目的同名状态。
                    codexState.importing = false;
                    await loadCodexSkills(true);
                    return;
                }
            } catch (error) {
                if (session !== getSessionEpoch()) return;
                if (statusNode) {
                    statusNode.textContent = error.message;
                    statusNode.dataset.tone = "error";
                }
            } finally {
                codexState.importing = false;
                updateCodexSubmitState();
            }
        };
        const bindV3ImportDialog = () => {
            const dialog = v3Node("skillImportDialog");
            const openBtn = v3Node("openSkillImportBtn");
            const closeBtn = v3Node("closeSkillImportBtn");
            const tabZip = v3Node("importTabZip");
            const tabCodex = v3Node("importTabCodex");
            const panelZip = v3Node("importPanelZip");
            const panelCodex = v3Node("importPanelCodex");
            if (!dialog || !openBtn || !tabZip || !tabCodex || !panelZip || !panelCodex) return;
            const switchImportTab = (mode) => {
                const isCodex = mode === "codex";
                tabZip.setAttribute("aria-selected", String(!isCodex));
                tabCodex.setAttribute("aria-selected", String(isCodex));
                panelZip.hidden = isCodex;
                panelCodex.hidden = !isCodex;
                if (isCodex) void loadCodexSkills(false);
            };
            openBtn.addEventListener("click", () => {
                setZipDialogStatus("", "neutral");
                applyCapabilityUi();
                if (typeof dialog.showModal === "function") {
                    if (!dialog.open) dialog.showModal();
                } else {
                    dialog.open = true;
                }
                void loadCapabilities().then(() => {
                    if (tabCodex.getAttribute("aria-selected") === "true") void loadCodexSkills(false);
                });
            });
            if (closeBtn) {
                closeBtn.addEventListener("click", () => {
                    if (typeof dialog.close === "function") dialog.close();
                    else dialog.open = false;
                });
            }
            [tabZip, tabCodex].forEach((tab, index) => {
                tab.addEventListener("click", () => switchImportTab(index === 1 ? "codex" : "zip"));
                tab.addEventListener("keydown", (event) => {
                    if (event.key === "ArrowRight" || event.key === "ArrowLeft") {
                        event.preventDefault();
                        const next = index === 0 ? tabCodex : tabZip;
                        switchImportTab(index === 0 ? "codex" : "zip");
                        if (typeof next.focus === "function") next.focus();
                    }
                });
            });
            const refreshCodex = v3Node("refreshCodexSkillsBtn");
            if (refreshCodex) refreshCodex.addEventListener("click", () => void loadCodexSkills(true));
            const submitCodex = v3Node("codexImportSubmitBtn");
            if (submitCodex) submitCodex.addEventListener("click", () => void submitCodexImport());
        };
        const bindListFilters = () => {
            const search = v3Node("skillSearchInput");
            const enabledFilter = v3Node("skillEnabledFilter");
            const prevBtn = v3Node("skillPrevPageBtn");
            const nextBtn = v3Node("skillNextPageBtn");
            if (search) {
                search.addEventListener("input", () => {
                    listQuery.q = search.value || "";
                    listQuery.page = 0;
                    if (searchTimer) clearTimeout(searchTimer);
                    searchTimer = setTimeout(() => { searchTimer = null; void reload(); }, 220);
                });
                search.addEventListener("keydown", (event) => {
                    if (event.key === "Enter") {
                        event.preventDefault();
                        if (searchTimer) { clearTimeout(searchTimer); searchTimer = null; }
                        listQuery.q = search.value || "";
                        listQuery.page = 0;
                        void reload();
                    }
                });
            }
            if (enabledFilter) {
                enabledFilter.addEventListener("change", () => {
                    listQuery.enabled = enabledFilter.value || "";
                    listQuery.page = 0;
                    void reload();
                });
            }
            if (prevBtn) {
                prevBtn.addEventListener("click", () => {
                    if (listQuery.page > 0) { listQuery.page -= 1; void reload(); }
                });
            }
            if (nextBtn) {
                nextBtn.addEventListener("click", () => {
                    listQuery.page += 1; void reload();
                });
            }
        };
        return {mount() { byId("refreshSkillsBtn").addEventListener("click", async () => {
            const id = selectedId;
            const listTicket = await reload();
            if (id && scope.isCurrent(listTicket)) await select(id);
        }); byId("skillUploadForm").addEventListener("submit", upload);
            byId("skillUploadForm").querySelectorAll("input, button").forEach((node) => { node.disabled = !getPermissions().includes("skill:write"); });
            bindListFilters();
            bindV3ImportDialog();
            void loadCapabilities();
            reload(); }, reload, dispose() { if (searchTimer) { clearTimeout(searchTimer); searchTimer = null; } viewStateBySkill.clear(); scope.invalidate(); selectedId = ""; }};
    }
    function preflightStatus(response) {
        return response?.check?.status || "未知";
    }
    return {canPublishTrial, codexStatusLabel, createRequestScope, createSkillPage, diffStateLabel, eligibleTrialAgents, formatBytes, formatCapabilitySummary, loadTrialState, preflightItemStatusLabel, preflightStatus, preflightStatusLabel, runStatusLabel, trialStatusLabel, validateZipFileClient, versionStateLabel};
});
