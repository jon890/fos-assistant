/**
 * 옮기기 전 플러그인 자리 `hermes/connectors/` 에 추적 파일이 다시 생기지 않는지 본다.
 *
 * 플러그인은 모두 루트 `connectors/<id>/` 에 둔다(ADR-20261201 / connectors-root).
 * 옮기는 동안 다른 브랜치가 옛 자리에 파일을 더해 충돌이 되풀이됐다. 옛 자리에 새 파일이 들어오면 CI 에서 바로 멈추게 한다.
 * 배포 묶음 안의 자리 `BUNDLE_DIR`(`hermes/connectors/<id>/`)은 묶음 형식 안에서만 쓰이고, 묶음은 저장소 밖에만 만들어진다(`connectors/core/bundle/package.ts`).
 * 그래서 저장소의 추적 파일에는 예외가 없다.
 */
import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const OLD_DIR = "hermes/connectors/";

/** 옛 자리에 있는 파일마다 옮길 자리를 알려 주는 문구를 돌려준다. */
export function misplacedConnectorFiles(files: readonly string[]): string[] {
  return files
    .filter((file) => file.startsWith(OLD_DIR))
    .map(
      (file) =>
        `${file}: 플러그인은 connectors/<id>/ 에 둔다. connectors/${file.slice(OLD_DIR.length)} 로 옮긴다`,
    );
}

test("옛 플러그인 자리 hermes/connectors/ 에 추적 파일이 없다", () => {
  const files = trackedWorktreeFiles(ROOT, [OLD_DIR]);
  const problems = misplacedConnectorFiles(files);
  assert.deepEqual(
    problems,
    [],
    `옛 자리에 파일이 있다(ADR-20261201 / connectors-root):\n${problems.join("\n")}`,
  );
});

test("옛 자리의 파일은 옮길 자리를 알려 주고, 다른 자리는 통과시킨다", () => {
  assert.deepEqual(
    misplacedConnectorFiles([
      "hermes/connectors/gmail/assistant.json",
      "connectors/gmail/assistant.json",
      "hermes/plugins/fos-ctx/__init__.py",
      "test/e2e/fake-hermes/connectors.ts",
    ]),
    [
      "hermes/connectors/gmail/assistant.json: 플러그인은 connectors/<id>/ 에 둔다. connectors/gmail/assistant.json 로 옮긴다",
    ],
  );
});
