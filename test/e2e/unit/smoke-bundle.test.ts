import assert from "node:assert/strict";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { delimiter, join } from "node:path";
import { test } from "node:test";
import { MAIN_CLASS, smokeBundleCommand } from "../smoke-bundle.ts";

test("classpath.txt 의 순서대로 묶음 폴더 아래 경로를 이어 받은 JDK 의 java 명령을 만든다", async (t) => {
  const bundle = await mkdtemp(join(tmpdir(), "smoke-bundle-test-"));
  t.after(() => rm(bundle, { recursive: true, force: true }));
  // 테스트 자원 폴더가 main 자원보다 앞서야 같은 이름의 자원에서 테스트 쪽이 이긴다.
  await writeFile(
    join(bundle, "classpath.txt"),
    "000-test\n001-main\n002-lib.jar\n",
  );

  const [command, args] = smokeBundleCommand(bundle, "/jdk");

  assert.equal(command, join("/jdk", "bin/java"));
  assert.deepEqual(args, [
    "-cp",
    [
      join(bundle, "000-test"),
      join(bundle, "001-main"),
      join(bundle, "002-lib.jar"),
    ].join(delimiter),
    MAIN_CLASS,
  ]);
});

test("묶음 폴더에 classpath.txt 가 없으면 띄우지 않고 실패한다", async (t) => {
  const bundle = await mkdtemp(join(tmpdir(), "smoke-bundle-test-"));
  t.after(() => rm(bundle, { recursive: true, force: true }));

  assert.throws(() => smokeBundleCommand(bundle, "/jdk"), /classpath\.txt/);
});
