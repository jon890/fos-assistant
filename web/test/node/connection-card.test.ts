import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType } from "react";
import {
  act,
  answerRequests,
  loadMounted,
  mount,
  pass,
  setVisible,
  settle,
  type Asked,
  type Screen,
} from "./mounted-screen.ts";

/**
 * 대화의 연결 카드가 저장을 거절당하거나 처음 읽지 못했을 때, 칸이 없는 플러그인일 때 무엇을 보이고 언제 끝났다고 알리는지 실제 부품으로 본다.
 * 칸의 배치와 단추 연결의 새 창, 카드를 닫고 대화를 이어 가는 것은 connection-card.spec.ts 가 본다.
 */

const { ConnectionCard } = loadMounted<{
  ConnectionCard: ComponentType<Record<string, unknown>>;
}>("src/components/chat/connection-card.tsx");

const TOKEN = "github_pat_FAKE_CARD_0000000000";
const CARD = {
  connectorId: "career",
  connectorTitle: "커리어",
  status: "READY",
  saved: false,
  available: true,
  oauth: { provider: "github", ready: false, fields: ["github_token"] },
  fields: [
    {
      key: "github_token",
      label: "GitHub token",
      description: "저장소 하나의 권한만 가진 token 입니다.",
      secret: true,
      required: false,
      pattern: null,
      options: false,
      guideUrl: "https://example.com/settings/tokens/new",
      guideText: null,
    },
  ],
  examples: ["커리어 기록 찾기"],
  actionSummary: "DIRECT",
  secretCopied: false,
};
const FIELDLESS = {
  ...CARD,
  oauth: null,
  fields: [],
  examples: [],
  actionSummary: "READ_ONLY",
};
const BASE = "/api/chat/conversations/room/handoffs/h1/connection";
/** 저장을 알아챈 뒤 카드를 닫기까지보다 넉넉한 시간이다. */
const AFTER_DONE_MS = 5_000;

/** 알림으로 온 것처럼 펼친 카드를 띄운다. 끝났거나 그만두면 그 결과를 `done` 에 모은다. */
async function open(t: TestContext, answer: (asked: Asked) => unknown) {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const asked = answerRequests(t, answer);
  const done: string[] = [];
  const screen = await mount(
    t,
    createElement(ConnectionCard, {
      conversationId: "room",
      handoff: {
        handoffId: "h1",
        connectorId: "career",
        connectorTitle: "커리어",
        need: "CONNECTION",
        tab: null,
        createdAt: "2026-12-03T00:00:00Z",
      },
      jump: true,
      onDone: (_: unknown, action: { outcome: string }) => {
        done.push(action.outcome);
        return Promise.resolve({ closed: true });
      },
    }),
  );
  return { asked, done, screen };
}

const notices = (screen: Screen) =>
  screen.all((node) => node.getAttribute("data-slot") === "notice");
const labels = (screen: Screen) => screen.buttons().map(({ text }) => text);

/** 화면이 그린 값을 가진 입력 칸이다. */
function input(screen: Screen) {
  const [field, ...others] = screen.tags("input");
  assert.ok(field && others.length === 0, "입력 칸이 하나가 아니다");
  const key = Object.keys(field.root).find((name) =>
    name.startsWith("__reactProps$"),
  )!;
  return (
    field.root as unknown as Record<
      string,
      { value: string; onChange(event: object): void }
    >
  )[key]!;
}

test("저장을 거절당하면 까닭을 보이고 넣은 값을 비우며 끝났다고 알리지 않는다", async (t) => {
  const { asked, done, screen } = await open(t, ({ method }) =>
    method === "GET"
      ? CARD
      : Response.json(
          { code: "CONNECTOR_CREDENTIAL_REJECTED" },
          { status: 400 },
        ),
  );
  await act(() => input(screen).onChange({ target: { value: TOKEN } }));
  assert.equal(input(screen).value, TOKEN);
  await screen.click("저장");
  const sent = asked.filter(({ method }) => method !== "GET");
  assert.deepEqual(
    sent.map(({ path, body }) => ({ path, body })),
    [
      {
        path: "/api/connections/career",
        body: { values: { github_token: TOKEN } },
      },
    ],
  );
  assert.match(notices(screen)[0]!.text, /입력한 값을 확인하지 못했어요\./);
  assert.equal(input(screen).value, "");
  await pass(t, AFTER_DONE_MS);
  assert.deepEqual(done, []);
});

test("카드 머리는 서비스 이름을 제목에 한 번만 적는다", async (t) => {
  const { screen } = await open(t, () => CARD);
  assert.deepEqual(
    screen.tags("h3").map(({ text }) => text),
    ["커리어 연결이 필요해요"],
  );
  // 카드 머리의 작은 줄이 같은 이름을 다시 적지 않는다(ui-redesign 스펙 REQ10)
  assert.deepEqual(
    screen.tags("p").filter(({ text }) => text === "커리어"),
    [],
  );
});

test("처음 읽지 못한 카드는 다시 읽기와 그만할래요를 두고, 다시 읽으면 오류 없이 칸이 보인다", async (t) => {
  let broken = true;
  const { done, screen } = await open(t, () =>
    broken ? Response.json({ code: "INTERNAL_ERROR" }, { status: 502 }) : CARD,
  );
  assert.deepEqual(labels(screen), ["다시 읽기", "그만할래요"]);
  assert.equal(notices(screen).length, 1);
  broken = false;
  await screen.click("다시 읽기");
  assert.equal(input(screen).value, "");
  assert.equal(notices(screen).length, 0);
  await screen.click("그만할래요");
  assert.deepEqual(done, ["STOP"]);
});

test("칸이 없는 플러그인은 연결하기 하나만 두고, 확인이 통과하면 저장을 알아채 한 번 끝났다고 알린다", async (t) => {
  let saved = false;
  const { asked, done, screen } = await open(t, ({ method }) => {
    if (method === "GET") return { ...FIELDLESS, saved };
    saved = true;
    return { result: "CONNECTED" };
  });
  assert.equal(screen.tags("a").length, 0, "연결 화면으로 보내는 링크가 있다");
  assert.deepEqual(labels(screen), ["연결하기", "그만할래요"]);
  // 예시와 넣을 비밀값이 없는 플러그인에는 그 줄이 없다
  assert.equal(
    screen.one("connection-card-explain").text,
    "보기만 하고 바꾸지 않아요.",
  );
  assert.equal(screen.all("secret-notice").length, 0);
  await screen.click("연결하기");
  assert.deepEqual(
    asked.filter(({ method }) => method !== "GET").map(({ path }) => path),
    [`${BASE}/start`],
  );
  screen.one("connection-card-done");
  await pass(t, AFTER_DONE_MS);
  assert.deepEqual(done, ["DONE"]);
});

test("칸이 없는 플러그인의 확인이 로그인에서 멈추면 끝났다고 알리지도 오류를 보이지도 않는다", async (t) => {
  const { asked, done, screen } = await open(t, ({ method }) =>
    method === "GET" ? FIELDLESS : { result: "LOGIN" },
  );
  await screen.click("연결하기");
  await settle();
  assert.equal(asked.filter(({ method }) => method !== "GET").length, 1);
  assert.equal(notices(screen).length, 0);
  assert.deepEqual(labels(screen), ["연결하기", "그만할래요"]);
  await pass(t, AFTER_DONE_MS);
  assert.deepEqual(done, []);
});

test("칸 없이 단추로만 연결하는 플러그인은 앱이 설정되면 단추로, 아니면 까닭과 그만할래요만 보인다", async (t) => {
  const google = (ready: boolean) => ({
    ...FIELDLESS,
    status: "DISCONNECTED",
    oauth: { provider: "google", ready, fields: [] },
  });
  await t.test("앱이 설정됨", async (t) => {
    const { screen } = await open(t, () => google(true));
    assert.deepEqual(labels(screen), ["Google 으로 연결", "그만할래요"]);
    assert.equal(screen.tags("input").length, 0);
    assert.equal(notices(screen).length, 0);
    assert.equal(screen.buttons("Google 으로 연결")[0]!.attr("disabled"), null);
  });
  await t.test("앱이 없음", async (t) => {
    const { screen } = await open(t, () => google(false));
    assert.deepEqual(labels(screen), ["그만할래요"]);
    assert.equal(screen.tags("a").length, 0);
    assert.match(notices(screen)[0]!.text, /관리자에게 부탁해 주세요\./);
  });
});

test("단추로만 연결하는 카드는 다시 읽어도 알림 채널을 다시 열지 않고, 실패 알림에 넣은 값을 탓하지 않는다", async (t) => {
  const opened: { onmessage?: (event: { data: unknown }) => void }[] = [];
  const original = globalThis.BroadcastChannel;
  globalThis.BroadcastChannel = class {
    constructor() {
      opened.push(this);
    }
    close() {}
  } as unknown as typeof BroadcastChannel;
  t.after(() => {
    globalThis.BroadcastChannel = original;
  });
  const { asked, screen } = await open(t, () => ({
    ...FIELDLESS,
    status: "DISCONNECTED",
    oauth: { provider: "google", ready: true, fields: [] },
  }));
  const before = asked.length;
  await setVisible(true);
  assert.equal(asked.length, before + 1);
  assert.equal(opened.length, 1);
  await act(() =>
    opened[0]!.onmessage!({
      data: {
        connectorId: "career",
        outcome: "VERIFY_FAILED",
        reason: "CONNECTOR_CREDENTIAL_REJECTED",
      },
    }),
  );
  assert.equal(
    notices(screen)[0]!.text,
    "연결을 확인하지 못했어요. 다시 연결해 주세요.",
  );
});
