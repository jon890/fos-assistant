// 비서가 번호로 가리킨 창에 답하고 이어 가는 길(screen.act 의 dialog 단계)을 확인한다.

import assert from "node:assert/strict";
import type { ChildProcess } from "node:child_process";
import { EventEmitter } from "node:events";
import { test } from "node:test";
import { desk, PRIVATE, RULES } from "./dialog-desk.ts";
import { parseAct, parseDialogStep } from "../../service/act/acts.ts";
import {
  type AgentAnswer,
  type Dialog,
  Dialogs,
} from "../../service/act/dialogs.ts";
import type { DialogView } from "../../service/act/dialog-guard.ts";
import type { ScreenCdp } from "../../service/stream/stream-cdp.ts";
import { type Answer, SHOP, until } from "../support/live-browser.ts";

test("창에 답하는 단계는 혼자일 때만 받고, 다른 단계와 섞이거나 모양이 다르면 조작으로도 받지 않는다", () => {
  const step = { action: "dialog", dialog: 3, accept: true };
  const target = {
    ref: "e1",
    kind: "button",
    label: "저장",
    human: false,
    state: "",
  };
  const click = { action: "click", target };
  const body = (steps: unknown) => ({
    documentUrl: SHOP,
    document: "1",
    steps,
  });
  assert.ok(parseAct(body([click])), "누르기만 있으면 조작이다");
  const { action: _, ...parsed } = { ...step, text: undefined };
  assert.deepEqual(parseDialogStep([step]), parsed);
  assert.equal(
    parseDialogStep([{ ...step, text: "가".repeat(500) }])?.text?.length,
    500,
  );
  for (const wrong of [
    [step, click],
    [click, step],
    [step, step],
    [{ ...step, dialog: "3" }],
    [{ ...step, dialog: 0 }],
    [{ ...step, accept: "true" }],
    [{ ...step, text: "가".repeat(501) }],
    [{ ...step, accept: false, text: "취소에는 글이 없다" }],
    [{ ...step, target }],
    [null],
    [],
  ]) {
    assert.equal(parseDialogStep(wrong), null, JSON.stringify(wrong));
    assert.equal(parseAct(body(wrong)), null, JSON.stringify(wrong));
  }
});

/** 시작 프로세스의 창 감시에 가짜 탭과 서비스를 붙인다. */
function startup() {
  const dialogs = new Dialogs();
  const answers: unknown[] = [];
  let fail: string | undefined;
  const page = {
    send: async (method: string, params: unknown) => {
      if (method !== "Page.handleJavaScriptDialog") return;
      answers.push(params);
      if (fail) throw new Error(fail);
    },
  } as unknown as ScreenCdp;
  dialogs.track("A", page);
  const sent: { type?: string; result?: AgentAnswer; dialog?: Dialog }[] = [];
  const child = Object.assign(new EventEmitter(), {
    connected: true,
    send: (m: (typeof sent)[number]) => sent.push(m),
  });
  dialogs.bind(child as unknown as ChildProcess);
  child.emit("message", { type: "sync" });
  return {
    dialogs,
    answers,
    child,
    failing: (message?: string) => (fail = message),
    open(type: string, defaultPrompt?: string) {
      page.event("Page.javascriptDialogOpening", {
        type,
        message: type,
        defaultPrompt,
      });
      return sent.findLast((m) => m.type === "open")!.dialog!.id;
    },
    async answer(id: number, accept: boolean, text?: string) {
      const before = sent.length;
      const request = { tabId: "A", id, accept, text };
      child.emit("message", { type: "agent_answer", ...request });
      await new Promise(setImmediate);
      return sent.slice(before).find((m) => m.type === "agent_answered")
        ?.result;
    },
  };
}

test("비서의 답은 종류를 가리지 않고 번호가 같은 창에 전하고, 사이트의 기본값은 보내지 않는다", async () => {
  const { dialogs, answers, open, answer } = startup();
  assert.equal(await answer(open("confirm"), true, "버리는 글"), "answered");
  assert.equal(await answer(open("beforeunload"), false), "answered");
  assert.equal(await answer(open("prompt", "기본값"), true, ""), "answered");
  assert.equal(await answer(open("prompt", "기본값"), false), "answered");
  assert.deepEqual(answers, [
    { accept: true },
    { accept: false },
    { accept: true, promptText: "" },
    { accept: false },
  ]);
  dialogs.close();
});

test("지난 번호와 alert, 사람이 보는 탭의 창에는 답하지 않고 까닭을 준다", async () => {
  const { dialogs, answers, child, open, answer } = startup();
  assert.equal(await answer(open("alert"), true), "changed");
  const past = open("confirm");
  const now = open("confirm");
  assert.equal(await answer(past, true), "changed");
  child.emit("message", { type: "watch", tabId: "A", watch: "1" });
  assert.equal(await answer(now, true), "watched");
  assert.deepEqual(answers, []);
  child.emit("message", { type: "forget", tabId: "A", watch: "1" });
  assert.equal(await answer(now, true), "answered");
  dialogs.close();
});

test("답을 보낸 뒤 연결이 끊겨 결과를 모르면 모른다고 답하고, 같은 창에 다시 보내지 않는다", async () => {
  const { dialogs, answers, failing, open, answer } = startup();
  const asking = open("confirm");
  failing("disconnected");
  assert.equal(await answer(asking, true), "unknown");
  failing();
  assert.equal(await answer(asking, false), "unknown");
  assert.equal(answers.length, 1);
  failing("cdp");
  assert.equal(await answer(open("confirm"), true), "changed", "이미 닫힌 창");
  dialogs.close();
});

test(
  "실제 Chromium 에서 비서가 사이트의 창에 답하면 멈춘 화면이 이어지고 다음 읽기와 누르기가 된다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
  async (t) => {
    const { live, ways, button, timed, go, read, act, quick, fresh, loaded } =
      await desk(t);
    const respond = (
      tabId: string,
      dialog: number,
      accept: boolean,
      { text, ...more }: { text?: string; [name: string]: unknown } = {},
    ) =>
      timed("screen.act", {
        ...RULES,
        actId: crypto.randomUUID(),
        tabId,
        steps: [{ action: "dialog", dialog, accept, text }],
        ...more,
      });
    const openIn = (answer: Answer) =>
      (answer.result?.dialog ?? answer.dialog) as DialogView;
    /** 새 탭에서 화면을 열고 단추를 눌러 창에서 멈춘 상태를 만든다. */
    const stuck = async (path: string, name = "확인하기") => {
      const tab = await fresh();
      await go(path);
      const stopped = await act((await read()).answer, [name]);
      quick(stopped);
      assert.equal(stopped.answer.result?.stopped, "failed");
      return { tab, dialog: openIn(stopped.answer) };
    };
    const goesOn = async (tab: string) => {
      const seen = await read();
      assert.equal(seen.answer.ok, true, JSON.stringify(seen.answer));
      assert.equal(seen.answer.result!.tabId, tab);
      assert.match(seen.answer.result!.page.text, /지난 뒤/);
      const pressed = await act(seen.answer, ["다음"]);
      quick(pressed);
      assert.equal(pressed.answer.result!.done, 1);
      assert.match((await read()).answer.result!.page.text, /둘째/);
    };

    for (const [kind, accept, text, got] of [
      ["confirm", true, undefined, true],
      ["confirm", false, undefined, false],
      ["prompt", true, "점심 약속", "점심 약속"],
    ] as const)
      await t.test(
        `누르다 뜬 ${kind} 에 ${accept ? "확인으로" : "취소로"} 답하면 고른 답이 사이트에 가고 다음 읽기와 누르기가 된다`,
        async () => {
          const { tab, dialog } = await stuck(kind);
          assert.deepEqual(dialog, {
            id: dialog.id,
            tabId: tab,
            truncated: false,
            url: SHOP + kind,
            kind,
            message: PRIVATE,
          });
          const done = await respond(tab, dialog.id!, accept, { text });
          quick(done);
          assert.deepEqual(done.answer.result, {
            tabId: tab,
            done: 1,
            steps: [],
            answered: { kind, message: PRIVATE, accept },
          });
          assert.equal(await live.evaluate(tab, "window.answer"), got);
          await goesOn(tab);
        },
      );

    await t.test(
      "창의 주소는 문서를 바꾸지 않고 옮긴 주소이고, 프레임이 띄운 창이면 탭의 맨 위 문서의 주소다",
      async () => {
        for (const from of ["window", "frames[0]"]) {
          live.pages.set(
            "/moves",
            "<iframe></iframe>" +
              button(
                "확인하기",
                `history.pushState(0,'','/moved');${from}.confirm('저장할까요?')`,
              ),
          );
          const { tab, dialog } = await stuck("moves");
          assert.equal(dialog.url, SHOP + "moved", from);
          await respond(tab, dialog.id!, false);
        }
      },
    );

    await t.test(
      "글이 500자를 넘는 창은 잘렸다고 알리고, 정확히 500자이면 잘리지 않았다고 알린다",
      async () => {
        for (const [length, truncated] of [
          [500, false],
          [501, true],
          [6000, true],
        ] as const) {
          live.pages.set(
            "/long",
            button("확인하기", `confirm('가'.repeat(${length}))`),
          );
          const { tab, dialog } = await stuck("long");
          assert.equal(dialog.message, "가".repeat(500));
          assert.equal(dialog.truncated, truncated, String(length));
          await respond(tab, dialog.id!, false);
        }
      },
    );

    await t.test(
      "prompt 에 글 없이 확인하면 보내지 않고, 취소는 그대로 된다",
      async () => {
        const { tab, dialog } = await stuck("prompt");
        const { answer } = await respond(tab, dialog.id!, true);
        assert.equal(answer.ok, false);
        assert.equal(
          openIn((await read()).answer).id,
          dialog.id,
          "그대로 있다",
        );
        const done = await respond(tab, dialog.id!, false);
        assert.equal(done.answer.result?.done, 1);
        assert.equal(await live.evaluate(tab, "window.answer"), null);
      },
    );

    await t.test(
      "beforeunload 에 취소로 답하면 화면에 남고, 확인으로 답하면 떠난다",
      async () => {
        const { tab, dialog } = await stuck("leave", "나가기");
        assert.equal(dialog.kind, "beforeunload");
        const stayed = await respond(tab, dialog.id!, false);
        assert.equal(stayed.answer.result?.done, 1);
        const seen = (await read()).answer;
        assert.match(seen.result!.page.text, /작성 중/);
        const again = openIn((await act(seen, ["나가기"])).answer);
        assert.notEqual(again.id, dialog.id);
        const left = await respond(tab, again.id!, true);
        assert.equal(left.answer.result?.done, 1);
        await loaded("기본 화면", tab);
      },
    );

    await t.test(
      "끼운 프레임이 띄운 confirm 에도 답하고 이어서 읽는다",
      async () => {
        const tab = await fresh();
        live.pages.set(
          "/framed",
          `<p>주문서</p><iframe></iframe>` +
            button(
              "확인하기",
              `window.answer=frames[0].confirm('${PRIVATE}');document.querySelector('p').textContent='지난 뒤'`,
            ) +
            button("다음", "document.querySelector('p').textContent='둘째'"),
        );
        await go("framed");
        const { answer } = await act((await read()).answer, ["확인하기"]);
        const done = await respond(tab, openIn(answer).id!, true);
        assert.equal(done.answer.result?.done, 1, JSON.stringify(done.answer));
        assert.equal(await live.evaluate(tab, "window.answer"), true);
        await goesOn(tab);
      },
    );

    await t.test(
      "지금 탭을 막은 창이 다른 탭에 떠 있으면 그 탭의 창에 답하고 지금 탭을 이어서 읽는다",
      async () => {
        const tab = await fresh();
        await go("");
        await live.inject(tab, "window.open('/pay','_blank')");
        await loaded("주문서");
        const current = (await live.tabs()).find(({ id }) => id !== tab)!.id;
        await live.inject(tab, `setTimeout(()=>${ways.confirm},0)`);
        await live.shown(tab);
        const blocked = (await read()).answer;
        assert.equal(blocked.tabId, current);
        const dialog = openIn(blocked);
        assert.equal(dialog.tabId, tab, "창이 뜬 탭을 함께 알린다");
        const guarded = await respond(current, dialog.id!, true, {
          excludedTabIds: [tab],
        });
        assert.equal(guarded.answer.code, "tab_in_use", "창이 뜬 탭도 본다");
        const done = await respond(current, dialog.id!, true);
        quick(done);
        assert.equal(done.answer.result?.done, 1, JSON.stringify(done.answer));
        assert.equal(await live.evaluate(tab, "window.answer"), true);
        assert.equal((await read()).answer.result?.tabId, current);
      },
    );

    await t.test(
      "번호가 바뀐 창, 맡는 사이트의 창, 사람이 원격 화면으로 보는 탭의 창에는 답하지 않고 까닭을 준다",
      async () => {
        const { tab, dialog } = await stuck("confirm");
        const code = async (...args: Parameters<typeof respond>) =>
          (await respond(...args)).answer.code;
        const id = dialog.id!;
        assert.equal(await code(tab, id + 1, true), "dialog_changed");
        assert.equal(await code("OTHER", id, true), "page_changed");
        assert.equal(
          await code(tab, id, true, {
            ownedSites: [{ host: "example.org", connectorId: "probe" }],
          }),
          "owned_site",
        );
        assert.equal(
          await code(tab, id, true, { excludedTabIds: [tab] }),
          "tab_in_use",
        );
        const screen = await live.screen();
        try {
          await screen.shows(tab);
          await screen.asks();
          assert.equal(await code(tab, id, true), "dialog_watched");
        } finally {
          await screen.close();
        }
        // 원격 화면이 구독을 끝냈다는 말은 닫힌 뒤에 닿는다
        const done = await until(async () => {
          const { answer } = await respond(tab, id, false);
          return answer.ok && answer;
        });
        assert.equal(done.result!.done, 1);
        assert.equal(await live.evaluate(tab, "window.answer"), false);
        assert.equal(await code(tab, id, true), "dialog_changed", "지난 창");
      },
    );
  },
);
