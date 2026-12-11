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

let sample = 0;

/** web/ 기준 경로 filePath 에 code 를 두고 import 경계 규칙의 진단만 낸다. 경우마다 다른 파일에 쓴다. */
function errors(filePath: string, code: string) {
  const file = `web/${filePath.replace(/\.ts$/, `-${(sample += 1)}.ts`)}`;
  workspace.write(file, code);
  return workspace
    .lint([file])
    .filter((diagnostic) => diagnostic.code === "fos(workspace-imports)");
}

test("공용과 사용자 화면은 관리자 패키지 이름과 하위 경로를 쓸 수 없다", () => {
  for (const file of [sources.shared, sources.user]) {
    assert.equal(errors(file, 'import "@fos/admin";').length, 1);
    assert.equal(
      errors(file, 'export * from "@fos/admin/lib/quality-api.ts";').length,
      1,
    );
    assert.equal(
      errors(file, 'void import("@fos/admin/lib/quality-api.ts");').length,
      1,
    );
    assert.equal(
      errors(file, "void import(`@fos/admin/lib/quality-api.ts`);").length,
      1,
    );
    assert.equal(
      errors(
        file,
        'type Admin = import("@fos/admin/lib/quality-api.ts").QualityCheck;',
      ).length,
      1,
    );
  }
});

test("상대 경로와 앱 별칭으로도 패키지 경계를 넘을 수 없다", () => {
  assert.equal(
    errors(sources.shared, 'import "../../admin/src/lib/quality-api.ts";')
      .length,
    1,
  );
  assert.equal(
    errors(
      sources.user,
      'import "../../../packages/admin/src/lib/quality-api.ts";',
    ).length,
    1,
  );
  assert.equal(
    errors(sources.user, 'import "@/../packages/admin/src/lib/quality-api.ts";')
      .length,
    1,
  );
  assert.equal(
    errors(sources.user, 'import "@/../../admin/src/lib/quality-api.ts";')
      .length,
    1,
  );
  assert.equal(
    errors(sources.adminPackage, 'import "@/lib/format";').length,
    1,
  );
});

test("계산해서 만든 모듈 경로는 가져올 수 없다", () => {
  assert.equal(
    errors(sources.shared, "void import(`@fos/admin/${name}`);").length,
    1,
  );
  assert.equal(errors(sources.user, "require(packageName);").length, 1);
});

test("관리자 라우트는 관리자를, 관리자는 공용 패키지를 가져올 수 있다", () => {
  for (const file of [sources.adminPage, sources.adminRoute]) {
    assert.deepEqual(
      errors(file, 'import "@fos/admin/lib/quality-api.ts";'),
      [],
    );
  }
  assert.deepEqual(
    errors(sources.adminPackage, 'import "@fos/shared/lib/format.ts";'),
    [],
  );
});

test("사용자 화면은 앱 별칭으로 공용 부품을 가져올 수 있다", () => {
  assert.deepEqual(
    errors(sources.user, 'import "@/components/ui/button";'),
    [],
  );
});

test("설치 없이 실행하는 Node 검사는 앱에서 공용 소스를 상대 경로로 읽는다", () => {
  workspace.write(
    "web/src/lib/attention.ts",
    'import "../../packages/shared/src/lib/service-time.ts";\n',
  );
  const found = workspace
    .lint(["web/src/lib/attention.ts"])
    .filter((diagnostic) => diagnostic.severity === "error");
  assert.deepEqual(found, []);
});
