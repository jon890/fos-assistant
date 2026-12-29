// 저장하지 않은 화면을 떠나려 할 때 뜨는 창(beforeunload)에 비서가 답하고 이어 가는 길을 확인한다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { SHOP, until } from "../support/live-browser.ts";
import { desk, RULES } from "./dialog-desk.ts";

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
    const answerTo = (tabId: string, dialog: number, accept: boolean) =>
      timed("screen.act", {
        ...RULES,
        actId: crypto.randomUUID(),
        tabId,
        steps: [{ action: "dialog", dialog, accept }],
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
      const { id, kind, message, url } = dialog as {
        id: number;
        url: string;
        kind: string;
        message: string;
      };
      assert.equal(kind, "beforeunload");
      assert.equal(url, SHOP + "form", "떠나려는 문서의 주소다");
      if (by === "주소")
        assert.deepEqual(
          (await live.tabs()).map((each) => each.url),
          [SHOP],
          "탭 목록은 아직 열리지 않은 새 주소를 준다",
        );
      assert.match(message, /확인.*떠나.*저장하지 않은 입력이 사라진다/);
      assert.match(message, /취소.*이 화면에 남/);
      const blocked = await read();
      assert.equal(blocked.answer.code, "dialog_open");
      assert.deepEqual(blocked.answer.dialog, dialog, "읽기에도 같이 알린다");
      return { tab, id };
    };

    for (const [by, who] of [
      ["주소", "비서가"],
      ["단추", "비서가"],
      ["단추", "사람이"],
    ] as const)
      await t.test(
        `${by}로 떠나려다 멈춘 뒤 ${who} 취소하면 비서가 입력이 남은 같은 화면에서 저장하고 떠난다`,
        async () => {
          const { tab, id } = await stuck(by);
          if (who === "비서가") {
            const done = await answerTo(tab, id, false);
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

    await t.test(
      "이번에 연 문서가 띄운 창에만 arrived 를 주고, 전부터 떠 있던 창과 떠나려는 문서의 창에는 주지 않는다",
      async () => {
        const arrived = (left: Awaited<ReturnType<typeof go>>) =>
          (
            (left.answer.dialog ?? left.answer.result?.dialog) as {
              arrived?: boolean;
            }
          ).arrived;
        await fresh();
        await go("");
        const opened = await go("load-confirm");
        // 응답과 창 가운데 어느 쪽이 먼저인지 정해지지 않는다. 창이 먼저면 창으로 막혔다고 답하고, 응답이 먼저면 창 없이 연 탭만 알릴 수 있다
        if (!opened.answer.ok)
          assert.equal(
            opened.answer.code,
            "dialog_open",
            JSON.stringify(opened.answer),
          );
        if (!opened.answer.ok || opened.answer.result!.dialog)
          assert.equal(arrived(opened), true);
        await until(async () => (await read()).answer.code === "dialog_open");
        const again = await go("load-confirm");
        assert.equal(again.answer.code, "dialog_open");
        assert.equal(arrived(again), undefined);
        await fresh();
        await go("form");
        await act((await read()).answer, ["쓰기"]);
        assert.equal(arrived(await go("")), undefined);
      },
    );

    await t.test("떠나기를 고르면 입력을 버리고 떠난다", async () => {
      const { tab, id } = await stuck("단추");
      assert.equal((await answerTo(tab, id, true)).answer.ok, true);
      await loaded("기본 화면", tab);
    });

    await t.test("지킬 탭의 떠나기 확인은 설명 없이 알린다", async () => {
      const { tab, id } = await stuck("주소");
      const hidden = await go("", { excludedTabIds: [tab] });
      const { kind, message } = hidden.answer.dialog as {
        kind: string;
        message: string;
      };
      assert.deepEqual(
        { kind, message },
        { kind: "beforeunload", message: "" },
      );
      assert.equal((await answerTo(tab, id, false)).answer.ok, true);
    });
  },
);
