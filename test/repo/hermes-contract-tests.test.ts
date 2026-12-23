// Hermes 소스를 대조하는 테스트는 HERMES_SOURCE 가 없으면 건너뛰고, 그 값은 check-hermes-contract.ts 가 목록의 파일에만 준다.
// 목록에서 빠진 파일은 CI 에서 늘 건너뛴 채 통과하므로 여기서 막는다.
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { basename, join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { CONTRACT_TESTS } from "../../scripts/checks/check-hermes-contract.ts";

const TESTS = fileURLToPath(new URL("../../hermes/tests", import.meta.url));

test("HERMES_SOURCE 를 읽는 hermes/tests 의 파일은 모두 check-hermes-contract.ts 의 CONTRACT_TESTS 에 있다", () => {
  // 설명 글에 적은 이름은 세지 않고, 환경 변수 이름으로 쓴 따옴표 문자열만 본다.
  const readers = readdirSync(TESTS, { recursive: true, encoding: "utf8" })
    .filter((file) => file.endsWith(".py"))
    .filter((file) =>
      /["']HERMES_SOURCE["']/.test(readFileSync(join(TESTS, file), "utf8")),
    );
  assert.notEqual(
    readers.length,
    0,
    "HERMES_SOURCE 를 읽는 파일을 하나도 찾지 못했다. 환경 변수 이름이 바뀌었으면 이 검사도 고친다",
  );
  assert.deepEqual(
    readers.filter((file) => !CONTRACT_TESTS.includes(basename(file))),
    [],
    "CONTRACT_TESTS 에 없어 CI 에서 늘 건너뛰는 파일이다. scripts/checks/check-hermes-contract.ts 의 목록에 넣는다",
  );
});
