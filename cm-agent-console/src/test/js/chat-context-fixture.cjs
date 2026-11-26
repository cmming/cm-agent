// 独立测试从 app.js 选取真实控制器函数，路由与会话身份使用同一段生产实现。
exports.chatContextSource = app => app.slice(
    app.indexOf("function unifiedChat()"), app.indexOf("async function initializeUnifiedNavigation("));
