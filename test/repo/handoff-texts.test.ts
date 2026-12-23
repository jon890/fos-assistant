/**
 * 넘기기 종류마다 카드 제목과 마침 글을 서버(`HandoffNeed`)와 웹(`HANDOFF_TEXT`)이 함께 갖는다.
 * 한쪽만 바꾸면 같은 단추를 눌러도 웹이 보낸 글과 서버가 이어 가며 준 글이 달라지므로, 종류와 글이 모두 같은지 본다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import {
  HANDOFF_OTHERS_KEPT,
  HANDOFF_TEXT,
} from "../../web/src/lib/handoff.ts";

const ROOT = join(import.meta.dirname, "..", "..");
const ENUM_FILE =
  "backend/core/src/main/java/com/bifos/assistant/connector/action/domain/type/HandoffNeed.java";
const source = readFileSync(join(ROOT, ENUM_FILE), "utf8");

/** 표의 한 줄에서 종류, 제목, 마침 글을 읽는다. */
function serverTexts(): Record<string, { title: string; done: string }> {
  const rows = source.matchAll(
    /^\s+([A-Z_]+)\("[a-z_]+",\s*(?:true|false),\s*"([^"]+)",\s*"[^"]+",\s*Place\.[A-Z_]+,\s*"([^"]+)",\s*AfterDone\./gm,
  );
  return Object.fromEntries(
    [...rows].map(([, need, title, done]) => [need, { title, done }]),
  );
}

test("넘기기 종류마다 서버와 웹의 카드 제목과 마침 글이 같다", () => {
  const server = serverTexts();
  assert.ok(
    Object.keys(server).length > 0,
    `${ENUM_FILE} 에서 표를 읽지 못했다. enum 상수의 모양이 바뀌었는지 본다`,
  );
  assert.deepEqual(server, HANDOFF_TEXT);
});

test("다른 일은 두라는 끝 말이 서버와 웹에서 같다", () => {
  const found = /String OTHERS_KEPT = "([^"]*)";/.exec(source);
  assert.ok(found, `${ENUM_FILE} 에 OTHERS_KEPT 가 없다`);
  assert.equal(found[1], HANDOFF_OTHERS_KEPT);
});
