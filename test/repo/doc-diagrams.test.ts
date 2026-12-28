import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

/**
 * 문서의 Mermaid 흐름도에 GitHub 이 그리지 못하는 글자가 없는지 본다.
 * 문법 전체가 아니라 실제로 그림을 깨뜨린 두 가지만 잡는다. 이 검사는 의존성을 설치하지 않은 문서 PR 에서도 돌기 때문이다.
 */
const ROOT = join(import.meta.dirname, "../..");

const QUOTED = /"[^"]*"/g;
const LABEL = /\[[^\]]*\]|\{[^}]*\}|\([^)]*\)|\|[^|]*\|/g;
/** 화살표에 적은 글이다. `-- 글 -->`, `-. 글 .->`, `== 글 ==>` 를 화살표만 남긴다. `---` 와 `===` 는 글 없는 선이라 뺀다. */
const ARROW_TEXT = /(?<![-=])(--|-\.|==) .*? (-->|\.->|==>)/g;

/** 흐름도의 틀린 줄 번호(1부터)와 까닭을 낸다. */
export function findBroken(markdown: string): string[] {
  const problems: string[] = [];
  let inMermaid = false;
  let inFlowchart = false;
  markdown.split("\n").forEach((line, index) => {
    if (/^\s*```/.test(line)) {
      inMermaid = /^\s*```mermaid\s*$/.test(line);
      inFlowchart = false;
      return;
    }
    if (!inMermaid) return;
    if (/^\s*(flowchart|graph)\s/.test(line)) inFlowchart = true;
    if (!inFlowchart || /^\s*(click|%%)/.test(line)) return;
    const unquoted = line.replace(QUOTED, "");
    if (
      /\bcall(?=\s|$)/.test(
        unquoted.replace(LABEL, "").replace(ARROW_TEXT, "$2"),
      )
    )
      problems.push(`${index + 1}: call 은 예약어라 칸 이름으로 쓰지 못한다`);
    // [/글/] 과 [/글\] 은 기울어진 칸의 문법이라 둔다.
    if (/\[[/\\][^\]]*[^/\\\]]\]/.test(unquoted))
      problems.push(`${index + 1}: / 로 시작하는 글은 큰따옴표로 감싼다`);
  });
  return problems;
}

test("흐름도의 예약어 칸 이름과 감싸지 않은 빗금을 잡고, 글 속의 낱말과 다른 그림은 건너뛴다", () => {
  const flow = (body: string) =>
    findBroken(`\`\`\`mermaid\nflowchart TD\n${body}\n\`\`\``).length;
  assert.equal(flow("  call[부른다]:::web\n  call --> done"), 1);
  assert.equal(flow("  ask --> call"), 1);
  assert.equal(flow("  back[/signin 을 연다]"), 1);
  assert.equal(flow('  back["/signin 을 연다"]'), 0);
  assert.equal(flow("  tilt[/기울어진 칸/]"), 0);
  assert.equal(flow("  calls[tools/call 을 부른다]\n  calls --> done"), 0);
  assert.equal(flow("  ask -->|call 을 부른다| done"), 0);
  assert.equal(flow("  ask -- call 로 부른다 --> done"), 0);
  assert.equal(flow("  ask -. call 로 부른다 .-> done"), 0);
  assert.equal(flow("  ask -- 아니오 --> call --> done"), 1);
  assert.equal(flow("  ask --- call --> done"), 1);
  assert.equal(flow("  ask === call ==> done"), 1);
  assert.deepEqual(findBroken("call 은 예약어다"), []);
  assert.deepEqual(
    findBroken("```mermaid\nsequenceDiagram\n  A->>B: call 한다\n```"),
    [],
  );
});

test("문서의 흐름도는 GitHub 에서 그려진다", () => {
  const problems: string[] = [];
  for (const file of trackedWorktreeFiles(ROOT, ["*.md"], true)) {
    const text = readFileSync(join(ROOT, file), "utf8");
    for (const problem of findBroken(text)) problems.push(`${file}:${problem}`);
  }
  assert.deepEqual(problems, []);
});
