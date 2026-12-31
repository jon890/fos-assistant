import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType } from "react";
import {
  announce,
  answerRequests,
  loadMounted,
  mount,
  moves,
  pass,
  setVisible,
  settle,
  type Asked,
  type Screen,
} from "./mounted-screen.ts";

/**
 * 할 일 화면의 세 열과 카드(docs/features/chat/todo-screen/spec.md REQ1-REQ5, docs/features/agent/work-tree/spec.md REQ5-REQ8), 대기 카드의
 * 「이어 하기」(task-catalog/spec.md REQ33)와 대기 수(REQ32)를 실제 부품으로 띄워 본다. 배치, 실제 저장, 대화의 자리로 가기는
 * todo-screen.spec.ts 와 todo-recommend.spec.ts 가 본다.
 */

const { TodoScreen } = loadMounted<{
  TodoScreen: ComponentType<{ tab: "progress" | "recommend" }>;
}>("src/components/todo/todo-screen.tsx");

const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};
const CONVERSATION = "0190f5b4-0000-7000-8000-000000000001";
type Extra = Record<string, unknown>;

const nowOf = (extra: Extra = {}) => ({
  wait: null,
  need: null,
  label: null,
  progress: null,
  done: null,
  total: null,
  dueAt: null,
  refusal: null,
  retry: false,
  ...extra,
});
const stepOf = (extra: Extra) => ({
  kind: "SUBTASK",
  title: null,
  text: null,
  state: null,
  need: null,
  agent: null,
  actionId: null,
  refusal: null,
  retry: false,
  question: null,
  answered: false,
  ...extra,
});
const work = (key: string, kind: string, extra: Extra = {}) => ({
  key,
  kind,
  column: "WAITING",
  title: key,
  agent: null,
  changedAt: "2026-12-04T03:00:00Z",
  now: nowOf(),
  steps: [],
  chat: null,
  elsewhere: false,
  ended: false,
  files: [],
  resumeKey: null,
  ...extra,
});
const detailOf = (extra: Extra = {}) => ({
  result: null,
  errorCode: null,
  dueAt: null,
  target: null,
  acknowledgeNotice: null,
  ask: null,
  lines: [],
  members: [],
  ...extra,
});
const finished = (
  key: string,
  kind: string,
  day: string,
  extra: Extra = {},
) => ({
  key,
  kind,
  state: "DONE",
  finishedAt: `${day}T03:00:00Z`,
  day,
  title: key,
  agent: null,
  detail: detailOf(),
  chat: null,
  files: [],
  ...extra,
});
const followUp = (id: string, title: string, extra: Extra = {}) => ({
  id,
  title,
  status: "OPEN",
  dueAt: null,
  waiting: false,
  proposal: null,
  startText: null,
  paymentResumable: false,
  paymentWorkEnded: false,
  paymentWorkWaiting: false,
  ...extra,
});
const week = (items: unknown[], extra: Extra = {}) => ({
  today: "2026-12-04",
  from: "2026-11-28",
  to: "2026-12-04",
  earlier: false,
  items,
  ...extra,
});

/** 화면이 읽을 때마다 보는 서버의 상태다. 테스트가 바꾸면 다음 읽기가 바뀐 값을 받는다. */
type Server = {
  waiting: unknown[];
  running: unknown[];
  followUps: unknown[];
  finished: unknown[];
  /** 경로를 보고 먼저 답한다. undefined 면 아래 기본 답을 준다 */
  first?: (asked: Asked) => unknown;
};
const refused = (status: number, code: string, message = "") =>
  Response.json({ code, message }, { status });

async function board(t: TestContext, given: Partial<Server> = {}) {
  moves.length = 0;
  const server: Server = {
    waiting: [],
    running: [],
    followUps: [],
    finished: [],
    ...given,
  };
  const asked = answerRequests(t, async (request) => {
    const answer = await server.first?.(request);
    if (answer !== undefined) return answer;
    if (request.path === "/api/work-tree")
      return { waiting: server.waiting, running: server.running };
    if (request.path === "/api/follow-ups") return server.followUps;
    if (request.path === "/api/finished-work") return week(server.finished);
    if (request.path === "/api/tasks") return { tasks: [] };
    return new Response(null, { status: 204 });
  });
  const screen = await mount(t, createElement(TodoScreen, { tab: "progress" }));
  return {
    server,
    screen,
    asked,
    reads: (path: string) => asked.filter((item) => item.path === path).length,
    column: (name: "waiting" | "running" | "finished") =>
      screen.one(`todo-${name}`),
    card: (key: string) => screen.one((node) => node.dataset.key === key),
    has: (key: string) =>
      screen.all((node) => node.dataset.key === key).length > 0,
  };
}
const texts = (all: Screen[]) => all.map((item) => item.text);

test("보드는 열마다 수와 빈 글을 보이고, 카드는 종류와 제목, 종류가 말하지 않은 지금 단계 한 줄이며 승인 단추가 없다", async (t) => {
  const { column, card, screen } = await board(t, {
    waiting: [
      work("approval:w1", "APPROVAL", {
        title: "장바구니 담기",
        now: nowOf({ wait: "APPROVAL", label: "장바구니 담기" }),
      }),
      work("handoff:h1", "HANDOFF", {
        title: "쿠팡",
        now: nowOf({ wait: "HANDOFF", need: "login", label: "쿠팡" }),
        elsewhere: true,
      }),
    ],
    running: [
      work("work:7", "TASK", {
        column: "RUNNING",
        title: "이사 준비",
        agent: SHOPPING,
        now: nowOf({
          progress: {
            text: "상자를 찾고 있어요",
            toolName: null,
            connector: null,
          },
          done: 1,
          total: 3,
        }),
        steps: [
          stepOf({
            title: "상자 찾기",
            agent: SHOPPING,
            state: "RUNNING",
            text: "세 곳을 봤어요",
          }),
          stepOf({ title: "용달 예약", agent: SHOPPING, state: "SUCCEEDED" }),
        ],
        chat: {
          conversationId: CONVERSATION,
          executionId: 77,
          messageId: null,
          card: "work:7",
        },
      }),
    ],
  });
  assert.deepEqual(
    (["waiting", "running", "finished"] as const).map(
      (name) => column(name).tags("h2")[0]!.text,
    ),
    ["대기2", "진행 중1", "완료"],
  );
  assert.match(column("finished").text, /최근 7일 동안 끝난 일이 없어요/);
  assert.equal(screen.one("todo-waiting-count").text, "대기 2건");
  assert.equal(
    screen.role("tab")[1]!.all("todo-waiting-count").length,
    0,
    "추천 탭에는 수가 없다",
  );

  const approval = card("approval:w1");
  assert.equal(approval.one("work-kind").text, "승인할 일");
  assert.match(approval.text, /장바구니 담기/);
  // 「승인할 일」 이 이미 말한 기다림은 다시 적지 않고, 펼쳐서 볼 것이 없으면 누르는 자리가 없다.
  assert.equal(approval.all("work-now").length, 0);
  assert.equal(approval.buttons().length, 0);
  assert.equal(approval.attr("draggable"), null);
  assert.equal(approval.buttons("승인").length, 0);

  const login = card("handoff:h1");
  assert.equal(login.one("work-kind").text, "로그인할 일");
  await login.click(/쿠팡/);
  assert.equal(
    login.one("work-elsewhere").text,
    "대화 맨 아래 다른 대화 줄에서 열 수 있어요",
  );
  assert.equal(login.links("대화에서 보기").length, 0);

  const task = card("work:7");
  assert.equal(task.one("work-kind").text, "맡긴 일");
  assert.equal(
    task.one("work-now").text,
    "3개 중 1개 끝남 · 상자를 찾고 있어요",
  );
  await task.click(/이사 준비/);
  assert.deepEqual(texts(task.one("work-steps").tags("li")), [
    "쇼핑 담당 · 상자 찾기 · 진행 중이에요세 곳을 봤어요",
    "쇼핑 담당 · 용달 예약 · 끝났어요",
  ]);
  assert.equal(
    task.links("대화에서 보기")[0]!.attr("href"),
    `/chat/${CONVERSATION}?at=77&card=work%3A7`,
  );
});

test("열린 할 일은 기한이 이른 순서로 보이고, 닫으면 완료 열에 하지 않음으로 표시된다", async (t) => {
  const { server, screen, column, asked } = await board(t, {
    followUps: [
      followUp("none", "기한 없는 일"),
      followUp("late", "나중 기한", { dueAt: "2099-01-02T00:00:00Z" }),
      followUp("early", "이른 기한", { dueAt: "2099-01-01T00:00:00Z" }),
      followUp("offer", "받기 전 제안", { status: "PROPOSED" }),
    ],
    first: ({ path }) => {
      if (!path.endsWith("/drop")) return undefined;
      server.followUps = server.followUps.slice(0, 2);
      server.finished = [
        finished("follow-up:early", "FOLLOW_UP", "2026-12-04", {
          state: "DROPPED",
          title: "이른 기한",
        }),
      ];
      return followUp("early", "이른 기한", { status: "DROPPED" });
    },
  });
  const cards = () => column("waiting").all("follow-up-card");
  const titles = () => cards().map((card) => card.tags("p")[1]!.text);
  assert.deepEqual(titles(), ["이른 기한", "나중 기한", "기한 없는 일"]);
  assert.ok(!column("waiting").text.includes("받기 전 제안"));
  assert.equal(screen.one("todo-waiting-count").text, "대기 3건");
  assert.deepEqual(texts(cards()[0]!.buttons()), ["다르게 하기", "하지 않기"]);

  await cards()[0]!.click("하지 않기");
  assert.ok(asked.some(({ path }) => path === "/api/follow-ups/early/drop"));
  assert.deepEqual(titles(), ["나중 기한", "기한 없는 일"]);
  const row = column("finished").one("finished-row");
  assert.match(row.text, /이른 기한/);
  assert.equal(row.one("finished-state").text, "하지 않음");
  await row.click(/이른 기한/);
  assert.match(row.one("finished-detail").text, /하지 않음/);
  assert.equal(row.links("대화에서 보기").length, 0);

  server.followUps = [];
  await announce("attention-changed");
  assert.match(column("waiting").text, /기다리는 일이 없어요/);
  assert.equal(screen.all("todo-waiting-count").length, 0);
});

test("완료 열은 날짜 머리로 묶고, 비서가 한 일은 날짜마다 다섯 줄을 넘으면 접는다", async (t) => {
  const { column } = await board(t, {
    finished: [
      finished("follow-up:f", "FOLLOW_UP", "2026-12-04", { state: "DROPPED" }),
      ...Array.from({ length: 7 }, (_, i) =>
        finished(`log:${i}`, "AGENT", "2026-12-04"),
      ),
      finished("task:2", "TASK", "2026-12-03", { state: "FAILED" }),
      finished("task:3", "TASK", "2026-12-02", { state: "DROPPED" }),
    ],
  });
  const days = () => column("finished").all("finished-day");
  assert.deepEqual(
    days().map((day) => day.tags("h3")[0]!.text),
    ["오늘", "어제", "12월 2일(수)"],
  );
  assert.match(days()[2]!.text, /맡긴 일 · 그만둠/);
  assert.equal(days()[0]!.all("finished-row").length, 6);
  await days()[0]!.click("비서가 한 일 2건 더 보기");
  assert.equal(days()[0]!.all("finished-row").length, 8);
});

test("완료한 일을 누르면 종류에 맞는 결과와 안의 줄을 펼치고, 다시 누르면 접는다", async (t) => {
  const lines = Array.from({ length: 7 }, (_, i) => ({
    kind: i === 0 ? "APPROVAL" : "AGENT",
    title: i === 0 ? "메일 보내기" : `쓰기 ${i}`,
    target: "Gmail",
    state: "DONE",
    finishedAt: "2026-12-04T02:00:00Z",
  }));
  const day = "2026-12-04";
  const { column } = await board(t, {
    finished: [
      finished("task:1", "TASK", day, {
        title: null,
        agent: SHOPPING,
        detail: detailOf({ result: "운동화 세 켤레를 찾았어요.", lines }),
      }),
      finished("approvals:a", "APPROVAL", day, {
        title: "메일 보내기",
        detail: detailOf({
          target: "Gmail",
          members: [
            { actionId: "a", state: "DONE", label: "a@example.com" },
            { actionId: "b", state: "DONE", label: null },
          ],
        }),
      }),
      finished("approval:u", "APPROVAL", day, {
        state: "UNKNOWN",
        title: "원고 저장",
        detail: detailOf({
          target: "네이버 블로그",
          acknowledgeNotice: "CONTENT_DRAFT",
        }),
      }),
      finished("task:2", "TASK", day, {
        state: "FAILED",
        title: null,
        agent: SHOPPING,
      }),
      finished("logs:x", "AGENT", day, {
        state: "UNKNOWN",
        title: "허니플로를 간식으로 바꿨어",
        detail: detailOf({
          ask: "허니플로는 케이크 전문점이야",
          lines: [
            {
              kind: "AGENT",
              title: "지출 기록 수정",
              target: "가계부",
              state: "DONE",
              finishedAt: "2026-12-04T02:00:00Z",
            },
            {
              kind: "AGENT",
              title: "분류 추가",
              target: "가계부",
              state: "UNKNOWN",
              finishedAt: "2026-12-04T02:01:00Z",
            },
          ],
        }),
      }),
      finished("follow-up:f", "FOLLOW_UP", day, {
        state: "DROPPED",
        title: "약 챙기기",
      }),
    ],
  });
  const rows = column("finished").all("finished-row");
  // 머리의 제목과 「종류 · 상태」 다. 끝남과 제목이 말한 종류는 적지 않는다.
  assert.deepEqual(texts(rows), [
    "운동화 세 켤레를 찾았어요.맡긴 일",
    "메일 보내기승인한 일",
    "원고 저장승인한 일 · 결과 모름",
    "쇼핑 담당에게 맡긴 일실패끝내지 못했어요. 원인을 확인하지 못했어요",
    "허니플로를 간식으로 바꿨어비서가 한 일 · 결과 모름",
    "약 챙기기할 일 · 하지 않음",
  ]);
  const open = async (index: number) => {
    await rows[index]!.click(/./);
    return rows[index]!.one("finished-detail");
  };
  const inner = (detail: Screen) =>
    texts(detail.one("finished-lines").tags("li"));

  const task = await open(0);
  assert.ok(
    !task.text.includes("운동화"),
    "제목이 된 결과는 되풀이하지 않는다",
  );
  assert.equal(inner(task).length, 5);
  assert.equal(inner(task)[0], "메일 보내기, Gmail · 했어요");
  await task.click("2건 더 보기");
  assert.equal(inner(task).length, 7);
  await rows[0]!.click(/운동화 세 켤레/);
  assert.equal(rows[0]!.all("finished-detail").length, 0);

  assert.deepEqual(inner(await open(1)), [
    "a@example.com · 했어요",
    "2번째 · 했어요",
  ]);
  const unknown = await open(2);
  assert.match(unknown.text, /원고 저장, 네이버 블로그/);
  assert.match(unknown.text, /결과를 모르겠어요/);
  assert.ok(!unknown.text.includes("직접 확인"));
  assert.equal(
    rows[3]!.one("finished-failure-reason").text,
    "끝내지 못했어요. 원인을 확인하지 못했어요",
  );
  assert.match(
    (await open(3)).text,
    /끝내지 못했어요\. 원인을 확인하지 못했어요/,
  );
  const written = await open(4);
  assert.match(written.text, /^부탁한 말: 허니플로는 케이크 전문점이야/);
  assert.deepEqual(inner(written), [
    "가계부 · 분류 추가 · 결과를 모르겠어요",
    "가계부 · 지출 기록 수정 · 했어요",
  ]);
  await open(5);
  assert.equal(column("finished").links("대화에서 보기").length, 0);
});

test("실패한 맡긴 일은 접힌 카드에서도 목표와 확인된 까닭을 보여 주고 동작은 펼친 안에 둔다", async (t) => {
  const { column } = await board(t, {
    finished: [
      finished("task:timeout", "TASK", "2026-12-04", {
        title: "청구서 세 건을 조회해 줘",
        state: "FAILED",
        agent: SHOPPING,
        detail: detailOf({
          errorCode: "HERMES_RUN_TIMEOUT",
          lines: [
            {
              kind: "AGENT",
              title: "누르기",
              target: "example.com",
              state: "FAILED",
              finishedAt: "2026-12-04T03:00:00Z",
            },
          ],
        }),
      }),
    ],
  });
  const row = column("finished").one("finished-row");
  assert.match(row.text, /청구서 세 건을 조회해 줘/);
  assert.equal(row.one("finished-state").text, "실패");
  assert.equal(
    row.one("finished-failure-reason").text,
    "응답을 기다리다 시간이 다 됐어요",
  );
  assert.doesNotMatch(row.text, /누르기/);
  await row.click(/청구서 세 건/);
  const detail = row.one("finished-detail");
  assert.match(detail.text, /응답을 기다리다 시간이 다 됐어요/);
  assert.equal(
    detail.one("finished-lines").text,
    "example.com · 누르기 · 실패했어요",
  );
});

test("완료한 맡긴 일의 결과물은 종류마다 다른 주소로 열고 지운 파일은 링크가 없다", async (t) => {
  const file = (id: number, title: string, type: string, path: string) => ({
    id,
    title,
    path,
    type,
    deleted: path === "",
  });
  const { column } = await board(t, {
    finished: [
      finished("task:9", "TASK", "2026-12-04", {
        title: null,
        agent: SHOPPING,
        chat: {
          conversationId: CONVERSATION,
          executionId: 90,
          messageId: null,
          card: "task:9",
        },
        files: [
          file(41, "가격 비교", "HTML", "report/price.html"),
          file(42, "견적.xlsx", "FILE", "vault/q.xlsx"),
          file(43, "옛 표", "FILE", ""),
        ],
      }),
    ],
  });
  const row = column("finished").one("finished-row");
  await row.click(/가격 비교/);
  const files = row.all("finished-file");
  assert.deepEqual(texts(files), [
    "가격 비교",
    "견적.xlsx",
    "지운 파일 · 옛 표",
  ]);
  assert.deepEqual(
    files.map((item) => item.tags("a").map((link) => link.attr("href"))),
    [
      [`/api/chat/conversations/${CONVERSATION}/files/report/price.html`],
      ["/files?item=42"],
      [],
    ],
  );
});

test("두 응답 사이에 끝난 일은 완료 열에만 보이고, 작업 트리를 읽지 못하면 대기와 진행 중에만 다시 읽기가 있다", async (t) => {
  let broken = true;
  const { screen, column, has } = await board(t, {
    waiting: [
      work("approval:same", "APPROVAL", { now: nowOf({ wait: "APPROVAL" }) }),
    ],
    followUps: [followUp("9", "분리수거")],
    finished: [
      finished("approval:same", "APPROVAL", "2026-12-04", {
        title: "끝난 승인",
      }),
    ],
    first: ({ path }) =>
      broken && path === "/api/work-tree"
        ? refused(503, "UNAVAILABLE")
        : undefined,
  });
  const retries = () =>
    (["waiting", "running", "finished"] as const).map(
      (name) => column(name).buttons("다시 읽기").length,
    );
  assert.deepEqual(retries(), [1, 1, 0]);
  assert.equal(column("finished").all("finished-row").length, 1);
  // 할 일 하나를 읽었어도 작업 트리를 못 읽었으면 대기 수를 모르는 것이라 탭에 보이지 않는다.
  assert.match(column("waiting").text, /분리수거/);
  assert.equal(screen.all("todo-waiting-count").length, 0);

  broken = false;
  await column("running").click("다시 읽기");
  assert.deepEqual(retries(), [0, 0, 0]);
  assert.equal(screen.one("todo-waiting-count").text, "대기 1건");
  assert.equal(has("approval:same"), false);
  assert.match(column("finished").one("finished-row").text, /끝난 승인/);
});

test("이전 7일 더 보기는 범위 첫날을 before 로 앞 7일을 아래에 더하고, 빈 7일에도 남으며 끝나면 사라진다", async (t) => {
  const pages: Record<string, unknown> = {
    "/api/finished-work": week(
      [finished("log:a", "AGENT", "2026-12-04", { title: "이번 주 쓰기" })],
      { earlier: true },
    ),
    "/api/finished-work?before=2026-11-28": week([], {
      from: "2026-11-21",
      to: "2026-11-27",
      earlier: true,
    }),
    "/api/finished-work?before=2026-11-21": week(
      [finished("log:b", "AGENT", "2026-11-18", { title: "지난달 쓰기" })],
      { from: "2026-11-14", to: "2026-11-20" },
    ),
  };
  const { column } = await board(t, { first: ({ path }) => pages[path] });
  const done = column("finished");
  assert.equal(done.all("finished-row").length, 1);
  await done.click("이전 7일 더 보기");
  assert.deepEqual(texts(done.all("finished-empty")), [
    "이 7일에는 끝난 일이 없어요",
  ]);
  await done.click("이전 7일 더 보기");
  assert.deepEqual(texts(done.tags("h3")), ["오늘", "11월 18일(수)"]);
  assert.match(done.all("finished-row")[1]!.text, /지난달 쓰기/);
  assert.equal(done.buttons("이전 7일 더 보기").length, 0);
});

test("보드는 새 알림이 오거나 화면이 다시 보이면 다시 읽어 같은 일을 지금 열로 옮긴다", async (t) => {
  const title = "주문 내역 정리";
  const { server, column, card, reads } = await board(t, {
    waiting: [
      work("work:88", "TASK", { title, now: nowOf({ wait: "APPROVAL" }) }),
    ],
  });
  assert.equal(
    column("waiting").one("work-now").text,
    "승인을 기다려요",
    "맡긴 일은 무엇을 기다리는지 보인다",
  );
  assert.match(column("waiting").text, new RegExp(title));
  assert.match(column("running").text, /진행 중인 일이 없어요/);

  server.waiting = [];
  server.running = [
    work("work:88", "TASK", {
      title,
      column: "RUNNING",
      now: nowOf({ loginExpiredSubtaskId: 3, done: 1, total: 2 }),
      steps: [
        stepOf({
          title: "지출 확인",
          state: "RUNNING",
          question: "어느 기간을 볼까요?",
          answered: true,
        }),
        stepOf({ state: "TIMED_OUT", title: "주문 조회" }),
      ],
    }),
  ];
  const first = reads("/api/work-tree");
  await setVisible(false);
  assert.equal(reads("/api/work-tree"), first, "가려질 때는 읽지 않는다");
  await setVisible(true);
  assert.equal(reads("/api/work-tree"), first + 1);
  assert.ok(!column("waiting").text.includes(title));
  const task = card("work:88");
  assert.match(task.one("work-now").text, /로그인 시간이 지난 작업/);
  await task.click(new RegExp(title));
  assert.match(task.text, /선택했어요/);
  assert.match(task.text, /주문 조회 · 시간 지남/);

  // 펼친 채 단계가 없어지면 빈 칸을 남기지 않는다.
  server.running = [work("work:88", "TASK", { title, column: "RUNNING" })];
  await announce("notifications-changed");
  assert.equal(card("work:88").all("work-detail").length, 0);

  server.running = [];
  await announce("notifications-changed");
  assert.equal(reads("/api/work-tree"), first + 3);
  assert.match(column("running").text, /진행 중인 일이 없어요/);
});

test("실행하지 못한 승인은 까닭과 닫기가 있고 정책이 막은 것은 다시 시도가 없으며, 닫으면 완료 열의 실패로 간다", async (t) => {
  const RETRY = "0f0e0d0c-0b0a-4908-8706-0504030201aa";
  const POLICY = "0f0e0d0c-0b0a-4908-8706-0504030201bb";
  const failed = (id: string, title: string, refusal: string, retry: boolean) =>
    work(`approval:${id}`, "APPROVAL", {
      title,
      now: nowOf({ wait: "APPROVAL", label: title, refusal, retry }),
    });
  const { server, column, card, has, asked } = await board(t, {
    waiting: [
      failed(RETRY, "장바구니 담기", "connection_changed", true),
      failed(POLICY, "결제하기", "policy_denied", false),
    ],
    first: ({ path }) => {
      if (!path.endsWith("/acknowledge")) return undefined;
      server.waiting = server.waiting.slice(0, 1);
      server.finished = [
        finished(`approval:${POLICY}`, "APPROVAL", "2026-12-04", {
          state: "FAILED",
          title: "결제하기",
          detail: detailOf({ errorCode: "policy_denied" }),
        }),
      ];
      return { actionId: POLICY, status: "REJECTED" };
    },
  });
  const retryable = card(`approval:${RETRY}`);
  assert.equal(retryable.one("work-kind").text, "승인한 일 · 실패");
  assert.equal(retryable.all("work-now").length, 0, "까닭은 한 번만 보인다");
  assert.match(
    retryable.one("work-failed").text,
    /연결이 바뀌어 실행하지 않았어요/,
  );
  assert.equal(
    retryable.links("다시 시도")[0]!.attr("href"),
    `/?retry=${RETRY}`,
  );
  assert.equal(retryable.buttons("닫기").length, 1);
  assert.equal(retryable.buttons("이어 하기").length, 0);

  const policy = card(`approval:${POLICY}`);
  assert.match(policy.one("work-failed").text, /정책상 실행할 수 없어요/);
  assert.equal(policy.links("다시 시도").length, 0);
  await policy.click("닫기");
  assert.ok(
    asked.some(
      ({ method, path }) =>
        method === "POST" &&
        path === `/api/connector-actions/${POLICY}/acknowledge`,
    ),
  );
  assert.equal(has(`approval:${POLICY}`), false);
  const row = column("finished").one("finished-row");
  assert.match(row.text, /결제하기/);
  assert.equal(row.one("finished-state").text, "실패");
});

const PAY = "pay";
const payment = () =>
  followUp(PAY, "장보기 결제 마치기", { paymentResumable: true });
const isResume = ({ path }: Asked) =>
  path === `/api/follow-ups/${PAY}/resume-payment`;
const isList = ({ method, path }: Asked) =>
  method === "GET" && path === "/api/follow-ups";

test("이어 갈 수 있는 결제 할 일에 지금 하기가 있고, 누르면 다시 읽으며 이미 이어 간 결제면 안내를 남기고 단추가 빠진다", async (t) => {
  let conflict = false;
  const { server, screen, asked, reads } = await board(t, {
    followUps: [payment(), followUp("plain", "보통 할 일")],
    first: (request) => {
      if (!isResume(request) || !conflict) return undefined;
      server.followUps = [followUp(PAY, "장보기 결제 마치기")];
      return refused(409, "FOLLOW_UP_STATE_CONFLICT");
    },
  });
  const cards = () => screen.all("follow-up-card");
  assert.deepEqual(texts(cards()[0]!.buttons()), [
    "지금 하기",
    "다르게 하기",
    "하지 않기",
  ]);
  assert.equal(cards()[1]!.buttons("지금 하기").length, 0);

  const before = reads("/api/follow-ups");
  await cards()[0]!.click("지금 하기");
  assert.equal(asked.filter(isResume).length, 1);
  assert.equal(reads("/api/follow-ups"), before + 1);
  assert.ok(!cards()[0]!.text.includes("결제예요"));

  conflict = true;
  await cards()[0]!.click("지금 하기");
  assert.match(cards()[0]!.text, /이미 이어 가고 있거나 끝난 결제예요\./);
  assert.deepEqual(texts(cards()[0]!.buttons()), ["다르게 하기", "하지 않기"]);
});

for (const [when, code, blocked, reason] of [
  [
    "맡긴 일이 끝난",
    "PAYMENT_WORK_ENDED",
    { paymentWorkEnded: true },
    /맡긴 일이 끝나 이어 갈 수 없어요\. 주문 내역을 직접 확인할 수 있어요\. 할 일을 닫으려면 하지 않기를 눌러 주세요\./g,
  ],
  [
    "맡긴 일이 다른 확인을 기다리는",
    "PAYMENT_WORK_WAITING",
    { paymentWorkWaiting: true },
    /맡긴 일이 아직 기다리는 것이 있어요\. 대화에 남은 카드나 질문이 있으면 먼저 마치고, 없으면 잠시 뒤 다시 확인해 주세요\./g,
  ],
] as const)
  test(`${when} 결제 할 일은 지금 하기 대신 까닭을 보이고, 열어 둔 화면에서 늦게 눌러도 같은 까닭을 한 번만 보이며, 까닭이 풀리면 글을 지우고 단추를 다시 보인다`, async (t) => {
    const { server, screen } = await board(t, {
      followUps: [payment()],
      first: (request) => {
        if (!isResume(request)) return undefined;
        server.followUps = [followUp(PAY, "장보기 결제 마치기", blocked)];
        return refused(409, code);
      },
    });
    const card = () => screen.one("follow-up-card");
    assert.equal(card().text.match(reason), null);

    await card().click("지금 하기");

    assert.equal(card().text.match(reason)?.length, 1);
    assert.deepEqual(texts(card().buttons()), ["다르게 하기", "하지 않기"]);

    // 까닭이 풀려 다시 읽으면 거절될 때의 글을 남기지 않는다
    server.followUps = [payment()];
    await announce("attention-changed");

    assert.equal(card().text.match(reason), null);
    assert.equal(card().buttons("지금 하기").length, 1);
  });

test("지금 하기는 업데이트 중이면 그 글과 단추를 남기고, 성공하면 다시 읽을 때까지 막으며, 지워진 할 일이면 카드를 뺀다", async (t) => {
  let status = 503;
  let held: Promise<void> | null = null;
  const { server, screen } = await board(t, {
    followUps: [payment()],
    first: async (request) => {
      if (isList(request) && held) await held;
      if (!isResume(request) || status === 204) return undefined;
      if (status === 503) return refused(503, "SERVICE_UPDATING");
      server.followUps = [];
      return refused(404, "FOLLOW_UP_NOT_FOUND");
    },
  });
  const card = () => screen.one("follow-up-card");
  const resume = () => card().buttons("지금 하기")[0]!;
  await resume().click();
  assert.match(card().text, /업데이트 중이에요\. 잠시 뒤 다시 보내 주세요\./);
  assert.equal(resume().disabled, false);

  status = 204;
  let release = () => {};
  held = new Promise((done) => (release = done));
  await resume().click();
  assert.ok(
    card()
      .buttons()
      .every((button) => button.disabled),
  );
  held = null;
  release();
  await settle();
  assert.equal(resume().disabled, false);
  assert.ok(!card().text.includes("업데이트 중이에요"));

  status = 404;
  await resume().click();
  assert.equal(screen.all("follow-up-card").length, 0);
});

const stoppedCard = (name: string) =>
  work(`handoff:${name}`, "HANDOFF", {
    resumeKey: `ask:${name}`,
    now: nowOf({ wait: "HANDOFF", need: "login", label: "네이버" }),
  });
const NOTICE = "work-resume-notice";

test("이미 이어 가는 일의 문구는 단추가 빠지거나 진행 중 열로 옮겨도 남고, 새 열쇠가 오면 지우고 단추를 켠다", async (t) => {
  const [already, moved] = [stoppedCard("already"), stoppedCard("moved")];
  const { server, column, card, asked } = await board(t, {
    waiting: [already, moved],
    first: ({ path }) =>
      path.endsWith("/resume") ? { outcome: "ALREADY_RUNNING" } : undefined,
  });
  // 멈춘 일은 펼치지 않아도 단추가 보인다.
  assert.equal(card(already.key).all("work-detail").length, 0);
  server.waiting = [{ ...already, resumeKey: null }, moved];
  await card(already.key).click("이어 하기");
  assert.equal(card(already.key).buttons("이어 하기").length, 0);
  assert.equal(card(already.key).one(NOTICE).text, "이미 이어 가고 있어요");
  assert.deepEqual(moves, []);
  assert.deepEqual(
    asked
      .filter(({ path }) => path.endsWith("/resume"))
      .map(({ path, body }) => [path, body]),
    [["/api/task-catalog/resume", { id: "ask:already" }]],
  );

  server.waiting = [{ ...already, resumeKey: "ask:777" }, moved];
  await announce("attention-changed");
  assert.equal(card(already.key).buttons("이어 하기")[0]!.disabled, false);
  assert.equal(card(already.key).all(NOTICE).length, 0);

  server.waiting = [];
  server.running = [{ ...moved, column: "RUNNING", resumeKey: null }];
  await card(moved.key).click("이어 하기");
  const running = column("running").one(
    (node) => node.dataset.key === moved.key,
  );
  assert.equal(running.one(NOTICE).text, "이미 이어 가고 있어요");
  assert.equal(running.buttons("이어 하기").length, 0);
  assert.equal(column("waiting").all("work-card").length, 0);
});

test("그만둔 일은 알리고 단추를 다시 켜지 않으며, 다시 시킨 일은 열쇠를 보내고, 살아 있는 카드는 결과까지 넘기고 기본 대화로 간다", async (t) => {
  const live = {
    outcome: "LIVE",
    conversationId: CONVERSATION,
    defaultChat: true,
    target: { kind: "approval", id: "1", messageId: null, askIndex: null },
  };
  const outcomes: Record<string, unknown> = {
    "ask:quit": { outcome: "STOPPED" },
    "ask:again": { outcome: "RESUMED" },
    "ask:live": live,
  };
  const { card, asked } = await board(t, {
    waiting: ["quit", "again", "live"].map(stoppedCard),
    first: ({ path, body }) =>
      path.endsWith("/resume")
        ? outcomes[(body as { id: string }).id]
        : undefined,
  });
  await card("handoff:quit").click("이어 하기");
  assert.equal(card("handoff:quit").one(NOTICE).text, "그만둔 일이에요");
  assert.ok(card("handoff:quit").buttons("이어 하기")[0]!.disabled);
  assert.deepEqual(moves, []);

  await card("handoff:again").click("이어 하기");
  assert.deepEqual(
    asked.findLast(({ path }) => path.endsWith("/resume"))!.body,
    {
      id: "ask:again",
    },
  );
  assert.deepEqual(moves, ["/"]);
  assert.equal(sessionStorage.getItem("task-catalog-resume"), null);

  await card("handoff:live").click("이어 하기");
  assert.deepEqual(moves, ["/", "/"]);
  assert.deepEqual(
    JSON.parse(sessionStorage.getItem("task-catalog-resume")!),
    live,
  );
});

test("추천 목록은 그 탭을 처음 열 때 붙어 준비를 한 번만 보내고, 탭을 오가도 다시 붙지 않는다", async (t) => {
  const { screen, reads } = await board(t, {
    first: ({ path }) =>
      path === "/api/use-cases"
        ? { available: [], connectable: [] }
        : undefined,
  });
  const prepare = "/api/task-catalog/suggestions/prepare";
  const [progress, recommend] = screen.role("tab");
  assert.deepEqual(texts(screen.role("tab")), ["진행 상황", "추천"]);
  assert.equal(progress!.attr("aria-selected"), "true");
  assert.equal(reads(prepare), 0);
  await recommend!.click();
  assert.equal(recommend!.attr("aria-selected"), "true");
  await progress!.click();
  await recommend!.click();
  assert.equal(reads(prepare), 1);
  assert.deepEqual(moves, [
    "/todo?tab=recommend",
    "/todo",
    "/todo?tab=recommend",
  ]);
});

test("진행 중인 할 일을 자동으로 다시 읽다 실패해도 카드를 두고 다음에 다시 읽는다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const running = followUp("running", "장보기", {
    startText: "장을 봐 줘",
    runningConversationId: CONVERSATION,
  });
  const { server, screen, reads } = await board(t, {
    followUps: [running, followUp("waiting", "수리 문의")],
  });
  const waitingCard = screen.one("todo-waiting").one("follow-up-card");
  await waitingCard.click("다르게 하기");
  const before = reads("/api/follow-ups");
  server.first = (request) =>
    isList(request) ? refused(503, "SERVICE_UPDATING") : undefined;

  await pass(t, 5_000);

  assert.equal(reads("/api/follow-ups"), before + 1);
  assert.match(screen.one("todo-running").one("follow-up-card").text, /장보기/);
  assert.equal(
    screen.one("todo-waiting").one("follow-up-card").tags("form").length,
    1,
  );

  server.first = undefined;
  server.followUps = [
    { ...running, runningConversationId: null },
    followUp("waiting", "수리 문의"),
  ];
  await pass(t, 5_000);

  assert.equal(reads("/api/follow-ups"), before + 2);
  assert.equal(screen.one("todo-running").all("follow-up-card").length, 0);
  assert.equal(screen.one("todo-waiting").all("follow-up-card").length, 2);
});

test("빈 할 일 목록을 다시 읽지 못하면 빈 문구를 숨기고 다시 읽기가 성공하면 새 수를 보인다", async (t) => {
  const { server, screen, column } = await board(t);
  assert.match(column("waiting").text, /기다리는 일이 없어요/);
  assert.match(column("running").text, /진행 중인 일이 없어요/);

  server.followUps = [followUp("new", "새 할 일")];
  server.first = (request) =>
    isList(request) ? refused(503, "SERVICE_UPDATING") : undefined;
  await announce("attention-changed");

  assert.equal(column("waiting").buttons("다시 읽기").length, 1);
  assert.doesNotMatch(column("waiting").text, /기다리는 일이 없어요/);
  assert.doesNotMatch(column("running").text, /진행 중인 일이 없어요/);
  assert.equal(screen.all("todo-waiting-count").length, 0);

  server.first = undefined;
  await column("waiting").click("다시 읽기");
  assert.match(column("waiting").one("follow-up-card").text, /새 할 일/);
  assert.equal(screen.one("todo-waiting-count").text, "대기 1건");
  assert.match(column("running").text, /진행 중인 일이 없어요/);
});

test("하지 않기가 성공한 뒤 목록을 읽지 못하면 다시 읽기로 닫힌 할 일을 반영한다", async (t) => {
  const row = followUp("waiting", "수리 문의");
  let unavailable = false;
  const { server, screen } = await board(t, {
    followUps: [row],
    first: (request) => {
      if (request.path === "/api/follow-ups/waiting/drop") {
        unavailable = true;
        server.followUps = [];
        return { ...row, status: "DROPPED" };
      }
      if (unavailable && isList(request))
        return refused(503, "SERVICE_UPDATING");
    },
  });

  const waiting = screen.one("todo-waiting");
  await waiting.one("follow-up-card").click("하지 않기");
  assert.equal(waiting.buttons("다시 읽기").length, 1);
  assert.equal(waiting.all("column-count").length, 0);
  assert.equal(screen.all("todo-waiting-count").length, 0);
  assert.equal(
    waiting.one("follow-up-card").buttons("하지 않기")[0]!.disabled,
    true,
  );

  unavailable = false;
  await waiting.click("다시 읽기");

  assert.equal(waiting.all("follow-up-card").length, 0);
  assert.match(waiting.text, /기다리는 일이 없어요/);
  assert.equal(waiting.buttons("다시 읽기").length, 0);
});
