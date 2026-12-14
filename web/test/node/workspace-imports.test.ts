// 코드 규칙: rule-59. web/scripts/workspace-import-rule.mjs 가 패키지 경계를 넘는 import 를 막는지 본다.
import assert from "node:assert/strict";
import { after, test } from "node:test";
import { createLintWorkspace } from "./oxlint-workspace.ts";

const workspace = createLintWorkspace();
after(() => workspace.remove());

const sources = {
  shared: "packages/shared/src/check.ts",
  user: "src/app/settings/check.ts",
  adminPage: "src/app/admin/check.ts",
  adminRoute: "src/app/api/admin/check.ts",
  adminPackage: "packages/admin/src/check.ts",
};

// 표본은 각자 다른 경로에 쓰고 oxlint는 한 번만 실행한다.
let sample = 0;
function samples(paths: string[], snippets: string[]) {
  return paths.flatMap((path) =>
    snippets.map((code) => {
      const file = `web/${path.replace(/\.ts$/, `-${++sample}.ts`)}`;
      workspace.write(file, code);
      return { file, code };
    }),
  );
}

function checkImports(
  title: string,
  files: ReturnType<typeof samples>,
  expected: number,
) {
  test(title, () => {
    for (const { file, code } of files) {
      const errors = diagnostics.filter(
        (d) => d.filename === file && d.code === "fos(workspace-imports)",
      );
      assert.equal(errors.length, expected, `${file} ${code}`);
    }
  });
}

checkImports(
  "공용과 사용자 화면은 관리자 패키지 이름과 하위 경로를 쓸 수 없다",
  samples(
    [sources.shared, sources.user],
    [
      'import "@fos/admin";',
      'export * from "@fos/admin/lib/quality-api.ts";',
      'void import("@fos/admin/lib/quality-api.ts");',
      "void import(`@fos/admin/lib/quality-api.ts`);",
      'type Admin = import("@fos/admin/lib/quality-api.ts").QualityCheck;',
    ],
  ),
  1,
);

checkImports(
  "상대 경로와 앱 별칭으로도 패키지 경계를 넘을 수 없다",
  [
    ...samples(
      [sources.shared],
      ['import "../../admin/src/lib/quality-api.ts";'],
    ),
    ...samples(
      [sources.user],
      [
        'import "../../../packages/admin/src/lib/quality-api.ts";',
        'import "@/../packages/admin/src/lib/quality-api.ts";',
        'import "@/../../admin/src/lib/quality-api.ts";',
      ],
    ),
    ...samples([sources.adminPackage], ['import "@/lib/format";']),
  ],
  1,
);

checkImports(
  "계산해서 만든 모듈 경로는 가져올 수 없다",
  samples(
    [sources.shared],
    ["void import(`@fos/admin/${name}`);", "require(packageName);"],
  ),
  1,
);
checkImports(
  "관리자 라우트는 관리자를, 관리자는 공용 패키지를 가져올 수 있다",
  [
    ...samples(
      [sources.adminPage, sources.adminRoute],
      ['import "@fos/admin/lib/quality-api.ts";'],
    ),
    ...samples([sources.adminPackage], ['import "@fos/shared/lib/format.ts";']),
  ],
  0,
);
checkImports(
  "사용자 화면은 앱 별칭으로 공용 부품을 가져올 수 있다",
  samples([sources.user], ['import "@/components/ui/button";']),
  0,
);

const attention = "web/src/lib/attention.ts";
workspace.write(
  attention,
  'import "../../packages/shared/src/lib/service-time.ts";\n',
);
const diagnostics = workspace.lint();
test("설치 없이 실행하는 Node 검사는 앱에서 공용 소스를 상대 경로로 읽는다", () => {
  assert.deepEqual(
    diagnostics.filter(
      (d) => d.filename === attention && d.severity === "error",
    ),
    [],
  );
});
