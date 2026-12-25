// 주소로 연 이동을 알아보고 끊는 규칙을 가짜 연결의 사건으로 확인한다. 실제 Chromium 의 동작은 late-redirect.test.ts 가 본다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { Openings } from "../service/openings.ts";
import type { ScreenCdp } from "../service/stream-cdp.ts";

const TAB = "A";
const PAGE = "https://shop.example.org/list?page=2";
const never = new AbortController().signal;

/** 탭마다 붙는 가짜 연결이다. 보낸 명령을 적고, 사건을 손으로 보낸다. */
function setup() {
  const sent: string[] = [];
  const wires: ScreenCdp[] = [];
  let closed = 0;
  const page = { sending: false, stopped: 0 };
  const openings = new Openings(
    async () => {
      const wire = {
        lost: () => {},
        event: () => {},
        close: () => void closed++,
        send: (method: string) => {
          sent.push(method);
          // 이동은 끝날 때까지 답하지 않는다
          return method === "Page.navigate"
            ? new Promise(() => {})
            : Promise.resolve({});
        },
      } as unknown as ScreenCdp;
      wires.push(wire);
      return wire;
    },
    {
      sending: () => page.sending,
      stopped: () => void page.stopped++,
    },
  );
  const request = (
    loaderId: string,
    url = PAGE,
    { method = "GET", type = "Document", frameId = TAB } = {},
  ) =>
    wires.at(-1)!.event("Network.requestWillBeSent", {
      requestId: loaderId,
      loaderId,
      frameId,
      type,
      request: { method, url },
    });
  return {
    openings,
    page,
    sent,
    request,
    event: (method: string, requestId: string) =>
      wires.at(-1)!.event(method, { requestId }),
    closed: () => closed,
    cuts: () => sent.filter((each) => each === "Page.stopLoading").length,
  };
}

test("연 주소의 GET 요청으로 확인한 이동만 끊는다", async () => {
  const cases: [
    string,
    Parameters<ReturnType<typeof setup>["request"]>,
    number,
  ][] = [
    ["연 주소", ["1"], 1],
    ["연 주소의 # 뒤는 요청에 없다", ["1", PAGE], 1],
    ["양식을 다시 보내는 새로고침", ["1", PAGE, { method: "POST" }], 0],
    ["화면이 스스로 연 다른 주소", ["1", PAGE + "&q=1"], 0],
    ["끼워진 화면의 문서", ["1", PAGE, { frameId: "B" }], 0],
    ["그림", ["1", PAGE, { type: "Image" }], 0],
  ];
  for (const [name, request, cuts] of cases) {
    const wire = setup();
    await wire.openings.watch(TAB, PAGE + "#top");
    wire.request(...request);
    assert.equal(await wire.openings.clear(TAB, never), cuts === 1, name);
    assert.equal(wire.cuts(), cuts, name);
  }
});

test("응답이 왔거나 실패했거나 화면의 다른 이동에 밀린 이동은 끊지 않고 지켜보기를 끝낸다", async () => {
  const ends: Record<string, (wire: ReturnType<typeof setup>) => void> = {
    응답: (wire) => wire.event("Network.responseReceived", "1"),
    실패: (wire) => wire.event("Network.loadingFailed", "1"),
    제출: (wire) => wire.request("2", PAGE, { method: "POST" }),
    "같은 주소의 새 이동": (wire) => wire.request("2"),
  };
  for (const [name, end] of Object.entries(ends)) {
    const wire = setup();
    await wire.openings.watch(TAB, PAGE);
    wire.request("1");
    // 리다이렉트는 같은 번호로 다시 와 이동을 끝내지 않는다
    wire.request("1", PAGE + "&next=1");
    end(wire);
    assert.equal(await wire.openings.clear(TAB, never), false, name);
    assert.equal(wire.cuts(), 0, name);
    assert.equal(wire.closed(), 1, name);
  }
});

test("기다리는 사이 응답이 오거나 남길 까닭이 생기거나 요청이 끝나면 끊지 않고, 기다려도 오지 않으면 끊는다", async () => {
  const start = async () => {
    const wire = setup();
    await wire.openings.watch(TAB, PAGE);
    wire.request("1");
    return wire;
  };
  const answered = await start();
  const waiting = answered.openings.clear(TAB, never, () => 5000);
  answered.event("Network.responseReceived", "1");
  assert.equal(await waiting, true, "주소를 다시 읽어야 한다");
  assert.equal(answered.cuts(), 0);

  const kept = await start();
  await kept.openings.clear(
    TAB,
    never,
    () => 0,
    () => true,
  );
  assert.equal(kept.cuts(), 0);

  const cancelled = await start();
  await assert.rejects(
    cancelled.openings.clear(TAB, AbortSignal.timeout(20), () => 5000),
    { message: "deadline exceeded" },
  );
  assert.equal(cancelled.cuts(), 0);

  const silent = await start();
  assert.equal(await silent.openings.clear(TAB, never, () => 20), true);
  assert.equal(silent.cuts(), 1);
  assert.equal(await silent.openings.clear(TAB, never), false);
});

test("사람의 이동은 응답이 아니라 요청이 나간 때에 마쳤다고 보고, 준비하는 사이 탭을 떠났으면 보내지 않는다", async () => {
  const { openings, sent, request, closed } = setup();
  const open = (allowed: boolean) =>
    openings.open(
      TAB,
      "Page.navigate",
      { url: PAGE },
      undefined,
      () => allowed,
    );
  assert.equal(await open(false), false);
  assert.ok(!sent.includes("Page.navigate"));
  assert.equal(closed(), 1);
  let done = false;
  const opening = open(true).then((result) => {
    done = true;
    return result;
  });
  await new Promise((resolve) => setTimeout(resolve, 20));
  assert.equal(done, false, "떠나기 확인 창에 멈춘 동안에는 끝나지 않는다");
  request("1");
  assert.equal(await opening, true);
});

test("앞 화면의 제출이 응답을 기다리면 끊지 않고 계속 지켜보다가, 제출이 끝난 뒤의 차례가 끊고 끊었다고 알린다", async () => {
  const { openings, page, request, cuts, closed } = setup();
  await openings.watch(TAB, PAGE);
  request("1");
  page.sending = true;
  assert.equal(await openings.clear(TAB, never), true);
  assert.deepEqual([cuts(), page.stopped, closed()], [0, 0, 0]);
  page.sending = false;
  assert.equal(await openings.clear(TAB, never), true);
  assert.deepEqual([cuts(), page.stopped, closed()], [1, 1, 1]);
});
