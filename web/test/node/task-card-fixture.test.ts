import assert from "node:assert/strict";
import { resolve } from "node:path";
import test from "node:test";
import ts from "../../node_modules/typescript/lib/typescript.js";

test("브라우저 테스트의 카드 대역이 화면 타입의 필수 필드를 모두 채운다", () => {
  const web = resolve(import.meta.dirname, "../..");
  const configFile = resolve(web, "tsconfig.json");
  const config = ts.readConfigFile(configFile, ts.sys.readFile);
  assert.equal(config.error, undefined);
  const { options, errors } = ts.parseJsonConfigFileContent(
    config.config,
    ts.sys,
    web,
  );
  assert.deepEqual(errors, []);

  // 웹의 기본 타입 검사는 test/를 제외한다. 카드 대역을 검사 시작 파일로 직접 넣는다.
  const program = ts.createProgram({
    rootNames: [resolve(web, "test/browser/task-card-fixture.ts")],
    options: { ...options, incremental: false },
  });
  const diagnostics = ts.getPreEmitDiagnostics(program);
  assert.equal(
    ts.formatDiagnostics(diagnostics, {
      getCanonicalFileName: (fileName) => fileName,
      getCurrentDirectory: () => web,
      getNewLine: () => "\n",
    }),
    "",
  );
});
