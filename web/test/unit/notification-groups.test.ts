import assert from "node:assert/strict";
import { test } from "node:test";
import { groupNotifications } from "../../packages/shared/src/lib/notification-groups.ts";
import type { NotificationView } from "../../src/lib/notification.ts";

/** 서비스 시간대의 시각에 생긴 알림이다 */
function at(local: string, quiet = true): NotificationView {
  return {
    id: local,
    kind: "TASK_SUCCEEDED",
    title: local,
    body: "",
    targetType: null,
    targetId: null,
    createdAt: new Date(`${local}:00+09:00`).toISOString(),
    createdInQuietHours: quiet,
    readAt: null,
  };
}

/** 목록을 읽은 때다 */
const NOW = new Date("2026-12-24T21:30:00+09:00");

/** 묶음마다 이름과 줄의 시각을 적는다 */
function grouped(...items: NotificationView[]) {
  return groupNotifications(items, NOW).map((group) => [
    group.name,
    ...group.items.map((item) => item.title),
  ]);
}

test("조용한 시간의 묶음은 20시부터 9시 전까지 밤사이, 그 밖에는 조용한 시간이라고 한다", () => {
  assert.deepEqual(
    grouped(
      at("2026-12-24T20:00"),
      at("2026-12-24T19:59"),
      at("2026-12-24T09:00"),
      at("2026-12-24T08:59"),
    ),
    [
      ["밤사이", "2026-12-24T20:00"],
      ["조용한 시간", "2026-12-24T19:59", "2026-12-24T09:00"],
      ["밤사이", "2026-12-24T08:59"],
    ],
  );
});

test("밤사이는 자정을 넘어 한 묶음이고, 밤이나 날이 다르면 묶음을 나눈다", () => {
  assert.deepEqual(
    grouped(
      at("2026-12-24T01:00"),
      at("2026-12-23T23:00"),
      at("2026-12-23T02:00"),
      at("2026-12-22T14:00"),
      at("2026-12-21T14:00"),
    ),
    [
      ["밤사이", "2026-12-24T01:00", "2026-12-23T23:00"],
      ["12월 22일 밤사이", "2026-12-23T02:00"],
      ["12월 22일 조용한 시간", "2026-12-22T14:00"],
      ["12월 21일 조용한 시간", "2026-12-21T14:00"],
    ],
  );
});

test("조용한 시간이 아닐 때 온 알림은 밤에 왔어도 오늘, 어제, 날짜로 묶는다", () => {
  assert.deepEqual(
    grouped(
      at("2026-12-24T21:00", false),
      at("2026-12-24T00:00", false),
      at("2026-12-23T23:59", false),
      at("2026-12-22T12:00", false),
    ),
    [
      ["오늘", "2026-12-24T21:00", "2026-12-24T00:00"],
      ["어제", "2026-12-23T23:59"],
      ["12월 22일", "2026-12-22T12:00"],
    ],
  );
});

test("아직 끝나지 않은 조용한 시간에 온 알림은 밤사이가 아니라 날짜로 묶는다", () => {
  const groups = groupNotifications(
    [at("2026-12-24T01:00"), at("2026-12-23T22:00"), at("2026-12-23T03:00")],
    new Date("2026-12-24T01:30:00+09:00"),
    new Date("2026-12-23T22:00:00+09:00"),
  );
  assert.deepEqual(
    groups.map((group) => [group.name, group.quiet]),
    [
      ["오늘", false],
      ["어제", false],
      ["12월 22일 밤사이", true],
    ],
  );
});
