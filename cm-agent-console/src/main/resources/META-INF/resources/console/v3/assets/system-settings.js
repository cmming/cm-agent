(function (globalScope) {
    "use strict";

    const DURATION_UNIT_LABELS = Object.freeze({
        DURATION_MILLIS: "毫秒",
        DURATION_SECONDS: "秒",
        DURATION_MINUTES: "分钟",
        DURATION_HOURS: "小时",
        DURATION_DAYS: "天"
    });

    // 与 Spring Boot DataSize 保持一致，全部采用 1024 进制（1 KB = 1,024 B，1 MB = 1,024 KB）。
    const DATA_SIZE_UNITS = Object.freeze([
        {code: "B", label: "B", factor: 1},
        {code: "KB", label: "KB", factor: 1024},
        {code: "MB", label: "MB", factor: 1024 * 1024}
    ]);
    const DATA_SIZE_FACTORS = Object.freeze({
        B: 1,
        KB: 1024,
        MB: 1024 * 1024
    });

    function formatInteger(value) {
        return String(Math.trunc(Number(value))).replace(/\B(?=(\d{3})+(?!\d))/g, ",");
    }

    function allowedDataSizeUnits(item) {
        const maxBytes = item?.maxValue !== null && item?.maxValue !== undefined ? Number(item.maxValue) : null;
        return DATA_SIZE_UNITS.filter((unit) => unit.code === "B" || maxBytes === null || maxBytes >= unit.factor);
    }

    function pickPreferredSizeUnit(bytes, item) {
        const allowed = allowedDataSizeUnits(item);
        const allowMb = allowed.some((unit) => unit.code === "MB");
        const allowKb = allowed.some((unit) => unit.code === "KB");
        if (bytes === null || bytes === undefined || bytes === "") {
            return allowKb ? "KB" : "B";
        }
        const num = Number(bytes);
        if (!Number.isSafeInteger(num) || num < 0) {
            return "B";
        }
        if (allowMb && num >= DATA_SIZE_FACTORS.MB && num % DATA_SIZE_FACTORS.MB === 0) {
            return "MB";
        }
        if (allowKb && num >= DATA_SIZE_FACTORS.KB && num % DATA_SIZE_FACTORS.KB === 0) {
            return "KB";
        }
        return "B";
    }

    function formatDataSize(bytes) {
        if (bytes === null || bytes === undefined || bytes === "") {
            return "—";
        }
        const num = Number(bytes);
        if (!Number.isSafeInteger(num) || num < 0) {
            return `${bytes} 字节`;
        }
        if (num >= DATA_SIZE_FACTORS.MB && num % DATA_SIZE_FACTORS.MB === 0) {
            return `${formatInteger(num / DATA_SIZE_FACTORS.MB)} MB (${formatInteger(num)} 字节)`;
        }
        if (num >= DATA_SIZE_FACTORS.KB && num % DATA_SIZE_FACTORS.KB === 0) {
            return `${formatInteger(num / DATA_SIZE_FACTORS.KB)} KB (${formatInteger(num)} 字节)`;
        }
        return `${formatInteger(num)} 字节`;
    }

    function formatSizeConversionHint(bytes) {
        const num = Number(bytes);
        if (!Number.isSafeInteger(num) || num < 0) {
            return "1 KB = 1,024 字节，1 MB = 1,024 KB";
        }
        if (num >= DATA_SIZE_FACTORS.MB && num % DATA_SIZE_FACTORS.MB === 0) {
            return `等价：${formatInteger(num / DATA_SIZE_FACTORS.MB)} MB = ${formatInteger(num / DATA_SIZE_FACTORS.KB)} KB = ${formatInteger(num)} 字节`;
        }
        if (num >= DATA_SIZE_FACTORS.KB && num % DATA_SIZE_FACTORS.KB === 0) {
            return `等价：${formatInteger(num / DATA_SIZE_FACTORS.KB)} KB = ${formatInteger(num)} 字节`;
        }
        return `精确值：${formatInteger(num)} 字节（1 KB = 1,024 字节）`;
    }

    function formatInputForUnit(bytes, unitCode) {
        if (bytes === null || bytes === undefined || bytes === "") {
            return "";
        }
        const num = Number(bytes);
        const factor = DATA_SIZE_FACTORS[unitCode] || 1;
        if (!Number.isFinite(num)) {
            return "";
        }
        if (factor === 1) {
            return String(Math.trunc(num));
        }
        return String(num / factor);
    }

    function createNode(doc, tagName, options = {}) {
        const node = doc.createElement(tagName);
        if (options.className) node.className = options.className;
        if (options.text !== undefined) node.textContent = String(options.text);
        if (options.type) node.type = options.type;
        if (options.value !== undefined) node.value = String(options.value);
        return node;
    }

    function normalizeStringList(rawValue) {
        if (Array.isArray(rawValue)) {
            return rawValue.map((entry) => String(entry ?? "").trim()).filter(Boolean);
        }
        if (typeof rawValue !== "string") {
            return [];
        }
        return rawValue
            .split(/[\r\n,]+/)
            .map((entry) => entry.trim())
            .filter(Boolean);
    }

    function formatValue(item, value) {
        if (value === null || value === undefined) {
            return "—";
        }
        const type = item?.valueType;
        if (type === "BOOLEAN") {
            return value ? "已启用 (true)" : "已关闭 (false)";
        }
        if (type === "STRING_LIST") {
            const list = normalizeStringList(value);
            return list.length ? list.join(", ") : "（空列表）";
        }
        if (type === "READONLY_TEXT") {
            return String(value);
        }
        if (type === "DATA_SIZE_BYTES") {
            return formatDataSize(value);
        }
        const unit = item?.unit || DURATION_UNIT_LABELS[type] || "";
        return unit ? `${value} ${unit}` : String(value);
    }

    function valuesEqual(item, left, right) {
        if (item?.valueType === "STRING_LIST") {
            const a = normalizeStringList(left);
            const b = normalizeStringList(right);
            return a.length === b.length && a.every((entry, idx) => entry === b[idx]);
        }
        if (item?.valueType === "BOOLEAN") {
            return Boolean(left) === Boolean(right);
        }
        if (isNumericType(item?.valueType)) {
            return Number(left) === Number(right);
        }
        return left === right;
    }

    function isNumericType(valueType) {
        return valueType === "INTEGER"
            || valueType === "LONG"
            || valueType === "DATA_SIZE_BYTES"
            || valueType === "DURATION_MILLIS"
            || valueType === "DURATION_SECONDS"
            || valueType === "DURATION_MINUTES"
            || valueType === "DURATION_HOURS"
            || valueType === "DURATION_DAYS";
    }

    function parseDraftValue(item, rawInput, options = {}) {
        const type = item?.valueType;
        if (type === "BOOLEAN") {
            return {ok: true, value: Boolean(rawInput)};
        }
        if (type === "STRING_LIST") {
            const list = normalizeStringList(rawInput);
            if (list.length > 128) {
                return {ok: false, error: "列表条目数量不能超过 128 项。"};
            }
            const tooLong = list.find((entry) => entry.length > 255);
            if (tooLong) {
                return {ok: false, error: "单个列表条目长度不能超过 255 个字符。"};
            }
            return {ok: true, value: list};
        }
        if (type === "DATA_SIZE_BYTES") {
            const unitCode = options.unit || "B";
            const factor = DATA_SIZE_FACTORS[unitCode];
            if (!factor) {
                return {ok: false, error: "不支持的大小单位。"};
            }
            const trimmed = String(rawInput ?? "").trim();
            const pattern = factor === 1 ? /^-?\d+$/ : /^-?\d+(?:\.\d+)?$/;
            if (!pattern.test(trimmed)) {
                return {
                    ok: false,
                    error: factor === 1 ? "请输入有效的整数字节值。" : `请输入有效的 ${unitCode} 数值。`
                };
            }
            const numeric = Number(trimmed);
            if (!Number.isFinite(numeric)) {
                return {ok: false, error: "数值超出有效范围。"};
            }
            // factor 为 2 的幂（1 / 1024 / 1048576），合法分数乘以 factor 后可精确落回整数字节。
            const bytes = numeric * factor;
            if (!Number.isInteger(bytes) || !Number.isSafeInteger(bytes)) {
                return {ok: false, error: "换算为字节后必须为安全整数，请调整数值或切换为 B（字节）。"};
            }
            if (item.minValue !== null && item.minValue !== undefined && bytes < Number(item.minValue)) {
                return {ok: false, error: `不能小于最小允许值 ${formatDataSize(item.minValue)}。`};
            }
            if (item.maxValue !== null && item.maxValue !== undefined && bytes > Number(item.maxValue)) {
                return {ok: false, error: `不能大于最大允许值 ${formatDataSize(item.maxValue)}。`};
            }
            return {ok: true, value: bytes};
        }
        if (isNumericType(type)) {
            const trimmed = String(rawInput ?? "").trim();
            if (!/^-?\d+$/.test(trimmed)) {
                return {ok: false, error: "请输入有效的整数值。"};
            }
            const parsed = Number(trimmed);
            if (!Number.isSafeInteger(parsed)) {
                return {ok: false, error: "数值超出安全整数范围。"};
            }
            if (item.minValue !== null && item.minValue !== undefined && parsed < Number(item.minValue)) {
                return {ok: false, error: `不能小于最小允许值 ${item.minValue}${item.unit ? ` ${item.unit}` : ""}。`};
            }
            if (item.maxValue !== null && item.maxValue !== undefined && parsed > Number(item.maxValue)) {
                return {ok: false, error: `不能大于最大允许值 ${item.maxValue}${item.unit ? ` ${item.unit}` : ""}。`};
            }
            return {ok: true, value: parsed};
        }
        return {ok: true, value: rawInput};
    }

    function buildPendingChanges(items, drafts, resets) {
        const updates = {};
        const resetKeys = [];
        const diffs = [];
        const itemList = Array.isArray(items) ? items : [];
        for (const item of itemList) {
            if (!item || item.applyMode !== "HOT" || !item.editable) continue;
            if (resets.has(item.key)) {
                if (item.overridden) {
                    resetKeys.push(item.key);
                    diffs.push({
                        key: item.key,
                        label: item.label,
                        action: "RESET",
                        beforeText: formatValue(item, item.effectiveValue),
                        afterText: `${formatValue(item, item.baselineValue)}（恢复部署默认）`
                    });
                }
                continue;
            }
            if (!drafts.has(item.key)) continue;
            const draftValue = drafts.get(item.key);
            if (valuesEqual(item, draftValue, item.effectiveValue)) continue;
            // 若用户手工改回与部署基线完全一致且当前处于覆盖状态，直接走恢复默认以清理覆盖记录。
            if (item.overridden && valuesEqual(item, draftValue, item.baselineValue)) {
                resetKeys.push(item.key);
                diffs.push({
                    key: item.key,
                    label: item.label,
                    action: "RESET",
                    beforeText: formatValue(item, item.effectiveValue),
                    afterText: `${formatValue(item, item.baselineValue)}（恢复部署默认）`
                });
            } else {
                updates[item.key] = draftValue;
                diffs.push({
                    key: item.key,
                    label: item.label,
                    action: "UPDATE",
                    beforeText: formatValue(item, item.effectiveValue),
                    afterText: formatValue(item, draftValue)
                });
            }
        }
        return {updates, resetKeys, diffs};
    }

    function matchesFilter(item, query, modeFilter) {
        if (!item) return false;
        if (modeFilter === "HOT" && item.applyMode !== "HOT") return false;
        if (modeFilter === "READONLY" && item.applyMode === "HOT") return false;
        if (modeFilter === "OVERRIDDEN" && !item.overridden) return false;
        if (!query) return true;
        const normalized = query.toLowerCase();
        return String(item.key || "").toLowerCase().includes(normalized)
            || String(item.label || "").toLowerCase().includes(normalized)
            || String(item.description || "").toLowerCase().includes(normalized);
    }

    function createPage({api, document: doc, getSessionEpoch, core}) {
        const $ = (id) => doc.getElementById(id);
        let disposed = false;
        let loadRevision = 0;
        let submitting = false;
        let snapshot = null;
        let activeCategory = "runtime";
        let searchQuery = "";
        let modeFilter = "ALL";
        const drafts = new Map();
        const resets = new Set();
        const validationErrors = new Map();
        const selectedUnits = new Map();
        const listeners = [];

        function listen(target, eventName, handler) {
            if (!target || typeof target.addEventListener !== "function") return;
            target.addEventListener(eventName, handler);
            listeners.push([target, eventName, handler]);
        }

        function setFeedback(message = "", tone = "neutral") {
            const node = $("settingsPageFeedback");
            if (!node) return;
            node.textContent = message;
            node.dataset.tone = tone;
            node.hidden = !message;
        }

        function setDialogStatus(message = "", tone = "neutral") {
            const node = $("settingsDialogStatus");
            if (!node) return;
            node.textContent = message;
            node.dataset.tone = tone;
        }

        function isActiveSession(epoch) {
            return !disposed && (!getSessionEpoch || getSessionEpoch() === epoch);
        }

        function currentValueForItem(item) {
            if (resets.has(item.key)) return item.baselineValue;
            if (drafts.has(item.key)) return drafts.get(item.key);
            return item.effectiveValue;
        }

        function isItemDirty(item) {
            if (!item || item.applyMode !== "HOT" || !item.editable) return false;
            if (resets.has(item.key)) return item.overridden;
            if (!drafts.has(item.key)) return false;
            return !valuesEqual(item, drafts.get(item.key), item.effectiveValue);
        }

        function formatTimestamp(value) {
            if (!value) return "尚未在线修改";
            if (core && typeof core.formatDateTime === "function") {
                return core.formatDateTime(value);
            }
            return String(value);
        }

        function updateActionStates() {
            const pending = buildPendingChanges(snapshot?.items, drafts, resets);
            const hasChanges = pending.diffs.length > 0;
            const hasErrors = validationErrors.size > 0;
            const writable = Boolean(snapshot?.writable);

            const saveBtn = $("settingsSaveBtn");
            const discardBtn = $("settingsDiscardBtn");
            const dirtyBar = $("settingsDirtyBar");
            const dirtySummary = $("settingsDirtySummary");
            const dirtyReviewBtn = $("settingsDirtyReviewBtn");
            const dirtyDiscardBtn = $("settingsDirtyDiscardBtn");

            if (saveBtn) {
                saveBtn.hidden = !writable;
                saveBtn.disabled = submitting || !writable || !hasChanges || hasErrors;
            }
            if (discardBtn) {
                discardBtn.hidden = !writable;
                discardBtn.disabled = submitting || !writable || (!hasChanges && !hasErrors && !drafts.size && !resets.size);
            }
            if (dirtyBar) {
                dirtyBar.hidden = !writable || (!hasChanges && !hasErrors);
            }
            if (dirtySummary) {
                const updateCount = Object.keys(pending.updates).length;
                const resetCount = pending.resetKeys.length;
                if (hasErrors) {
                    dirtySummary.textContent = `存在 ${validationErrors.size} 项本地校验未通过，请修正后再保存。`;
                } else {
                    const parts = [];
                    if (updateCount) parts.push(`修改 ${updateCount} 项`);
                    if (resetCount) parts.push(`恢复部署默认 ${resetCount} 项`);
                    dirtySummary.textContent = `待提交变更：${parts.join("，")}（基于当前配置版本 v${snapshot?.version ?? 0}）。`;
                }
            }
            if (dirtyReviewBtn) {
                dirtyReviewBtn.disabled = submitting || !writable || !hasChanges || hasErrors;
            }
            if (dirtyDiscardBtn) {
                dirtyDiscardBtn.disabled = submitting;
            }
        }

        function renderMetaRow() {
            const container = $("settingsMetaRow");
            if (!container || !snapshot) return;
            container.replaceChildren();
            const profiles = Array.isArray(snapshot.activeProfiles) && snapshot.activeProfiles.length
                ? snapshot.activeProfiles.join(", ")
                : "未指定";
            const chips = [
                {
                    text: `Profile：${profiles}${snapshot.strictProfile ? "（严格生产门禁）" : ""}`,
                    tone: snapshot.strictProfile ? "warning" : "neutral"
                },
                {
                    text: `持久化：${snapshot.persistenceMode || "UNKNOWN"}`,
                    tone: snapshot.persistenceMode === "JDBC" ? "success" : "warning"
                },
                {
                    text: `配置版本：v${snapshot.version ?? 0}`,
                    tone: "neutral"
                },
                {
                    text: snapshot.writable ? "权限：可热修改 (settings:write)" : "权限：只读诊断 (settings:read)",
                    tone: snapshot.writable ? "success" : "neutral"
                }
            ];
            for (const chip of chips) {
                const node = createNode(doc, "span", {className: "settings-meta-chip", text: chip.text});
                node.dataset.tone = chip.tone;
                container.append(node);
            }
        }

        function renderSummaryGrid() {
            const container = $("settingsSummaryGrid");
            if (!container || !snapshot) return;
            container.replaceChildren();

            const exec = snapshot.executionMode || {};
            const readiness = snapshot.securityReadiness || {};
            const drainText = !exec.available
                ? "排空计数不可用"
                : exec.drained
                    ? "已排空（可按维护流程切换）"
                    : `未排空（运行 ${exec.nonTerminalRuns} / 试运行 ${exec.nonTerminalTrials} / 检查点 ${exec.checkpoints}）`;

            const cards = [
                {
                    label: "部署基线与持久化",
                    value: snapshot.persistenceMode || "—",
                    sub: snapshot.persistenceSummary || "未提供持久化摘要"
                },
                {
                    label: "在线热生效覆盖",
                    value: `${snapshot.overriddenCount ?? 0} / ${snapshot.hotEditableCount ?? 0}`,
                    sub: `最近修改：${snapshot.updatedBy || "部署基线"} · ${formatTimestamp(snapshot.updatedAt)}`
                },
                {
                    label: "全库执行策略（只读）",
                    value: `${exec.currentMode || "react"}`,
                    sub: drainText
                },
                {
                    label: "安全主密钥与严格审计",
                    value: `${readiness.readyCount ?? 0} / ${readiness.totalCount ?? 0} 密钥就绪`,
                    sub: readiness.strictAuditEnabled ? "严格审计强一致保护已开启" : "审计保护状态未知"
                }
            ];

            for (const card of cards) {
                const article = createNode(doc, "article", {className: "settings-stat-card"});
                article.append(
                    createNode(doc, "span", {className: "settings-stat-label", text: card.label}),
                    createNode(doc, "strong", {className: "settings-stat-value", text: card.value}),
                    createNode(doc, "span", {className: "settings-stat-sub", text: card.sub})
                );
                container.append(article);
            }
        }

        function renderCategoryNav() {
            const nav = $("settingsCategoryNav");
            if (!nav || !snapshot) return;
            nav.replaceChildren();
            const categories = Array.isArray(snapshot.categories) ? snapshot.categories : [];
            const items = Array.isArray(snapshot.items) ? snapshot.items : [];

            for (const category of categories) {
                const categoryItems = items.filter((item) => item.category === category.id);
                const visibleItems = categoryItems.filter((item) => matchesFilter(item, searchQuery, modeFilter));
                const hasDirty = categoryItems.some((item) => isItemDirty(item));
                const hasOverride = categoryItems.some((item) => item.overridden);

                const button = createNode(doc, "button", {
                    className: `settings-category-btn${category.id === activeCategory ? " active" : ""}`,
                    type: "button"
                });
                button.dataset.categoryId = category.id;
                if (category.id === activeCategory) {
                    button.setAttribute("aria-current", "true");
                }
                button.append(createNode(doc, "span", {text: category.name}));

                const badges = createNode(doc, "span", {className: "settings-category-badges"});
                if (hasDirty || hasOverride) {
                    const dot = createNode(doc, "span", {className: "settings-cat-dot"});
                    dot.title = hasDirty ? "包含待保存修改" : "包含已生效覆盖";
                    badges.append(dot);
                }
                badges.append(createNode(doc, "span", {
                    className: "settings-cat-count",
                    text: String(visibleItems.length)
                }));
                button.append(badges);

                button.addEventListener("click", () => {
                    activeCategory = category.id;
                    renderCategoryNav();
                    renderMainPanel();
                });
                nav.append(button);
            }
        }

        function renderExecutionModeCard() {
            const card = $("settingsExecutionModeCard");
            if (!card || !snapshot) return;
            const exec = snapshot.executionMode;
            const showForCategory = activeCategory === "runtime";
            const matchesSearch = !searchQuery
                || "cm-agent.agentscope.execution-mode 执行模式 排空 react harness".includes(searchQuery.toLowerCase());
            const showForMode = modeFilter === "ALL" || modeFilter === "READONLY";
            if (!exec || !showForCategory || !matchesSearch || !showForMode) {
                card.hidden = true;
                return;
            }
            card.hidden = false;
            card.replaceChildren();

            const head = createNode(doc, "div", {className: "settings-drain-head"});
            head.append(createNode(doc, "h3", {text: "全库执行策略排空诊断（cm-agent.agentscope.execution-mode · 只读）"}));
            const statusBadge = createNode(doc, "span", {
                className: "settings-badge",
                text: !exec.available
                    ? "状态不可用"
                    : exec.drained
                        ? "已排空 · 满足切换前置"
                        : "未排空 · 禁止切换"
            });
            statusBadge.dataset.tone = !exec.available ? "locked" : exec.drained ? "hot" : "overridden";
            head.append(statusBadge);

            const metrics = createNode(doc, "div", {className: "settings-drain-metrics"});
            const pairs = [
                ["当前库模式 / 启动配置", `${exec.currentMode || "—"} / ${exec.configuredMode || "—"}`],
                ["非终态运行 (Run)", exec.available ? String(exec.nonTerminalRuns) : "不可用"],
                ["非终态试运行 (TEST)", exec.available ? String(exec.nonTerminalTrials) : "不可用"],
                ["未清理运行检查点", exec.available ? String(exec.checkpoints) : "不可用"]
            ];
            for (const [label, value] of pairs) {
                const box = createNode(doc, "div", {className: "settings-drain-metric"});
                box.append(
                    createNode(doc, "span", {text: label}),
                    createNode(doc, "strong", {text: value})
                );
                metrics.append(box);
            }

            const note = createNode(doc, "p", {
                className: "settings-drain-note",
                text: "切换 react / harness 必须通过停机维护窗口排空全部非终态 Run、TEST 与加密检查点后修改外部部署配置并重启；一期页面严禁在线热切换执行策略。"
            });
            card.append(head, metrics, note);
        }

        function buildItemCard(item) {
            const dirty = isItemDirty(item);
            const readonly = item.applyMode !== "HOT" || !item.editable;
            const card = createNode(doc, "article", {className: "settings-card"});
            card.dataset.settingKey = item.key;
            card.dataset.dirty = String(dirty);
            card.dataset.readonly = String(readonly);

            const info = createNode(doc, "div", {className: "settings-card-info"});
            const titleRow = createNode(doc, "div", {className: "settings-card-title-row"});
            titleRow.append(createNode(doc, "h3", {className: "settings-card-title", text: item.label}));

            if (item.applyMode === "HOT") {
                const hotBadge = createNode(doc, "span", {className: "settings-badge", text: "即时热生效"});
                hotBadge.dataset.tone = "hot";
                titleRow.append(hotBadge);
            } else if (item.applyMode === "READONLY_SECRET") {
                const secretBadge = createNode(doc, "span", {className: "settings-badge", text: "安全红线只读"});
                secretBadge.dataset.tone = "secret";
                titleRow.append(secretBadge);
            } else {
                const deployBadge = createNode(doc, "span", {className: "settings-badge", text: "部署期只读"});
                titleRow.append(deployBadge);
            }

            if (item.lockedByProfile) {
                const lockBadge = createNode(doc, "span", {className: "settings-badge", text: "生产门禁锁定"});
                lockBadge.dataset.tone = "locked";
                titleRow.append(lockBadge);
            }
            if (item.overridden) {
                const overrideBadge = createNode(doc, "span", {className: "settings-badge", text: "已覆盖默认值"});
                overrideBadge.dataset.tone = "overridden";
                titleRow.append(overrideBadge);
            }
            if (dirty) {
                const dirtyBadge = createNode(doc, "span", {
                    className: "settings-badge",
                    text: resets.has(item.key) ? "待恢复默认" : "待保存"
                });
                dirtyBadge.dataset.tone = "dirty";
                titleRow.append(dirtyBadge);
            }

            const keyCode = createNode(doc, "code", {className: "settings-card-key", text: item.key});
            const desc = createNode(doc, "p", {className: "settings-card-desc", text: item.description});
            const meta = createNode(doc, "div", {className: "settings-card-meta"});
            if (item.constraintText) {
                meta.append(createNode(doc, "span", {text: item.constraintText}));
            }
            if (item.overridden && item.updatedBy) {
                meta.append(createNode(doc, "span", {
                    text: `上次覆盖：${item.updatedBy}（${formatTimestamp(item.updatedAt)}）`
                }));
            }
            info.append(titleRow, keyCode, desc, meta);

            const controlCol = createNode(doc, "div", {className: "settings-card-control"});
            if (item.applyMode !== "HOT" || item.valueType === "READONLY_TEXT") {
                controlCol.append(createNode(doc, "p", {
                    className: "settings-readonly-value",
                    text: formatValue(item, item.effectiveValue)
                }));
                if (item.lockReason) {
                    controlCol.append(createNode(doc, "span", {
                        className: "settings-baseline-note",
                        text: item.lockReason
                    }));
                }
            } else {
                const activeValue = currentValueForItem(item);
                const inlineError = createNode(doc, "p", {
                    className: "settings-inline-error",
                    text: validationErrors.get(item.key) || ""
                });
                inlineError.hidden = !validationErrors.has(item.key);

                const applyInputChange = (rawVal, parseOptions = {}) => {
                    resets.delete(item.key);
                    const result = parseDraftValue(item, rawVal, parseOptions);
                    if (!result.ok) {
                        validationErrors.set(item.key, result.error);
                        inlineError.textContent = result.error;
                        inlineError.hidden = false;
                        updateActionStates();
                        return result;
                    }
                    validationErrors.delete(item.key);
                    inlineError.textContent = "";
                    inlineError.hidden = true;
                    if (valuesEqual(item, result.value, item.effectiveValue)) {
                        drafts.delete(item.key);
                    } else {
                        drafts.set(item.key, result.value);
                    }
                    card.dataset.dirty = String(isItemDirty(item));
                    renderCategoryNav();
                    updateActionStates();
                    return result;
                };

                if (item.valueType === "BOOLEAN") {
                    const label = createNode(doc, "label", {className: "settings-switch-row"});
                    const checkbox = createNode(doc, "input", {type: "checkbox"});
                    checkbox.checked = Boolean(activeValue);
                    checkbox.disabled = !item.editable;
                    checkbox.setAttribute("aria-label", item.label);
                    const stateText = createNode(doc, "span", {
                        text: checkbox.checked ? "已启用" : "已关闭"
                    });
                    checkbox.addEventListener("change", () => {
                        stateText.textContent = checkbox.checked ? "已启用" : "已关闭";
                        applyInputChange(checkbox.checked);
                    });
                    label.append(checkbox, stateText);
                    controlCol.append(label);
                } else if (item.valueType === "STRING_LIST") {
                    const textarea = createNode(doc, "textarea", {className: "settings-list-textarea"});
                    textarea.value = normalizeStringList(activeValue).join("\n");
                    textarea.disabled = !item.editable;
                    textarea.placeholder = "每行填写一项（留空表示空列表）";
                    textarea.setAttribute("aria-label", item.label);
                    textarea.addEventListener("input", () => applyInputChange(textarea.value));
                    controlCol.append(textarea);
                } else if (item.valueType === "DATA_SIZE_BYTES") {
                    const allowedUnits = allowedDataSizeUnits(item);
                    let currentUnit = selectedUnits.get(item.key);
                    if (!currentUnit || !allowedUnits.some((unit) => unit.code === currentUnit)) {
                        currentUnit = pickPreferredSizeUnit(activeValue, item);
                        selectedUnits.set(item.key, currentUnit);
                    }
                    const inputRow = createNode(doc, "div", {className: "settings-input-row settings-size-input-row"});
                    inputRow.dataset.disabled = String(!item.editable);
                    const input = createNode(doc, "input", {
                        type: "number",
                        value: formatInputForUnit(activeValue, currentUnit)
                    });
                    input.step = currentUnit === "B" ? "1" : "any";
                    input.min = "0";
                    input.disabled = !item.editable;
                    input.setAttribute("aria-label", item.label);
                    input.setAttribute("data-size-input", item.key);

                    const unitSelect = createNode(doc, "select", {className: "settings-unit-select"});
                    unitSelect.disabled = !item.editable;
                    unitSelect.setAttribute("aria-label", `${item.label} 单位`);
                    unitSelect.setAttribute("data-size-unit", item.key);
                    for (const unit of allowedUnits) {
                        const option = createNode(doc, "option", {value: unit.code, text: unit.label});
                        if (unit.code === currentUnit) {
                            option.selected = true;
                        }
                        unitSelect.append(option);
                    }
                    unitSelect.value = currentUnit;

                    const sizeHint = createNode(doc, "span", {
                        className: "settings-size-hint",
                        text: formatSizeConversionHint(activeValue)
                    });

                    input.addEventListener("input", () => {
                        const result = applyInputChange(input.value, {unit: currentUnit});
                        sizeHint.textContent = result.ok
                            ? formatSizeConversionHint(result.value)
                            : "1 KB = 1,024 字节，1 MB = 1,024 KB";
                    });

                    unitSelect.addEventListener("change", () => {
                        const prevUnit = currentUnit;
                        const nextUnit = unitSelect.value;
                        currentUnit = nextUnit;
                        selectedUnits.set(item.key, nextUnit);
                        input.step = nextUnit === "B" ? "1" : "any";
                        // 若切换前输入为合法值，保值换算为新单位显示且不制造多余 dirty 状态；
                        // 若切换前处于非法/越界态（例如误在 MB 下输入 256 后切回 KB），则直接按新单位重校验。
                        const prevResult = parseDraftValue(item, input.value, {unit: prevUnit});
                        if (prevResult.ok) {
                            input.value = formatInputForUnit(prevResult.value, nextUnit);
                            sizeHint.textContent = formatSizeConversionHint(prevResult.value);
                        } else {
                            const rechecked = applyInputChange(input.value, {unit: nextUnit});
                            sizeHint.textContent = rechecked.ok
                                ? formatSizeConversionHint(rechecked.value)
                                : "1 KB = 1,024 字节，1 MB = 1,024 KB";
                        }
                    });

                    inputRow.append(input, unitSelect);
                    controlCol.append(inputRow, sizeHint);
                } else {
                    const inputRow = createNode(doc, "div", {className: "settings-input-row"});
                    const input = createNode(doc, "input", {type: "number", value: activeValue ?? ""});
                    input.step = "1";
                    if (item.minValue !== null && item.minValue !== undefined) input.min = String(item.minValue);
                    if (item.maxValue !== null && item.maxValue !== undefined) input.max = String(item.maxValue);
                    input.disabled = !item.editable;
                    input.setAttribute("aria-label", item.label);
                    input.addEventListener("input", () => applyInputChange(input.value));
                    inputRow.append(input);
                    const unit = item.unit || DURATION_UNIT_LABELS[item.valueType] || "";
                    if (unit) {
                        inputRow.append(createNode(doc, "span", {className: "settings-unit", text: unit}));
                    }
                    controlCol.append(inputRow);
                }

                controlCol.append(inlineError);

                const footer = createNode(doc, "div", {className: "settings-card-actions"});
                footer.append(createNode(doc, "span", {
                    className: "settings-baseline-note",
                    text: item.lockReason
                        ? item.lockReason
                        : `部署基线：${formatValue(item, item.baselineValue)}`
                }));
                if (item.editable && (item.overridden || dirty)) {
                    const resetBtn = createNode(doc, "button", {
                        className: "button ghost compact",
                        type: "button",
                        text: resets.has(item.key) ? "取消恢复" : "恢复部署默认"
                    });
                    resetBtn.addEventListener("click", () => {
                        validationErrors.delete(item.key);
                        selectedUnits.delete(item.key);
                        if (resets.has(item.key)) {
                            resets.delete(item.key);
                        } else {
                            drafts.delete(item.key);
                            if (item.overridden) {
                                resets.add(item.key);
                            }
                        }
                        renderCategoryNav();
                        renderMainPanel();
                        updateActionStates();
                    });
                    footer.append(resetBtn);
                }
                controlCol.append(footer);
            }

            card.append(info, controlCol);
            return card;
        }

        function renderMainPanel() {
            const head = $("settingsSectionHead");
            const list = $("settingsItemList");
            if (!head || !list || !snapshot) return;

            const categories = Array.isArray(snapshot.categories) ? snapshot.categories : [];
            const category = categories.find((entry) => entry.id === activeCategory) || categories[0];
            if (category) {
                activeCategory = category.id;
            }
            const items = (Array.isArray(snapshot.items) ? snapshot.items : [])
                .filter((item) => item.category === activeCategory && matchesFilter(item, searchQuery, modeFilter));

            head.replaceChildren();
            if (category) {
                const titleBox = createNode(doc, "div");
                titleBox.append(
                    createNode(doc, "h2", {text: category.name}),
                    createNode(doc, "p", {text: category.description})
                );
                head.append(
                    titleBox,
                    createNode(doc, "span", {
                        className: "settings-baseline-note",
                        text: `本组显示 ${items.length} 项`
                    })
                );
            }

            renderExecutionModeCard();

            list.replaceChildren();
            if (!items.length) {
                list.append(createNode(doc, "p", {
                    className: "empty-state",
                    text: "当前筛选条件下该分组没有匹配的配置项，可切换左侧分组或清空筛选。"
                }));
                return;
            }
            for (const item of items) {
                list.append(buildItemCard(item));
            }
        }

        function openConfirmDialog() {
            if (!snapshot?.writable) return;
            const pending = buildPendingChanges(snapshot.items, drafts, resets);
            if (!pending.diffs.length || validationErrors.size > 0) return;

            const dialog = $("settingsConfirmDialog");
            const diffBody = $("settingsDiffBody");
            const reasonInput = $("settingsAuditReason");
            const conflictReloadBtn = $("settingsReloadAfterConflictBtn");
            if (!dialog || !diffBody) return;

            diffBody.replaceChildren();
            for (const diff of pending.diffs) {
                const row = createNode(doc, "tr");
                const keyCell = createNode(doc, "td");
                keyCell.append(
                    createNode(doc, "strong", {text: diff.label}),
                    createNode(doc, "br"),
                    createNode(doc, "code", {text: diff.key})
                );
                row.append(
                    keyCell,
                    createNode(doc, "td", {text: diff.beforeText}),
                    createNode(doc, "td", {text: diff.afterText})
                );
                diffBody.append(row);
            }
            if (reasonInput) reasonInput.value = "";
            if (conflictReloadBtn) conflictReloadBtn.hidden = true;
            setDialogStatus("");

            if (typeof dialog.showModal === "function") {
                dialog.showModal();
            } else {
                dialog.open = true;
            }
            reasonInput?.focus?.();
        }

        function closeConfirmDialog() {
            const dialog = $("settingsConfirmDialog");
            if (!dialog) return;
            if (typeof dialog.close === "function" && dialog.open) {
                dialog.close();
            } else {
                dialog.open = false;
            }
        }

        async function submitPendingChanges(event) {
            if (event) event.preventDefault();
            if (submitting || !snapshot?.writable) return;
            const pending = buildPendingChanges(snapshot.items, drafts, resets);
            if (!pending.diffs.length) {
                closeConfirmDialog();
                return;
            }
            const reason = ($("settingsAuditReason")?.value || "").trim();
            if (!reason) {
                setDialogStatus("请填写明确的变更原因（将记入严格审计日志）。", "error");
                $("settingsAuditReason")?.focus?.();
                return;
            }
            if (reason.length > 300) {
                setDialogStatus("变更原因不能超过 300 个字符。", "error");
                return;
            }

            const submitBtn = $("settingsDialogSubmitBtn");
            const conflictReloadBtn = $("settingsReloadAfterConflictBtn");
            const epoch = getSessionEpoch ? getSessionEpoch() : 0;
            submitting = true;
            if (submitBtn) {
                submitBtn.disabled = true;
                submitBtn.textContent = "正在提交并写入审计…";
            }
            if (conflictReloadBtn) conflictReloadBtn.hidden = true;
            setDialogStatus("正在校验并写入持久化配置与审计记录…", "neutral");
            updateActionStates();

            try {
                const updated = await api.request("/api/system-settings", {
                    method: "PUT",
                    body: JSON.stringify({
                        expectedVersion: snapshot.version,
                        reason,
                        updates: pending.updates,
                        resetKeys: pending.resetKeys
                    })
                });
                if (!isActiveSession(epoch)) return;
                snapshot = updated;
                drafts.clear();
                resets.clear();
                validationErrors.clear();
                selectedUnits.clear();
                closeConfirmDialog();
                renderAll();
                setFeedback(`系统配置已保存并即时热生效（最新版本号 v${updated.version}，已记录严格审计）。`, "success");
            } catch (error) {
                if (!isActiveSession(epoch)) return;
                const isConflict = error?.status === 409 || error?.code === "SYSTEM_SETTINGS_CONFLICT";
                if (isConflict && conflictReloadBtn) {
                    conflictReloadBtn.hidden = false;
                }
                setDialogStatus(
                    isConflict
                        ? `${error.message}。请点击“重新加载最新配置”核对变更后再提交。`
                        : error.message || "保存系统配置失败，请核对输入后重试。",
                    "error"
                );
            } finally {
                submitting = false;
                if (submitBtn) {
                    submitBtn.disabled = false;
                    submitBtn.textContent = "确认写入并记录审计";
                }
                updateActionStates();
            }
        }

        function discardPendingChanges() {
            drafts.clear();
            resets.clear();
            validationErrors.clear();
            selectedUnits.clear();
            renderCategoryNav();
            renderMainPanel();
            updateActionStates();
            setFeedback("已放弃尚未保存的本地改动。", "neutral");
        }

        function renderAll() {
            const body = $("settingsWorkspaceBody");
            const toolbar = $("settingsToolbar");
            const summary = $("settingsSummaryGrid");
            if (body) body.hidden = false;
            if (toolbar) toolbar.hidden = false;
            if (summary) summary.hidden = false;
            renderMetaRow();
            renderSummaryGrid();
            renderCategoryNav();
            renderMainPanel();
            updateActionStates();
        }

        async function load() {
            const revision = ++loadRevision;
            const epoch = getSessionEpoch ? getSessionEpoch() : 0;
            const refreshBtn = $("settingsRefreshBtn");
            if (refreshBtn) refreshBtn.disabled = true;
            setFeedback("正在加载系统配置与脱敏运行诊断…", "neutral");
            try {
                const view = await api.request("/api/system-settings");
                if (!isActiveSession(epoch) || revision !== loadRevision) return;
                snapshot = view;
                drafts.clear();
                resets.clear();
                validationErrors.clear();
                selectedUnits.clear();
                renderAll();
                if (!view.writable) {
                    setFeedback("当前账号仅拥有 settings:read 权限，页面已降级为只读诊断模式；如需修改白名单热生效项请联系平台管理员授予 settings:write。", "warning");
                } else if (view.strictProfile) {
                    setFeedback("当前处于严格生产 Profile 门禁：明文 HTTP 等高风险降级项已锁定关闭，其余白名单项支持在线热修改并写入严格审计。", "neutral");
                } else {
                    setFeedback("");
                }
            } catch (error) {
                if (!isActiveSession(epoch) || revision !== loadRevision) return;
                const isForbidden = error?.status === 403;
                if (isForbidden) {
                    if ($("settingsWorkspaceBody")) $("settingsWorkspaceBody").hidden = true;
                    if ($("settingsToolbar")) $("settingsToolbar").hidden = true;
                    if ($("settingsSummaryGrid")) $("settingsSummaryGrid").hidden = true;
                    if ($("settingsDirtyBar")) $("settingsDirtyBar").hidden = true;
                    if ($("settingsSaveBtn")) $("settingsSaveBtn").hidden = true;
                    if ($("settingsDiscardBtn")) $("settingsDiscardBtn").hidden = true;
                }
                setFeedback(error?.message || "加载系统配置失败，请稍后重试。", "error");
            } finally {
                if (refreshBtn && !disposed) refreshBtn.disabled = false;
            }
        }

        function mount() {
            listen($("settingsRefreshBtn"), "click", () => { void load(); });
            listen($("settingsDiscardBtn"), "click", discardPendingChanges);
            listen($("settingsDirtyDiscardBtn"), "click", discardPendingChanges);
            listen($("settingsSaveBtn"), "click", openConfirmDialog);
            listen($("settingsDirtyReviewBtn"), "click", openConfirmDialog);
            listen($("settingsSearchInput"), "input", (event) => {
                searchQuery = (event.target?.value || "").trim();
                renderCategoryNav();
                renderMainPanel();
            });
            const modeGroup = $("settingsModeFilter");
            if (modeGroup) {
                modeGroup.querySelectorAll("[data-mode-filter]").forEach((button) => {
                    listen(button, "click", () => {
                        modeFilter = button.dataset.modeFilter || "ALL";
                        modeGroup.querySelectorAll("[data-mode-filter]").forEach((btn) => {
                            btn.setAttribute("aria-pressed", String(btn === button));
                        });
                        renderCategoryNav();
                        renderMainPanel();
                    });
                });
            }
            listen($("settingsConfirmForm"), "submit", submitPendingChanges);
            listen($("settingsDialogCancelBtn"), "click", closeConfirmDialog);
            listen($("settingsReloadAfterConflictBtn"), "click", () => {
                closeConfirmDialog();
                void load();
            });
            return load();
        }

        function dispose() {
            disposed = true;
            closeConfirmDialog();
            for (const [target, eventName, handler] of listeners) {
                if (typeof target.removeEventListener === "function") {
                    target.removeEventListener(eventName, handler);
                }
            }
            listeners.length = 0;
        }

        return {mount, dispose, load};
    }

    const exported = Object.freeze({
        createPage,
        parseDraftValue,
        valuesEqual,
        buildPendingChanges,
        matchesFilter,
        formatValue,
        formatDataSize,
        pickPreferredSizeUnit,
        allowedDataSizeUnits,
        normalizeStringList
    });

    if (typeof module === "object" && module.exports) {
        module.exports = exported;
    }
    if (globalScope) {
        globalScope.CmAgentV3SystemSettings = exported;
    }
})(typeof window !== "undefined" ? window : globalThis);
