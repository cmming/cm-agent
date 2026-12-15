#!/usr/bin/env python3
"""CM Agent 需求工作包只读校验与巡检脚本。

职责边界：
- 仅执行只读检查，不创建或改写任何工作包、索引或代码文件；
- 校验六件套路径命名、元数据一致性、相对链接与锚点、代码围栏闭合、
  单一状态源（非账本文件防状态泄露）、硬编码本机路径、敏感凭据、
  账本归档状态块与 docs/superpowers/README.md 索引登记；
- 也可通过 --check-skill 自检本技能目录内所有 Markdown 相对链接与锚点。
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable
from urllib.parse import unquote

sys.dont_write_bytecode = True

# 六份产物的目录名与文件后缀映射
ARTIFACT_SPECS: dict[str, tuple[str, str]] = {
    "checklist": ("checklists", "-checklist.md"),
    "prompt": ("prompts", "-prompt.md"),
    "design": ("specs", "-design.md"),
    "plan": ("plans", ".md"),
    "implementation": ("implementation", "-implementation-design.md"),
    "ledger": ("progress", "-ledger.md"),
}

# <topic> 不允许以产物保留后缀结尾，防止生成双后缀文件名
FORBIDDEN_TOPIC_SUFFIXES = (
    "-checklist",
    "-prompt",
    "-design",
    "-implementation",
    "-implementation-design",
    "-ledger",
)

# 提取 Markdown 链接（忽略图片 ![...]）
LINK_PATTERN = re.compile(r'(?<!!)\[([^\]]+)\]\(([^)\s]+)(?:\s+"[^"]*")?\)')

# 代码围栏开闭行（支持 3 个及以上反引号或波浪号）
FENCE_PATTERN = re.compile(r"^\s*(`{3,}|~{3,})(.*)$")

# 显式元数据提取：支持单行元数据头（含带日期括号的 R4（...））、列表与表格元数据
REVISION_PATTERNS = (
    re.compile(r"·\s*`?(R\d+)`?(?:\s*[（(][^）)]+[）)])?\s*(?:·|$)", re.MULTILINE),
    re.compile(r"(?:当前修订|修订号|修订版本|修订)[：:]\s*`?(R\d+)`?"),
    re.compile(r"\|\s*(?:当前)?修订(?:号|版本)?\s*\|\s*`?(R\d+)`?\s*\|"),
)
MODE_PATTERNS = (
    re.compile(r"`?(mode=(?:default|interactive))`?"),
)

# 外部/自定义 URI scheme（如 http://、https://、file://、sites-project://）与行号锚点（#L10 / #L10-L20）
URI_SCHEME_PATTERN = re.compile(r"^[A-Za-z][A-Za-z0-9+.-]*:(?://|[^/])")
LINE_ANCHOR_PATTERN = re.compile(r"^L(\d+)(?:-L?(\d+))?$")

# 检测硬编码个人机器路径（排除中文标点及明显占位符如 <clean-config-dir>）
HARDCODED_PATH_PATTERNS = (
    re.compile(
        r"(?<![A-Za-z0-9_])([A-Za-z]:[/\\](?:Users|java|work|workspace|projects|code|dev|repo|repos|src|home)[/\\][^\s`\"')>，。、；：（）【】《》“”‘’]+)",
        re.IGNORECASE,
    ),
    re.compile(
        r"(?<![A-Za-z0-9_])(/(?:Users|home)/[A-Za-z0-9._-]+/[^\s`\"')>，。、；：（）【】《》“”‘’]+)"
    ),
)
ALLOWED_PATH_PLACEHOLDERS = ("<", ">", "clean-config-dir", "path/to", "your-", "example")

# 敏感凭据扫描（排除占位符与脱敏标记）
SECRET_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("疑似 API Key (sk-...)", re.compile(r"\bsk-[A-Za-z0-9_-]{20,}\b")),
    ("疑似 GitHub Token (ghp_/github_pat_)", re.compile(r"\b(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b")),
    ("疑似 Google API Key (AIza...)", re.compile(r"\bAIza[A-Za-z0-9_-]{30,}\b")),
    ("疑似私钥正文", re.compile(r"-----BEGIN (?:[A-Z ]+ )?PRIVATE KEY-----")),
    ("疑似真实 Bearer JWT", re.compile(r"Bearer\s+eyJ[A-Za-z0-9_-]{15,}\.[A-Za-z0-9_-]{15,}\.[A-Za-z0-9_-]{10,}")),
    ("疑似含明文密码的 JDBC URL", re.compile(r"jdbc:(?:postgresql|mysql)://[^/\s:@]+:([^@\s]+)@", re.IGNORECASE)),
)
SAFE_SECRET_HINTS = (
    "placeholder",
    "example",
    "changeme",
    "change-me",
    "replace",
    "dummy",
    "sample",
    "redacted",
    "masked",
    "***",
    "xxxx",
    "<",
    "${",
)

# 非账本文件状态泄露特征：只针对已执行事实/实时任务状态，避免误伤预期验收描述
NON_LEDGER_STATE_CELL_PATTERN = re.compile(
    r"^\|\s*`?T\d+[^|]*\|[^|\n]*\|\s*(?:已完成|进行中|待做|阻塞|已阻塞|DONE|IN_PROGRESS|BLOCKED)\s*\|",
    re.MULTILINE,
)
NON_LEDGER_TEST_RESULT_PATTERN = re.compile(
    r"(?:\b\d+\s*/\s*\d+\s*通过|\b0\s*failures?\b|Tests run:\s*\d+|全部\s*\d+\s*项[^\n。；]*通过|当前提交状态[：:]\s*[`*]*(?:未提交|[0-9a-f]{7,40}))",
    re.IGNORECASE,
)

# 账本归档与提交状态关键字
ARCHIVE_CONCLUSION_PATTERN = re.compile(r"(?:工作包归档状态|归档结论|归档记录|全量核定记录|归档状态)")
ARCHIVE_VALUE_PATTERN = re.compile(r"(?:已归档|待续|当前|归档状态待核实)")
STALE_UNCOMMITTED_PATTERN = re.compile(
    r"(?:(?:当前)?提交(?:状态)?[：:]\s*[`*]*未提交|\|\s*(?:当前)?提交(?:状态)?\s*\|\s*[`*]*未提交\s*\|)"
)
ANTI_DRIFT_COMMIT_PATTERN = re.compile(r"(?:形成时未提交|随本次变更提交|以本账本的?\s*Git\s*历史为准)")


@dataclass
class Issue:
    severity: str  # "ERROR" | "WARN"
    code: str
    message: str
    path: str | None = None
    line: int | None = None

    def to_dict(self) -> dict[str, object]:
        return {
            "severity": self.severity,
            "code": self.code,
            "message": self.message,
            "path": self.path,
            "line": self.line,
        }


@dataclass
class TopicReport:
    topic_key: str
    files_found: int = 0
    links_checked: int = 0
    issues: list[Issue] = field(default_factory=list)

    @property
    def error_count(self) -> int:
        return sum(1 for item in self.issues if item.severity == "ERROR")

    @property
    def warn_count(self) -> int:
        return sum(1 for item in self.issues if item.severity == "WARN")

    def to_dict(self) -> dict[str, object]:
        return {
            "topic": self.topic_key,
            "filesFound": self.files_found,
            "linksChecked": self.links_checked,
            "errors": self.error_count,
            "warnings": self.warn_count,
            "issues": [i.to_dict() for i in self.issues],
        }


def find_repo_root(start: Path) -> Path:
    """向上定位包含 docs/superpowers 的仓库根目录。"""
    current = start.resolve()
    for candidate in (current, *current.parents):
        if (candidate / "docs" / "superpowers").is_dir():
            return candidate
    raise FileNotFoundError(f"未能在 {start} 及上级目录找到 docs/superpowers")


def rel_str(path: Path, repo_root: Path) -> str:
    try:
        return path.resolve().relative_to(repo_root.resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def slugify_heading(text: str) -> str:
    """按 GitHub / MkDocs 常见中文标题规则生成锚点，用于宽容核对。"""
    cleaned = re.sub(r"`([^`]*)`", r"\1", text.strip())
    cleaned = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", cleaned)
    cleaned = cleaned.lower()
    # 保留中文字符、英文字母、数字、空格与连字符
    cleaned = re.sub(r"[^\w\u4e00-\u9fff\s-]", "", cleaned)
    cleaned = re.sub(r"\s+", "-", cleaned.strip())
    return cleaned


def extract_anchors(markdown_text: str) -> set[str]:
    """提取 Markdown 文档全部标题锚点（含重复标题计数后缀）。"""
    anchors: set[str] = set()
    counts: dict[str, int] = {}
    in_fence = False
    fence_char = ""
    fence_len = 0

    for raw_line in markdown_text.splitlines():
        m_fence = FENCE_PATTERN.match(raw_line)
        if m_fence:
            marker = m_fence.group(1)
            if not in_fence:
                in_fence = True
                fence_char = marker[0]
                fence_len = len(marker)
            elif marker[0] == fence_char and len(marker) >= fence_len and not m_fence.group(2).strip():
                in_fence = False
            continue
        if in_fence:
            continue
        m_head = re.match(r"^\s{0,3}#{1,6}\s+(.+?)\s*#*\s*$", raw_line)
        if not m_head:
            continue
        base = slugify_heading(m_head.group(1))
        if not base:
            continue
        idx = counts.get(base, 0)
        counts[base] = idx + 1
        anchors.add(base if idx == 0 else f"{base}-{idx}")
        # 同时收录把连字符折叠后的宽松形式，减少不同 Markdown 渲染器标点差异导致的误报
        anchors.add(re.sub(r"-+", "-", base))
    return anchors


def iter_non_fenced_lines(markdown_text: str) -> Iterable[tuple[int, str]]:
    """逐行产出非围栏代码块内的行号与文本，同时校验围栏闭合。"""
    in_fence = False
    fence_char = ""
    fence_len = 0
    for idx, line in enumerate(markdown_text.splitlines(), start=1):
        m_fence = FENCE_PATTERN.match(line)
        if m_fence:
            marker = m_fence.group(1)
            if not in_fence:
                in_fence = True
                fence_char = marker[0]
                fence_len = len(marker)
            elif marker[0] == fence_char and len(marker) >= fence_len and not m_fence.group(2).strip():
                in_fence = False
            continue
        if not in_fence:
            yield idx, line


def check_fences_balanced(markdown_text: str) -> int | None:
    """返回未闭合代码围栏的起始行号；全部闭合返回 None。"""
    in_fence = False
    fence_char = ""
    fence_len = 0
    open_line: int | None = None
    for idx, line in enumerate(markdown_text.splitlines(), start=1):
        m_fence = FENCE_PATTERN.match(line)
        if m_fence:
            marker = m_fence.group(1)
            if not in_fence:
                in_fence = True
                fence_char = marker[0]
                fence_len = len(marker)
                open_line = idx
            elif marker[0] == fence_char and len(marker) >= fence_len and not m_fence.group(2).strip():
                in_fence = False
                open_line = None
    return open_line if in_fence else None


def strip_inline_code(line: str) -> str:
    return re.sub(r"`[^`]*`", "", line)


def check_markdown_links(
    file_path: Path,
    text: str,
    repo_root: Path,
    issues: list[Issue],
    anchor_cache: dict[Path, set[str]],
) -> int:
    """核验单个 Markdown 文件中的本地相对链接与锚点，返回检查总数。"""
    checked = 0
    file_rel = rel_str(file_path, repo_root)
    for line_no, raw_line in iter_non_fenced_lines(text):
        line = strip_inline_code(raw_line)
        for match in LINK_PATTERN.finditer(line):
            target = match.group(2).strip()
            if not target or URI_SCHEME_PATTERN.match(target):
                continue
            checked += 1
            if target.startswith("#"):
                target_path = file_path
                anchor = unquote(target[1:])
            else:
                path_part, _, frag = target.partition("#")
                path_part = unquote(path_part)
                target_path = (file_path.parent / path_part).resolve()
                anchor = unquote(frag) if frag else ""

            if not target_path.exists():
                issues.append(
                    Issue(
                        severity="ERROR",
                        code="BROKEN_LINK",
                        message=f"相对链接目标不存在：{target}",
                        path=file_rel,
                        line=line_no,
                    )
                )
                continue

            if anchor and target_path.is_file() and target_path.suffix.lower() == ".md":
                if LINE_ANCHOR_PATTERN.match(anchor):
                    continue
                if target_path not in anchor_cache:
                    anchor_cache[target_path] = extract_anchors(
                        target_path.read_text(encoding="utf-8", errors="replace")
                    )
                normalized_anchor = slugify_heading(anchor)
                if (
                    anchor.lower() not in anchor_cache[target_path]
                    and normalized_anchor not in anchor_cache[target_path]
                ):
                    issues.append(
                        Issue(
                            severity="WARN",
                            code="BROKEN_ANCHOR",
                            message=f"链接锚点未在目标标题中匹配：{target}",
                            path=file_rel,
                            line=line_no,
                        )
                    )
    return checked


def check_secrets_and_paths(
    file_path: Path,
    text: str,
    repo_root: Path,
    issues: list[Issue],
    is_prompt: bool,
) -> None:
    """扫描敏感凭据与硬编码本机工作区路径。"""
    file_rel = rel_str(file_path, repo_root)
    for line_no, line in enumerate(text.splitlines(), start=1):
        lower = line.lower()
        for label, pattern in SECRET_PATTERNS:
            for match in pattern.finditer(line):
                snippet = match.group(0)
                if any(hint in snippet.lower() or hint in lower for hint in SAFE_SECRET_HINTS):
                    continue
                issues.append(
                    Issue(
                        severity="ERROR",
                        code="POSSIBLE_SECRET",
                        message=f"检测到{label}，请改为脱敏说明或占位符",
                        path=file_rel,
                        line=line_no,
                    )
                )
                break

        for path_pattern in HARDCODED_PATH_PATTERNS:
            for match in path_pattern.finditer(line):
                found_path = match.group(1)
                if any(ph in found_path.lower() for ph in ALLOWED_PATH_PLACEHOLDERS):
                    continue
                issues.append(
                    Issue(
                        severity="ERROR" if is_prompt else "WARN",
                        code="HARDCODED_LOCAL_PATH",
                        message=f"包含本机绝对路径 `{found_path}`，文档入库应改为仓库相对路径",
                        path=file_rel,
                        line=line_no,
                    )
                )
                break


def extract_first_match(text: str, patterns: Iterable[re.Pattern[str]]) -> str | None:
    head = "\n".join(text.splitlines()[:40])
    for pattern in patterns:
        match = pattern.search(head)
        if match:
            return match.group(1)
    return None


def git_has_commit_for_file(repo_root: Path, file_path: Path) -> bool:
    """判断指定文件是否已进入 Git 提交历史。"""
    try:
        proc = subprocess.run(
            ["git", "log", "-n", "1", "--format=%h", "--", str(file_path)],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=False,
        )
        return proc.returncode == 0 and bool(proc.stdout.strip())
    except OSError:
        return False


def validate_single_topic(
    repo_root: Path,
    topic_key: str,
    check_git: bool,
    index_text: str,
    status_catalog_text: str,
    anchor_cache: dict[Path, set[str]],
) -> TopicReport:
    """校验单个 <YYYY-MM-DD>-<topic> 工作包。"""
    report = TopicReport(topic_key=topic_key)
    superpowers_dir = repo_root / "docs" / "superpowers"

    m_topic = re.match(r"^(\d{4}-\d{2}-\d{2})-(.+)$", topic_key)
    if not m_topic:
        report.issues.append(
            Issue(
                severity="ERROR",
                code="INVALID_TOPIC_KEY",
                message=f"主题名不符合 <YYYY-MM-DD>-<topic> 格式：{topic_key}",
            )
        )
        return report

    topic_date, topic_slug = m_topic.group(1), m_topic.group(2)
    for bad_suffix in FORBIDDEN_TOPIC_SUFFIXES:
        if topic_slug.endswith(bad_suffix):
            report.issues.append(
                Issue(
                    severity="ERROR",
                    code="FORBIDDEN_TOPIC_SUFFIX",
                    message=f"主题 `{topic_slug}` 以保留后缀 `{bad_suffix}` 结尾，易产生双后缀文件名（交付子包请改用 `-delivery`）",
                )
            )
            break

    revisions: dict[str, str] = {}
    modes: dict[str, str] = {}
    existing_files: dict[str, Path] = {}

    for role, (subdir, suffix) in ARTIFACT_SPECS.items():
        expected = superpowers_dir / subdir / f"{topic_key}{suffix}"
        if expected.is_file():
            existing_files[role] = expected
            report.files_found += 1
        else:
            report.issues.append(
                Issue(
                    severity="ERROR",
                    code="MISSING_ARTIFACT",
                    message=f"缺少 {role} 产物：{rel_str(expected, repo_root)}",
                    path=rel_str(expected, repo_root),
                )
            )

    for role, file_path in existing_files.items():
        text = file_path.read_text(encoding="utf-8", errors="replace")
        file_rel = rel_str(file_path, repo_root)

        unclosed = check_fences_balanced(text)
        if unclosed is not None:
            report.issues.append(
                Issue(
                    severity="ERROR",
                    code="UNCLOSED_FENCE",
                    message="存在未闭合的代码围栏",
                    path=file_rel,
                    line=unclosed,
                )
            )

        report.links_checked += check_markdown_links(
            file_path, text, repo_root, report.issues, anchor_cache
        )
        check_secrets_and_paths(
            file_path, text, repo_root, report.issues, is_prompt=(role == "prompt")
        )

        rev = extract_first_match(text, REVISION_PATTERNS)
        if rev:
            revisions[role] = rev
        else:
            report.issues.append(
                Issue(
                    severity="WARN",
                    code="MISSING_REVISION",
                    message="文件前 40 行未显式声明修订号（如 R0）",
                    path=file_rel,
                )
            )

        mode = extract_first_match(text, MODE_PATTERNS)
        if mode:
            modes[role] = mode
        else:
            report.issues.append(
                Issue(
                    severity="WARN",
                    code="MISSING_MODE",
                    message="文件前 40 行未显式声明工作模式（mode=default 或 mode=interactive）",
                    path=file_rel,
                )
            )

        if role != "ledger":
            non_fenced_text = "\n".join(line for _, line in iter_non_fenced_lines(text))
            if NON_LEDGER_STATE_CELL_PATTERN.search(non_fenced_text):
                report.issues.append(
                    Issue(
                        severity="WARN",
                        code="STATE_LEAK_TABLE",
                        message="非账本文件疑似包含任务实时状态表（任务状态应仅在进度账本维护）",
                        path=file_rel,
                    )
                )
            if NON_LEDGER_TEST_RESULT_PATTERN.search(non_fenced_text):
                report.issues.append(
                    Issue(
                        severity="WARN",
                        code="STATE_LEAK_EVIDENCE",
                        message="非账本文件疑似写入实际测试通过统计或提交状态（应仅写入进度账本）",
                        path=file_rel,
                    )
                )
        else:
            # 账本专项检查：归档状态块与提交状态防漂移
            if not (ARCHIVE_CONCLUSION_PATTERN.search(text) and ARCHIVE_VALUE_PATTERN.search(text)):
                report.issues.append(
                    Issue(
                        severity="WARN",
                        code="MISSING_ARCHIVE_STATUS",
                        message="进度账本缺少标准“工作包归档状态”结论（当前 / 待续 / 已归档）",
                        path=file_rel,
                    )
                )
            if check_git and STALE_UNCOMMITTED_PATTERN.search(text) and not ANTI_DRIFT_COMMIT_PATTERN.search(text):
                if git_has_commit_for_file(repo_root, file_path):
                    report.issues.append(
                        Issue(
                            severity="WARN",
                            code="STALE_UNCOMMITTED_STATUS",
                            message="账本文件已进入 Git 历史，但正文仍写“当前提交状态：未提交”；建议改用防漂移写法（如“形成时未提交”或“随本次变更提交，以本账本 Git 历史为准”）",
                            path=file_rel,
                        )
                    )

    if len(set(revisions.values())) > 1:
        summary = ", ".join(f"{k}={v}" for k, v in sorted(revisions.items()))
        report.issues.append(
            Issue(
                severity="ERROR",
                code="REVISION_MISMATCH",
                message=f"六份文档修订号不一致：{summary}",
            )
        )

    if len(set(modes.values())) > 1:
        summary = ", ".join(f"{k}={v}" for k, v in sorted(modes.items()))
        report.issues.append(
            Issue(
                severity="ERROR",
                code="MODE_MISMATCH",
                message=f"六份文档工作模式不一致：{summary}",
            )
        )

    # 2026-11-13 之后新建主题须在 README.md 登记，之前主题可在 WORKPACK-STATUS.md 中命中
    in_readme = topic_key in index_text
    in_catalog = topic_key in status_catalog_text
    if topic_date > "2026-11-13" and not in_readme:
        report.issues.append(
            Issue(
                severity="WARN",
                code="MISSING_INDEX_ENTRY",
                message=f"未在 docs/superpowers/README.md 中登记本工作包入口：{topic_key}",
                path="docs/superpowers/README.md",
            )
        )
    elif topic_date <= "2026-11-13" and not (in_readme or in_catalog):
        report.issues.append(
            Issue(
                severity="WARN",
                code="MISSING_INDEX_ENTRY",
                message=f"未在 docs/superpowers/README.md 或 WORKPACK-STATUS.md 中找到该主题索引：{topic_key}",
            )
        )

    return report


def discover_topics_since(repo_root: Path, since_date: str) -> list[str]:
    """扫描 docs/superpowers 下日期 >= since_date 的全部唯一工作包主题。"""
    superpowers_dir = repo_root / "docs" / "superpowers"
    discovered: set[str] = set()
    # 先剥离固定文件名后缀，还原 <YYYY-MM-DD>-<topic>
    for _, (subdir, suffix) in ARTIFACT_SPECS.items():
        folder = superpowers_dir / subdir
        if not folder.is_dir():
            continue
        for md_file in folder.glob("*.md"):
            name = md_file.name
            if not name.endswith(suffix):
                continue
            topic_key = name[: -len(suffix)]
            m = re.match(r"^(\d{4}-\d{2}-\d{2})-(.+)$", topic_key)
            if m and m.group(1) >= since_date:
                discovered.add(topic_key)
    return sorted(discovered)


def validate_skill_docs(repo_root: Path, anchor_cache: dict[Path, set[str]]) -> TopicReport:
    """自检 .agents/skills/requirement-workpack/ 内所有 Markdown 文件的链接与围栏。"""
    report = TopicReport(topic_key="skill:requirement-workpack")
    skill_dir = repo_root / ".agents" / "skills" / "requirement-workpack"
    for md_file in sorted(skill_dir.rglob("*.md")):
        report.files_found += 1
        text = md_file.read_text(encoding="utf-8", errors="replace")
        file_rel = rel_str(md_file, repo_root)
        unclosed = check_fences_balanced(text)
        if unclosed is not None:
            report.issues.append(
                Issue(
                    severity="ERROR",
                    code="UNCLOSED_FENCE",
                    message="存在未闭合的代码围栏",
                    path=file_rel,
                    line=unclosed,
                )
            )
        report.links_checked += check_markdown_links(
            md_file, text, repo_root, report.issues, anchor_cache
        )
    return report


def format_text_output(reports: list[TopicReport]) -> str:
    lines: list[str] = []
    total_errors = sum(r.error_count for r in reports)
    total_warns = sum(r.warn_count for r in reports)
    total_links = sum(r.links_checked for r in reports)

    for rep in reports:
        status = "OK" if rep.error_count == 0 and rep.warn_count == 0 else (
            "FAIL" if rep.error_count > 0 else "WARN"
        )
        lines.append(
            f"[{status}] {rep.topic_key} (files={rep.files_found}, links={rep.links_checked}, "
            f"errors={rep.error_count}, warnings={rep.warn_count})"
        )
        for issue in rep.issues:
            loc = ""
            if issue.path:
                loc = f" {issue.path}" + (f":{issue.line}" if issue.line else "")
            lines.append(f"  - {issue.severity} [{issue.code}]{loc}: {issue.message}")

    lines.append(
        f"Summary: checked={len(reports)}, links={total_links}, errors={total_errors}, warnings={total_warns}"
    )
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="CM Agent 需求工作包只读一致性校验与索引巡检脚本"
    )
    parser.add_argument("--repo", type=Path, default=Path.cwd(), help="仓库根目录（默认自动向上查找）")
    parser.add_argument("--topic", action="append", default=[], help="指定待校验工作包（格式 YYYY-MM-DD-topic，可重复传入）")
    parser.add_argument("--since", type=str, help="批量巡检日期 >= YYYY-MM-DD 的全部工作包")
    parser.add_argument("--check-skill", action="store_true", help="自检 requirement-workpack 技能自身 Markdown 链接与代码围栏")
    parser.add_argument("--check-git", action="store_true", help="结合 git log 检查账本“未提交”状态是否已漂移")
    parser.add_argument("--strict", action="store_true", help="严格模式：存在 WARN 时同样返回非零退出码")
    parser.add_argument("--json", action="store_true", help="以 JSON 格式输出结果")
    args = parser.parse_args(argv)

    if not args.topic and not args.since and not args.check_skill:
        parser.error("请至少指定 --topic、--since 或 --check-skill 之一")

    repo_root = find_repo_root(args.repo)
    superpowers_dir = repo_root / "docs" / "superpowers"
    readme_path = superpowers_dir / "README.md"
    catalog_path = superpowers_dir / "WORKPACK-STATUS.md"
    index_text = readme_path.read_text(encoding="utf-8", errors="replace") if readme_path.is_file() else ""
    catalog_text = catalog_path.read_text(encoding="utf-8", errors="replace") if catalog_path.is_file() else ""

    anchor_cache: dict[Path, set[str]] = {}
    reports: list[TopicReport] = []

    if args.check_skill:
        reports.append(validate_skill_docs(repo_root, anchor_cache))

    topics: list[str] = list(args.topic)
    if args.since:
        topics.extend(discover_topics_since(repo_root, args.since))
    # 去重并保序
    unique_topics = list(dict.fromkeys(topics))

    for topic_key in unique_topics:
        reports.append(
            validate_single_topic(
                repo_root=repo_root,
                topic_key=topic_key,
                check_git=args.check_git,
                index_text=index_text,
                status_catalog_text=catalog_text,
                anchor_cache=anchor_cache,
            )
        )

    if args.json:
        payload = {
            "checked": len(reports),
            "errors": sum(r.error_count for r in reports),
            "warnings": sum(r.warn_count for r in reports),
            "reports": [r.to_dict() for r in reports],
        }
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        print(format_text_output(reports))

    total_errors = sum(r.error_count for r in reports)
    total_warns = sum(r.warn_count for r in reports)
    if total_errors > 0:
        return 1
    if args.strict and total_warns > 0:
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
