import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType } from "react";
import {
  SEEN_SETTLE_MS,
  SUGGESTION_POLL_MS,
} from "../../src/lib/task-catalog.ts";
import {
  answerRequests,
  loadMounted,
  mount,
  moves,
  pass,
  setVisible,
  settle,
  watchers,
  type Asked,
} from "./mounted-screen.ts";

/**
 * 「추천」 탭의 비서의 제안(docs/features/agent/task-catalog/spec.md REQ13, REQ14, REQ15, REQ17, REQ23, REQ24, REQ31)을 실제 부품으로 띄워
 * 상태와 보내는 요청을 본다. 배치, 실제로 보인 카드의 판정, 대화로 넘어간 뒤의 말풍선은 todo-recommend.spec.ts 가 본다.
 */

const { RecommendList } = loadMounted<{ RecommendList: ComponentType }>(
  "src/components/use-cases/use-case-list.tsx",
);
const { UserMessageText } = loadMounted<{
  UserMessageText: ComponentType<{ text: string }>;
}>("src/components/chat/user-message-text.tsx");

const template = (id: string, title: string, category: string) => ({
  connectorId: null,
  connectorTitle: null,
  id,
  title,
  prompt: `${title} 해 줘`,
  description: `${title} 설명`,
  category,
  icon: null,
  steps: ["첫 단계", "둘째 단계"],
});
const BOARD = {
  available: [
    template("week-weather", "이번 주 날씨와 챙길 것", "daily"),
    template("compare", "상품 비교해서 고르기", "shopping"),
  ],
  connectable: [
    {
      ...template("send-note", "보낼 메일 초안 쓰기", "writing"),
      connectorId: "demo-mail",
      connectorTitle: "검사용 메일",
    },
  ],
};

const suggestion = (
  n: number,
  title: string,
  category: string,
  evidence?: string,
) => ({
  id: String(n).repeat(32),
  title,
  description: `${title} 설명`,
  evidence,
  goal: `${title} 목표 글`,
  steps: ["조건 정하기", "찾기", "정리"],
  category,
});
const TAX = suggestion(1, "연말정산 서류 모아 드릴게요", "life");
const INK = suggestion(2, "프린터 잉크 다시 찾아 드릴게요", "shopping");
const FIVE = [
  TAX,
  INK,
  suggestion(3, "세제 다시 찾아 드릴게요", "shopping"),
  suggestion(4, "휴지 다시 찾아 드릴게요", "shopping"),
  suggestion(5, "생수 다시 찾아 드릴게요", "shopping"),
];
const ready = (cards: unknown[]) => ({ state: "READY", cards });
const at = (card: { id: string }, action: string) =>
  `/api/task-catalog/suggestions/${card.id}/${action}`;

/** 요청 끝 이름마다의 답이다. 함수면 부를 때마다 정한다. */
type Answers = Record<string, unknown>;

async function open(t: TestContext, answers: Answers = {}) {
  t.mock.timers.enable({ apis: ["setTimeout", "Date"] });
  sessionStorage.removeItem("use-case-prompt");
  moves.length = 0;
  watchers.length = 0;
  const all: Answers = {
    "use-cases": BOARD,
    prepare: ready([TAX, INK]),
    ...answers,
  };
  const asked = answerRequests(t, async ({ path }: Asked) => {
    const name = path.split("/").at(-1)!;
    const answer =
      name in all ? all[name] : new Response(null, { status: 204 });
    return typeof answer === "function" ? await answer() : answer;
  });
  const screen = await mount(t, createElement(RecommendList));
  const cards = () => screen.all("task-suggestion");
  return {
    screen,
    cards,
    titles: () => cards().map((card) => card.tags("span")[2]!.text),
    templates: () => screen.all("use-case-available").map((card) => card.text),
    openCard: (index: number) => cards()[index]!.click(/./),
    detail: () => screen.role("dialog")[0],
    /** 그 이름으로 끝나는 요청이다. */
    sent: (name: string) => asked.filter(({ path }) => path.endsWith(name)),
  };
}
const refused = (status: number) => () =>
  Response.json({ code: "INTERNAL_ERROR", message: "" }, { status });
const gate = (answer: () => unknown) => {
  let release = () => {};
  const held = new Promise<void>((done) => (release = done));
  return { release: () => release(), answer: () => held.then(answer) };
};
const NOTICE = "task-catalog-notice";
const HIDDEN = "task-catalog-hidden";

test("칩은 제안과 템플릿을 함께 거르고, 전체는 세 장과 더 보기, 범주는 그 범주를 모두 보인다", async (t) => {
  const { screen, titles, templates, sent } = await open(t, {
    prepare: ready(FIVE),
  });
  const heads = () => screen.tags("h2").map((head) => head.text);
  const chips = () => screen.all("use-case-category");
  assert.equal(titles().length, 3);
  assert.deepEqual(heads(), ["비서의 제안", "지금 맡길 수 있어요2"]);
  assert.equal(templates().length, 2);
  assert.ok(!screen.text.includes("보낼 메일 초안 쓰기"));
  assert.equal(screen.buttons("더 보기 2").length, 1);
  assert.deepEqual(
    chips().map((chip) => chip.text),
    ["전체", "일상", "쇼핑", "생활과 서류"],
  );

  await screen.click("쇼핑");
  assert.deepEqual(
    titles(),
    FIVE.slice(1).map((card) => card.title),
  );
  assert.equal(heads()[0], "비서의 제안");
  assert.equal(screen.buttons(/더 보기/).length, 0);
  assert.equal(templates().length, 1);
  assert.match(templates()[0]!, /상품 비교해서 고르기/);

  await screen.click("생활과 서류");
  assert.deepEqual(titles(), [TAX.title]);
  assert.deepEqual(templates(), []);
  assert.deepEqual(heads(), ["비서의 제안"]);

  await screen.click("전체");
  assert.equal(titles().length, 3);
  await screen.click("더 보기 2");
  assert.equal(titles().length, 5);
  assert.equal(sent("/prepare").length, 1);
});

test("그날 제안이 없으면 머리와 고르는 중 줄 없이 템플릿만 보인다", async (t) => {
  const { screen, templates } = await open(t, {
    prepare: { state: "NONE", cards: [] },
  });
  assert.equal(templates().length, 2);
  assert.ok(!screen.text.includes("비서의 제안"));
  assert.equal(screen.all("task-suggestions-preparing").length, 0);
});

test("고르는 중이면 한 줄과 템플릿을 보이고, 상태만 다시 읽어 제안이 나타나면 그친다", async (t) => {
  const { screen, cards, templates, sent } = await open(t, {
    prepare: { state: "PREPARING", cards: [] },
    suggestions: ready([TAX, INK]),
  });
  assert.equal(
    screen.one("task-suggestions-preparing").text,
    "비서가 제안을 고르는 중이에요",
  );
  assert.equal(templates().length, 2);
  await pass(t, SUGGESTION_POLL_MS - 1);
  assert.equal(sent("/suggestions").length, 0);
  await pass(t, 1);
  assert.equal(cards().length, 2);
  assert.equal(screen.all("task-suggestions-preparing").length, 0);
  await pass(t, SUGGESTION_POLL_MS * 2);
  assert.equal(sent("/suggestions").length, 1);
  assert.equal(sent("/prepare").length, 1);
});

test("준비 응답이 1.5초보다 늦으면 뼈대만 두다 템플릿부터 그리고, 늦게 온 제안은 그 뒤에 나타난다", async (t) => {
  const late = gate(() => ready([TAX, INK]));
  const { cards, templates } = await open(t, { prepare: late.answer });
  await pass(t, 1_400);
  assert.equal(templates().length, 0);
  await pass(t, 200);
  assert.equal(templates().length, 2);
  assert.equal(cards().length, 0);
  late.release();
  await settle();
  assert.equal(cards().length, 2);
});

test("시작하기는 시작 기록을 적고 근거와 목표 글, 번호 단계를 기본 대화로 넘기며 단추를 다시 켜지 않는다", async (t) => {
  const grounded = suggestion(
    6,
    "교환 기한 챙겨 드릴게요",
    "shopping",
    "근거 글",
  );
  const { goal, steps, evidence } = grounded;
  const { screen, openCard, detail, titles, sent } = await open(t, {
    prepare: ready([grounded, INK]),
    start: { goal, steps, evidence },
  });
  assert.equal(screen.all("suggestion-evidence").length, 0);
  await openCard(0);
  assert.equal(detail()!.one("suggestion-evidence").text, "근거근거 글");
  await detail()!.click("시작하기");
  assert.deepEqual(
    sent("/start").map(({ path }) => path),
    [at(grounded, "start")],
  );
  assert.equal(
    sessionStorage.getItem("use-case-prompt"),
    `비서의 제안\n근거 글\n\n${goal}\n\n이렇게 해 줘\n1) 조건 정하기\n2) 찾기\n3) 정리`,
  );
  assert.deepEqual(moves, ["/"]);
  assert.deepEqual(titles(), [INK.title]);
  assert.ok(
    detail()!
      .buttons()
      .every((button) => button.disabled),
  );
});

test("그날 카드에 없는 제안은 보내지 않고 창에 알리며 목록에서 빼고, 시작하지 못하면 다시 누를 수 있다", async (t) => {
  let status = 500;
  const { openCard, detail, titles, sent } = await open(t, {
    start: () => refused(status)(),
  });
  await openCard(0);
  await detail()!.click("시작하기");
  assert.equal(
    detail()!.one(NOTICE).text,
    "시작하지 못했어요. 다시 눌러 주세요",
  );
  assert.equal(titles().length, 2);
  status = 404;
  await detail()!.click("시작하기");
  assert.equal(
    detail()!.one(NOTICE).text,
    "지금은 없는 제안이에요. 탭을 다시 열면 새 제안을 볼 수 있어요",
  );
  assert.ok(
    detail()!
      .buttons()
      .every((button) => button.disabled),
  );
  assert.equal(sent("/start").length, 2);
  assert.deepEqual(titles(), [INK.title]);
  assert.deepEqual(moves, []);
  assert.equal(sessionStorage.getItem("use-case-prompt"), null);
});

test("이런 건 빼 줘는 카드를 빼고 제목이 든 말을 넘기며, 빼지 못하면 창에 알리고 다시 누를 수 있다", async (t) => {
  let fail = true;
  const { openCard, detail, titles, sent } = await open(t, {
    exclude: () =>
      fail ? refused(500)() : new Response(null, { status: 204 }),
  });
  await openCard(0);
  await detail()!.click("이런 건 빼 줘");
  assert.equal(
    detail()!.one(NOTICE).text,
    "제안을 빼지 못했어요. 다시 눌러 주세요",
  );
  assert.equal(titles().length, 2);
  assert.deepEqual(moves, []);

  fail = false;
  await detail()!.click("이런 건 빼 줘");
  assert.deepEqual(titles(), [INK.title]);
  assert.ok(
    detail()!
      .buttons()
      .every((button) => button.disabled),
  );
  assert.equal(
    sessionStorage.getItem("use-case-prompt"),
    `「${TAX.title}」 같은 제안은 빼 줘`,
  );
  assert.deepEqual(moves, ["/"]);
  assert.deepEqual(
    sent("/exclude").map(({ path }) => path),
    [at(TAX, "exclude"), at(TAX, "exclude")],
  );
  assert.equal(sent("/hide").length + sent("/start").length, 0);
});

test("숨긴 제안은 창을 닫고 빠지며, 되돌리기로 제자리에 돌아오고 요청을 번호와 열쇠로 보낸다", async (t) => {
  const { screen, openCard, detail, titles, sent } = await open(t);
  await openCard(0);
  assert.equal(detail()!.tags("h2")[0]!.text, TAX.title);
  assert.deepEqual(
    detail()!
      .all("use-case-detail-step")
      .map((step) => step.text),
    ["1조건 정하기", "2찾기", "3정리"],
  );
  await detail()!.click("숨기기");
  assert.equal(detail(), undefined);
  assert.deepEqual(titles(), [INK.title]);
  assert.match(screen.one(HIDDEN).text, /숨겼어요/);
  const [hidden] = sent("/hide");
  assert.equal(hidden!.path, at(TAX, "hide"));
  assert.match((hidden!.body as { requestKey: string }).requestKey, /\S/);

  await screen.click("되돌리기");
  assert.equal(screen.all(HIDDEN).length, 0);
  assert.deepEqual(titles(), [TAX.title, INK.title]);
  assert.deepEqual(
    sent("/restore").map(({ path }) => path),
    [at(TAX, "restore")],
  );
});

test("숨기기 응답이 늦으면 카드는 바로 돌아오고 되돌리기 요청은 숨기기가 끝난 뒤에 간다", async (t) => {
  const late = gate(() => new Response(null, { status: 204 }));
  const { screen, openCard, detail, titles, sent } = await open(t, {
    hide: late.answer,
  });
  await openCard(0);
  await detail()!.click("숨기기");
  await screen.click("되돌리기");
  assert.deepEqual(titles(), [TAX.title, INK.title]);
  assert.equal(sent("/hide").length, 1);
  assert.equal(sent("/restore").length, 0);
  late.release();
  await settle();
  assert.deepEqual(
    sent("/restore").map(({ path }) => path),
    [at(TAX, "restore")],
  );
});

test("되돌리기 요청이 실패하면 카드를 다시 숨기고 되돌리기를 다시 보인다", async (t) => {
  const late = gate(refused(500));
  const { screen, openCard, detail, titles, sent } = await open(t, {
    restore: late.answer,
  });
  await openCard(0);
  await detail()!.click("숨기기");
  await screen.click("되돌리기");
  // 답이 오기 전에는 돌아온 채다. 실패한 답이 카드를 다시 숨긴 것임을 가른다.
  assert.equal(titles().length, 2);
  assert.equal(sent("/restore").length, 1);
  late.release();
  await settle();
  assert.deepEqual(titles(), [INK.title]);
  assert.equal(screen.one(HIDDEN).buttons("되돌리기").length, 1);
});

test("보인 카드는 잠시 머문 뒤 한 번만 적고, 가려진 동안은 미루며, 적지 못하면 알리지 않고 다시 보일 때 적는다", async (t) => {
  let status = 500;
  const { screen, cards, sent } = await open(t, {
    prepare: ready(FIVE),
    shown: () =>
      status === 500 ? refused(500)() : new Response(null, { status: 204 }),
  });
  const seen = async () => {
    const watcher = watchers.findLast(({ targets }) => targets.length > 0)!;
    watcher.see([...watcher.targets], 1);
    await pass(t, SEEN_SETTLE_MS);
  };
  const ids = FIVE.map((card) => card.id);
  assert.equal(sent("/shown").length, 0);
  await seen();
  assert.deepEqual(
    sent("/shown").map(({ body }) => body),
    [{ ids: ids.slice(0, 3) }],
  );
  assert.equal(cards().length, 3);
  assert.equal(screen.all(NOTICE).length, 0);

  status = 204;
  await setVisible(false);
  await screen.click("더 보기 2");
  await seen();
  assert.equal(sent("/shown").length, 1);
  await setVisible(true);
  await pass(t, SEEN_SETTLE_MS);
  assert.deepEqual(sent("/shown").at(-1)!.body, { ids });
  await seen();
  assert.equal(sent("/shown").length, 2);
});

test("근거가 없는 옛 제안은 상세 창에 근거 줄이 없고, 시작한 글도 머리 없이 목표 글과 단계뿐이다", async (t) => {
  const { goal, steps } = TAX;
  const { openCard, detail } = await open(t, { start: { goal, steps } });
  await openCard(0);
  assert.ok(detail()!.text.includes(TAX.description));
  assert.equal(detail()!.all("suggestion-evidence").length, 0);
  await detail()!.click("시작하기");
  const sentText = sessionStorage.getItem("use-case-prompt")!;
  const bubble = await mount(
    t,
    createElement(UserMessageText, { text: sentText }),
  );
  assert.ok(bubble.text.startsWith(goal));
  assert.ok(bubble.text.includes("이렇게 해 줘 1) 조건 정하기"));
  assert.ok(!bubble.text.includes("비서의 제안"));
  assert.equal(bubble.all("suggestion-start").length, 0);
});
