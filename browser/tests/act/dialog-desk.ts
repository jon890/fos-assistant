// 사이트가 띄운 창의 시나리오가 함께 쓰는 합성 화면과 도우미다. 실제 Chromium 하나를 띄우고 끝나면 닫는다.

import assert from "node:assert/strict";
import type { TestContext } from "node:test";
import type { DialogView } from "../../service/act/dialog-guard.ts";
import {
  type Answer,
  LiveBrowser,
  SHOP,
  until,
} from "../support/live-browser.ts";

export const PRIVATE = "사이트가 쓴 비공개 글";

export const RULES = {
  ownedSites: [],
  excludedTabIds: [] as string[],
  busyRootTabIds: { relay: [], login: [] },
  closeAlerts: true,
};

/** 비서가 답할 수 있게 번호와 뜬 탭을 함께 알린 창이다. 그 둘과 잘렸는지, 문서의 주소와 새 문서인지를 뺀 종류와 글을 돌려준다. */
export function numbered(dialog: unknown) {
  const { id, tabId, truncated, url, ...shown } = dialog as DialogView;
  assert.ok(Number.isSafeInteger(id) && tabId, JSON.stringify(dialog));
  assert.equal(truncated, false);
  assert.match(url!, /^http/);
  delete shown.arrived;
  return shown;
}

export async function desk(t: TestContext, disabled?: string[]) {
  const live = await LiveBrowser.start(disabled);
  t.after(() => live.stop());
  const ways = {
    alert: `alert('${PRIVATE}')`,
    confirm: `window.answer=confirm('${PRIVATE}')`,
    prompt: `window.answer=prompt('${PRIVATE}','기본값')`,
  };
  const button = (name: string, script: string) =>
    `<button onclick="${script}">${name}</button>`;
  const say = "document.querySelector('p').textContent=";
  live.pages.set("/", `<p>기본 화면</p>${button("다음", say + "'눌림'")}`);
  for (const [kind, script] of Object.entries(ways)) {
    live.pages.set(
      "/" + kind,
      `<p>주문서</p>${button("확인하기", `${script};${say}'지난 뒤'`)}${button("다음", say + "'둘째'")}`,
    );
    live.pages.set(
      "/load-" + kind,
      `<p>주문서</p><script>${script}</script><p>본문 끝</p>`,
    );
  }
  live.pages.set(
    "/leave",
    `<p>작성 중</p>${button("나가기", "location.href='/'")}<script>addEventListener('beforeunload',(e)=>{e.preventDefault();e.returnValue='x'})</script>`,
  );
  const pay = `<p>주문서</p><button onclick="${say}'결제됨'">결제하기</button><input aria-label="카드번호" value="hidden-secret-1">`;
  live.pages.set("/pay", pay);
  live.pages.set(
    "/frame-alert",
    `<p>주문서</p><iframe></iframe><script>frames[0].${ways.alert}</script>`,
  );
  live.pages.set("/pay-alert", `${pay}<script>${ways.alert}</script>`);
  const timed = async (
    operation: string,
    data: object,
    options?: { deadline?: number; caller?: string },
  ) => {
    const start = performance.now();
    const answer = await live.call(operation, data, options);
    return { answer, ms: performance.now() - start };
  };
  const go = async (
    path: string,
    more: object = { excludedTabIds: [], closeAlerts: true },
    deadline = 8000,
  ) =>
    timed(
      "screen.navigate",
      { url: SHOP + path, ownedSites: [], ...more },
      { deadline },
    );
  const read = (rules: object = RULES) => timed("screen.read", rules);
  const act = (
    seen: Answer,
    names: string[],
    more: object = {},
    effect = "write",
    deadline = 15_000,
  ) => {
    const page = seen.result!.page;
    return timed(
      "screen.act",
      {
        ...RULES,
        actId: crypto.randomUUID(),
        tabId: seen.result!.tabId,
        documentUrl: page.url,
        document: page.document,
        steps: names.map((name) => {
          const row = page.elements.find((e) => e.label === name);
          return {
            action: "click",
            effect,
            target: {
              ref: row.ref,
              kind: row.kind,
              label: row.label,
              human: row.human_only === true,
              state: "",
              expanded: row.expanded,
            },
          };
        }),
        ...more,
      },
      { deadline },
    );
  };
  const quick = ({ ms }: { ms: number }) =>
    assert.ok(ms < 3000, `마감보다 먼저 끝나야 한다: ${Math.round(ms)}ms`);
  const trim = () =>
    timed(
      "screen.trim",
      { maxAttached: 0, guardedTabIds: [], finishing: true },
      { caller: "system" },
    );
  // 앞 시나리오가 남긴 창과 함께 탭을 모두 닫고 새 탭에서 시작한다
  const fresh = async () => {
    const before = await live.tabs();
    const next = await live.create("about:blank");
    for (const { id } of before) await live.close(id);
    await until(async () => {
      const { answer } = await timed("screen.tabs", {});
      const tabs = answer.result?.tabs;
      return tabs?.length === 1 && tabs[0].id === next;
    });
    return next;
  };
  const texts = async () => (await read()).answer.result!.page.text;

  // 새로 연 탭은 주소가 정해지기 전에 읽지 못한다. 앞 탭에도 같은 글이 있으면 어느 탭이 열린 것인지 함께 준다
  const loaded = (text: string, tabId?: string) =>
    until(async () => {
      const { result } = (await read()).answer;
      return (
        (!tabId || result?.tabId === tabId) && result?.page.text.includes(text)
      );
    });

  // 문서를 여는 도중에 뜨는 창이라 이동과 읽기 가운데 먼저 만난 쪽이 글을 알린다
  const told = (...answers: Answer[]) =>
    answers.flatMap(({ result }) => result?.dialogs ?? []);

  return {
    live,
    ways,
    button,
    timed,
    go,
    read,
    act,
    quick,
    trim,
    fresh,
    texts,
    loaded,
    told,
    say,
  };
}
