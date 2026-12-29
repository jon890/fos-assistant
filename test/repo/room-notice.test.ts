import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import test from "node:test";
import {
  ROOM_RESULT_HEAD,
  ROOM_SUMMARY_TITLE,
  ROOM_TRANSFER_HEAD,
  SCHEDULED_SILENT,
  isRoomInterjection,
  quietScheduledLine,
  roomResultOf,
  roomResultText,
  roomSummaryOf,
  roomTransferOf,
  scheduledStartOf,
} from "../../web/src/lib/room.ts";

const ROOM_CONTEXT = join(
  import.meta.dirname,
  "../../backend/core/src/main/java/com/bifos/assistant/chat/room/application/RoomContext.java",
);
const ROOM_LINES = join(
  import.meta.dirname,
  "../../backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomLines.java",
);
const ROOM_RESULTS = join(
  import.meta.dirname,
  "../../backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/RoomResults.java",
);
const FIXTURES = join(import.meta.dirname, "fixtures");
const TASK_RUN_STARTER = join(
  import.meta.dirname,
  "../../backend/core/src/main/java/com/bifos/assistant/task/application/TaskRunStarter.java",
);

test("대화방 요약 줄의 첫 줄은 backend 의 RoomContext.NOTICE_TITLE 과 같다", async () => {
  const source = await readFile(ROOM_CONTEXT, "utf8");
  const match = /NOTICE_TITLE = "([^"]+)";/.exec(source);
  assert.ok(match, "RoomContext 에서 NOTICE_TITLE 을 찾지 못했다");
  assert.equal(match[1], ROOM_SUMMARY_TITLE);
});

test("요약 줄이면 첫 줄과 빈 줄 뒤의 요약을 돌려주고 다른 알림 줄은 null 이다", () => {
  assert.equal(
    roomSummaryOf(`${ROOM_SUMMARY_TITLE}\n\n등산 준비를 이야기했다`),
    "등산 준비를 이야기했다",
  );
  assert.equal(roomSummaryOf("맡긴 일의 결과를 다시 전해요"), null);
  assert.equal(roomSummaryOf(ROOM_SUMMARY_TITLE), null);
});

test("옮긴 줄의 머리와 예약 작업의 시작 알림 줄, [SILENT] 표시는 backend 와 같다", async () => {
  const lines = await readFile(ROOM_LINES, "utf8");
  assert.equal(
    /TRANSFER_HEAD = "([^"]+)";/.exec(lines)?.[1],
    ROOM_TRANSFER_HEAD,
  );
  const starter = await readFile(TASK_RUN_STARTER, "utf8");
  assert.equal(
    /NOTHING_TO_REPORT = "([^"]+)";/.exec(starter)?.[1],
    SCHEDULED_SILENT,
  );
  const notice = /"예약 작업 「" \+ prepared\.title\(\) \+ "([^"]+)"/.exec(
    starter,
  )?.[1];
  assert.equal(notice, "」 을 시작했어요");
  assert.equal(scheduledStartOf(`예약 작업 「뉴스 요약${notice}`), "뉴스 요약");
  const last =
    /"예약 작업 「" \+ prepared\.title\(\) \+ "([^"]+마지막[^"]+)"/.exec(
      starter,
    )?.[1];
  assert.equal(last, "」 의 마지막 실행을 시작했어요. ");
  assert.equal(
    scheduledStartOf(
      `예약 작업 「뉴스 요약${last}1월 10일까지라 다음에는 하지 않아요`,
    ),
    "뉴스 요약",
  );
});

test("옮긴 줄이면 첫 줄과 답 전문을 나누고, 알림 줄이나 옮긴 줄만 끼어든 줄이다", () => {
  const content = `${ROOM_TRANSFER_HEAD}「Gmail 담당」 이 새 메일을 살펴봤어요\n\n새 메일 둘\n\n둘째 문단`;
  assert.deepEqual(roomTransferOf(content), {
    title: "「Gmail 담당」 이 새 메일을 살펴봤어요",
    body: "새 메일 둘\n\n둘째 문단",
  });
  assert.equal(roomTransferOf("살펴봤지만 새로 알릴 것이 없어요"), null);
  assert.equal(isRoomInterjection({ role: "SYSTEM", content }), true);
  assert.equal(
    isRoomInterjection({
      role: "SYSTEM",
      content: "Gmail 다시 연결이 필요해요",
      notice: { kind: "CONNECTOR_RECONNECT_REQUIRED" },
    }),
    true,
  );
  assert.equal(
    isRoomInterjection({
      role: "SYSTEM",
      content: "예약 작업 「뉴스」 을 시작했어요",
    }),
    false,
  );
  assert.equal(isRoomInterjection({ role: "ASSISTANT", content }), false);
  assert.equal(
    quietScheduledLine("예약 작업 「뉴스」 을 시작했어요"),
    "예약 작업 「뉴스」 · 알릴 것이 없어 조용히 끝났어요",
  );
  assert.equal(
    quietScheduledLine(
      "예약 작업 「뉴스」 의 마지막 실행을 시작했어요. 1월 10일까지라 다음에는 하지 않아요",
    ),
    "예약 작업 「뉴스」 · 알릴 것이 없어 조용히 끝났어요. 1월 10일까지라 다음에는 하지 않아요",
  );
});

test("결과 메시지의 머리와 읽지 못한 글은 backend 와 같고, 같은 표본의 읽을 수 있는 글도 같다", async () => {
  const lines = await readFile(ROOM_LINES, "utf8");
  assert.equal(/RESULT_HEAD = "([^"]+)";/.exec(lines)?.[1], ROOM_RESULT_HEAD);
  const results = await readFile(ROOM_RESULTS, "utf8");
  assert.equal(
    /UNREADABLE = "([^"]+)";/.exec(results)?.[1],
    "결과를 보이지 못했어요",
  );
  const json = (
    await readFile(join(FIXTURES, "room-result.json"), "utf8")
  ).trim();
  const expected = (
    await readFile(join(FIXTURES, "room-result.txt"), "utf8")
  ).trimEnd();
  assert.equal(roomResultText(`${ROOM_RESULT_HEAD}${json}`), expected);
});

test("읽지 못한 JSON 과 모르는 버전은 결과를 보이지 못했다는 글이고, 결과 메시지는 끼어든 줄이다", () => {
  assert.deepEqual(roomResultOf(`${ROOM_RESULT_HEAD}{깨진`), {
    unreadable: true,
  });
  assert.deepEqual(roomResultOf(`${ROOM_RESULT_HEAD}{"v":2,"lines":[]}`), {
    unreadable: true,
  });
  assert.equal(
    roomResultText(`${ROOM_RESULT_HEAD}{"v":2}`),
    "결과를 보이지 못했어요",
  );
  assert.equal(roomResultOf("살펴봤지만 새로 알릴 것이 없어요"), null);
  assert.equal(
    isRoomInterjection({
      role: "SYSTEM",
      content: `${ROOM_RESULT_HEAD}{"v":1}`,
    }),
    true,
  );
});
