import assert from "node:assert/strict";
import test from "node:test";
import {
  createLatestSave,
  type LatestSaveState,
} from "../../src/lib/latest-save.ts";

/** 요청마다 응답을 손으로 끝내는 저장이다. */
function setup() {
  const requests: { value: string; answer: (saved: boolean) => void }[] = [];
  let state: LatestSaveState<string> = {
    shown: "a",
    previous: null,
    failed: false,
  };
  const { choose, dismiss } = createLatestSave(
    "a",
    (value: string) =>
      new Promise<boolean>((resolve) => {
        requests.push({ value, answer: resolve });
      }),
    (next) => {
      state = next;
    },
  );
  /** 가장 최근 요청에 답하고 뒤따르는 처리가 끝날 때까지 기다린다. */
  const answer = async (saved: boolean) => {
    requests.at(-1)!.answer(saved);
    await new Promise((resolve) => setImmediate(resolve));
  };
  return {
    choose,
    dismiss,
    answer,
    sent: () => requests.map(({ value }) => value),
    state: () => state,
  };
}

test("고르면 응답을 기다리지 않고 바로 보이고 앞의 값을 기억한다", async () => {
  const save = setup();
  save.choose("b");
  assert.deepEqual(save.state(), { shown: "b", previous: "a", failed: false });
  await save.answer(true);
  assert.deepEqual(save.state(), { shown: "b", previous: "a", failed: false });
  save.choose("b");
  assert.deepEqual(save.sent(), ["b"], "같은 값은 다시 보내지 않는다");
});

test("저장하는 동안 여러 번 고르면 앞의 요청이 끝난 뒤 마지막 값만 보낸다", async () => {
  const save = setup();
  save.choose("b");
  save.choose("c");
  save.choose("d");
  assert.deepEqual(save.sent(), ["b"]);
  await save.answer(true);
  assert.deepEqual(save.sent(), ["b", "d"]);
  await save.answer(true);
  assert.equal(save.state().shown, "d");
});

test("저장하지 못하면 확인된 값으로 돌아가고 알린다", async () => {
  const save = setup();
  save.choose("b");
  await save.answer(true);
  save.choose("c");
  await save.answer(false);
  assert.deepEqual(save.state(), { shown: "b", previous: null, failed: true });
  save.choose("c");
  assert.equal(save.state().failed, false, "다시 고르면 알림을 지운다");
});

test("본 실패 알림만 지우고 보이는 값과 되돌릴 값은 그대로 둔다", async () => {
  const save = setup();
  save.choose("b");
  save.dismiss();
  assert.deepEqual(save.state(), { shown: "b", previous: "a", failed: false });
  await save.answer(false);
  save.dismiss();
  assert.deepEqual(save.state(), { shown: "a", previous: null, failed: false });
});

test("앞의 요청이 실패해도 기다리던 값이 있으면 돌아가지 않고 그 값을 보낸다", async () => {
  const save = setup();
  save.choose("b");
  save.choose("c");
  await save.answer(false);
  assert.deepEqual(save.sent(), ["b", "c"]);
  assert.equal(save.state().shown, "c");
  await save.answer(false);
  assert.deepEqual(save.state(), { shown: "a", previous: null, failed: true });
});

test("요청이 던지면 저장하지 못한 것으로 보고 다음 값을 다시 보낼 수 있다", async () => {
  const states: LatestSaveState<string>[] = [];
  let sent = 0;
  const { choose } = createLatestSave(
    "a",
    () => {
      sent += 1;
      return Promise.reject(new Error("연결이 끊겼다"));
    },
    (state) => states.push(state),
  );
  choose("b");
  await new Promise((resolve) => setImmediate(resolve));
  assert.deepEqual(states.at(-1), { shown: "a", previous: null, failed: true });
  choose("b");
  assert.equal(sent, 2);
});
