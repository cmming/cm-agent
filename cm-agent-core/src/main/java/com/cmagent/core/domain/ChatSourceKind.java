package com.cmagent.core.domain;

/** 会话及运行的持久化归属类型。 */
public enum ChatSourceKind {
    /** 旧版或普通智能体会话。 */
    AGENT,
    /** 服务端本机项目会话。 */
    LOCAL_PROJECT,
    /** 配对设备项目会话。 */
    CLIENT_PROJECT
}
