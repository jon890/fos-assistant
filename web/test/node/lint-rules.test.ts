// 코드 규칙: rule-55, rule-59. 저장소 root 의 oxlint.config.ts 와 web/scripts/lint-plugin.mjs 가 위반을 실제로 잡는지 본다.
// oxlint 의 JS 플러그인은 아직 alpha 라, 버전을 올려 직접 만든 규칙이 조용히 꺼져도 이 테스트가 알린다.
// 저장소 파일을 건드리지 않으려고 임시 폴더에 설정과 플러그인, 위반 표본을 같은 경로로 두고 oxlint 를 돌린다.
// 관리자 패키지 import 경계의 경우마다의 동작은 workspace-imports.test.ts 가 본다.
import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { createLintWorkspace, type LintWorkspace } from "./oxlint-workspace.ts";

// 파일마다 일부러 넣은 위반이다. 경로는 저장소 root 기준이고 설정의 override 경로와 맞춘다.
const SAMPLES: Record<string, string> = {
  "web/src/app/api/sample/route.ts": `import { NextResponse } from "next/server";
import { helper } from "../../../lib/utils";
import admin from "@fos/admin";

export async function POST(request: Request) {
  const body = await request.json();
  void helper;
  void admin;
  return NextResponse.json({ code: "X", body });
}
export async function PUT(req: Request) {
  await req.json();
  return NextResponse.json({ "code": "Y" });
}
`,
  "web/src/components/sample/sample.tsx": `import { x } from "@/../outside";
import a from "@fos/admin/sub";
const loader = (name: string) => import(name);

export function Sample() {
  fetch("/api/x");
  window.location.assign("/chat");
  void x;
  void a;
  void loader;
  return null;
}
`,
  "web/packages/shared/src/sample.ts": `import { y } from "@/lib/utils";
import { z } from "../../admin/src/lib/thing";
void y;
void z;
`,
  // Node 테스트가 읽는 파일은 상위 경로 import 를 허용한다(rule-59).
  "web/src/lib/attention.ts": `import { w } from "../components/chat/thing";
void w;
`,
  "web/src/components/sample/long.ts": `export function longOne(items: number[]) {
${Array.from({ length: 160 }, (_, index) => `  items.push(${index});`).join("\n")}
  return items;
}
`,
  // web 밖에는 화면 규칙 없이 저장소 공통 규칙만 건다.
  "scripts/sample.ts": `const value: any = 1;
var old = value;
fetch("/x");
export { old };
`,
};

// [파일, 줄, 규칙, 등급] 으로 적는다. 위 표본에서 나와야 하는 진단 전부다.
const EXPECTED = [
  ["web/src/app/api/sample/route.ts", 2, "eslint(no-restricted-imports)", "error"],
  ["web/src/app/api/sample/route.ts", 3, "fos(workspace-imports)", "error"],
  ["web/src/app/api/sample/route.ts", 6, "fos(no-restricted-syntax)", "error"],
  ["web/src/app/api/sample/route.ts", 9, "fos(no-restricted-syntax)", "error"],
  ["web/src/app/api/sample/route.ts", 12, "fos(no-restricted-syntax)", "error"],
  ["web/src/app/api/sample/route.ts", 13, "fos(no-restricted-syntax)", "error"],
  ["web/src/components/sample/sample.tsx", 1, "fos(workspace-imports)", "error"],
  ["web/src/components/sample/sample.tsx", 2, "fos(workspace-imports)", "error"],
  ["web/src/components/sample/sample.tsx", 3, "fos(workspace-imports)", "error"],
  ["web/src/components/sample/sample.tsx", 6, "eslint(no-restricted-globals)", "error"],
  ["web/src/components/sample/sample.tsx", 7, "fos(no-location-assign-relative-destination)", "warning"],
  ["web/packages/shared/src/sample.ts", 1, "fos(workspace-imports)", "error"],
  ["web/packages/shared/src/sample.ts", 2, "fos(workspace-imports)", "error"],
  ["web/src/components/sample/long.ts", 1, "eslint(max-lines-per-function)", "warning"],
  ["scripts/sample.ts", 1, "typescript(no-explicit-any)", "error"],
  ["scripts/sample.ts", 2, "eslint(no-var)", "error"],
].map((entry) => entry.join(" "));

let workspace: LintWorkspace;

before(() => {
  workspace = createLintWorkspace();
  for (const [file, source] of Object.entries(SAMPLES)) workspace.write(file, source);
});

after(() => workspace.remove());

test("oxlint 설정은 직접 만든 규칙과 selector 규칙을 포함해 표본의 위반을 모두 같은 줄에서 잡고 다른 것은 잡지 않는다", () => {
  const found = workspace
    .lint()
    .map((diagnostic) =>
      [
        diagnostic.filename,
        diagnostic.labels[0]?.span.line ?? 0,
        diagnostic.code,
        diagnostic.severity,
      ].join(" "),
    )
    .sort();

  assert.deepEqual(found, [...EXPECTED].sort());
});
