package com.cmagent.core.domain;

/** 普通聊天按轮选择 Agent 后，由服务端在首发事务固定的执行范围。 */
public enum ConversationExecutionScope {
    /** 使用选定 Agent 的已授权能力；项目会话可同时使用该项目的受管工具。 */
    AGENT,
    /** 由选定 Agent 使用本轮配对客户端授权，项目目录继续保留为会话归属。 */
    PAIRED_DEVICE
}
