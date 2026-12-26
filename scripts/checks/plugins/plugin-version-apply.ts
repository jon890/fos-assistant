#!/usr/bin/env node
// 버전 봇(version-plugin.yml)이 VERSION_APPLY 로 부른다. 조각을 버전에 반영한 뒤 버전에서 나오는 계약 자료를 다시 만든다.
//
//   node scripts/checks/plugins/plugin-version-apply.ts apply [--date YYYY-MM-DD]
//
// 연결 카탈로그 계약 자료(CATALOG_FIXTURE)는 플러그인의 버전과 CHANGELOG.md 항목을 담는다.
// 버전만 올리고 이 자료를 그대로 두면 hermes-python 의 producer 대조 테스트가 버전 PR 에서 실패한다.
// 자료는 hermes/plugins/dashboard-profile-api/tests/fixtures/export_argument_catalog.py 가 만든다. 실행에는 Python 의존(mcp)과
// 연결 플러그인의 빌드 결과(dist)가 필요하고, workflow 가 이 스크립트 전에 준비한다.
// Python 실행 파일은 PYTHON 으로 바꿀 수 있다. 기본은 python3 이다.
import { execFileSync } from "node:child_process";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const EXPORT =
  "hermes/plugins/dashboard-profile-api/tests/fixtures/export_argument_catalog.py";

if (import.meta.main) {
  const args = process.argv.slice(2);
  if (args[0] !== "apply") {
    console.error(
      "사용법: node scripts/checks/plugins/plugin-version-apply.ts apply [--date YYYY-MM-DD]",
    );
    process.exit(2);
  }
  try {
    execFileSync(
      process.execPath,
      [join(ROOT, "scripts/checks/plugins/plugin-changes.ts"), ...args],
      { cwd: process.cwd(), stdio: "inherit" },
    );
    execFileSync(process.env.PYTHON || "python3", [join(ROOT, EXPORT)], {
      cwd: process.cwd(),
      stdio: "inherit",
    });
  } catch (error) {
    // 앞 단계가 실패하면 자료를 만들지 않고, 봇이 낡은 자료로 PR 을 올리지 않게 실패로 끝낸다.
    const status = (error as { status?: number | null }).status;
    process.exit(typeof status === "number" && status !== 0 ? status : 1);
  }
}
