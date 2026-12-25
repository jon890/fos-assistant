import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import { execFileSync, spawnSync } from "node:child_process";
import {
  mkdirSync,
  mkdtempSync,
  realpathSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { assertOutsideRepository } from "./repository-guard.ts";

describe("개인 맥락을 저장소 밖에만 쓰는 검사", () => {
  let root: string;
  beforeEach(() => {
    root = realpathSync(mkdtempSync(join(tmpdir(), "repository-guard-")));
  });
  afterEach(() => rmSync(root, { recursive: true, force: true }));

  const folder = (...names: string[]) => {
    const path = join(root, ...names);
    mkdirSync(path, { recursive: true });
    return path;
  };
  const rejected = (path: string) =>
    expect(() => assertOutsideRepository(path)).toThrow("저장소 밖 경로");

  test("저장소 밖이면 심볼릭 링크를 푼 실제 경로를 돌려준다", () => {
    const real = folder("real");
    symlinkSync(real, join(root, "link"));
    expect(assertOutsideRepository(join(root, "link", "a.json"))).toBe(
      join(real, "a.json"),
    );
  });

  test("저장소의 맨 위, 하위 폴더, .git 폴더 안이면 거절한다", () => {
    const repository = folder("repository");
    execFileSync("git", ["init", "-q", repository]);
    rejected(join(repository, "a.json"));
    rejected(join(folder("repository", "deep", "er"), "a.json"));
    rejected(join(repository, ".git", "hooks", "a.json"));
  });

  test("워크트리와 서브모듈처럼 .git 이 파일이어도 거절한다", () => {
    const worktree = folder("worktree");
    writeFileSync(join(worktree, ".git"), "gitdir: /elsewhere\n");
    rejected(join(folder("worktree", "deep"), "a.json"));
  });

  test("작업 트리 없는 저장소 안이면 거절한다", () => {
    const bare = folder("bare.git");
    execFileSync("git", ["init", "-q", "--bare", bare]);
    rejected(join(bare, "a.json"));
  });

  test("저장소 안을 가리키는 폴더 링크와 이미 있는 파일 링크를 거절한다", () => {
    const repository = folder("repository");
    folder("repository", ".git");
    symlinkSync(repository, join(root, "link"));
    rejected(join(root, "link", "a.json"));
    symlinkSync(join(repository, "a.json"), join(root, "b.json"));
    rejected(join(root, "b.json"));
  });

  test("git 이 없는 PATH 에서도 저장소 밖은 통과하고 안은 거절한다", () => {
    const outside = folder("outside");
    const repository = folder("repository");
    folder("repository", ".git");
    const run = (path: string) =>
      spawnSync(
        process.execPath,
        [
          "-e",
          `import { assertOutsideRepository } from ${JSON.stringify(join(import.meta.dir, "repository-guard.ts"))};
           console.log(assertOutsideRepository(${JSON.stringify(path)}));`,
        ],
        {
          encoding: "utf8",
          env: { ...process.env, PATH: folder("empty-bin") },
        },
      );
    const passed = run(join(outside, "a.json"));
    expect(passed.stdout.trim(), passed.stderr).toBe(join(outside, "a.json"));
    const refused = run(join(repository, "a.json"));
    expect(refused.status).not.toBe(0);
    expect(refused.stderr).toContain("저장소 밖 경로");
  });
});
