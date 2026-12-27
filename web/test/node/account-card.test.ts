import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, Fragment, type ReactNode } from "react";
import {
  act,
  announce,
  answerRequests,
  loadMounted,
  mount,
  pass,
  settle,
  setVisible,
  type Asked,
  type Screen,
} from "./mounted-screen.ts";

/**
 * 대화의 저장한 계좌 카드가 상태마다 보이는 글과 단추, 답을 한 번만 보내는 것, 적은 번호를 지키고 지우는 때를 실제 부품으로 띄워 본다.
 * 근거는 docs/features/memory/account-numbers/design.md 의 「대화 카드의 화면」 이다. 좁은 폭과 클립보드는 account-card.spec.ts 가 본다.
 */

const CONVERSATION = "11111111-1111-4111-8111-111111111111";
const OTHER = "22222222-2222-4222-8222-222222222222";
const CARD = "33333333-3333-4333-8333-333333333333";
const LIST = `/api/chat/conversations/${CONVERSATION}/account-cards`;
const ONE = `${LIST}/${CARD}`;
const NUMBER = "110000004821";
const ANSWER = 7;

type View = Record<string, unknown>;
const FACE = {
  accountId: "0a1b2c3d",
  owner: "SELF",
  holder: "김합성",
  bank: "가짜은행",
  nickname: "생활비",
  last4: "4821",
  newLast4: null,
};
const card = (over: View): View => ({
  cardId: CARD,
  kind: "DELETE",
  state: "OPEN",
  ...FACE,
  expiresAt: new Date(Date.now() + 600_000).toISOString(),
  answerExecutionId: ANSWER,
  ...over,
});
/** 새 계좌의 번호 넣기 카드다. 비서가 은행만 안다 */
const ENTER = {
  kind: "ENTER_NUMBER",
  accountId: null,
  owner: null,
  holder: null,
  nickname: null,
  last4: null,
};
/** 말만 한 번호를 저장할지 묻는 카드다. 아직 계좌가 아니라 새 번호의 뒤 네 자리만 있다 */
const ASK = {
  kind: "ASK_SAVE",
  accountId: null,
  last4: null,
  newLast4: "4821",
};
const refused = (code: string, status = 409) =>
  Response.json({ code, message: `서버의 글 ${code}` }, { status });

type List = {
  forAnswer(id: number): ReactNode[];
  loose: { node: ReactNode }[];
  count: number;
};
const { useAccountCards } = loadMounted<{
  useAccountCards(
    conversation: string | null,
    refresh: number,
    shown: ReadonlySet<number>,
  ): { list: List; docked: ReactNode; entry: object };
}>("src/components/chat/use-account-cards.tsx", {
  // 이 문서의 select 에는 고를 줄의 목록이 없다
  "@/components/ui/native-select": {
    NativeSelect: (props: { name: string; defaultValue: string }) =>
      createElement("input", {
        name: props.name,
        defaultValue: props.defaultValue,
      }),
  },
});

/** 화면의 주소다 */
let search = "";
const { useAccountEntry } = loadMounted<{
  useAccountEntry(
    conversation: string,
    handoffOpen: boolean,
    accounts: object,
    onEntry: (target: object) => void,
  ): void;
}>("src/components/chat/use-account-entry.ts", {
  "next/navigation": { useSearchParams: () => new URLSearchParams(search) },
});

type RoomProps = {
  conversation?: string | null;
  refresh?: number;
  /** 카드를 띄운 답이 화면에 있는가 */
  answer?: boolean;
};
/** 대화 화면처럼 답 아래와 맨 아래에 자리를 두고 카드는 한 곳에서 그린다. */
function Room({
  conversation = CONVERSATION,
  refresh = 0,
  answer = true,
}: RoomProps) {
  const { list, docked } = useAccountCards(
    conversation,
    refresh,
    new Set(answer ? [ANSWER] : []),
  );
  return createElement(
    Fragment,
    null,
    createElement("div", { "data-testid": "count" }, String(list.count)),
    createElement("div", { "data-testid": "under" }, list.forAnswer(ANSWER)),
    createElement(
      "div",
      { "data-testid": "loose" },
      list.loose.map(({ node }) => node),
    ),
    docked,
  );
}
const room = (props: RoomProps = {}) => createElement(Room, props);

/** 카드 목록과 단추의 답을 주며 대화를 띄운다. `cards` 를 바꾸면 다음 읽기부터 그 목록이다. */
async function open(
  t: TestContext,
  cards: View[],
  answer: (asked: Asked) => unknown = () => undefined,
  props: RoomProps = {},
) {
  const stage = { cards };
  const asked = answerRequests(
    t,
    async (request) =>
      (await answer(request)) ??
      (request.path === LIST && request.method === "GET" ? stage.cards : []),
  );
  const screen = await mount(t, room(props));
  return {
    screen,
    stage,
    asked,
    sent: (path: string) => asked.filter((each) => each.path === path),
  };
}

/** React 는 입력칸의 이름을 속성이 아니라 요소의 값으로 넣는다 */
type Field = { name: string; value: string };
const fields = (screen: Screen) =>
  screen.tags("input").map((input) => input.root as unknown as Field);
const field = (screen: Screen, name: string) => {
  const found = fields(screen).filter((input) => input.name === name);
  assert.equal(found.length, 1, name);
  return found[0]!;
};

/** 양식을 보낸다. 이 문서에는 폼이 없어 입력칸에서 값을 모으고 React 의 `onSubmit` 을 부른다. */
async function submit(screen: Screen, times = 1) {
  const original = globalThis.FormData;
  globalThis.FormData = class {
    get(name: string) {
      return fields(screen).find((input) => input.name === name)?.value ?? null;
    }
  } as unknown as typeof FormData;
  const form = screen.tags("form")[0]!.root as unknown as Record<
    string,
    { onSubmit(event: object): void }
  >;
  const key = Object.keys(form).find((name) =>
    name.startsWith("__reactProps$"),
  )!;
  await act(() => {
    for (let press = 0; press < times; press += 1)
      form[key]!.onSubmit({ preventDefault() {}, currentTarget: null });
  });
  globalThis.FormData = original;
  await settle();
}

test("끝난 카드는 종류와 상태마다 단추 없이 결과와 다음에 할 일을 보인다", async (t) => {
  const kinds = ["ENTER_NUMBER", "ASK_SAVE", "CHANGE_NUMBER", "DELETE", "SHOW"];
  const states: [string, string, RegExp][] = [
    ["ENTER_NUMBER", "DONE", /「생활비」 계좌\(뒤 네 자리 4821\)를 저장했어요/],
    ["ENTER_NUMBER", "ALREADY_SAVED", /이미 저장한 번호예요/],
    ["ASK_SAVE", "DONE", /「생활비」 계좌\(뒤 네 자리 4821\)를 저장했어요/],
    ["ASK_SAVE", "ALREADY_SAVED", /이미 저장한 번호예요/],
    ["ASK_SAVE", "CLOSED", /저장하지 않았어요/],
    ["CHANGE_NUMBER", "DONE", /번호를 바꿨어요\. 이제 가짜은행 「생활비」/],
    ["DELETE", "DONE", /지웠어요/],
    ["ENTER_NUMBER", "CLOSED", /저장하지 않았어요/],
    ["CHANGE_NUMBER", "CLOSED", /번호를 바꾸지 않았어요/],
    ["DELETE", "CLOSED", /지우지 않았어요/],
    ...kinds.flatMap((kind): [string, string, RegExp][] => [
      [kind, "WORKING", /처리하고 있어요/],
      [kind, "EXPIRED", /시간이 지나 .*다시 부탁해 주세요/],
      [kind, "CHANGED", /그사이 .*비서에게 다시 부탁해 주세요/],
      [kind, "UNKNOWN", /확인하지 못했어요.*「저장한 계좌」 에서 확인/],
    ]),
  ];
  const { screen, stage } = await open(t, []);
  for (const [index, [kind, state, text]] of states.entries()) {
    stage.cards = [card({ kind, state })];
    await screen.again(room({ refresh: index + 1 }));
    const shown = screen.one("account-card");
    const result = shown.role("status");
    assert.equal(result.length, 1, `${kind} ${state}`);
    assert.match(result[0]!.text, text, `${kind} ${state}`);
    // 처리 중인 카드는 거절되어 돌아올 수 있어 단추를 숨긴 채 둔다
    if (state !== "WORKING")
      assert.equal(shown.buttons().length, 0, `${kind} ${state}`);
    else
      assert.equal(
        shown.all((node) => node.attributes.has("hidden")).length > 0,
        true,
        kind,
      );
    assert.equal(screen.one("count").text, "0");
  }
});

test("답을 기다리는 카드는 종류마다 할 수 있는 일을 보이고, 모르는 종류와 상태의 카드는 그리지 않는다", async (t) => {
  const { screen, stage } = await open(t, []);
  const cases: [View, string[], string][] = [
    [ENTER, ["저장", "취소"], "1"],
    [{ kind: "ENTER_NUMBER" }, ["저장", "취소"], "1"],
    [ASK, ["번호 보기", "저장", "고치기", "저장하지 않기"], "1"],
    [
      { kind: "CHANGE_NUMBER", newLast4: "9930" },
      ["번호 보기", "번호 바꾸기", "취소"],
      "1",
    ],
    [{ kind: "DELETE" }, ["지우기", "취소"], "1"],
    [{ kind: "SHOW" }, ["번호 보기", "닫기"], "0"],
    [
      { kind: "SAVED", state: "DONE", expiresAt: null },
      ["번호 보기", "지우기"],
      "0",
    ],
  ];
  for (const [index, [over, buttons, count]] of cases.entries()) {
    stage.cards = [card(over)];
    await screen.again(room({ refresh: index + 1 }));
    assert.deepEqual(
      screen.buttons().map((button) => button.text),
      buttons,
    );
    assert.equal(screen.one("count").text, count);
  }
  assert.match(screen.text, /대화에 번호를 적었다면 그 글은 대화에 남아요/);
  assert.equal(
    screen.links("고치기")[0]!.attr("href"),
    "/settings/profile#saved-accounts-heading",
  );

  stage.cards = [
    card({ kind: "ASK_TO_SAVE" }),
    card({ cardId: OTHER, state: "LATER" }),
  ];
  await screen.again(room({ refresh: 99 }));
  assert.equal(screen.all("account-card").length, 0);
  assert.equal(screen.one("count").text, "0");
});

test("번호 넣기는 두 번 눌러도 한 번만 보내고, 거절되면 적은 값을 두고 고쳐서 다시 보내며, 저장되면 번호를 지운다", async (t) => {
  let reply: () => unknown = () => refused("SAVED_ACCOUNT_LIMIT");
  const { screen, stage, sent } = await open(t, [card(ENTER)], ({ path }) =>
    path === `${ONE}/confirm` ? reply() : undefined,
  );
  assert.equal(field(screen, "bank").value, "가짜은행");
  const number = field(screen, "number");
  field(screen, "nickname").value = "생활비";
  number.value = "110-000-004821";

  await submit(screen, 2);
  assert.equal(sent(`${ONE}/confirm`).length, 1);
  assert.deepEqual(sent(`${ONE}/confirm`)[0]!.body, {
    owner: "SELF",
    holder: "",
    bank: "가짜은행",
    nickname: "생활비",
    number: "110-000-004821",
  });
  assert.equal(screen.role("alert")[0]!.text, "서버의 글 SAVED_ACCOUNT_LIMIT");
  assert.equal(field(screen, "number"), number);
  assert.equal(number.value, "110-000-004821");

  const done = card({ kind: "ENTER_NUMBER", state: "DONE" });
  reply = () => {
    stage.cards = [done];
    return done;
  };
  await submit(screen);
  assert.equal(sent(`${ONE}/confirm`).length, 2);
  assert.match(screen.one("account-card").text, /저장했어요/);
  assert.equal(number.value, "");
});

test("저장할지 묻는 카드는 이름표를 글로 보이고, 그대로 저장하면 본문 없이, 저장하지 않으면 닫기로 한 번만 보낸다", async (t) => {
  for (const [button, path, state, text] of [
    ["저장", "confirm", "DONE", /저장했어요/],
    ["저장하지 않기", "close", "CLOSED", /저장하지 않았어요/],
  ] as const) {
    const result = card(
      state === "DONE" ? { kind: "ASK_SAVE", state } : { ...ASK, state },
    );
    const { screen, stage, sent } = await open(t, [card(ASK)], (asked) =>
      asked.path === `${ONE}/${path}` ? result : undefined,
    );
    const shown = screen.one("account-card").text;
    for (const label of [
      "가짜은행",
      "생활비",
      "김합성",
      "뒤 네 자리 4821",
      "내 계좌",
    ])
      assert.ok(shown.includes(label), label);
    assert.equal(fields(screen).length, 0);
    stage.cards = [result];
    await screen.click(button);
    assert.deepEqual(sent(`${ONE}/${path}`), [
      { method: "POST", path: `${ONE}/${path}`, body: null },
    ]);
    assert.match(screen.one("account-card").text, text);
  }
});

test("저장할지 묻는 카드의 번호 보기는 카드에서 번호를 받고, 「고치기」 를 누르면 번호 칸 없이 이름표만 고쳐 저장한다", async (t) => {
  const { screen, sent } = await open(t, [card(ASK)], ({ path }) =>
    path === `${ONE}/number`
      ? { number: NUMBER }
      : path === `${ONE}/confirm`
        ? card({ kind: "ASK_SAVE", state: "DONE", nickname: "여행" })
        : undefined,
  );
  await screen.click("번호 보기");
  assert.match(screen.text, new RegExp(NUMBER));

  await screen.click("고치기");
  assert.deepEqual(
    fields(screen).map(({ name }) => name),
    ["owner", "bank", "nickname", "holder"],
  );
  assert.equal(field(screen, "nickname").value, "생활비");
  field(screen, "nickname").value = "여행";
  field(screen, "owner").value = "FAMILY";
  field(screen, "holder").value = "";
  await submit(screen, 2);
  assert.deepEqual(
    sent(`${ONE}/confirm`).map(({ body }) => body),
    [{ owner: "FAMILY", holder: "", bank: "가짜은행", nickname: "여행" }],
  );
});

test("저장할지 묻는 카드는 별명이 겹쳐 거절됐을 때만 칸을 열고, 적은 별명을 둔 채 고쳐 다시 저장하게 한다", async (t) => {
  let code = "SAVED_ACCOUNT_LIMIT";
  const { screen, sent } = await open(t, [card(ASK)], ({ path }) =>
    path === `${ONE}/confirm` ? refused(code) : undefined,
  );
  await screen.click("저장");
  assert.equal(screen.role("alert")[0]!.text, "서버의 글 SAVED_ACCOUNT_LIMIT");
  assert.equal(fields(screen).length, 0);

  code = "SAVED_ACCOUNT_NICKNAME_TAKEN";
  await screen.click("저장");
  assert.equal(screen.role("alert")[0]!.text, `서버의 글 ${code}`);
  const nickname = field(screen, "nickname");
  nickname.value = "월세";
  await submit(screen);
  assert.equal(field(screen, "nickname"), nickname);
  assert.equal(nickname.value, "월세");
  assert.deepEqual(sent(`${ONE}/confirm`)[2]!.body, {
    owner: "SELF",
    holder: "김합성",
    bank: "가짜은행",
    nickname: "월세",
  });
  await screen.click("저장하지 않기");
  assert.equal(sent(`${ONE}/close`).length, 1);
});

test("이미 저장한 계좌에 번호만 받는 카드는 이름표 칸 없이 번호만 보낸다", async (t) => {
  const { screen, sent } = await open(
    t,
    [card({ kind: "ENTER_NUMBER" })],
    ({ path }) =>
      path === `${ONE}/confirm`
        ? card({ kind: "ENTER_NUMBER", state: "DONE" })
        : undefined,
  );
  assert.deepEqual(
    fields(screen).map(({ name }) => name),
    ["number"],
  );
  field(screen, "number").value = NUMBER;
  await submit(screen);
  assert.deepEqual(sent(`${ONE}/confirm`)[0]!.body, { number: NUMBER });
});

test("다시 읽거나 처리 중을 거치거나 카드가 자리를 옮겨도 적던 번호가 남고, 다른 대화로 가거나 화면을 떠나면 지운다", async (t) => {
  const { screen, stage } = await open(t, [card(ENTER)]);
  const number = field(screen, "number");
  number.value = NUMBER;

  await setVisible(true);
  assert.equal(field(screen, "number"), number);
  stage.cards = [card({ ...ENTER, state: "WORKING" })];
  await setVisible(true);
  assert.match(screen.text, /처리하고 있어요/);
  stage.cards = [card(ENTER)];
  await screen.again(room({ answer: false }));
  await setVisible(true);
  assert.equal(screen.one("under").all("account-card").length, 0);
  assert.equal(screen.one("loose").all("account-card").length, 1);
  assert.equal(field(screen, "number"), number);
  assert.equal(number.value, NUMBER);

  await announce("pagehide");
  assert.equal(number.value, "");
  number.value = NUMBER;
  await screen.again(room({ conversation: OTHER }));
  assert.equal(screen.all("account-card").length, 0);
  assert.equal(number.value, "");
});

test("번호 보기로 받은 번호는 화면의 글자로만 있다가 다른 대화로 가면 지워지고, 카드의 뒤 네 자리와 다르면 보이지 않는다", async (t) => {
  let number = NUMBER;
  const { screen, sent } = await open(t, [card({ kind: "SHOW" })], ({ path }) =>
    path === `/api/me/accounts/${FACE.accountId}/number`
      ? { number }
      : undefined,
  );
  await screen.click("번호 보기");
  const shown = screen.tags("span").filter((span) => span.text === NUMBER);
  assert.equal(shown.length, 1);
  assert.equal(sent(`/api/me/accounts/${FACE.accountId}/number`).length, 1);
  await screen.again(room({ conversation: OTHER }));
  assert.equal(shown[0]!.text, "");

  number = "220111119930";
  await screen.again(room());
  await screen.click("번호 보기");
  assert.doesNotMatch(screen.text, /220111119930/);
  assert.match(screen.role("alert")[0]!.text, /번호가 바뀌어/);
  number = NUMBER;
  await screen.click("번호 보기");
  assert.match(screen.text, new RegExp(NUMBER));
  assert.equal(screen.role("alert").length, 0);
});

test("번호 바꾸기의 새 번호는 카드의 번호 보기로 받는다", async (t) => {
  const { screen, sent } = await open(
    t,
    [card({ kind: "CHANGE_NUMBER", newLast4: "9930" })],
    ({ path }) =>
      path === `${ONE}/number` ? { number: "220111119930" } : undefined,
  );
  await screen.click("번호 보기");
  assert.match(screen.text, /220111119930/);
  assert.equal(sent(`${ONE}/number`)[0]!.method, "POST");
});

test("지우기와 취소는 본문 없이 한 번만 보내고 다시 읽은 결과를 보인다", async (t) => {
  for (const [button, path, state, text] of [
    ["지우기", "confirm", "DONE", /지웠어요/],
    ["취소", "close", "CLOSED", /지우지 않았어요/],
  ] as const) {
    const result = card({ state });
    const { screen, stage, sent } = await open(t, [card({})], (asked) =>
      asked.path === `${ONE}/${path}` ? result : undefined,
    );
    stage.cards = [result];
    await screen.click(button);
    assert.deepEqual(sent(`${ONE}/${path}`), [
      { method: "POST", path: `${ONE}/${path}`, body: null },
    ]);
    assert.match(screen.one("account-card").text, text);
    assert.equal(sent(LIST).length, 2);
  }
});

test("응답이 끊기면 다시 읽은 상태를 따르고, 카드가 그대로면 다시 누르라고 알린다", async (t) => {
  const { screen, stage, sent } = await open(t, [card({})], ({ path }) => {
    if (path === `${ONE}/confirm`) throw new TypeError("끊김");
  });
  await screen.click("지우기");
  assert.match(screen.role("alert")[0]!.text, /다시 눌러 주세요/);
  stage.cards = [card({ state: "DONE" })];
  await screen.click("지우기");
  assert.equal(sent(`${ONE}/confirm`).length, 2);
  assert.match(screen.one("account-card").text, /지웠어요/);
  assert.equal(screen.role("alert").length, 0);
});

test("다른 기기에서 먼저 답한 카드는 거절된 뒤 그 결과로 바뀌고, 답이 화면에 없어도 결과를 남긴다", async (t) => {
  const { screen, stage } = await open(
    t,
    [card({})],
    ({ path }) =>
      path === `${ONE}/confirm`
        ? refused("CONNECTOR_ACTION_NOT_PENDING")
        : undefined,
    { answer: false },
  );
  stage.cards = [card({ state: "CLOSED" })];
  await screen.click("지우기");
  assert.match(screen.one("loose").text, /지우지 않았어요/);
  assert.equal(screen.role("alert").length, 0);
});

test("이미 끝난 카드는 띄운 답이 화면에 없으면 맨 아래에 그리지 않는다", async (t) => {
  const { screen } = await open(t, [card({ state: "DONE" })], () => undefined, {
    answer: false,
  });
  assert.equal(screen.all("account-card").length, 0);
});

test("열어 둔 채 기한이 지나면 번호를 지우고 닫힌 카드가 되며, 처리 중인 카드는 끝날 때까지 다시 읽는다", async (t) => {
  t.mock.timers.enable({
    apis: ["setTimeout", "Date"],
    now: Date.parse("2030-01-01T00:00:00Z"),
  });
  const { screen, stage, sent } = await open(t, [
    card({ ...ENTER, expiresAt: "2030-01-01T00:01:00Z" }),
  ]);
  const number = field(screen, "number");
  number.value = NUMBER;
  await pass(t, 61_000);
  assert.match(screen.text, /시간이 지나 저장하지 않았어요/);
  assert.equal(number.value, "");

  stage.cards = [card({ state: "WORKING" })];
  await setVisible(true);
  const reads = sent(LIST).length;
  stage.cards = [card({ state: "DONE" })];
  await pass(t, 5_000);
  assert.equal(sent(LIST).length, reads + 1);
  assert.match(screen.text, /지웠어요/);
  await pass(t, 60_000);
  assert.equal(sent(LIST).length, reads + 1);
});

test("저장한 줄의 지우기는 확인 창을 거치고, 그사이 바뀐 계좌는 지우지 않는다", async (t) => {
  const { accountId: id, newLast4: _, ...labels } = FACE;
  let saved: object[] = [{ id, ...labels, nickname: "여행" }];
  const { screen, asked } = await open(
    t,
    [card({ kind: "SAVED", state: "DONE", expiresAt: null })],
    ({ method, path }) => {
      if (path === "/api/me/accounts")
        return { available: true, readable: true, accounts: saved };
      if (method === "DELETE") return new Response(null, { status: 204 });
    },
  );
  const deletes = () => asked.filter(({ method }) => method === "DELETE");
  const remove = async () => {
    await screen.click("지우기");
    assert.match(screen.role("alertdialog")[0]!.text, /뒤 네 자리 4821/);
    await screen.role("alertdialog")[0]!.click("지우기");
  };
  await remove();
  assert.equal(deletes().length, 0);
  assert.match(screen.role("alert")[0]!.text, /바뀌어 지우지 않았어요/);

  saved = [{ id, ...labels }];
  await remove();
  assert.deepEqual(
    deletes().map(({ path }) => path),
    [`/api/me/accounts/${id}`],
  );
  assert.match(screen.one("account-card").text, /지운 계좌예요/);
  assert.equal(screen.buttons().length, 0);
});

test("계좌 카드의 알림으로 들어오면 카드를 새로 읽은 뒤 열린 카드가 있을 때만 한 번 찾고, 없거나 읽지 못했으면 나중에 카드가 떠도 찾지 않는다", async (t) => {
  const found: object[] = [];
  const onEntry = (target: object) => void found.push(target);
  const Entry = ({ handoffOpen = false }: { handoffOpen?: boolean }) => {
    const { entry } = useAccountCards(CONVERSATION, 0, new Set());
    useAccountEntry(CONVERSATION, handoffOpen, entry, onEntry);
    return null;
  };
  const failed = () => refused("INTERNAL_ERROR", 500);
  for (const [name, handoff, props, late, times] of [
    ["늦게 온 목록에 열린 카드가 있다", CONVERSATION, {}, () => [card({})], 1],
    ["열린 카드가 없다", CONVERSATION, {}, () => [card({ state: "DONE" })], 0],
    ["목록을 읽지 못했다", CONVERSATION, {}, failed, 0],
    [
      "넘기기가 열려 있다",
      CONVERSATION,
      { handoffOpen: true },
      () => [card({})],
      0,
    ],
    ["다른 대화의 알림이다", OTHER, {}, () => [card({})], 0],
  ] as const) {
    found.length = 0;
    // 대화를 보는 중에 알림을 누른다. 있던 목록에는 그 카드가 없다
    let reply: () => unknown = () => [];
    answerRequests(t, () => reply());
    search = "";
    const screen = await mount(t, createElement(Entry, props));
    let release = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    reply = () => held.then(late);
    search = `handoff=${handoff}`;
    await screen.again(createElement(Entry, props));
    search = "";
    await screen.again(createElement(Entry, props));
    assert.equal(found.length, 0, name);
    release();
    await settle();
    assert.equal(found.length, times, name);
    reply = () => [card({})];
    await setVisible(true);
    await screen.again(createElement(Entry));
    assert.equal(found.length, times, name);
  }

  const { screen } = await open(t, [
    card({ cardId: OTHER }),
    card({ kind: "SHOW" }),
    card({ cardId: CONVERSATION, state: "DONE" }),
  ]);
  const targets = screen.all((node) =>
    node.attributes.has("data-account-open"),
  );
  assert.equal(targets.length, 1);
  assert.match(targets[0]!.text, /계좌번호 보기/);
});
