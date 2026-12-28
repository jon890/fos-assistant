// 개발 도구는 TypeScript로 쓰고 실제 Hermes plugin과 그 검증, 실행 공간에서 도는 스킬 묶음의 scripts/ 만 Python을 허용한다.
// 노트북 사용량 수집기의 측정 스크립트(agent_usage.py)는 수집기가 python3 로 실행하는 운영 코드라 그 파일 하나만 허용한다.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync } from "node:fs";
import { fileURLToPath } from "node:url";
import test from "node:test";

test("Python 파일은 Hermes runtime·plugin·provider 플러그인과 플러그인의 테스트, 스킬 묶음의 scripts/ 에만 둔다", () => {
  const root = fileURLToPath(new URL("../../", import.meta.url));
  const files = execFileSync(
    "git",
    ["ls-files", "-z", "--cached", "--", "*.py"],
    { cwd: root, encoding: "utf8" },
  )
    .split("\0")
    .filter(Boolean);
  assert.deepEqual(
    files.filter(
      (file) =>
        existsSync(new URL(`../../${file}`, import.meta.url)) &&
        !/^hermes\/(plugins|runtime|tests)\//.test(file) &&
        !/^hermes\/model-providers\/[^/]+\/plugin\//.test(file) &&
        !/^connectors\/[^/]+\/tests\//.test(file) &&
        file !== "connectors/career/runner/agent-usage/agent_usage.py",
    ),
    [],
  );
});
