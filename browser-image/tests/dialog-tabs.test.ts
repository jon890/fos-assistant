// 창이 뜬 탭을 닫지 않는 규칙과, 그 창에 막혔을 때 원격 화면이 보여 주는 탭을 실제 Chromium 으로 확인한다.

import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { test, type TestContext } from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import { MAX_LEFT } from "../service/screen-service.ts";
import { desk, PRIVATE, RULES } from "./dialog-desk.ts";
import { SHOP, until } from "./live-browser.ts";

test(
  "실제 Chromium 에서 창이 뜬 탭을 정리하거나 닫아도 브라우저가 꺼지지 않고 사이트에 대신 답하지 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const { live, ways, timed, go, quick, trim, fresh, loaded } = await desk(t);

    // 끼운 프레임이 띄운 창이 남은 탭을 닫으면 Chromium 156 이 통째로 죽는다(2026-12-22 실측)
    for (const [name, frame] of [
      ["주소 없는", "<iframe></iframe>"],
      ["같은 사이트의", `<iframe src="/inner"></iframe>`],
      ["다른 사이트의", `<iframe src="http://a.example.net/inner"></iframe>`],
    ])
      await t.test(
        `${name} 프레임이 창을 띄운 탭은 정리와 닫기가 남기고 브라우저가 죽지 않으며, 사람이 답한 뒤에는 정리한다`,
        async () => {
          for (const kind of ["alert", "confirm", "prompt"] as const) {
            const tab = await fresh();
            const ask = name === "주소 없는" ? "frames[0]." + kind : kind;
            const later = `<script>setTimeout(()=>${ask}('${PRIVATE}'),300)</script>`;
            live.pages.set("/inner", later);
            live.pages.set(
              "/framed",
              frame + (name === "주소 없는" ? later : ""),
            );
            // 맥이 바쁘면 이동이 끝나기 전에 창이 뜬다. 그때도 이동이 alert 를 닫지 않고 남기게 한다
            const { answer } = await go("framed", { closeAlerts: false });
            assert.ok(answer.ok || answer.code === "dialog_open", kind);
            await live.shown(tab);
            const other = await live.create(SHOP);
            await until(async () => (await live.tabs()).length === 2);
            const trimmed = await trim();
            quick(trimmed);
            assert.equal(trimmed.answer.ok, true, kind);
            const { url } = (await live.tabs()).find(({ id }) => id === tab)!;
            const closed = await timed("screen.close", {
              tabIds: [tab],
              urlHashes: {
                [tab]: createHash("sha256").update(url).digest("hex"),
              },
            });
            assert.deepEqual(closed.answer.result, { closed: 0 }, kind);
            await pause(200);
            const ids = (await live.tabs()).map(({ id }) => id);
            assert.deepEqual(ids.toSorted(), [tab, other].toSorted(), kind);
            await live.answer(tab, false);
            await until(async () => {
              await trim();
              return (await live.tabs()).length === 1;
            });
          }
        },
      );

    await t.test(
      "창 정리는 confirm 과 prompt 가 뜬 탭을 남겨 사이트에 취소를 보내지 않고, alert 가 뜬 탭은 닫는다",
      async () => {
        for (const kind of ["confirm", "prompt", "alert"] as const) {
          const tab = await fresh();
          await go("");
          // 서로 연 탭은 렌더러를 함께 써서, 창이 뜬 탭을 닫으면 창 다음 줄이 취소를 받은 것으로 이어서 돈다
          await live.inject(tab, "window.child=window.open('/pay')");
          const child = await until(async () =>
            (await live.tabs()).find(({ url }) => url.endsWith("/pay")),
          );
          await loaded("주문서");
          await live.inject(
            child.id,
            `setTimeout(()=>{opener.answer=String(${kind}('${PRIVATE}'))},0)`,
          );
          await live.shown(child.id);
          const other = await live.create("http://b.example.net/");
          await until(async () => (await live.tabs()).length === 3);
          const trimmed = await timed(
            "screen.trim",
            { maxAttached: 0, guardedTabIds: [tab], finishing: true },
            { caller: "system" },
          );
          quick(trimmed);
          assert.equal(trimmed.answer.ok, true, kind);
          await pause(200);
          const ids = (await live.tabs()).map(({ id }) => id);
          const left = kind === "alert" ? [tab, other] : [tab, other, child.id];
          assert.deepEqual(ids.toSorted(), left.toSorted(), kind);
          if (kind === "alert") continue;
          await live.answer(child.id, true);
          assert.equal(
            await live.evaluate(tab, "window.answer"),
            kind === "confirm" ? "true" : "",
            "사람의 답만 사이트에 간다",
          );
        }
      },
    );

    await t.test(
      "사용자가 고른 창 닫기는 탭이 직접 띄운 confirm 을 남기고, 실제로 닫은 창만 센다",
      async () => {
        const asking = await fresh();
        await go("");
        await live.inject(asking, `setTimeout(()=>${ways.confirm},0)`);
        await live.shown(asking);
        const plain = await live.create(SHOP);
        const current = await live.create(SHOP);
        const hash = createHash("sha256").update(SHOP).digest("hex");
        await until(
          async () =>
            (await live.tabs()).filter(({ url }) => url === SHOP).length === 3,
        );
        const { answer } = await timed("screen.close", {
          tabIds: [asking, plain],
          urlHashes: { [asking]: hash, [plain]: hash },
        });
        assert.deepEqual(answer.result, { closed: 1 });
        await until(async () => (await live.tabs()).length === 2);
        assert.deepEqual(
          (await live.tabs()).map(({ id }) => id).toSorted(),
          [asking, current].toSorted(),
        );
      },
    );

    await t.test(
      "창을 띄운 탭이 상한보다 많으면 오래된 것부터 닫되 프레임이 띄운 창의 탭은 남기고, 보통 탭은 그 때문에 닫지 않는다",
      async () => {
        live.pages.set("/frame", "<iframe></iframe>");
        // 지금 탭이 새 탭을 열고 창을 띄우기를 되풀이한다
        const pile = async (count: number, ask: string) => {
          const left = [];
          for (let i = 0; i < count; i++) {
            const tab = (await timed("screen.tabs", {})).answer
              .result as unknown as { currentTabId: string };
            const before = (await live.tabs()).map(({ id }) => id);
            await live.inject(
              tab.currentTabId,
              "window.open('/frame','_blank','noopener')",
            );
            await until(async () =>
              (await live.tabs()).find(
                ({ id, url }) => !before.includes(id) && url.endsWith("/frame"),
              ),
            );
            await live.inject(tab.currentTabId, `setTimeout(()=>${ask},0)`);
            await live.shown(tab.currentTabId);
            left.push(tab.currentTabId);
            assert.equal((await trim()).answer.ok, true);
          }
          return left;
        };
        const ids = async () => (await live.tabs()).map(({ id }) => id);

        await fresh();
        await go("frame");
        const direct = await pile(MAX_LEFT + 2, "confirm('1')");
        await until(async () => (await ids()).length === MAX_LEFT + 1);
        assert.deepEqual(
          direct.filter((id) => !direct.slice(-MAX_LEFT).includes(id)),
          direct.slice(0, 2),
        );
        for (const id of direct.slice(-MAX_LEFT))
          assert.ok((await ids()).includes(id), "새로 뜬 창의 탭은 남는다");

        // 남긴 탭 셋이 있어도 보통 탭 하나는 상한 안이다
        const plain = await live.create(SHOP);
        await live.create(SHOP);
        const { answer } = await timed(
          "screen.trim",
          { maxAttached: 2, guardedTabIds: [], finishing: false },
          { caller: "system" },
        );
        assert.equal(answer.ok, true);
        await pause(200);
        assert.ok((await ids()).includes(plain));

        await fresh();
        await go("frame");
        const framed = await pile(MAX_LEFT + 2, "frames[0].confirm('1')");
        await pause(200);
        for (const id of framed)
          assert.ok((await ids()).includes(id), "닫으면 브라우저가 꺼진다");
      },
    );
  },
);

test(
  "실제 Chromium 에서 비서가 다른 탭의 창에 막히면 원격 화면이 그 탭을 보여 준다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const { live, ways, timed, go, read, fresh, loaded, trim } = await desk(t);

    /**
     * 창을 띄울 탭과 그 탭이 연 지금 탭, 원격 화면을 준비한다.
     * 원격 화면은 이 칸이 끝날 때 닫는다. 남으면 다음 칸의 새 탭을 따라가며 하나뿐인 창 구독을 가져간다.
     */
    const watched = async (
      step: TestContext,
      path = "",
      url = "/pay",
      feature = "",
    ) => {
      const tab = await fresh();
      await go(path);
      await live.inject(tab, `window.open('${url}','_blank'${feature})`);
      const opened = await until(async () =>
        (await live.tabs()).find(
          (each) => each.id !== tab && each.url.endsWith(url),
        ),
      );
      await until(async () => (await read()).answer.ok);
      const screen = await live.screen();
      step.after(() => screen.close());
      const { shows } = screen;
      await shows(opened.id);
      return { tab, current: opened.id, screen, shows };
    };
    const ask = async (tab: string, script: string = ways.confirm) => {
      await live.inject(tab, `setTimeout(()=>{${script}},0)`);
      await live.shown(tab);
    };
    const blocked = async () =>
      assert.equal((await read()).answer.code, "dialog_open");
    // 원격 화면이 보여 줄 탭을 다시 고르는 2초를 넘긴다
    const settle = () => pause(2600);

    /** 고른 탭과 창이 뜬 탭을 따로 적어 답한다. */
    const reply = async (tabId: string, dialogTabId: string) =>
      (
        await timed("screen.dialog", {
          tabId,
          dialogTabId,
          kind: "confirm",
          message: PRIVATE,
          accept: true,
          ...RULES,
        })
      ).answer;
    /** 사이트가 받은 답이다. 답하지 않았으면 null 이다. */
    const received = (tabId: string) =>
      live.evaluate(tabId, "window.answer ?? null");

    await t.test(
      "광고 탭이 연 주문서가 광고의 confirm 에 막히면 창이 뜬 탭을 따로 알리고, 글이 같아도 가리킨 탭의 창에만 답한다",
      async () => {
        const ad = await fresh();
        await go("");
        await live.inject(ad, "window.open('/pay','_blank')");
        await loaded("주문서");
        const sheet = (await live.tabs()).find(({ id }) => id !== ad)!.id;
        await ask(ad);
        const stuck = (await read()).answer as unknown as {
          code: string;
          tabId: string;
          dialogTabId: string;
        };
        assert.deepEqual(
          [stuck.code, stuck.tabId, stuck.dialogTabId],
          ["dialog_open", sheet, ad],
        );
        assert.equal(
          (await reply(sheet, sheet)).code,
          "page_changed",
          "주문서에는 창이 없다. 글이 같은 광고의 창에 답하지 않는다",
        );
        await blocked();
        await live.answer(ad, false);
        assert.equal(await received(ad), false, "사람의 답만 갔다");

        // 이번에는 주문서가 같은 글의 창을 띄운다
        await live.inject(ad, "delete window.answer");
        await ask(sheet);
        const own = (await read()).answer as unknown as { dialogTabId: string };
        assert.equal(own.dialogTabId, sheet);
        assert.equal((await reply(sheet, ad)).code, "page_changed");
        assert.equal((await reply(sheet, sheet)).ok, true);
        assert.equal(await received(sheet), true);
        assert.equal(await received(ad), null);
      },
    );

    await t.test(
      "주문서의 confirm 에 답하자마자 광고 탭이 글이 같은 창을 띄워도 광고의 창에는 답하지 않는다",
      async () => {
        const ad = await fresh();
        await go("");
        await live.inject(ad, "window.open('/pay','_blank')");
        await loaded("주문서");
        const sheet = (await live.tabs()).find(({ id }) => id !== ad)!.id;
        // 같은 렌더러라 광고의 창은 주문서의 창에 답한 직후에 뜬다
        await ask(
          sheet,
          `opener.setTimeout("${ways.confirm.replaceAll("'", "\\'")}",0);${ways.confirm}`,
        );
        const seen = (await read()).answer as unknown as {
          dialogTabId: string;
        };
        assert.equal(seen.dialogTabId, sheet, "지금 탭의 창을 먼저 알린다");
        assert.equal((await reply(sheet, sheet)).ok, true);
        await live.shown(ad);
        await live.answer(ad, false);
        assert.equal(await received(sheet), true);
        assert.equal(
          await received(ad),
          false,
          "광고의 창에는 비서의 답이 가지 않았다",
        );
      },
    );

    await t.test(
      "지금 탭을 연 탭의 창도 그 탭을 가리키면 답하고, 서로 열지 않은 탭의 창에는 가지 않는다",
      async () => {
        const tab = await fresh();
        await go("");
        await live.inject(tab, "window.open('/pay','_blank')");
        await loaded("주문서");
        const current = (await live.tabs()).find(({ id }) => id !== tab)!.id;
        await ask(tab);
        await blocked();
        assert.equal((await reply(current, tab)).ok, true);
        assert.equal((await read()).answer.result?.tabId, current);
        assert.equal(await received(tab), true);
        const alone = await fresh();
        await go("");
        await ask(alone);
        const other = await live.create(SHOP);
        await until(async () => (await read()).answer.result?.tabId === other);
        assert.equal((await reply(other, alone)).code, "page_changed");
      },
    );

    await t.test(
      "다른 탭의 confirm 에 막힌 뒤에만 원격 화면이 그 탭을 보여 주고, 사람이 답하면 지금 탭으로 돌아온다",
      async () => {
        const tab = await fresh();
        await go("");
        await live.inject(tab, "window.open('/pay','_blank')");
        await loaded("주문서");
        const current = (await live.tabs()).find(({ id }) => id !== tab)!.id;
        const screen = await live.screen();
        const { shows } = screen;
        try {
          await shows(current);
          await live.inject(tab, `setTimeout(()=>${ways.confirm},0)`);
          await live.shown(tab);
          // 원격 화면이 지금 탭을 다시 고르는 2초를 넘겨 본다
          await new Promise((done) => setTimeout(done, 2500));
          assert.equal(screen.seen.tabId, current, "막히기 전에는 그대로다");

          assert.equal((await read()).answer.code, "dialog_open");
          await shows(tab);
          await screen.asks();
          assert.deepEqual(screen.seen.dialog, {
            kind: "confirm",
            message: PRIVATE,
          });
          const { answer } = await timed("screen.tabs", {});
          assert.equal(
            (answer.result as unknown as { currentTabId: string }).currentTabId,
            current,
            "비서가 다루는 탭은 바뀌지 않는다",
          );

          screen.send({ type: "dialog", action: "accept" });
          await shows(current);
          assert.equal(await live.evaluate(tab, "window.answer"), true);
          assert.equal((await read()).answer.result?.tabId, current);
        } finally {
          await screen.close();
        }
      },
    );

    await t.test(
      "카드 미리보기가 다른 탭을 찍거나 그 창에 막혀도 원격 화면은 창이 뜬 탭을 계속 보여 준다",
      async () => {
        for (const site of ["http://a.example.net/", SHOP]) {
          const first = await fresh();
          await go("");
          const open = async (path: string) => {
            await live.inject(first, `window.open('${site}${path}','_blank')`);
            return until(async () =>
              (await live.tabs()).find(({ url }) => url === site + path),
            );
          };
          const asking = await open("alert");
          const current = await open("pay");
          await loaded("주문서");
          const screen = await live.screen();
          const { shows } = screen;
          await shows(current.id);
          await ask(asking.id);
          await blocked();
          await shows(asking.id);
          const { answer } = await timed("screen.frame", {
            ...RULES,
            tabId: first,
          });
          assert.equal(answer.ok, site !== SHOP, JSON.stringify(answer));
          await settle();
          assert.equal(screen.seen.tabId, asking.id, site);
          screen.send({ type: "dialog", action: "accept" });
          await shows(current.id);
          await screen.close();
        }
      },
    );

    await t.test(
      "창이 열려 있어도 막힌 탭이 지금 탭이 아니면 원격 화면은 지금 탭을 보여 주고, 그 탭이 닫히면 다시 창을 보여 준다",
      async (step) => {
        const { tab, shows } = await watched(step);
        await ask(tab);
        await blocked();
        await shows(tab);
        const other = await live.create(SHOP);
        await shows(other);
        await live.close(other);
        await shows(tab);
      },
    );

    await t.test(
      "지금 탭이 바빠 막힌 것으로 잘못 봤으면 다시 답하는 대로 창이 열려 있어도 지금 탭을 보여 준다",
      async (step) => {
        const { tab, current, shows } = await watched(
          step,
          "",
          "/pay",
          ",'noopener'",
        );
        await ask(tab);
        // 동기 요청이 사이트에 닿은 때부터 바쁜 일이 끝날 때까지 렌더러가 답하지 않는다
        const busy = live.requested("/busy");
        await live.inject(
          current,
          "setTimeout(()=>{const x=new XMLHttpRequest();x.open('GET','/busy',false);x.send();for(const end=Date.now()+3000;Date.now()<end;);},0)",
        );
        await busy;
        await blocked();
        await shows(tab);
        await shows(current);
        await live.shown(tab);
      },
    );

    await t.test(
      "창 정리의 상한을 넘어도 사람이 원격 화면에서 답하려는 탭은 닫지 않는다",
      async () => {
        const tab = await fresh();
        await go("");
        const others: string[] = [];
        for (let i = 0; i < MAX_LEFT; i++) {
          others.push(await live.create(SHOP));
          await loaded("기본 화면", others[i]);
          await ask(others[i]);
        }
        await live.inject(tab, "window.open('/pay','_blank')");
        await loaded("주문서");
        await ask(tab);
        await blocked();
        assert.equal((await trim()).answer.ok, true);
        await until(async () => (await live.tabs()).length === MAX_LEFT + 1);
        const ids = (await live.tabs()).map(({ id }) => id);
        assert.ok(ids.includes(tab));
        assert.ok(!ids.includes(others[0]), "그다음으로 오래된 탭을 닫는다");
      },
    );

    await t.test(
      "창이 이어서 뜨면 원격 화면이 그 탭에 머물러 두 번째 창에도 답할 수 있다",
      async (step) => {
        const { tab, current, screen, shows } = await watched(step);
        await ask(tab, "window.answers=[confirm('one'),confirm('two')]");
        await blocked();
        await shows(tab);
        for (const message of ["one", "two"]) {
          await screen.asks(message);
          assert.equal(screen.seen.tabId, tab);
          screen.send({ type: "dialog", action: "accept" });
        }
        await shows(current);
        assert.equal(await live.evaluate(tab, "String(answers)"), "true,true");
      },
    );

    await t.test(
      "여러 탭에 창이 함께 떠 있으면 하나에 답한 뒤에도 막고 있는 탭의 창을 보여 준다",
      async (step) => {
        const first = await fresh();
        await go("");
        await live.inject(first, "window.open('/alert','_blank','noopener')");
        const second = await until(async () =>
          (await live.tabs()).find(({ url }) => url.endsWith("/alert")),
        );
        await loaded("주문서");
        await live.inject(second.id, "window.open('/pay','_blank')");
        const current = await until(async () =>
          (await live.tabs()).find(({ url }) => url.endsWith("/pay")),
        );
        await until(
          async () => (await read()).answer.result?.tabId === current.id,
        );
        const screen = await live.screen();
        step.after(() => screen.close());
        const { shows } = screen;
        // 화면이 늦게 붙으면 ask 가 쓰는 창 구독을 가져간다. 구독은 하나뿐이다
        await shows(current.id);
        await ask(first);
        await ask(second.id);
        await blocked();
        for (const id of [first, second.id]) {
          await shows(id);
          await screen.asks();
          await settle();
          assert.equal(screen.seen.tabId, id, "답하기 전에는 옮기지 않는다");
          screen.send({ type: "dialog", action: "accept" });
        }
        await shows(current.id);
      },
    );

    await t.test(
      "창에 답한 직후 이어서 친 글은 창이 떴던 탭에 들어가지 않는다",
      async (step) => {
        const focus = `<input><script>document.querySelector('input').focus()</script>`;
        live.pages.set("/type", focus);
        live.pages.set("/typed", focus);
        const { tab, current, screen, shows } = await watched(
          step,
          "type",
          "/typed",
        );
        await ask(tab);
        await blocked();
        await shows(tab);
        await screen.asks();
        screen.send({ type: "dialog", action: "accept" });
        for (let i = 0; i < 30; i++) {
          screen.send({ type: "text", text: "7" });
          await pause(50);
        }
        await shows(current);
        screen.send({ type: "text", text: "8" });
        const value = "document.querySelector('input').value";
        await until(async () =>
          String(await live.evaluate(current, value)).endsWith("8"),
        );
        assert.equal(await live.evaluate(tab, value), "");
      },
    );
  },
);
