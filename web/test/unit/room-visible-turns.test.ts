import assert from "node:assert/strict";
import test from "node:test";
import { visibleTurns } from "../../src/components/chat/visible-turns.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";

function turn(id: number, role: Turn["role"], content: string, extra: Partial<Turn> = {}): Turn {
  return { id, role, content, senderName: null, ...extra };
}

const scheduled = (status: Turn["status"]) => [
  turn(1, "SYSTEM", "예약 작업 「뉴스」 을 시작했어요"),
  turn(2, "USER", "오늘 뉴스를 정리해 줘"),
  turn(3, "ASSISTANT", "[SILENT]", { status }),
];

test("알릴 것 없이 끝난 예약 작업 묶음은 시작 알림 줄 한 줄로 접힌다", () => {
  const { visible } = visibleTurns(scheduled("SUCCEEDED"), {});
  assert.deepEqual(
    visible.map((line) => line.turn.content),
    ["예약 작업 「뉴스」 · 알릴 것이 없어 조용히 끝났어요"],
  );
});

test("중지하거나 실패한 예약 답은 [SILENT] 여도 접지 않는다", () => {
  for (const status of ["CANCELLED", "FAILED"] as const) {
    const { visible } = visibleTurns(scheduled(status), {});
    assert.equal(visible.length, 3, status);
  }
});

test("답 뒤에 끼어든 옮긴 줄과 알림 줄은 묶음을 나누지 않고 끼어든 줄로 표시된다", () => {
  const { visible } = visibleTurns(
    [
      turn(10, "USER", "날씨 어때?"),
      turn(11, "SYSTEM", "[옮긴 결과] 「메일 담당」 이 새 메일을 살펴봤어요\n\n새 메일"),
      turn(12, "ASSISTANT", "맑아요"),
      turn(13, "SYSTEM", "다시 연결이 필요해요", { notice: { kind: "CONNECTOR_RECONNECT_REQUIRED", targetType: "CONNECTIONS", targetId: null } }),
    ],
    {},
  );
  assert.deepEqual(
    visible.map((line) => [line.turn.id, line.interjected === true]),
    [
      [10, false],
      [12, false],
      [11, true],
      [13, true],
    ],
  );
  assert.equal(visible.find((line) => line.turn.id === 12)?.afterSystem, false);
});

test("알림 줄 없이 맡긴 답 뒤에 온 결과 답은 질문 없이 연 답으로 보아 다시 생성 단추를 두지 않는다", () => {
  const { visible } = visibleTurns(
    [
      turn(20, "USER", "조사해 줘"),
      turn(21, "ASSISTANT", "조사원에게 맡겼어요", { executionId: 5 }),
      turn(22, "ASSISTANT", "조사 결과를 정리했어요", { executionId: 6 }),
    ],
    {},
  );
  assert.deepEqual(
    visible.map((line) => [line.turn.id, line.afterSystem === true]),
    [
      [20, false],
      [21, false],
      [22, true],
    ],
  );
});

test("앞 질문의 turn 이 답 없이 실패해 사용자 글 바로 뒤에 온 결과 답도 전달 묶음이 붙어 다시 생성 단추를 두지 않는다", () => {
  const { visible } = visibleTurns(
    [
      turn(30, "USER", "오늘 날씨는?"),
      turn(31, "ASSISTANT", "조사 결과를 정리했어요", {
        executionId: 7,
        delivery: { id: 4, status: "DELIVERED" },
      }),
    ],
    {},
  );
  assert.equal(visible.find((line) => line.turn.id === 31)?.afterSystem, true);
});
