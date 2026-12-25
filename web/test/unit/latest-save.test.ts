import assert from "node:assert/strict";
import test from "node:test";
import {
  createLatestSave,
  type LatestSaveState,
} from "../../src/lib/latest-save.ts";

/** 요청마다 응답을 손으로 끝내는 저장이다. */
function setup() {
  const requests: {
    value: string;
    answer: (stored: string | null) => void;
  }[] = [];
  let state: LatestSaveState<string> = {
    shown: "a",
    previous: null,
    failed: false,
  };
  const { choose, align, dismiss } = createLatestSave(
    "a",
    (value: string) =>
      new Promise<string | null>((resolve) => {
        requests.push({ value, answer: resolve });
      }),
    (next) => {
      state = next;
    },
  );
  /** 가장 최근 요청에 답하고 뒤따르는 처리가 끝날 때까지 기다린다. */
  const answer = async (saved: boolean) => {
    const { value } = requests.at(-1)!;
    await answerStored(saved ? value : null);
  };
  const answerStored = async (stored: string | null) => {
    requests.at(-1)!.answer(stored);
    await new Promise((resolve) => setImmediate(resolve));
  };
  return {
    choose,
    dismiss,
    answer,
    answerStored,
    /** 맞추는 요청을 보낸다. 보낸 목록에는 `맞추기` 로 남는다. */
    align: () =>
      align(
        () =>
          new Promise<string | null>((resolve) => {
            requests.push({ value: "맞추기", answer: resolve });
          }),
      ),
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

test("응답을 받지 못해 서버의 값을 다시 읽었으면 그 값에 맞춘다", async () => {
  const save = setup();
  save.choose("b");
  await save.answerStored("b");
  assert.deepEqual(
    save.state(),
    { shown: "b", previous: "a", failed: false },
    "읽어 보니 저장돼 있으면 저장한 것이다",
  );
  save.choose("c");
  await save.answerStored("d");
  assert.deepEqual(save.state(), { shown: "d", previous: null, failed: true });
  save.choose("c");
  await save.answer(false);
  assert.equal(save.state().shown, "d", "읽은 값이 확인된 값이 된다");
});

test("맞춘 값이 보이는 값과 다르면 알림 없이 그 값으로 바꾼다", async () => {
  const save = setup();
  save.align();
  await save.answerStored("b");
  assert.deepEqual(save.state(), { shown: "b", previous: null, failed: false });
  save.choose("c");
  await save.answer(false);
  assert.equal(save.state().shown, "b", "맞춘 값이 확인된 값이 된다");
});

test("맞추지 못하면 화면을 그대로 두고 알리지 않는다", async () => {
  const save = setup();
  save.align();
  await save.answerStored(null);
  assert.deepEqual(save.state(), { shown: "a", previous: null, failed: false });
});

test("맞추는 동안 고르면 맞추기가 끝난 뒤 고른 값을 보내고, 맞춘 값으로 덮지 않는다", async () => {
  const save = setup();
  save.align();
  save.choose("b");
  save.choose("c");
  assert.deepEqual(save.sent(), ["맞추기"]);
  assert.equal(save.state().shown, "c");
  await save.answerStored("d");
  assert.deepEqual(save.sent(), ["맞추기", "c"]);
  assert.equal(save.state().shown, "c");
  await save.answer(false);
  assert.deepEqual(save.state(), { shown: "d", previous: null, failed: true });
});

test("맞추는 동안 골랐다가 처음 값으로 되돌려도 서버의 값과 다르면 저장한다", async () => {
  const save = setup();
  save.align();
  save.choose("b");
  save.choose("a");
  await save.answerStored("d");
  assert.deepEqual(save.sent(), ["맞추기", "a"]);
  await save.answer(true);
  assert.equal(save.state().shown, "a");
});

test("저장하는 동안에는 맞추는 요청을 겹쳐 보내지 않는다", () => {
  const save = setup();
  save.choose("b");
  save.align();
  assert.deepEqual(save.sent(), ["b"]);
});
