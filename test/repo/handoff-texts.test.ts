/**
 * 넘기기 종류마다 카드 제목을 서버(`HandoffNeed`)와 웹(`HANDOFF_TITLE`)이 함께 갖는다.
 * 한쪽만 바꾸면 알림과 카드의 제목이 달라지므로 종류와 제목이 모두 같은지 본다. 마침 글은 서버만 갖는다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import {
  HANDOFF_OTHERS_KEPT,
  HANDOFF_PRESS_AGAIN,
  HANDOFF_TITLE,
} from "../../web/src/lib/handoff.ts";

const ROOT = join(import.meta.dirname, "..", "..");
const ENUM_FILE =
  "backend/core/src/main/java/com/bifos/assistant/connector/action/domain/type/HandoffNeed.java";
const source = readFileSync(join(ROOT, ENUM_FILE), "utf8");

/** 표의 한 줄에서 종류와 제목을 읽는다. */
function serverTitles(): Record<string, string> {
  const rows = source.matchAll(
    /^\s+([A-Z_]+)\("[a-z_]+",\s*(?:true|false),\s*"([^"]+)",\s*"[^"]+",\s*Place\.[A-Z_]+,\s*"[^"]+",\s*Tab\./gm,
  );
  return Object.fromEntries([...rows].map(([, need, title]) => [need, title]));
}

test("넘기기 종류마다 서버와 웹의 카드 제목이 같다", () => {
  const server = serverTitles();
  assert.ok(
    Object.keys(server).length > 0,
    `${ENUM_FILE} 에서 표를 읽지 못했다. enum 상수의 모양이 바뀌었는지 본다`,
  );
  assert.deepEqual(server, HANDOFF_TITLE);
});

test("다른 일은 두라는 끝 말이 서버와 웹에서 같다", () => {
  const found = /String OTHERS_KEPT = "([^"]*)";/.exec(source);
  assert.ok(found, `${ENUM_FILE} 에 OTHERS_KEPT 가 없다`);
  assert.equal(found[1], HANDOFF_OTHERS_KEPT);
});

test("이어 가지 못해 카드를 남겼다는 알림 줄이 서버와 웹에서 같아 감춘 카드가 다시 보인다", () => {
  const file =
    "backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/HandoffButtons.java";
  const found = /String PRESS_AGAIN = "([^"]*)";/.exec(
    readFileSync(join(ROOT, file), "utf8"),
  );
  assert.ok(found, `${file} 에 PRESS_AGAIN 이 없다`);
  assert.equal(found[1], HANDOFF_PRESS_AGAIN);
});
