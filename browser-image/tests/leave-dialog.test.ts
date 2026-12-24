// 저장하지 않은 화면을 떠나려 할 때 뜨는 창(beforeunload)에 비서가 답하고 이어 가는 길을 확인한다.

import assert from "node:assert/strict";
import type { ChildProcess } from "node:child_process";
import { EventEmitter } from "node:events";
import { test } from "node:test";
import { desk, PRIVATE, RULES } from "./dialog-desk.ts";
import { type Dialog, Dialogs } from "../service/dialogs.ts";
import type { ScreenCdp } from "../service/stream-cdp.ts";

test("떠나기 확인의 답은 시작 프로세스가 지금 뜬 beforeunload 에만 전하고, 다른 종류나 지난 창, 사람이 보는 탭에는 전하지 않는다", async () => {
  const dialogs = new Dialogs();
  const answers: unknown[] = [];
  const page = {
    send: async (method: string, params: unknown) => {
      if (method === "Page.handleJavaScriptDialog") answers.push(params);
    },
  } as unknown as ScreenCdp;
  dialogs.track("A", page);
  const sent: { type?: string; ok?: boolean; dialog?: Dialog | null }[] = [];
  const child = Object.assign(new EventEmitter(), {
    connected: true,
    send: (m: (typeof sent)[number]) => sent.push(m),
  });
  dialogs.bind(child as unknown as ChildProcess);
  child.emit("message", { type: "sync" });
  const open = (type: string) => {
    page.event("Page.javascriptDialogOpening", { type, message: type });
    return sent.findLast((m) => m.type === "open")!.dialog!.id;
  };
  const leave = async (id: number, accept: boolean) => {
    child.emit("message", { type: "leave", tabId: "A", id, accept });
    await new Promise(setImmediate);
    return sent.findLast((m) => m.type === "replied")?.ok;
  };

  for (const kind of ["alert", "confirm", "prompt"])
    assert.equal(await leave(open(kind), true), false, kind);
  const asking = open("beforeunload");
  assert.equal(await leave(asking - 1, false), false, "지난 창");
  child.emit("message", { type: "watch", tabId: "A", watch: "1" });
  assert.equal(await leave(asking, false), false, "사람이 보는 탭");
  assert.deepEqual(answers, []);
  child.emit("message", { type: "forget", tabId: "A", watch: "1" });
  assert.equal(await leave(asking, false), true);
  assert.equal(await leave(open("beforeunload"), true), true);
  assert.deepEqual(answers, [{ accept: false }, { accept: true }]);
  dialogs.close();
});

test(
  "실제 Chromium 에서 저장하지 않은 화면의 떠나기 확인에 비서가 답하고 이어 간다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
  async (t) => {
    const { live, button, timed, go, read, act, quick, fresh, loaded } =
      await desk(t);
    live.pages.set(
      "/form",
      `<p>작성 중</p><input aria-label="제목">` +
        button(
          "쓰기",
          "document.querySelector('input').value='점심 약속';window.dirty=true",
        ) +
        button(
          "저장",
          "window.dirty=false;document.querySelector('p').textContent='저장됨'",
        ) +
        button("목록", "location.href='/'") +
        `<script>addEventListener('beforeunload',(e)=>{if(window.dirty)e.preventDefault()})</script>`,
    );
    const answerTo = (tabId: string, accept: boolean, more: object = {}) =>
      timed("screen.dialog", {
        ...RULES,
        tabId,
        dialogTabId: tabId,
        kind: "beforeunload",
        accept,
        ...more,
      });
    const typed = (tabId: string) =>
      live.evaluate(tabId, "document.querySelector('input').value");
    /** 입력을 저장하지 않은 채 떠나려다 창에서 멈춘 상태를 만든다. */
    const stuck = async (by: "주소" | "단추") => {
      const tab = await fresh();
      await go("form");
      const { answer: seen } = await read();
      await act(seen, ["쓰기"]);
      const left =
        by === "주소"
          ? await go("")
          : await act((await read()).answer, ["목록"]);
      quick(left);
      const dialog =
        by === "주소" ? left.answer.dialog : left.answer.result!.dialog;
      const { kind, message } = dialog as { kind: string; message: string };
      assert.equal(kind, "beforeunload");
      assert.match(message, /확인.*떠나.*저장하지 않은 입력이 사라진다/);
      assert.match(message, /취소.*이 화면에 남/);
      const blocked = await read();
      assert.equal(blocked.answer.code, "dialog_open");
      assert.deepEqual(blocked.answer.dialog, dialog, "읽기에도 같이 알린다");
      return tab;
    };

    for (const [by, who] of [
      ["주소", "비서가"],
      ["단추", "비서가"],
      ["단추", "사람이"],
    ] as const)
      await t.test(
        `${by}로 떠나려다 멈춘 뒤 ${who} 취소하면 비서가 입력이 남은 같은 화면에서 저장하고 떠난다`,
        async () => {
          const tab = await stuck(by);
          if (who === "비서가") {
            const done = await answerTo(tab, false);
            quick(done);
            assert.equal(done.answer.ok, true, JSON.stringify(done.answer));
            assert.equal(done.answer.result!.tabId, tab);
          } else await live.answer(tab, false);

          const stayed = await read();
          assert.equal(stayed.answer.ok, true, JSON.stringify(stayed.answer));
          assert.equal(stayed.answer.result!.tabId, tab);
          assert.equal(await typed(tab), "점심 약속");
          const saved = await act(stayed.answer, ["저장"]);
          quick(saved);
          assert.equal(saved.answer.result!.done, 1);
          assert.match((await read()).answer.result!.page.text, /저장됨/);

          const moved = await go("");
          assert.equal(moved.answer.ok, true, JSON.stringify(moved.answer));
          await loaded("기본 화면", tab);
        },
      );

    await t.test("떠나기를 고르면 입력을 버리고 떠난다", async () => {
      const tab = await stuck("단추");
      assert.equal((await answerTo(tab, true)).answer.ok, true);
      await loaded("기본 화면", tab);
    });

    await t.test(
      "다른 탭, 지킬 탭, 이미 답한 창, 다른 종류의 창에는 답하지 않고, 지킬 탭의 창은 설명 없이 알린다",
      async () => {
        const tab = await stuck("주소");
        for (const wrong of [
          { tabId: "OTHER" },
          { excludedTabIds: [tab] },
          { closeAlerts: false },
          { kind: "confirm", message: PRIVATE },
        ])
          assert.equal(
            (await answerTo(tab, false, wrong)).answer.code,
            "page_changed",
            JSON.stringify(wrong),
          );
        assert.equal(
          (await answerTo(tab, false, { kind: "prompt" })).answer.code,
          "internal",
        );
        const hidden = await go("", { excludedTabIds: [tab] });
        assert.deepEqual(hidden.answer.dialog, {
          kind: "beforeunload",
          message: "",
        });
        assert.equal((await answerTo(tab, false)).answer.ok, true);
        assert.equal(
          (await answerTo(tab, false)).answer.code,
          "page_changed",
          "지난 창",
        );

        await fresh();
        await go("load-confirm");
        const { answer } = await timed("screen.tabs", {});
        const { currentTabId } = answer.result as unknown as {
          currentTabId: string;
        };
        assert.equal(
          (await answerTo(currentTabId, true)).answer.code,
          "page_changed",
          "confirm 은 떠나기 답으로 닫지 않는다",
        );
      },
    );
  },
);
