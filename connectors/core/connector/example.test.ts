// 가장 작은 예(`example/`)를 `connectors/example/` 에 놓은 것처럼 펼쳐, 실제 플러그인이 거치는 명령을 그대로 돌린다.
// 예는 플러그인이 아니라 배포 묶음에 들지 않으므로 의존성은 GitHub 플러그인에 설치한 것을 쓴다.
import { expect, test } from "bun:test";
import { cp, mkdtemp, rm, symlink } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";

const CONNECTORS = resolve(import.meta.dir, "../..");

test("도구 하나인 플러그인이 타입 검사와 테스트, 묶음 검사를 통과한다", async () => {
  const work = await mkdtemp(join(tmpdir(), "connector-example-"));
  try {
    const root = join(work, "example");
    await cp(join(import.meta.dir, "example"), root, { recursive: true });
    await symlink(join(CONNECTORS, "core"), join(work, "core"));
    await symlink(
      join(CONNECTORS, "github/node_modules"),
      join(root, "node_modules"),
    );
    for (const script of ["typecheck", "test", "check:bundle"]) {
      const run = Bun.spawnSync([process.execPath, "run", script], {
        cwd: root,
        stderr: "pipe",
      });
      expect(
        run.exitCode,
        `${script}\n${run.stdout.toString()}${run.stderr.toString()}`,
      ).toBe(0);
    }
  } finally {
    await rm(work, { recursive: true, force: true });
  }
}, 60_000);
