// 비서의 누르기가 연 새 창을 남기고 닫는 규칙을 실제 Chromium 으로 확인한다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import { desk } from "./dialog-desk.ts";
import { SHOP } from "./live-browser.ts";

test(
  "실제 Chromium 에서 비서의 누르기가 연 새 창",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const { live, read, act, go, trim, fresh, loaded } = await desk(t);
    const viewer = "window.open('/viewer','_blank','width=800,height=600')";
    live.pages.set("/viewer", "<p>발급한 문서</p><button>인쇄</button>");
    live.pages.set(
      "/send",
      `<h1>이체</h1><label>이체 금액<input value="1000"></label><button onclick="document.title='보냄'">이체하기</button>`,
    );
    live.pages.set("/checkout", "<p>주문서</p><button>결제하기</button>");

    /** 단추 하나가 있는 화면을 열고 누른 답과 남은 창의 주소를 준다. */
    const press = async (script: string, effect = "write") => {
      live.pages.set("/start", `<button onclick="${script}">열기</button>`);
      const tab = await fresh();
      assert.equal((await go("start")).answer.ok, true);
      const { answer } = await act((await read()).answer, ["열기"], {}, effect);
      const tabs = (await live.tabs()).filter(({ id }) => id !== tab);
      return { answer, tab, opened: tabs.map(({ url }) => url) };
    };

    await t.test(
      "쓰기 누르기가 연 창은 남고 다음 읽기가 그 창을 읽는다",
      async () => {
        const { answer, opened } = await press(viewer);
        assert.equal(answer.result?.done, 1);
        assert.deepEqual(opened, [SHOP + "viewer"]);
        await loaded("발급한 문서");
      },
    );

    await t.test("한 번에 창 둘을 열어도 하나만 남는다", async () => {
      const { opened } = await press(`${viewer};${viewer}`);
      assert.equal(opened.length, 1);
    });

    await t.test("결제 주소로 연 창은 지금처럼 닫는다", async () => {
      const { answer, opened } = await press("window.open('/checkout')");
      assert.equal(answer.ok, true);
      assert.deepEqual(opened, []);
    });

    await t.test("다른 주소를 거쳐 결제 주소로 간 창도 닫는다", async () => {
      live.redirects.set("/go", { status: 302, location: "/checkout" });
      const { opened } = await press("window.open('/go')");
      assert.deepEqual(opened, []);
    });

    await t.test(
      "응답이 늦은 주소가 결제 주소로 넘어가면 기다렸다가 닫는다",
      async () => {
        live.redirects.set("/late", { status: 302, location: "/checkout" });
        live.delays.set("/late", 4000);
        const { opened } = await press("window.open('/late')");
        assert.deepEqual(opened, []);
      },
    );

    await t.test(
      "첫 누르기가 새 창을 열면 남은 누르기를 하지 않고 멈춘다",
      async () => {
        live.pages.set(
          "/start",
          `<button onclick="${viewer}">열기</button><button onclick="document.title='눌림'">다음</button>`,
        );
        const tab = await fresh();
        await go("start");
        const { answer } = await act((await read()).answer, ["열기", "다음"]);
        assert.equal(answer.result?.done, 1);
        assert.equal(answer.result?.stopped, "changed");
        assert.equal(await live.evaluate(tab, "document.title"), "");
        assert.equal((await live.tabs()).length, 2);
      },
    );

    await t.test(
      "다른 요소에 덮여 누르지 못한 동안 열린 창은 남기지 않는다",
      async () => {
        live.pages.set(
          "/start",
          `<button>열기</button><div style="position:fixed;inset:0;background:#fff">광고</div>`,
        );
        const tab = await fresh();
        await go("start");
        const seen = (await read()).answer;
        const pressing = act(seen, ["열기"]);
        await pause(700);
        await live.evaluate(tab, viewer + ";0");
        const { answer } = await pressing;
        assert.equal(answer.result?.done, 0);
        assert.deepEqual(
          (await live.tabs()).map(({ id }) => id),
          [tab],
        );
      },
    );

    await t.test("주소 없이 연 빈 창은 남기지 않는다", async () => {
      const { opened } = await press("window.open('')");
      assert.deepEqual(opened, []);
    });

    await t.test("읽기만 하는 누르기가 연 창은 지금처럼 닫는다", async () => {
      live.pages.set("/start", `<button onclick="${viewer}">더보기</button>`);
      await fresh();
      await go("start");
      const seen = (await read()).answer;
      const { effect } = seen.result!.page.elements.find(
        ({ label }) => label === "더보기",
      )!;
      assert.match(String(effect), /^wide:/);
      const step = (await act(seen, ["더보기"], {}, effect!)).answer;
      assert.equal(step.ok, true);
      assert.equal((await live.tabs()).length, 1);
    });

    await t.test(
      "허락이 남은 창으로 옮겨 가지 않는다. 답에 창 번호가 없고, 그 창의 이체 확정 단추는 보통 누르기로도 맡긴 구매의 누르기로도 눌리지 않는다",
      async () => {
        const { answer, opened } = await press("window.open('/send')");
        assert.deepEqual(opened, [SHOP + "send"]);
        assert.ok(!("openedTabId" in answer.result!));
        await loaded("이체");
        const seen = (await read()).answer;
        const row = seen.result!.page.elements.find(
          ({ label }) => label === "이체하기",
        )!;
        assert.equal(row.human_only, true);
        for (const effect of ["write", "delegated"]) {
          const { answer: pressed } = await act(seen, ["이체하기"], {}, effect);
          assert.notEqual(pressed.result?.done, 1, effect);
        }
        const child = (await live.tabs()).find(({ url }) =>
          url.endsWith("/send"),
        )!;
        assert.equal(await live.evaluate(child.id, "document.title"), "");
      },
    );

    await t.test(
      "일이 끝나면 마지막으로 보던 창 하나만 남기고 닫는다",
      async () => {
        await press(viewer);
        await loaded("발급한 문서");
        assert.equal((await trim()).answer.ok, true);
        assert.deepEqual(
          (await live.tabs()).map(({ url }) => url),
          [SHOP + "viewer"],
        );
      },
    );
  },
);
