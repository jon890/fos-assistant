import assert from "node:assert/strict";
import test from "node:test";
import { newPathOf, statusOf } from "./feature-docs.ts";
import {
  insertStatus,
  planMoves,
  repairStaleLinks,
  rewriteMarkdownLinks,
  rewriteRootPaths,
} from "./move-features.ts";

test("옛 자리는 영역 아래 기능 폴더로 가고 새 자리는 그대로다", () => {
  assert.equal(
    newPathOf("docs/features/agent-skill.md"),
    "docs/features/agent/agent-skill/README.md",
  );
  assert.equal(
    newPathOf("docs/features/agent-skill/spec.md"),
    "docs/features/agent/agent-skill/spec.md",
  );
  assert.equal(
    newPathOf("docs/features/agent-skill/tasks/x/phase-01.md"),
    "docs/features/agent/agent-skill/tasks/x/phase-01.md",
  );
  // 영역 이름과 같은 기능도 옛 폴더의 파일은 옮긴다.
  assert.equal(
    newPathOf("docs/features/chat.md"),
    "docs/features/chat/chat/README.md",
  );
  assert.equal(
    newPathOf("docs/features/chat/spec.md"),
    "docs/features/chat/chat/spec.md",
  );
  for (const done of [
    "docs/features/README.md",
    "docs/features/chat/README.md",
    "docs/features/chat/chat/README.md",
    "docs/features/chat/chat/spec.md",
    "docs/features/agent/agent-skill/design.md",
    "docs/features/no-such.md",
    "web/docs/features/chat.md",
  ]) {
    assert.equal(newPathOf(newPathOf(done)), newPathOf(done), done);
    if (!done.endsWith("no-such.md") && !done.startsWith("web/"))
      assert.equal(newPathOf(done), done);
  }
});

test("Markdown 링크는 옛 자리 기준으로 풀어 새 자리 기준으로 다시 쓰고 다시 돌려도 같다", () => {
  const from = "docs/features/agent-skill.md";
  const to = "docs/features/agent/agent-skill/README.md";
  const text =
    "[스펙](agent-skill/spec.md#REQ1), [대화](chat.md), [ADR](../adr/ADR-001-x.md), [밖](https://x.test/a.md)\n```\n[펜스](chat.md)\n```";
  const once = rewriteMarkdownLinks(text, from, to);
  assert.equal(
    once,
    "[스펙](spec.md#REQ1), [대화](../../chat/chat/README.md), [ADR](../../../adr/ADR-001-x.md), [밖](https://x.test/a.md)\n```\n[펜스](chat.md)\n```",
  );
  assert.equal(rewriteMarkdownLinks(once, to, to), once);
  assert.equal(
    rewriteMarkdownLinks(
      "[기능](features/memory.md#기억)",
      "docs/prd.md",
      "docs/prd.md",
    ),
    "[기능](features/memory/memory/README.md#기억)",
  );
});

test("저장소 root 기준 경로는 글 어디서든 고치고 다른 모듈의 docs 는 그대로 둔다", () => {
  assert.equal(
    rewriteRootPaths("// docs/features/execution.md 의 「실행 한도」."),
    "// docs/features/agent/execution/README.md 의 「실행 한도」.",
  );
  assert.equal(
    rewriteRootPaths('join(dir, "../../docs/features/attention.md")'),
    'join(dir, "../../docs/features/proactive/attention/README.md")',
  );
  assert.equal(
    rewriteRootPaths("backend/docs/features/chat.md"),
    "backend/docs/features/chat.md",
  );
  assert.equal(
    rewriteRootPaths("`docs/features/<id>.md`"),
    "`docs/features/<id>.md`",
  );
});

test("대응표에 없는 옛 자리 파일은 옮기지 않고 알린다", () => {
  const { moves, unknown } = planMoves([
    "docs/features/chat.md",
    "docs/features/brand-new.md",
    "docs/features/chat/README.md",
    "docs/features/chat/x/README.md",
  ]);
  assert.deepEqual(
    [...moves],
    [["docs/features/chat.md", "docs/features/chat/chat/README.md"]],
  );
  assert.deepEqual(unknown, ["docs/features/brand-new.md"]);
});

test("상태 줄은 제목 바로 아래에 들어가고 그 값을 읽는다", () => {
  const markdown = insertStatus("# 기능\n\n설명이다.\n", "스펙만");
  assert.equal(markdown, "# 기능\n\n상태: 스펙만\n\n설명이다.\n");
  assert.equal(statusOf(markdown), "스펙만");
  assert.equal(statusOf("# 기능\n\n상태: 다 됨\n"), undefined);
  assert.equal(statusOf("# 기능\n\n설명이다.\n\n상태: 구현됨\n"), undefined);
});

test("main 에서 합쳐 들어와 옛 자리 기준으로 남은 링크는 풀리는 쪽으로 고친다", () => {
  const files = new Set([
    "docs/features/connectors/connector/README.md",
    "docs/features/chat/chat/spec.md",
    "docs/features/browser/agent-browser/README.md",
  ]);
  const exists = (repoPath: string) => files.has(repoPath);
  const file = "docs/features/browser/agent-browser/README.md";
  const text =
    "[연결](connector.md#화면), [스펙](../../chat/chat/spec.md), [없음](nothing.md)";
  assert.equal(
    repairStaleLinks(text, file, exists),
    "[연결](../../connectors/connector/README.md#화면), [스펙](../../chat/chat/spec.md), [없음](nothing.md)",
  );
});
