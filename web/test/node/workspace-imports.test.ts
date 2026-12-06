import assert from "node:assert/strict";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { ESLint } from "../../node_modules/eslint/lib/api.js";

const eslint = new ESLint({ cwd: fileURLToPath(new URL("../..", import.meta.url)) });
const sources = {
  shared: "packages/shared/src/check.ts",
  user: "src/app/settings/check.ts",
  adminPage: "src/app/admin/check.ts",
  adminRoute: "src/app/api/admin/check.ts",
  adminPackage: "packages/admin/src/check.ts",
};

async function errors(filePath: string, code: string) {
  const [result] = await eslint.lintText(code, { filePath });
  return result.messages.filter(({ ruleId }) => ruleId === "workspace/imports");
}

test("공용과 사용자 화면은 관리자 패키지 이름과 하위 경로를 쓸 수 없다", async () => {
  for (const file of [sources.shared, sources.user]) {
    assert.equal((await errors(file, 'import "@fos/admin";')).length, 1);
    assert.equal((await errors(file, 'export * from "@fos/admin/lib/quality-api.ts";')).length, 1);
    assert.equal((await errors(file, 'void import("@fos/admin/lib/quality-api.ts");')).length, 1);
    assert.equal((await errors(file, 'void import(`@fos/admin/lib/quality-api.ts`);')).length, 1);
    assert.equal((await errors(file, 'type Admin = import("@fos/admin/lib/quality-api.ts").QualityCheck;')).length, 1);
  }
});

test("상대 경로와 앱 별칭으로도 패키지 경계를 넘을 수 없다", async () => {
  assert.equal((await errors(sources.shared, 'import "../../admin/src/lib/quality-api.ts";')).length, 1);
  assert.equal((await errors(sources.user, 'import "../../../packages/admin/src/lib/quality-api.ts";')).length, 1);
  assert.equal((await errors(sources.user, 'import "@/../packages/admin/src/lib/quality-api.ts";')).length, 1);
  assert.equal((await errors(sources.user, 'import "@/../../admin/src/lib/quality-api.ts";')).length, 1);
  assert.equal((await errors(sources.adminPackage, 'import "@/lib/format";')).length, 1);
});

test("계산해서 만든 모듈 경로는 가져올 수 없다", async () => {
  assert.equal((await errors(sources.shared, 'void import(`@fos/admin/${name}`);')).length, 1);
  assert.equal((await errors(sources.user, 'require(packageName);')).length, 1);
});

test("관리자 라우트는 관리자를, 관리자는 공용 패키지를 가져올 수 있다", async () => {
  for (const file of [sources.adminPage, sources.adminRoute]) {
    assert.deepEqual(await errors(file, 'import "@fos/admin/lib/quality-api.ts";'), []);
  }
  assert.deepEqual(await errors(sources.adminPackage, 'import "@fos/shared/lib/format.ts";'), []);
});

test("사용자 화면은 앱 별칭으로 공용 부품을 가져올 수 있다", async () => {
  assert.deepEqual(await errors(sources.user, 'import "@/components/ui/button";'), []);
});

test("설치 없이 실행하는 Node 검사는 앱에서 공용 소스를 상대 경로로 읽는다", async () => {
  const [result] = await eslint.lintText(
    'import "../../packages/shared/src/lib/service-time.ts";',
    { filePath: "src/lib/attention.ts" },
  );
  assert.equal(result.errorCount, 0);
});
