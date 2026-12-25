// 비서의 누르기가 연 새 창을 남기고 닫는 규칙을 실제 Chromium 으로 확인한다.

import assert from "node:assert/strict";
import { test } from "node:test";
import { desk } from "./dialog-desk.ts";
import { SHOP } from "./live-browser.ts";

test(
  "실제 Chromium 에서 비서의 누르기가 연 새 창",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 },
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
