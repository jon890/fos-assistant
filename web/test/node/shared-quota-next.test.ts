import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType, type ReactNode } from "react";
import {
  act,
  answerRequests,
  loadMounted,
  mount,
  setVisible,
  settle,
  type Screen,
} from "./mounted-screen.ts";

/**
 * 공용 사용량을 다 쓴 뒤 무슨 일이 일어나는지를 입력창 위 안내와 모델 목록, 「AI 구독」 화면이 무엇이라 적는지 실제 부품으로 본다(하루 한도 스펙
 * REQ5). 휴대폰 폭에서 문장이 잘리지 않는 것은 shared-quota.spec.ts 가 본다.
 */

const Pass = ({ children }: { children?: ReactNode }) => children;
const STUBS = {
  "radix-ui": {
    Popover: {
      Root: Pass,
      Portal: Pass,
      Content: Pass,
      Anchor: () => null,
    },
  },
  "@/components/ui/tooltip-button": { focusWithoutTooltip() {} },
};

const { SharedQuotaNotice } = loadMounted<{
  SharedQuotaNotice: ComponentType<{ data: object | null }>;
}>("src/components/chat/shared-quota-notice.tsx", STUBS);
const { useModelTierChoice, ModelTierPopover } = loadMounted<{
  useModelTierChoice(props: object): object;
  ModelTierPopover: ComponentType<Record<string, unknown>>;
}>("src/components/chat/model-picker.tsx", STUBS);
const { useModelTiers } = loadMounted<{
  useModelTiers(context: object): {
    data: object | null;
    applySaved(update: (current: unknown) => unknown): void;
  };
}>("src/components/chat/use-model-tiers.ts", STUBS);
const { AiSubscriptionSettings } = loadMounted<{
  AiSubscriptionSettings: ComponentType;
}>("src/components/settings/ai-subscription-settings.tsx", STUBS);

const EXHAUSTED = "오늘 공용 사용량을 다 썼어요. 내일 0시에 다시 채워져요.";
const SWITCH_LINE = "새 글은 내 예시 구독으로 답해요.";
const STOP_LINE = "지금 쓰려면 내 AI 구독을 연결해 주세요.";
const SWITCH = { action: "SWITCH", category: "personal-sub" };
const STOP = { action: "STOP", category: null };

const category = (id: string | null, name: string) => ({
  id,
  name,
  nameSource: null,
  kind: id === null ? "SHARED" : "PERSONAL",
  available: true,
  defaultTier: "MEDIUM",
  tiers: [],
});
const SHARED = category(null, "공용 예시");
const PERSONAL = category("personal-sub", "예시");

const quota = (whenExhausted: object | null, status = "EXHAUSTED") => ({
  remainingPercent: status === "EXHAUSTED" ? 0 : 20,
  status,
  resetsAt: new Date(Date.now() + 3_600_000).toISOString(),
  whenExhausted,
});

const tiersData = (
  sharedQuota: object | null,
  overrides: Record<string, unknown> = {},
) => ({
  admin: false,
  tiers: [],
  groupDefaultTier: "MEDIUM",
  userDefaultTier: null,
  categories: [SHARED, PERSONAL],
  selectedCategory: null,
  sharedQuota,
  ...overrides,
});

type Row = { offered: boolean; state: string | null };

const subscription = ({ offered, state }: Row, index: number) => ({
  provider: `sub-${index}`,
  name: `구독 ${index}`,
  offered,
  howTo: null,
  notices: [],
  credential:
    state === null
      ? null
      : { prefix: "good", savedAt: "2026-12-02T01:00:00Z", state },
});

/** 「AI 구독」 목록만 답한다. */
function serveSubscriptions(t: TestContext, rows: Row[]) {
  return answerRequests(t, () => rows.map(subscription));
}

/** 모델 목록의 사용량 자리다. */
async function list(t: TestContext, data: object): Promise<Screen> {
  function List() {
    const choice = useModelTierChoice({
      data,
      onDataChange() {},
      mode: null,
      tier: null,
      disabled: false,
      onChange: async () => "saved",
      onFailedChange() {},
    });
    return createElement(ModelTierPopover, {
      choice,
      open: true,
      onOpenChange() {},
      anchorRef: { current: null },
    });
  }
  const screen = await mount(t, createElement(List));
  return screen.one("shared-quota");
}

/** 같은 응답을 받은 입력창 위 안내와 모델 목록이다. */
async function both(t: TestContext, data: object) {
  const notice = await mount(t, createElement(SharedQuotaNotice, { data }));
  return {
    notice: notice.one("shared-quota-notice"),
    list: await list(t, data),
  };
}

test("이어 가면 안내와 모델 목록이 응답의 범주 이름으로 새 글이 어디서 답하는지 알린다", async (t) => {
  const asked = serveSubscriptions(t, []);
  const shown = await both(t, tiersData(quota(SWITCH)));

  assert.equal(shown.notice.text, `${EXHAUSTED} ${SWITCH_LINE}`);
  assert.ok(shown.list.text.endsWith(SWITCH_LINE), shown.list.text);
  assert.equal(asked.length, 0);
});

test("멈추고 넣을 수 있는 구독이 있으면 연결해 달라는 문장과 「AI 구독」 링크를 보인다", async (t) => {
  serveSubscriptions(t, [{ offered: true, state: null }]);
  const shown = await both(t, tiersData(quota(STOP)));

  assert.equal(shown.notice.text, `${EXHAUSTED} ${STOP_LINE} AI 구독 연결`);
  assert.ok(shown.list.text.includes(STOP_LINE), shown.list.text);
  for (const part of [shown.notice, shown.list])
    assert.equal(
      part.links("AI 구독 연결")[0]?.attr("href"),
      "/settings/ai-subscription",
    );
});

test("멈추지만 넣을 수 있는 구독이 없으면 채워지는 때만 알린다", async (t) => {
  serveSubscriptions(t, [
    { offered: true, state: "ACTIVE" },
    { offered: false, state: null },
  ]);
  const shown = await both(t, tiersData(quota(STOP)));

  assert.equal(shown.notice.text, EXHAUSTED);
  assert.equal(shown.list.tags("a").length, 0);
});

test("서버가 할 일을 주지 않았거나 이름을 찾지 못하면 짐작하지 않고 지금 안내만 보인다", async (t) => {
  const asked = serveSubscriptions(t, [{ offered: true, state: null }]);
  for (const data of [
    tiersData(quota(null)),
    tiersData(quota(SWITCH), { categories: [SHARED] }),
  ]) {
    const shown = await both(t, data);
    assert.equal(shown.notice.text, EXHAUSTED);
    assert.ok(
      shown.list.text.endsWith("내일 0시에 다시 채워져요."),
      shown.list.text,
    );
  }
  assert.equal(asked.length, 0);
});

test("다 쓰지 않았거나 자기 구독을 고른 대화에는 할 일 문장이 없다", async (t) => {
  const asked = serveSubscriptions(t, [{ offered: true, state: null }]);
  for (const data of [
    tiersData(quota(STOP, "LOW")),
    tiersData(quota(SWITCH), { selectedCategory: "personal-sub" }),
    tiersData(quota(STOP), { selectedCategory: "personal-sub" }),
  ]) {
    const shown = await list(t, data);
    assert.ok(shown.text.endsWith("내일 0시에 다시 채워져요."), shown.text);
  }
  assert.equal(asked.length, 0);
});

test("다른 탭에서 구독을 연결하고 돌아오면 다시 읽어 그 구독의 이름으로 이어 간다고 알린다", async (t) => {
  let linked = false;
  answerRequests(t, ({ path }) => {
    if (path.startsWith("/api/ai-subscriptions"))
      return [subscription({ offered: true, state: null }, 0)];
    return linked
      ? tiersData(quota(SWITCH))
      : tiersData(quota(STOP), { categories: [SHARED] });
  });
  function Composer() {
    const { data } = useModelTiers({
      agentCode: "browser",
      conversationId: null,
      running: false,
    });
    return createElement(SharedQuotaNotice, { data });
  }
  // 처음 읽기와 돌아온 뒤의 읽기 사이에 둘 간격을 지난 것으로 한다.
  const start = Date.now();
  t.mock.timers.enable({ apis: ["Date", "setTimeout"], now: start });
  const screen = await mount(t, createElement(Composer));
  assert.ok(screen.text.includes(STOP_LINE), screen.text);

  linked = true;
  t.mock.timers.setTime(start + 60_000);
  await setVisible(false);
  await setVisible(true);

  assert.equal(screen.text, `${EXHAUSTED} ${SWITCH_LINE}`);
});

test("연결하고 돌아왔는데도 멈춤이면 넣을 구독이 없어진 안내를 거둔다", async (t) => {
  let linked = false;
  answerRequests(t, () => [
    subscription({ offered: true, state: linked ? "ACTIVE" : null }, 0),
  ]);
  const screen = await mount(
    t,
    createElement(SharedQuotaNotice, { data: tiersData(quota(STOP)) }),
  );
  assert.ok(screen.text.includes(STOP_LINE), screen.text);

  linked = true;
  await setVisible(false);
  await setVisible(true);

  assert.equal(screen.text, EXHAUSTED);
});

test("다 쓴 상태에서 선택을 저장하면 이어 갈 범주를 다시 읽고, 남아 있으면 읽지 않는다", async (t) => {
  let status = "EXHAUSTED";
  const other = category("other-sub", "다른");
  let next = "personal-sub";
  const asked = answerRequests(t, () =>
    tiersData(quota({ action: "SWITCH", category: next }, status), {
      categories: [SHARED, PERSONAL, other],
    }),
  );
  let save: () => void = () => {};
  function Composer() {
    const { data, applySaved } = useModelTiers({
      agentCode: "browser",
      conversationId: null,
      running: false,
    });
    save = () => applySaved((current) => current);
    return createElement(SharedQuotaNotice, { data });
  }
  const screen = await mount(t, createElement(Composer));

  next = "other-sub";
  status = "LOW";
  await act(() => save());
  await settle();
  assert.equal(asked.length, 2);

  // 남음으로 바뀐 뒤의 저장은 다시 읽지 않는다.
  await act(() => save());
  await settle();
  assert.equal(asked.length, 2);
  assert.ok(screen.text.includes("20% 남았어요"), screen.text);
});

/** 「AI 구독」 화면의 공용 한도 안내다. 없으면 null 이다. */
async function continuation(t: TestContext, rows: Row[]) {
  serveSubscriptions(t, rows);
  const screen = await mount(t, createElement(AiSubscriptionSettings));
  return screen.all("shared-quota-continuation")[0]?.text ?? null;
}

const CONTINUES =
  "오늘 공용 사용량을 다 쓰면 내 비서는 연결한 구독으로 이어서 답해요. 그때는 그 구독의 한도를 써요.";
const ORDER =
  "새 대화의 기본으로 둔 구독을 먼저 쓰고, 다음은 이 화면의 순서예요.";

test("「AI 구독」 은 공용 한도를 다 쓴 뒤에도 구독 한도를 쓴다고 알린다", async (t) => {
  assert.equal(
    await continuation(t, [{ offered: true, state: null }]),
    CONTINUES,
  );
});

test("「AI 구독」 은 연결한 구독이 여럿이면 이어 가는 순서를 더 적는다", async (t) => {
  assert.equal(
    await continuation(t, [
      { offered: true, state: "ACTIVE" },
      { offered: true, state: "REJECTED" },
    ]),
    `${CONTINUES}${ORDER}`,
  );
});

test("「AI 구독」 은 넣을 수 있는 구독이 없으면 공용 한도 안내를 두지 않는다", async (t) => {
  assert.equal(
    await continuation(t, [{ offered: false, state: "ACTIVE" }]),
    null,
  );
});
