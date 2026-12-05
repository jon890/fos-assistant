import assert from "node:assert/strict";
import test from "node:test";
import { scheduledTaskLimitNotices } from "../../packages/shared/src/lib/connection-scheduled-tasks.ts";

test("상한에 막힌 정기 작업만 한 줄 안내가 되고, 칸이 없거나 다른 상태면 안내가 없다", () => {
  assert.deepEqual(
    scheduledTaskLimitNotices([
      { key: "month-end-review", title: "말일 지출 리뷰", state: "LIMIT_REACHED" },
      { key: "weekly", title: "주간 정리", state: "ACTIVE" },
      { key: "paused", title: "멈춘 작업", state: "PAUSED" },
    ]),
    ["예약 작업이 가득 차 「말일 지출 리뷰」 을 켜지 못했어요"],
  );
  assert.deepEqual(scheduledTaskLimitNotices(undefined), []);
  assert.deepEqual(scheduledTaskLimitNotices([]), []);
});
