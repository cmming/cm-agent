(function (root) {
    "use strict";

    let controller = null;
    let mountedSidebar = null;
    let navigationOpen = false;
    let contextOpen = false;
    let desktopContextPreference = null;
    let collapsed = false;
    let returnFocus = null;

    const byId = id => document.getElementById(id);
    const isV3 = () => document.body.dataset.consoleVersion === "v3";
    const isMobile = () => root.matchMedia("(max-width: 760px)").matches;
    const isWide = () => root.matchMedia("(min-width: 1280px)").matches;
    const isContextOverlay = () => root.matchMedia("(max-width: 1050px)").matches;

    function visibleFocusables(region) {
        return Array.from(region?.querySelectorAll("a[href],button,input,select,textarea,summary,[tabindex]") || [])
            .filter(node => !node.disabled && node.tabIndex !== -1 && node.getClientRects().length > 0);
    }

    function syncAccessibility() {
        const sidebar = byId("v3Sidebar");
        const workspace = document.querySelector(".workspace");
        const panel = byId("v3ContextPanel");
        const navModal = navigationOpen && isMobile();
        const contextModal = contextOpen && isContextOverlay();
        if (workspace) workspace.inert = navModal || contextModal;
        if (sidebar) {
            // 抽屉移出屏幕仍存在于 DOM；关闭时必须同时移出键盘与辅助技术的访问范围。
            const sidebarHidden = isMobile() && !navigationOpen;
            sidebar.inert = contextModal || sidebarHidden;
            if (sidebarHidden) sidebar.setAttribute("aria-hidden", "true");
            else sidebar.removeAttribute("aria-hidden");
            if (navModal) { sidebar.setAttribute("role", "dialog"); sidebar.setAttribute("aria-modal", "true"); }
            else { sidebar.removeAttribute("role"); sidebar.removeAttribute("aria-modal"); }
        }
        if (panel) {
            if (contextModal) { panel.setAttribute("role", "dialog"); panel.setAttribute("aria-modal", "true"); }
            else { panel.removeAttribute("role"); panel.removeAttribute("aria-modal"); }
        }
        const scrim = byId("v3ContextScrim");
        if (scrim) scrim.hidden = !contextModal;
    }

    function openNavigation() {
        if (!isV3() || !byId("v3Sidebar")) return;
        if (!isMobile()) {
            collapsed = false;
            document.body.classList.remove("v3-sidebar-collapsed");
            return;
        }
        closeContext(false);
        navigationOpen = true;
        document.body.classList.add("v3-nav-open");
        byId("v3NavToggle")?.setAttribute("aria-expanded", "true");
        if (byId("v3NavScrim")) byId("v3NavScrim").hidden = false;
        syncAccessibility();
        byId("v3SidebarClose")?.focus();
    }

    function closeNavigation(restore = true) {
        const wasOpen = navigationOpen;
        navigationOpen = false;
        document.body.classList.remove("v3-nav-open");
        byId("v3NavToggle")?.setAttribute("aria-expanded", "false");
        if (byId("v3NavScrim")) byId("v3NavScrim").hidden = true;
        syncAccessibility();
        if (restore && wasOpen) byId("v3NavToggle")?.focus();
    }

    function focusContext() {
        const panel = byId("v3ContextPanel");
        (panel?.querySelector('[role="tab"][aria-selected="true"]') || byId("v3ContextClose"))?.focus();
    }

    function openContext({focus = true} = {}) {
        const panel = byId("v3ContextPanel");
        if (!isV3() || !panel) return;
        closeNavigation(false);
        if (!contextOpen) returnFocus = focus ? document.activeElement : null;
        contextOpen = true;
        panel.hidden = false;
        document.body.classList.add("v3-context-open");
        byId("v3ContextToggle")?.setAttribute("aria-expanded", "true");
        syncAccessibility();
        if (focus && isContextOverlay() && !panel.contains(document.activeElement)) focusContext();
    }

    function closeContext(restore = true) {
        const wasOpen = contextOpen;
        contextOpen = false;
        if (byId("v3ContextPanel")) byId("v3ContextPanel").hidden = true;
        document.body.classList.remove("v3-context-open");
        byId("v3ContextToggle")?.setAttribute("aria-expanded", "false");
        syncAccessibility();
        if (restore && wasOpen) {
            const target = returnFocus?.isConnected && returnFocus !== document.body && returnFocus.getClientRects().length
                ? returnFocus : byId("v3ContextToggle");
            target?.focus();
        }
        returnFocus = null;
    }

    function dismissContext() {
        if (contextOpen && !isContextOverlay()) desktopContextPreference = false;
        closeContext();
    }

    function onKeydown(event) {
        // 原生对话框优先处理 Escape 与 Tab，避免底层侧栏或上下文抢占焦点。
        if (event.defaultPrevented || document.querySelector("dialog[open]")) return;
        if (event.key === "Escape") {
            const account = byId("v3AccountMenu");
            if (account?.open) {
                account.open = false;
                account.querySelector("summary")?.focus();
            } else if (contextOpen) dismissContext();
            else if (navigationOpen) closeNavigation();
            return;
        }
        const focusRegion = contextOpen && isContextOverlay() ? byId("v3ContextPanel")
            : navigationOpen && isMobile() ? byId("v3Sidebar") : null;
        if (event.key !== "Tab" || !focusRegion) return;
        const focusables = visibleFocusables(focusRegion);
        const first = focusables[0];
        const last = focusables[focusables.length - 1];
        if (!first) return;
        if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
        else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
    }

    function dispose() {
        // 多页面导航只替换 body，脚本实例会保留；每次离开页面必须释放原节点的监听和布局移动。
        root.CmAgentV3Chat?.dispose();
        controller?.abort();
        controller = null;
        closeContext(false);
        closeNavigation(false);
        mountedSidebar = null;
        returnFocus = null;
    }

    function mount() {
        if (!isV3()) return;
        const sidebar = byId("v3Sidebar");
        if (!sidebar) return;
        if (mountedSidebar === sidebar && controller) return;
        dispose();
        mountedSidebar = sidebar;
        controller = new AbortController();
        const options = {signal: controller.signal};
        document.body.classList.toggle("v3-sidebar-collapsed", collapsed);

        if (byId("v3ContextPanel") && !byId("v3ContextScrim")) {
            const scrim = document.createElement("button");
            scrim.id = "v3ContextScrim";
            scrim.type = "button";
            scrim.className = "v3-context-scrim";
            scrim.setAttribute("aria-label", "关闭工作台");
            scrim.tabIndex = -1;
            scrim.hidden = true;
            document.body.append(scrim);
        }
        const bind = (id, action) => byId(id)?.addEventListener("click", action, options);
        bind("v3NavToggle", () => navigationOpen ? closeNavigation() : openNavigation());
        bind("v3SidebarClose", () => {
            if (isMobile()) closeNavigation();
            else { collapsed = true; document.body.classList.add("v3-sidebar-collapsed"); byId("v3NavToggle")?.focus(); }
        });
        bind("v3NavScrim", () => closeNavigation());
        bind("v3ContextToggle", () => {
            if (contextOpen) dismissContext();
            else {
                if (!isContextOverlay()) desktopContextPreference = true;
                openContext();
            }
        });
        bind("v3ContextClose", dismissContext);
        bind("v3ContextScrim", dismissContext);
        sidebar.addEventListener("click", event => {
            if (event.target.closest("a.nav-item")) closeNavigation(false);
        }, options);
        document.addEventListener("keydown", onKeydown, options);
        document.addEventListener("click", event => {
            const account = byId("v3AccountMenu");
            if (account?.open && !account.contains(event.target)) account.open = false;
        }, options);
        root.addEventListener("resize", () => {
            if (!isMobile() && navigationOpen) closeNavigation(false);
            const panel = byId("v3ContextPanel");
            const needsFocus = contextOpen && isContextOverlay() && !panel?.contains(document.activeElement);
            if (needsFocus) returnFocus = document.activeElement;
            syncAccessibility();
            if (needsFocus) focusContext();
        }, options);
        const contextToggle = byId("v3ContextToggle");
        if (contextToggle) contextToggle.hidden = document.body.dataset.page !== "chatPage";
        root.CmAgentV3Chat?.mount();
        if (document.body.dataset.page === "chatPage" && (desktopContextPreference ?? isWide()) && !isContextOverlay()) {
            openContext({focus: false});
        }
        syncAccessibility();
    }

    root.CmAgentV3 = Object.freeze({mount, dispose, openNavigation, closeNavigation, openContext, closeContext});
})(window);
