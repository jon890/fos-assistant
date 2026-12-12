#!/usr/bin/env node
// Orch 머지 큐가 충돌로 멈춘 임시 워크트리에서 실행한다.
// contracts.merge_command 에 `node scripts/docs/merge-area-readmes.ts` 를 연결한다.
// contracts.paths 는 영역 README 경로(`^docs/features/[^/]+/README\.md$`)로 좁힌다.
// 영역 목록 표의 행을 빼고 Git 의 세 버전을 합친 뒤, 합쳐진 기능 문서로 행을 다시 만든다.
// 표 밖의 충돌이 있거나 다른 종류의 파일도 충돌하면 인덱스와 작업 트리를 그대로 둔다.
import { execFileSync, spawnSync } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import {
  AREA_DATA,
  AREA_TABLE_HEADER,
  REPO_ROOT,
  readFeatures,
  renderAreaRows,
} from "./feature-docs.ts";

function git(...args: string[]): string {
  return execFileSync("git", args, { cwd: REPO_ROOT, encoding: "utf8" });
}

/** 정해진 표 머리글을 남기고 그 뒤에 붙은 행의 범위를 찾는다. */
function tableRows(markdown: string): { start: number; end: number } {
  const header = `\n${AREA_TABLE_HEADER}\n`;
  const index = markdown.indexOf(header);
  if (index < 0 || markdown.lastIndexOf(header) !== index) {
    throw new Error("영역 목록 표의 머리글을 하나로 찾을 수 없다.");
  }
  const start = index + header.length;
  const rows = /^(?:\|[^\n]*\|\n)+/.exec(markdown.slice(start))?.[0] ?? "";
  return { start, end: start + rows.length };
}

function mergeProse(file: string, scratch: string): string {
  const stages = git("ls-files", "-u", "-z", "--", file)
    .split("\0")
    .filter(Boolean);
  if (
    stages.length !== 3 ||
    stages.some((stage) => !stage.startsWith("100644 "))
  ) {
    throw new Error(`${file} 의 일반 파일 세 버전이 필요하다.`);
  }

  const inputs = [2, 1, 3].map((stage) => {
    const markdown = git("show", `:${stage}:${file}`);
    const { start, end } = tableRows(markdown);
    const input = join(scratch, String(stage));
    writeFileSync(input, markdown.slice(0, start) + markdown.slice(end));
    return input;
  });
  const merged = spawnSync("git", ["merge-file", "-p", "--", ...inputs], {
    cwd: REPO_ROOT,
    encoding: "utf8",
  });
  if (merged.error) throw merged.error;
  if (merged.status !== 0) {
    throw new Error(
      `${file} 의 표 밖을 Git 이 합치지 못했다. ${merged.stderr.trim()}`,
    );
  }
  return merged.stdout;
}

function main(): void {
  git("rev-parse", "--verify", "MERGE_HEAD");
  const files = git("diff", "--name-only", "--diff-filter=U", "-z")
    .split("\0")
    .filter(Boolean);
  if (files.length === 0) return;

  const areas = files.map((file) => {
    const area = /^docs\/features\/([^/]+)\/README\.md$/.exec(file)?.[1];
    if (!area || !Object.hasOwn(AREA_DATA.areas, area)) {
      throw new Error(`영역 목록 밖에 충돌이 있다. ${file}`);
    }
    return area;
  });
  const entries = readFeatures();
  const scratch = mkdtempSync(join(tmpdir(), "merge-area-readmes-"));
  try {
    const results = files.map((file, index) => {
      const markdown = mergeProse(file, scratch);
      const { start, end } = tableRows(markdown);
      const rows = renderAreaRows(areas[index], entries);
      return (
        markdown.slice(0, start) +
        rows.map((row) => `${row}\n`).join("") +
        markdown.slice(end)
      );
    });
    for (const [index, file] of files.entries()) {
      writeFileSync(join(REPO_ROOT, file), results[index]);
    }
    git("add", "--", ...files);
    console.log(`영역 목록 표를 다시 만들었다. ${files.join(", ")}`);
  } finally {
    rmSync(scratch, { recursive: true, force: true });
  }
}

if (import.meta.main) {
  try {
    main();
  } catch (error) {
    console.error(error instanceof Error ? error.message : error);
    process.exitCode = 1;
  }
}
