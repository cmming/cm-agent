(function (root, factory) {
    const files = factory();
    if (typeof module === "object" && module.exports) module.exports = files;
    else root.CmAgentV3ProjectFiles = files;
})(typeof globalThis === "object" ? globalThis : this, function () {
    "use strict";

    const limit = 100, maxBytes = 65536;
    const resourceNames = {LIST: "files", READ: "text", SEARCH: "search"};
    const terminalTaskStates = new Set(["FAILED", "UNKNOWN", "CANCELLED"]);

    class PreviewIssue extends Error {
        constructor(message, code) {
            super(message);
            this.code = code;
        }
    }

    function failureText(error, operation) {
        const http = {
            400: "文件或目录参数已失效，请刷新后重新选择。",
            403: "没有权限完成此文件操作。",
            404: "项目、目录或文件已不可用，请刷新后核对。",
            409: "当前项目或设备状态已变化，请重新核对。",
            422: "文件受限、格式不受支持或超出读取限制。",
            429: "读取请求过多，请稍后再试。",
            503: "项目文件服务或配对设备暂不可用。",
            504: "读取超时，请核对项目或配对设备状态。"
        };
        // 只展示受控文案和结构化编号，网络异常的原始文本可能包含 URL 或路径。
        const message = error instanceof PreviewIssue ? error.message : http[error?.status] || `${operation}失败，请重新读取。`;
        const details = [
            /^[A-Z][A-Z0-9_]{2,79}$/.test(error?.code || "") ? `错误码：${error.code}` : "",
            /^[a-zA-Z0-9-]{1,80}$/.test(error?.errorId || "") ? `错误编号：${error.errorId}`
                : /^[a-zA-Z0-9-]{1,80}$/.test(error?.requestId || "") ? `请求编号：${error.requestId}` : ""
        ].filter(Boolean);
        return details.length ? `${message}（${details.join("，")}）` : message;
    }

    /**
     * 同源客户端携带现有会话凭据和来源标头，权限由原项目接口校验。
     * 配对设备仅发起固定的只读查询。查询提交后轮询原编号，取消视图时不重放已提交的查询。
     */
    function createReader({project, request, headers, client, host = globalThis}) {
        const prefix = project.source === "client" ? "/api/client-projects" : "/api/projects";
        const endpoint = `${prefix}/${encodeURIComponent(project.id)}`;

        async function query(kind, parameters, {signal, isCurrent}) {
            const send = (url, options = {}) => request(url, {...options, headers, signal});
            if (project.source === "local") {
                return send(`${endpoint}/${resourceNames[kind]}?${new URLSearchParams(parameters)}`);
            }
            const requestId = client.createRequestId(host.crypto);
            const task = await send(`${endpoint}/queries`, {method: "POST", body: JSON.stringify({
                requestId, kind, path: "", cursor: "", limit, offset: 0, maxBytes, query: "", content: false, ...parameters
            })});
            if (task?.requestId !== requestId) throw new PreviewIssue("设备查询未返回原请求编号，请核对后重试。", "FILE_PREVIEW_TASK_MISMATCH");
            // 复用设备端原轮询预算和终态，失败时只传递可显示的状态与关联编号。
            const result = await client.waitForTask({
                task, host, valid: isCurrent,
                statusPath: id => `${prefix}/queries/${encodeURIComponent(id)}`,
                request: async url => {
                    const value = await send(url);
                    if (value?.requestId === requestId && terminalTaskStates.has(value.state)) {
                        const issue = new PreviewIssue("配对设备未完成本次读取，请核对设备状态。",
                            value.errorCode || `CLIENT_PROJECT_QUERY_${value.state}`);
                        issue.errorId = value.errorId;
                        issue.requestId = requestId;
                        throw issue;
                    }
                    return value;
                }
            });
            return result.output;
        }

        return {
            list(path, cursor, scope) {
                return query("LIST", {path, limit, ...(cursor ? {cursor} : {})}, scope);
            },
            search(queryText, scope) {
                return query("SEARCH", {query: queryText, content: false}, scope);
            },
            read(path, offset, scope) {
                return query("READ", {path, offset, maxBytes}, scope);
            }
        };
    }

    function checkedItems(response, search) {
        const items = search ? response?.matches : response?.items;
        if (!Array.isArray(items) || items.some(item => !item || ((search || item.readable || item.kind === "DIRECTORY")
                && (typeof item.path !== "string" || !item.path)))) {
            throw new PreviewIssue("文件列表响应不完整，请刷新当前目录。", "FILE_PREVIEW_INVALID_LIST");
        }
        return search ? items.map(item => ({path: item.path, name: item.path, kind: "FILE", readable: true})) : items;
    }

    function checkedChunk(chunk, path, offset, previous) {
        if (chunk?.path !== path || typeof chunk.content !== "string" || chunk.offset !== offset
                || !Number.isSafeInteger(chunk.nextOffset) || !Number.isSafeInteger(chunk.totalBytes)
                || chunk.nextOffset < offset || chunk.nextOffset > chunk.totalBytes
                || (chunk.hasMore && chunk.nextOffset === offset) || !/^[0-9a-f]{64}$/.test(chunk.sha256 || "")) {
            throw new PreviewIssue("文件预览响应不完整，请从头读取。", "FILE_PREVIEW_INVALID_TEXT");
        }
        if (offset > 0 && previous?.sha256 !== chunk.sha256) {
            throw new PreviewIssue("文件内容已经变化，请重新读取。", "FILE_PREVIEW_VERSION_CHANGED");
        }
        return chunk;
    }

    const markup = `<section class="v3-file-browser" aria-label="项目文件预览管理" hidden>
        <div class="v3-file-toolbar">
            <div><h3>项目文件</h3><span data-file-project></span></div>
            <div data-file-management></div>
        </div>
        <div class="v3-file-grid">
            <section class="v3-file-index" aria-label="文件列表">
                <form class="v3-file-filter">
                    <label class="sr-only" for="v3ProjectFileFilter">筛选项目文件</label>
                    <input id="v3ProjectFileFilter" type="search" maxlength="256" placeholder="筛选文件…" autocomplete="off">
                    <button class="button ghost compact" type="submit">搜索项目</button>
                </form>
                <div class="v3-file-path">
                    <span data-file-directory tabindex="-1"></span>
                    <button class="button ghost compact" type="button" data-file-action="up">上级</button>
                    <button class="button ghost compact" type="button" data-file-action="refresh-list">刷新</button>
                </div>
                <p class="field-help v3-file-status" data-file-list-status role="status"></p>
                <div class="v3-file-items" data-file-items></div>
                <button type="button" class="button ghost compact" data-file-action="more-list" hidden>加载更多</button>
            </section>
            <section class="v3-file-document" aria-label="文件内容">
                <div class="v3-file-document-head">
                    <h3 data-file-title tabindex="-1">文件预览</h3>
                    <button class="button ghost compact" type="button" data-file-action="refresh-text" hidden>重新读取</button>
                </div>
                <p class="field-help v3-file-status" data-file-text-status role="status">选择一个可读文本文件。</p>
                <div class="v3-file-code" data-file-code tabindex="0" aria-label="文本预览" hidden></div>
                <button type="button" class="button ghost compact v3-file-next" data-file-action="more-text" hidden>读取下一片段</button>
            </section>
        </div>
    </section>`;

    function createPanel({document, host, container, managementLink}) {
        container.insertAdjacentHTML("beforeend", markup);
        const panel = container.lastElementChild;
        const $ = selector => panel.querySelector(selector);
        const button = action => $("[data-file-action='" + action + "']");
        const list = $("[data-file-items]"), code = $("[data-file-code]"), filter = $("#v3ProjectFileFilter");
        const projectName = $("[data-file-project]"), directoryLabel = $("[data-file-directory]");
        const title = $("[data-file-title]"), managementTarget = $("[data-file-management]");
        let selected = null, access = null, reader = null, visible = false, initialRead = false;
        let controller = null, busy = "", directory = "", cursor = "", rows = [], search = "";
        let path = "", chunk = null, listError = "", textError = "", partial = false;

        function status(selector, text, error) {
            const target = $(selector);
            if (target.textContent !== text) target.textContent = text;
            target.dataset.tone = error ? "error" : "neutral";
        }

        function cancel() {
            controller?.abort();
            controller = null;
            busy = "";
        }

        function reset() {
            cancel();
            initialRead = partial = false;
            directory = cursor = search = path = listError = textError = filter.value = "";
            rows = [];
            chunk = null;
            code.replaceChildren();
            list.replaceChildren();
            title.textContent = "文件预览";
        }

        function updateControls() {
            const listBusy = busy === "list", textBusy = busy === "text";
            const returnLabel = search ? "返回目录" : "上级";
            const up = button("up");
            if (up.textContent !== returnLabel) up.textContent = returnLabel;
            up.disabled = listBusy || (!search && !directory);
            button("refresh-list").disabled = listBusy;
            button("more-list").hidden = !cursor || Boolean(search);
            button("more-list").disabled = listBusy;
            button("refresh-text").hidden = !path;
            button("refresh-text").disabled = textBusy;
            button("more-text").hidden = !chunk?.hasMore || Boolean(textError);
            button("more-text").disabled = textBusy;
            status("[data-file-list-status]", listError || (listBusy ? "正在读取项目文件…"
                : partial ? "结果达到读取上限，请缩小范围。" : ""), Boolean(listError));
            status("[data-file-text-status]", textError || (textBusy ? "正在读取脱敏文本…"
                : chunk ? `${chunk.redacted ? "内容已脱敏 · " : ""}${chunk.hasMore || chunk.offset ? "片段 " : ""}${chunk.offset}–${chunk.nextOffset} / ${chunk.totalBytes} 字节`
                : "选择一个可读文本文件。"), Boolean(textError));
        }

        function renderList() {
            const keyword = filter.value.trim().toLocaleLowerCase();
            const shown = rows.filter(item => !keyword || String(item.name || item.path).toLocaleLowerCase().includes(keyword));
            const focused = list.contains(document.activeElement) ? document.activeElement.dataset.previewPath : null;
            directoryLabel.textContent = search ? `搜索结果 · ${shown.length}` : directory || "项目根目录";
            directoryLabel.title = search || directory;
            list.replaceChildren();
            if (!shown.length && busy !== "list" && !listError) list.textContent = keyword || search ? "没有匹配的文件。" : "目录中没有可展示的条目。";
            for (const item of shown) {
                const directoryItem = item.kind === "DIRECTORY";
                const entry = document.createElement("button");
                entry.type = "button";
                entry.className = "v3-file-row";
                entry.disabled = !directoryItem && (item.kind !== "FILE" || item.readable !== true);
                entry.dataset.previewPath = item.path || "";
                entry.dataset.previewKind = directoryItem ? "directory" : "text";
                if (item.path === path) entry.setAttribute("aria-current", "true");
                const tag = document.createElement("span"), name = document.createElement("span");
                tag.className = "v3-file-kind";
                tag.textContent = directoryItem ? "目录" : entry.disabled ? "受限" : "文件";
                name.className = "v3-file-name";
                name.textContent = item.name || item.path || "受限条目";
                entry.title = item.path || name.textContent;
                entry.append(tag, name);
                list.append(entry);
                if (focused === item.path) entry.focus();
            }
        }

        function renderChunk() {
            // 服务端片段按字节寻址。续读只展示一个片段，行号属于当前片段。
            code.replaceChildren();
            code.hidden = !chunk;
            if (!chunk) return;
            const numbered = document.createElement("pre"), content = document.createElement("pre");
            const value = chunk.content.replace(/\r\n|\r/g, "\n");
            numbered.className = "v3-file-line-numbers";
            numbered.setAttribute("aria-hidden", "true");
            numbered.textContent = value.split("\n").map((_, index) => String(index + 1)).join("\n");
            content.className = "v3-file-content";
            content.textContent = !value || value.endsWith("\n") ? value + " " : value;
            code.append(numbered, content);
            code.scrollTop = code.scrollLeft = 0;
        }

        async function run(kind, action, apply) {
            if (!reader || !access?.valid()) return;
            cancel();
            const active = new host.AbortController();
            const session = access;
            controller = active;
            busy = kind;
            renderList();
            const isCurrent = () => controller === active && !active.signal.aborted && session.valid();
            updateControls();
            try {
                const result = await action(reader, {signal: active.signal, isCurrent});
                if (isCurrent()) apply(result);
            } catch (error) {
                if (!isCurrent()) return;
                if (kind === "list") listError = failureText(error, "文件列表读取");
                else textError = failureText(error, "文件预览");
            } finally {
                if (isCurrent()) {
                    controller = null;
                    busy = "";
                    renderList();
                    updateControls();
                }
            }
        }

        function loadList(target, append = false) {
            const next = append ? cursor : "";
            if (!append) {
                directory = target;
                cursor = search = path = textError = "";
                rows = [];
                chunk = null;
                partial = false;
                title.textContent = "文件预览";
                renderChunk();
            }
            listError = "";
            return run("list", (source, scope) => source.list(target, next, scope), result => {
                const items = checkedItems(result, false);
                rows = append ? [...rows, ...items] : items;
                cursor = typeof result.nextCursor === "string" ? result.nextCursor : "";
                partial = result.partial === true;
            });
        }

        function findFiles(query) {
            search = query;
            cursor = listError = "";
            rows = [];
            partial = false;
            return run("list", (source, scope) => source.search(query, scope), result => {
                rows = checkedItems(result, true);
                partial = result.partial === true;
            });
        }

        function openText(file, offset = 0) {
            const previous = chunk;
            path = file;
            title.textContent = file;
            title.title = file;
            textError = "";
            chunk = null;
            renderChunk();
            return run("text", (source, scope) => source.read(file, offset, scope), result => {
                chunk = checkedChunk(result, file, offset, previous);
                renderChunk();
            });
        }

        panel.addEventListener("input", event => {
            if (event.target !== filter) return;
            // 筛选只处理当前结果，提交表单才会发起有界项目搜索。
            renderList();
        });

        panel.addEventListener("submit", event => {
            if (!event.target.matches(".v3-file-filter")) return;
            event.preventDefault();
            const query = filter.value.trim();
            if (query) findFiles(query);
            else loadList(directory);
        });

        panel.addEventListener("click", event => {
            const target = event.target.closest("button");
            if (!target || !reader) return;
            if (target.dataset.previewKind === "directory") {
                filter.value = "";
                directoryLabel.focus();
                loadList(target.dataset.previewPath);
            } else if (target.dataset.previewKind === "text") {
                openText(target.dataset.previewPath);
                title.focus({preventScroll: panel.clientWidth > 400});
            } else if (target === button("up")) {
                filter.value = "";
                loadList(search ? directory : directory.split("/").slice(0, -1).join("/"));
            } else if (target === button("refresh-list")) {
                if (search) findFiles(search);
                else loadList(directory);
            } else if (target === button("more-list") && cursor) {
                loadList(directory, true);
            } else if (target === button("refresh-text") && path) {
                openText(path);
            } else if (target === button("more-text") && chunk?.hasMore) {
                openText(path, chunk.nextOffset);
            }
        });

        function startWhenVisible() {
            if (!visible || !reader || initialRead) return;
            initialRead = true;
            loadList("");
        }

        return {
            setProject(project, nextAccess) {
                const active = project?.state === "ACTIVE" && ["local", "client"].includes(project.source) && project.id;
                const candidate = active ? project : null;
                if (selected?.id === candidate?.id && selected?.source === candidate?.source) return;
                reset();
                selected = candidate;
                access = nextAccess;
                reader = candidate ? createReader({...access, project: candidate, host, client: host.CmAgentClientProjects}) : null;
                panel.hidden = !reader;
                if (managementLink) (reader ? managementTarget : container).append(managementLink);
                projectName.textContent = candidate?.name || candidate?.displayName || "";
                if (reader) {
                    renderList();
                    updateControls();
                }
                startWhenVisible();
            },
            setVisible(value) { visible = value; startWhenVisible(); },
            dispose() { reset(); selected = access = reader = null; panel.remove(); }
        };
    }

    return {createReader, createPanel, failureText, checkedChunk};
});
