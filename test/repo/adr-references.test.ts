import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { basename, join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

/**
 * 코드와 문서가 적은 ADR 식별자가 저장소의 ADR 파일로 남아 있는지 본다. Markdown 링크의 경로는 `doc-links.test.ts` 가 보고,
 * 여기서는 주석처럼 식별자만 적은 참조까지 본다.
 *
 * 읽는 모양은 `ADR-NNN`, `ADR-YYYYMMDD / slug`, `ADR-YYYYMMDD-slug`, `ADR-YYYYMMDD slug-slug` 이고 주석의 줄바꿈을 넘는다.
 * 날짜만 적으면 어느 문서인지 알 수 없어 없는 문서를 가리키는 것으로 본다.
 */

const REPO_ROOT = join(import.meta.dirname, "../../");

/** 검사가 예시로 쓰는 가짜 식별자다. 파일마다 그 값만 허용한다. */
const FIXTURES: Record<string, readonly string[]> = {
  "connectors/core/bundle/package.test.ts": ["ADR-20261203-sample"],
  "test/repo/adr-index.test.ts": [
    "ADR-001",
    "ADR-006",
    "ADR-093",
    "ADR-20261007-z",
    "ADR-20261008-a",
    "ADR-20261008-b",
    "ADR-20261225-x",
    "ADR-20261226-x",
    "ADR-20270101-sample",
    "ADR-20270101-x",
    "ADR-20270102-other",
  ],
  "test/repo/doc-files.test.ts": ["ADR-006"],
  "test/repo/doc-links.test.ts": ["ADR-001"],
  "test/repo/doc-references.test.ts": ["ADR-011"],
};

/**
 * 정리하는 때에 다른 열린 PR 이 고치고 있어 남겨 둔 참조다(파일 → 식별자). 그 PR 이 머지된 뒤 참조를 고치고 줄을 지운다.
 * 새 줄을 더하지 않는다. 검사 자신도 이 목록의 식별자를 담으므로 읽지 않는다.
 */
const PENDING_FILE = "test/repo/adr-references-pending.json";

const SELF = "test/repo/adr-references.test.ts";

/** 적용된 마이그레이션은 고치지 않는다. */
const MIGRATION = /(^|\/)db\/migration\//;

/** 주석 안에서 다음 줄로 이어질 때의 머리 기호까지 넘는다. */
const GAP = String.raw`[ \t]*(?:\r?\n[ \t]*(?:\*(?!/)|//|#)?[ \t]*)?`;
const SLUG = "[a-z][a-z0-9]*";
const REFERENCE = new RegExp(
  String.raw`ADR-(?:(\d{8})(?:(?:-|${GAP}/${GAP})(${SLUG}(?:-[a-z0-9]+)*)| (${SLUG}(?:-[a-z0-9]+)+))?|(\d{3})(?!\d))`,
  "g",
);

interface AdrReference {
  id: string;
  /** 1부터 세는 줄 번호다. */
  line: number;
}

function findAdrReferences(text: string): AdrReference[] {
  return [...text.matchAll(REFERENCE)].map((match) => {
    const [, date, slashed, spaced, number] = match;
    const slug = slashed ?? spaced;
    const id = number
      ? `ADR-${number}`
      : `ADR-${date}${slug ? `-${slug}` : ""}`;
    return { id, line: text.slice(0, match.index).split("\n").length };
  });
}

/** `docs/adr/` 와 그 archive 의 파일 이름에서 가리킬 수 있는 식별자를 모은다. */
function existingIds(files: readonly string[]): Set<string> {
  const ids = new Set<string>();
  for (const file of files) {
    if (!/(^|\/)docs\/adr\/(archive\/)?ADR-/.test(file)) continue;
    const name = basename(file, ".md");
    ids.add(/^ADR-\d{3}(?!\d)/.exec(name)?.[0] ?? name);
  }
  return ids;
}

test("코드와 문서가 가리키는 ADR 이 저장소에 있다", () => {
  const files = trackedWorktreeFiles(REPO_ROOT, [], true);
  const existing = existingIds(files);
  const pending: Record<string, string[]> = JSON.parse(
    readFileSync(join(REPO_ROOT, PENDING_FILE), "utf8"),
  );
  const problems: string[] = [];
  for (const file of files) {
    if (file === SELF || file === PENDING_FILE || MIGRATION.test(file))
      continue;
    const allowed = new Set([
      ...(FIXTURES[file] ?? []),
      ...(pending[file] ?? []),
    ]);
    const text = readFileSync(join(REPO_ROOT, file), "utf8");
    for (const { id, line } of findAdrReferences(text)) {
      if (!existing.has(id) && !allowed.has(id))
        problems.push(`${file}:${line}  ${id}`);
    }
  }
  assert.deepEqual(problems, []);
});

test("식별자의 세 모양과 주석의 줄바꿈을 읽는다", () => {
  const text = [
    "// (ADR-001, ADR-20270101 / sample)",
    " * ADR-20270101-sample 과 ADR-20270101 /",
    " * next-one",
    "# ADR-20270101 two-words 와 ADR-20270101 의 개정",
  ].join("\n");
  assert.deepEqual(
    findAdrReferences(text).map(({ id, line }) => `${line} ${id}`),
    [
      "1 ADR-001",
      "1 ADR-20270101-sample",
      "2 ADR-20270101-sample",
      "2 ADR-20270101-next-one",
      "4 ADR-20270101-two-words",
      "4 ADR-20270101",
    ],
  );
});
