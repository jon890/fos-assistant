import assert from "node:assert/strict";
import test from "node:test";
import {
  safeScheduledTasks,
  scheduledTaskLimitNotices,
} from "../../packages/shared/src/lib/connection-scheduled-tasks.ts";

test("상한에 막힌 정기 작업만 한 줄 안내가 되고, 칸이 없거나 다른 상태면 안내가 없다", () => {
  assert.deepEqual(
    scheduledTaskLimitNotices([
      {
        key: "month-end-review",
        title: "말일 지출 리뷰",
        state: "LIMIT_REACHED",
      },
      { key: "weekly", title: "주간 정리", state: "ACTIVE" },
      { key: "paused", title: "멈춘 작업", state: "PAUSED" },
    ]),
    ["예약 작업이 가득 차 「말일 지출 리뷰」 을 켜지 못했어요"],
  );
  assert.deepEqual(scheduledTaskLimitNotices(undefined), []);
  assert.deepEqual(scheduledTaskLimitNotices([]), []);
});

test("연결 응답의 정기 작업 칸은 모양이 맞는 줄만 옮기고, 칸이 없거나 목록이 아니면 빈 목록이다", () => {
  assert.deepEqual(
    safeScheduledTasks([
      {
        key: "month-end-review",
        title: "말일 지출 리뷰",
        state: "LIMIT_REACHED",
        extra: "x",
      },
      { key: "weekly", title: "주간 정리", state: "UNKNOWN" },
      { key: 1, title: "번호 틀림", state: "ACTIVE" },
      null,
    ]),
    [
      {
        key: "month-end-review",
        title: "말일 지출 리뷰",
        state: "LIMIT_REACHED",
      },
    ],
  );
  assert.deepEqual(safeScheduledTasks(undefined), []);
  assert.deepEqual(safeScheduledTasks({ key: "x" }), []);
});
