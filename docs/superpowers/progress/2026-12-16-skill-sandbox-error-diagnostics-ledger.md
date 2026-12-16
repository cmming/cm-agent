# 技能沙箱失败诊断修复账本

2026-12-16 · `skill-sandbox-error-diagnostics` · R0 · `mode=default` · T0–T2 · `scale=compact`

## 基线与提交状态

- **基线提交**：`f48594a`。保留已有 Codex 技能导入、控制台和其他文档改动，索引和发布说明仅追加本次条目。
- **交付提交状态**：随本次变更提交，实际提交编号以本账本的 Git 历史为准。

## 任务状态

| 编号 | 状态 | 依据或继续条件 |
| --- | --- | --- |
| T0 | 完成 | Rocky 的真实 Docker 复现脚本退出后丢失输入校验提示 |
| T1 | 完成 | 已知错误保留安全提示，未知错误和原协议失败的分类分别得到回归覆盖 |
| T2 | 完成 | 本机、Rocky 和工作包校验通过，发布、运维和技能使用说明已更新 |

## 验证命令与结果

- 本机切换至 Microsoft JDK 21.0.11，`java -version` 和 `mvn -v` 显示 Maven 3.9.4 使用 JDK 21。
- `ssh rocky` 确认 Docker 23.0.6，隔离工作区 Git HEAD 为 `f48594a`，`maven:3.9.9-eclipse-temurin-21` 内为 JDK 21.0.7。
- 修复前在上述容器执行 `mvn -q -pl cm-agent-server -am -Dtest=SkillArtifactDockerIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.redirectTestOutputToFile=true test`。4 项中的 DOCX 非法 JSON 用例复现通用提示，期望的 JSON 校验提示缺失。
- 本机 `mvn -q -pl cm-agent-server -am -Dtest=SkillArtifactProtocolTest,DockerSkillSandboxTest,ApiExceptionHandlerTest,ConversationControllerTest,RunControllerTest -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.redirectTestOutputToFile=true test`。实际匹配 4 个测试类，51 项通过。
- 本机 `python -B -m unittest discover -s skill-packages/tests -p test_docx_stdlib.py`，DOCX 脚本 16 项通过。
- Rocky 隔离副本的相同基线应用 Java 差异，SHA-256 为 `f836d6d9e8d58c140952f53b5c2b91885c1aeef9851f12001a3cb958ef11e0e3`。Maven 容器以 host 网络运行并启用 `CM_AGENT_TEST_SANDBOX=true` 和 `TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1`。执行 `mvn -q -pl cm-agent-server -am -Dtest=SkillArtifactProtocolTest,SkillArtifactDockerIntegrationTest,DockerSkillSandboxIntegrationTest,HarnessSkillSandboxIntegrationTest,ApiExceptionHandlerTest -Dsurefire.failIfNoSpecifiedTests=false -Dmaven.test.redirectTestOutputToFile=true test`，43 项通过，无失败或跳过。真实 Docker 下，合法示例回传 DOCX 并通过格式校验，非法 JSON 返回具体提示。Harness 以回环模型及 PostgreSQL 16 验证 SSE 错误、后台日志和严格审计的编号一致，未交付失败调用的附件。同步接口的状态 422 与错误响应由 Web 测试覆盖。
- 首轮 SSE 夹具因 MockMvc 默认等待零毫秒而未取到异步结果，补上有限等待后整轮通过。
- `python -B .agents/skills/requirement-workpack/scripts/validate_workpack.py --topic 2026-12-16-skill-sandbox-error-diagnostics`，6 份文档和 30 个链接通过校验。`git diff --check` 无差异格式错误。
- 原现场模型实际传给脚本的标准输入未提供，现场调用未重放。本次验证为源码与隔离容器回归，未重启用户当前运行的 Server。
- 自动命令审核拦截了临时目录的递归清理。隔离验证副本保留在工作树外，测试容器随执行结束退出。

## 工作包归档状态

- **归档结论**：已归档
- **核定日期**：2026-12-16
- **责任范围与依据**：T0–T2 的复现、失败诊断修复和隔离回归均已覆盖。
- **验收与证据限制**：原现场输入未知，在线模型和用户当前 Server 未参与本次验收。
- **后继入口**：无移交

关联：[待办清单](../checklists/2026-12-16-skill-sandbox-error-diagnostics-checklist.md) · [设计](../specs/2026-12-16-skill-sandbox-error-diagnostics-design.md) · [计划](../plans/2026-12-16-skill-sandbox-error-diagnostics.md) · [执行提示词](../prompts/2026-12-16-skill-sandbox-error-diagnostics-prompt.md) · [实现说明](../implementation/2026-12-16-skill-sandbox-error-diagnostics-implementation-design.md)
