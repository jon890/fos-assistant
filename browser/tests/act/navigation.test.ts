import assert from "node:assert/strict";
import test from "node:test";
import { type CDPSession, errors, type Response } from "playwright-core";
import {
  cutStalled,
  gotoThrough,
  guardedNavigationFailure,
  navigateDocument,
} from "../../service/act/navigation.ts";
import { DeadlineExceeded } from "../../service/server/operations.ts";
import { ScreenService } from "../../service/server/screen-service.ts";
import { ScreenFailure } from "../../service/server/sites.ts";
import {
  type BrowserWindows,
  WindowOrder,
} from "../../service/server/windows.ts";
import { idleOpenings } from "../support/idle-openings.ts";

const URL = "https://example.com/";

test("이동을 감시하다 차단했거나 이전 주소가 응답한 뒤 실패했으면 재시도를 허용하지 않는다", () => {
  const failure = new ScreenFailure("navigation_retryable");
  assert.equal(
    guardedNavigationFailure(1, false, failure).code,
    "blocked_site",
  );
  assert.equal(
    guardedNavigationFailure(0, true, failure).code,
    "page_unreachable",
  );
  assert.equal(guardedNavigationFailure(0, false, failure), failure);
});

test("연결이 거부되면 브라우저가 확인한 일시 접속 오류를 돌려준다", async () => {
  const page = {
    goto: async () => {
      throw new Error(`page.goto: net::ERR_CONNECTION_REFUSED at ${URL}`);
    },
  };

  await assert.rejects(
    navigateDocument(page, URL, 1000, new AbortController().signal),
    {
      code: "navigation_retryable",
    },
  );
});

test("앞 화면에 끊겨 이어서 기다리다 연결이 거부돼도 다시 열 수 있는 일시 접속 오류로 돌려준다", async () => {
  const refused = new Error(
    `page.waitForNavigation: net::ERR_CONNECTION_REFUSED at ${URL}`,
  );
  const { run } = through(interrupted, refused);
  const page = { goto: () => run() };
  await assert.rejects(
    navigateDocument(page, URL, 1000, new AbortController().signal),
    { code: "navigation_retryable" },
  );
});

test("접근 거절이나 호출 제한을 응답한 화면은 읽을 수 있는 거절로 구분한다", async () => {
  for (const status of [403, 429]) {
    const page = { goto: async () => ({ status: () => status }) as Response };
    await assert.rejects(
      navigateDocument(page, URL, 1000, new AbortController().signal),
      {
        code: "site_refused_screen",
      },
    );
  }
});

test("법적 제한으로 접근할 수 없는 응답에서는 화면을 읽으라고 안내하지 않는다", async () => {
  const page = { goto: async () => ({ status: () => 451 }) as Response };
  await assert.rejects(
    navigateDocument(page, URL, 1000, new AbortController().signal),
    {
      code: "site_refused",
    },
  );
});

test("인증서 오류와 응답 여부를 모르는 시간 초과는 재시도 가능한 접속 오류로 분류하지 않는다", async () => {
  for (const error of [
    new Error(`page.goto: net::ERR_CERT_AUTHORITY_INVALID at ${URL}`),
    new Error(`page.goto: net::ERR_CONNECTION_RESET at ${URL}`),
    new errors.TimeoutError(`page.goto: Timeout while navigating to ${URL}`),
  ]) {
    const page = {
      goto: async () => {
        throw error;
      },
    };
    await assert.rejects(
      navigateDocument(page, URL, 1000, new AbortController().signal),
      {
        code: "page_unreachable",
      },
    );
  }
});

test("호출 마감을 넘겼으면 접속 오류보다 마감 결과를 먼저 돌려준다", async () => {
  const page = {
    goto: async () => {
      throw new Error(`page.goto: net::ERR_CONNECTION_REFUSED at ${URL}`);
    },
  };

  await assert.rejects(
    navigateDocument(page, URL, 1000, AbortSignal.abort()),
    DeadlineExceeded,
  );
});

/** 보낸 명령을 적는 세션이다. */
function recorded(fails = false) {
  const sent: string[] = [];
  const session = {
    send: async (method: string) => {
      sent.push(method);
      if (fails) throw new Error("Target closed");
    },
  } as unknown as CDPSession;
  return { sent, session };
}
const late = new errors.TimeoutError("page.goto: Timeout");
const never = () => false;

test("시간이 지난 이동을 끊는 명령이 실패해도 원래 오류를 돌려준다", async () => {
  const { sent, session } = recorded(true);
  const { signal } = new AbortController();
  await assert.rejects(
    cutStalled(session, signal, never, () => Promise.reject(late)),
    (error) => error === late,
  );
  assert.deepEqual(sent, ["Page.stopLoading"]);
});

test("이동이 성공한 뒤에 온 취소는 열린 화면을 끊지 않는다", async () => {
  const { sent, session } = recorded();
  const cancel = new AbortController();
  assert.equal(
    await cutStalled(session, cancel.signal, never, async () => "열림"),
    "열림",
  );
  cancel.abort();
  await new Promise((resolve) => setImmediate(resolve));
  assert.deepEqual(sent, []);
});

test("창에 멈춰 남기기로 한 이동은 시간이 지나거나 취소돼도 끊지 않는다", async () => {
  const { sent, session } = recorded();
  const cancel = new AbortController();
  const kept = () => true;
  await assert.rejects(
    cutStalled(session, cancel.signal, kept, () => Promise.reject(late)),
  );
  await assert.rejects(
    cutStalled(session, cancel.signal, kept, async () => {
      cancel.abort();
      throw new Error("aborted");
    }),
  );
  assert.deepEqual(sent, []);
});

test("이동의 기다림이 마감보다 먼저 끝나도 다른 탭의 확인 창에 막혔는지 먼저 보고, 막혔으면 끊지 않고 창을 알린다", async () => {
  for (const blocked of [true, false]) {
    const { sent, session } = recorded();
    const order = new WindowOrder();
    order.order = ["parent", "tab"];
    order.parents.set("tab", "parent");
    const page = {
      goto: async () => {
        // 답이 없는 탭을 막혔다고 보는 1초보다 오래 기다린 뒤 끝난다
        await new Promise((resolve) => setTimeout(resolve, 1200));
        throw late;
      },
    };
    const windows = {
      order,
      blocked: { enter: () => {} },
      openings: idleOpenings,
      exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
      snapshot: async () => ({
        currentTabId: "tab",
        tabs: [{ id: "tab", url: URL }],
      }),
      session: async () => ({ page, session, drop: async () => {} }),
      connection: {
        isCrashed: async () => false,
        answered: () =>
          blocked ? new Promise<void>(() => {}) : Promise.resolve(),
      },
    };
    const dialog = { id: 1, kind: "confirm", message: "", urls: [] };
    const service = new ScreenService(
      windows as unknown as BrowserWindows,
      undefined,
      {
        current: (tab) => (tab === "parent" ? dialog : undefined),
        moving: () => false,
        waiting: () => undefined,
        sending: () => false,
        stopped: () => {},
        watch: () => () => {},
        dismiss: async () => false,
        agentAnswer: async () => "changed",
      },
    );
    await assert.rejects(
      service.run(
        "screen.navigate",
        { url: URL, ownedSites: [] },
        "screen",
        new AbortController().signal,
      ),
      { code: blocked ? "dialog_open" : "page_unreachable" },
    );
    // 문서 번호를 읽는 명령은 이동을 끊지 않는다
    assert.deepEqual(
      sent.filter((method) => method !== "Page.getFrameTree"),
      blocked ? [] : ["Page.stopLoading"],
    );
  }
});

test("떠나는 문서의 번호를 읽지 못해도 이동은 이어 가고, 뜬 창을 이번에 연 문서의 것으로 알리지 않는다", async () => {
  const tree = (loaderId: string) => ({ frameTree: { frame: { loaderId } } });
  const cases: [string, () => Promise<unknown>, true | undefined][] = [
    ["떠나는 문서를 읽었다", async () => tree("old"), true],
    ["이동한 뒤에 답했다", async () => tree("new"), undefined],
    ["답이 비었다", async () => undefined, undefined],
    ["실패했다", () => Promise.reject(new Error("Target closed")), undefined],
    ["답하지 않는다", () => new Promise(() => {}), undefined],
  ];
  for (const [name, frameTree, arrived] of cases)
    for (const asks of [true, false]) {
      const order = new WindowOrder();
      order.order = ["tab"];
      let open = false;
      let changed = () => {};
      let asked = false;
      const windows = {
        order,
        blocked: { enter: () => {} },
        openings: idleOpenings,
        exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
        snapshot: async () => ({
          currentTabId: "tab",
          tabs: [{ id: "tab", url: URL }],
        }),
        session: async () => ({
          page: {
            url: () => URL,
            goto: async () => {
              await new Promise((resolve) => setTimeout(resolve, 20));
              if (!asks) return { status: () => 200 };
              open = true;
              changed();
              return new Promise(() => {});
            },
          },
          session: {
            on: () => {},
            off: () => {},
            send: async (method: string) => {
              if (method !== "Page.getFrameTree") return;
              // 뒤의 것은 이동을 감시하는 장치가 묻는 것이다. 그 답은 전부터 마감까지 기다린다
              if (asked) return tree("old");
              asked = true;
              return frameTree();
            },
          },
          drop: async () => {},
        }),
        connection: { isCrashed: async () => false, answered: async () => {} },
        closeOpened: async () => async () => 0,
        isLogin: () => false,
      };
      const dialog = {
        id: 1,
        kind: "confirm",
        message: "",
        urls: [URL],
        framed: false,
        pageUrl: URL,
        loader: "new",
      };
      const service = new ScreenService(
        windows as unknown as BrowserWindows,
        undefined,
        {
          current: () => (open ? dialog : undefined),
          moving: () => false,
          waiting: () => undefined,
          sending: () => false,
          stopped: () => {},
          watch: (wake) => {
            changed = wake;
            return () => {};
          },
          dismiss: async () => false,
          agentAnswer: async () => "changed",
        },
      );
      const opened = service.run(
        "screen.navigate",
        { url: URL, ownedSites: [], excludedTabIds: [], closeAlerts: true },
        "tool",
        new AbortController().signal,
      );
      if (!asks) {
        assert.equal(((await opened) as { tabId: string }).tabId, "tab", name);
        continue;
      }
      await assert.rejects(opened, (error: ScreenFailure) => {
        const left = error.detail as { dialog: { id: number; arrived?: true } };
        assert.equal(error.code, "dialog_open", name);
        assert.equal(left.dialog.id, 1, name);
        assert.equal(left.dialog.arrived, arrived, name);
        return true;
      });
    }
});

const aborted = (by = "goto") =>
  new Error(`page.${by}: net::ERR_ABORTED at ${URL}`);
/** 주소를 연 결과와 이어서 기다린 결과를 차례로 내는 화면이다. */
function through(first: Error, ...later: (Response | Error | null)[]) {
  const calls: string[] = [];
  const page = {
    goto: async () => {
      calls.push("열기");
      throw first;
    },
    waitForNavigation: async () => {
      calls.push("기다리기");
      const next = later.shift();
      if (next instanceof Error) throw next;
      return next!;
    },
  };
  const run = (signal = new AbortController().signal, blocked = false) =>
    gotoThrough(
      page,
      URL,
      { waitUntil: "commit", timeout: 1000, signal },
      () => blocked,
    );
  return { run, calls };
}
const interrupted = new Error(
  `page.goto: Navigation to "${URL}" is interrupted by another navigation to "${URL}sent"`,
);

test("앞 화면의 제출이 먼저 열려 기다림이 끊기면 다시 열지 않고 요청한 주소가 열리기를 이어서 기다린다", async () => {
  const response = { status: () => 200 } as Response;
  // null 은 먼저 열린 화면이 문서는 두고 주소만 바꾼 것이다
  const { run, calls } = through(interrupted, null, response);
  assert.equal(await run(), response);
  assert.deepEqual(calls, ["열기", "기다리기", "기다리기"]);
});

test("취소된 이동과 파일 받기는 다시 열지 않고, 접속하지 못했다가 아니라 이동이 취소됐다고 알린다", async () => {
  for (const { run, calls } of [
    through(aborted()),
    through(new Error("page.goto: Download is starting")),
    through(interrupted, aborted("waitForNavigation")),
  ]) {
    await assert.rejects(run(), { code: "navigation_canceled" });
    assert.equal(calls.filter((each) => each === "열기").length, 1);
  }
});

test("사이트 규칙이 막은 이동과 마감에 끊긴 이동은 취소됐다고 알리지 않고 원래 오류를 돌려준다", async () => {
  const error = aborted();
  await assert.rejects(
    through(error).run(undefined, true),
    (each) => each === error,
  );
  await assert.rejects(
    through(error).run(AbortSignal.abort()),
    (each) => each === error,
  );
});
