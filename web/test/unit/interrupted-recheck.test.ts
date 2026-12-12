import assert from "node:assert/strict";
import { test } from "node:test";
import {
  INTERRUPTED_RECHECK_ATTEMPTS,
  INTERRUPTED_RECHECK_INTERVAL_MS,
  recheckUntilKnown,
} from "../../src/components/chat/interrupted-recheck.ts";

/** 기다림을 건너뛰고 기다린 시간만 모은다. */
function recordWaits() {
  const waits: number[] = [];
  return {
    waits,
    wait: async (ms: number) => {
      waits.push(ms);
    },
  };
}

test("서버에 닿지 못하는 동안 다시 묻다가 닿으면 그 답을 돌려준다", async () => {
  const { waits, wait } = recordWaits();
  const answers = [null, null, "answered"];
  let asked = 0;
  const known = await recheckUntilKnown(async () => answers[asked++] ?? null, {
    wait,
  });
  assert.equal(known, "answered");
  assert.equal(asked, 3);
  assert.deepEqual(waits, [
    INTERRUPTED_RECHECK_INTERVAL_MS,
    INTERRUPTED_RECHECK_INTERVAL_MS,
  ]);
});

test("처음 물음에 답을 알면 기다리지 않는다", async () => {
  const { waits, wait } = recordWaits();
  const known = await recheckUntilKnown(async () => "missing", { wait });
  assert.equal(known, "missing");
  assert.deepEqual(waits, []);
});

test("끝내 닿지 않으면 상한만큼만 묻고 모른다고 돌려준다", async () => {
  const { waits, wait } = recordWaits();
  let asked = 0;
  const known = await recheckUntilKnown(
    async () => {
      asked += 1;
      return null;
    },
    { wait },
  );
  assert.equal(known, null);
  assert.equal(asked, INTERRUPTED_RECHECK_ATTEMPTS);
  assert.equal(waits.length, INTERRUPTED_RECHECK_ATTEMPTS - 1);
});

test("다시 묻는 기간은 웹 서버가 다시 뜨는 동안을 넘고 몇 분을 넘지 않는다", () => {
  const total = INTERRUPTED_RECHECK_ATTEMPTS * INTERRUPTED_RECHECK_INTERVAL_MS;
  assert.ok(total >= 60_000, `다시 묻는 기간이 ${total}ms 로 너무 짧다`);
  assert.ok(total <= 5 * 60_000, `다시 묻는 기간이 ${total}ms 로 너무 길다`);
});
