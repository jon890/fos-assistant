import assert from "node:assert/strict";
import test from "node:test";
import {
  visibleTurns,
  withoutQuietScheduled,
} from "../../src/components/chat/visible-turns.ts";
import { failedDeliveryPlaces } from "../../src/lib/task-card-slots.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";

function turn(
  id: number,
  role: Turn["role"],
  content: string,
  extra: Partial<Turn> = {},
): Turn {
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
      turn(
        11,
        "SYSTEM",
        "[옮긴 결과] 「메일 담당」 이 새 메일을 살펴봤어요\n\n새 메일",
      ),
      turn(12, "ASSISTANT", "맑아요"),
      turn(13, "SYSTEM", "다시 연결이 필요해요", {
        notice: {
          kind: "CONNECTOR_RECONNECT_REQUIRED",
          targetType: "CONNECTIONS",
          targetId: null,
        },
      }),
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
});

test("접히거나 숨은 메시지를 가리키는 실패한 결과 전달은 그 앞의 보이는 줄 아래에 두고, 불러오지 않은 메시지면 그리지 않는다", () => {
  const turns = scheduled("SUCCEEDED");
  const { visible } = visibleTurns(turns, {});
  const places = failedDeliveryPlaces(
    [
      { deliveryId: 1, status: "FAILED", afterMessageId: 3 },
      { deliveryId: 2, status: "FAILED", afterMessageId: 99 },
    ],
    turns,
    visible,
  );
  assert.deepEqual(
    [...places.byMessage].map(([id, list]) => [
      id,
      list.map((delivery) => delivery.deliveryId),
    ]),
    [[1, [1]]],
  );
  assert.deepEqual(places.tail, []);
});

test("실패한 뒤 사용자 메시지나 비서 답이 생기면 결과 전달 실패를 그리지 않고, 알림 줄만 생기면 그린다", () => {
  const before = [turn(1, "USER", "맡겨 줘"), turn(2, "ASSISTANT", "맡겼어요")];
  const failed = [
    { deliveryId: 1, status: "FAILED" as const, afterMessageId: 2 },
  ];
  const cases: [Turn, number][] = [
    [turn(3, "USER", "다음 질문"), 0],
    [turn(3, "ASSISTANT", "다시 맡겼어요", { replacesMessageId: 2 }), 0],
    [{ ...turn(0, "USER", "보내는 중"), id: "temp-1" }, 0],
    [turn(3, "SYSTEM", "예약을 바꿨어요"), 1],
  ];
  for (const [later, count] of cases) {
    const turns = [...before, later];
    const { visible } = visibleTurns(turns, {});
    const places = failedDeliveryPlaces(failed, turns, visible);
    assert.equal(
      places.byMessage.size + places.tail.length,
      count,
      later.content,
    );
  }
});

test("실패한 뒤 조용히 접히는 예약 작업만 끝났으면 결과 전달 실패를 계속 그린다", () => {
  const turns = [
    turn(1, "USER", "맡겨 줘"),
    turn(2, "ASSISTANT", "맡겼어요"),
    turn(3, "SYSTEM", "예약 작업 「뉴스」 을 시작했어요"),
    turn(4, "USER", "오늘 뉴스를 정리해 줘"),
    turn(5, "ASSISTANT", "[SILENT]", { status: "SUCCEEDED" }),
  ];
  const { visible } = visibleTurns(turns, {});
  const places = failedDeliveryPlaces(
    [{ deliveryId: 1, status: "FAILED", afterMessageId: 2 }],
    turns,
    visible,
    withoutQuietScheduled(turns),
  );
  assert.deepEqual([...places.byMessage.keys()], [2]);
});

test("조용한 예약 작업의 지시와 답 사이에 알림 줄이 끼어도 대화가 이어진 것으로 세지 않는다", () => {
  const turns = [
    turn(1, "USER", "맡겨 줘"),
    turn(2, "ASSISTANT", "맡겼어요"),
    turn(3, "SYSTEM", "예약 작업 「뉴스」 을 시작했어요"),
    turn(4, "USER", "오늘 뉴스를 정리해 줘"),
    turn(5, "SYSTEM", "다시 연결이 필요해요", {
      notice: {
        kind: "CONNECTOR_RECONNECT_REQUIRED",
        targetType: "CONNECTIONS",
        targetId: null,
      },
    }),
    turn(6, "ASSISTANT", "[SILENT]", { status: "SUCCEEDED" }),
  ];
  assert.deepEqual(
    withoutQuietScheduled(turns).map((line) => line.id),
    [1, 2, 3, 5],
  );
});
