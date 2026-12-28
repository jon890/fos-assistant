// 보이는 끼워진 화면을 읽지 못하면 까닭과 수를 알리고, 다른 렌더러에서 도는 같은 사이트의 화면은 읽고 누르는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 건너뛴다. 한 출처가 렌더러를 나누라고 알리면 같은 컨텍스트의 뒤 화면도 모두 나뉘므로 그런 호스트를 따로 쓴다.

import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { once } from "node:events";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createServer } from "node:https";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { type CDPSession, chromium, selectors } from "playwright-core";
import { playwrightDriver, runAct } from "../../service/act/acts.ts";
import { screenRows } from "../../service/act/targets.ts";
import { LoginPage } from "../../service/login/login-page.ts";
import type { LoginRequest } from "../../service/login/login-request.ts";
import { frameNumber, type UnreadFrames } from "../../service/page/frames.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import { RULES } from "../act/dialog-desk.ts";
import { LiveBrowser, type Result, until } from "../support/live-browser.ts";

const skip = !process.env.TEST_CHROMIUM;
const TOP = "https://www.example.org/";
/** 부모와 같은 렌더러에서 도는 화면이다. */
const NEAR = "https://auth.example.org/";
/** 렌더러를 나누라고 알리는 화면이다. */
const APART = "https://apart.example.org/";
const OTHER = "https://pay.example.net/widget/1?order=77";
const ALONE = { "origin-agent-cluster": "?1" };

const frame = (src: string, more = "") =>
  `<iframe src="${src}" style="width:300px;height:120px" ${more}></iframe>`;
const inner = "<p>안쪽 글</p><button>안쪽</button>";
const PAY = `<h1>결제하기</h1><p>총 12,000원</p><button>결제하기</button>`;

interface Body {
  body: string;
  headers?: Record<string, string>;
  /** 응답을 늦출 시간(ms)이다. null 이면 답하지 않는다. */
  wait?: number | null;
}
interface Seen {
  text: string;
  elements: { ref: string; label: string; effect?: string }[];
  unread_frames?: UnreadFrames[];
}

test("보이는데 읽지 못한 끼워진 화면을 알린다", { skip }, async (t) => {
  const browser = await chromium.launch({
    executablePath: process.env.TEST_CHROMIUM,
    args: ["--no-sandbox", "--disable-dev-shm-usage"],
  });
  t.after(() => browser.close());
  await selectors.register(
    "fosunread",
    { content: selectorEngine() },
    { contentScript: true },
  );
  const context = await browser.newContext({
    viewport: { width: 1000, height: 1600 },
  });
  let bodies: Record<string, string | Body> = {};
  await context.route("**/*", async (route) => {
    const known = bodies[route.request().url()] ?? "";
    const { body, headers, wait } =
      typeof known === "string" ? ({ body: known } as Body) : known;
    if (wait === null) return;
    if (wait) await new Promise((resolve) => setTimeout(resolve, wait));
    await route
      .fulfill({
        contentType: "text/html; charset=utf-8",
        headers,
        body: `<!doctype html><meta charset="utf-8"><body style="margin:0">${body}`,
      })
      .catch(() => {});
  });
  const page = await context.newPage();
  const session = await context.newCDPSession(page);
  const open = async (
    top: string,
    more: Record<string, string | Body> = {},
    waitUntil: "load" | "commit" = "load",
  ) => {
    bodies = { [TOP]: `<button>바깥</button>${top}`, ...more };
    await page.goto(TOP, { waitUntil });
    await page.getByRole("button", { name: "바깥" }).waitFor();
  };
  const read = async (purchaseAssigned = false, by: CDPSession = session) =>
    (
      await readScreen(
        page,
        by,
        TOP,
        { ownedSites: [] },
        null,
        new AbortController().signal,
        purchaseAssigned,
      )
    ).page as unknown as Seen;
  /** 읽은 단추의 이름과 알린 까닭이다. */
  const told = async (purchaseAssigned = false) => {
    const value = await read(purchaseAssigned);
    return [
      value.elements.map(({ label }) => label),
      value.unread_frames ?? [],
    ];
  };
  const alone = (body: string): Body => ({ body, headers: ALONE });

  const cases: [
    name: string,
    top: string,
    bodies: Record<string, string | Body>,
    labels: string[],
    unread: UnreadFrames[],
  ][] = [
    ["끼워진 화면이 없으면 알리지 않는다", "", {}, ["바깥"], []],
    [
      "같은 등록 도메인의 다른 호스트를 읽는다",
      frame(NEAR),
      { [NEAR]: inner },
      ["바깥", "안쪽"],
      [],
    ],
    [
      "다른 렌더러에서 도는 같은 등록 도메인의 화면을 읽는다",
      frame(APART),
      { [APART]: alone(inner) },
      ["바깥", "안쪽"],
      [],
    ],
    [
      "다른 렌더러의 화면 안에 끼운 화면도 읽는다",
      frame(APART),
      {
        [APART]: alone(inner + frame(TOP + "deep")),
        [TOP + "deep"]: "<button>두 겹</button>",
      },
      ["바깥", "안쪽", "두 겹"],
      [],
    ],
    [
      "다른 등록 도메인은 읽지 않고 호스트만 알린다",
      frame(OTHER) + frame(OTHER + "&again"),
      { [OTHER]: inner, [OTHER + "&again"]: inner },
      ["바깥"],
      [{ reason: "other_site", count: 2, sites: ["pay.example.net"] }],
    ],
    [
      "다른 등록 도메인 안의 같은 등록 도메인은 세지 않는다",
      frame(OTHER),
      { [OTHER]: frame(NEAR), [NEAR]: inner },
      ["바깥"],
      [{ reason: "other_site", count: 1, sites: ["pay.example.net"] }],
    ],
    [
      "읽은 화면 안의 다른 등록 도메인도 알린다",
      frame(APART),
      { [APART]: alone(inner + frame(OTHER)), [OTHER]: inner },
      ["바깥", "안쪽"],
      [{ reason: "other_site", count: 1, sites: ["pay.example.net"] }],
    ],
    [
      "다섯 개를 넘는 화면은 넘었다고 알린다",
      [1, 2, 3, 4, 5, 6, 7].map((each) => frame(NEAR + each)).join(""),
      Object.fromEntries(
        [1, 2, 3, 4, 5, 6, 7].map((each) => [
          NEAR + each,
          `<button>b${each}</button>`,
        ]),
      ),
      ["바깥", "b1", "b2", "b3", "b4", "b5"],
      [{ reason: "limit", count: 2 }],
    ],
    [
      "주소 없이 끼웠거나 object 로 끼웠거나 출처를 버린 화면은 읽지 않는 방식이라고 알린다",
      `<iframe srcdoc="<button>안쪽</button>"></iframe><object data="${NEAR}" type="text/html" width="300" height="100"></object>${frame(NEAR + "box", 'sandbox="allow-scripts"')}`,
      { [NEAR]: inner, [NEAR + "box"]: inner },
      ["바깥"],
      [{ reason: "unsupported", count: 3 }],
    ],
    [
      "안쪽 하나가 결제 화면이면 모두 빼고 알린다",
      frame(NEAR) + frame(NEAR + "pay"),
      { [NEAR]: inner, [NEAR + "pay"]: PAY },
      ["바깥"],
      [{ reason: "protected", count: 2 }],
    ],
    [
      "다른 렌더러의 화면 하나가 결제 화면이어도 모두 빼고 알린다",
      frame(NEAR) + frame(APART),
      { [NEAR]: inner, [APART]: alone(PAY) },
      ["바깥"],
      [{ reason: "protected", count: 2 }],
    ],
    [
      "다른 렌더러의 화면에 인증번호 칸이 있으면 모두 빼고 알린다",
      frame(NEAR) + frame(APART),
      {
        [NEAR]: inner,
        [APART]: alone(
          '<label>인증번호 <input autocomplete="one-time-code"></label><button>확인</button>',
        ),
      },
      ["바깥"],
      [{ reason: "protected", count: 2 }],
    ],
    [
      "바깥이 결제 화면이면 안쪽을 빼고 알린다",
      PAY + frame(APART),
      { [APART]: alone(inner) },
      ["바깥", "결제하기"],
      [{ reason: "protected", count: 1 }],
    ],
    [
      "작거나 보이지 않는 화면은 세지 않는다",
      `<iframe src="${OTHER}" width="1" height="1"></iframe>
       <iframe src="${OTHER}" width="300" height="20"></iframe>
       <iframe src="${OTHER}" style="display:none"></iframe>
       <iframe src="${OTHER}" style="opacity:0"></iframe>
       <iframe src="${OTHER}" style="position:absolute;left:-9999px"></iframe>
       <div style="height:0;overflow:hidden">${frame(OTHER)}</div>
       <div aria-hidden="true">${frame(OTHER)}</div>`,
      { [OTHER]: inner },
      ["바깥"],
      [],
    ],
  ];
  for (const [name, top, more, labels, unread] of cases)
    await t.test(name, async () => {
      await open(top, more);
      // 끼워진 화면이 바깥보다 늦게 그려질 수 있다
      const want = [labels, unread];
      await until(async () => {
        try {
          assert.deepEqual(await told(), want);
          return true;
        } catch {
          return false;
        }
      }, 3_000).catch(() => {});
      assert.deepEqual(await told(), want);
    });

  await t.test("구매를 맡긴 탭에서는 빼고 알린다", async () => {
    await open(frame(APART), { [APART]: alone(inner) });
    assert.deepEqual(await told(true), [
      ["바깥"],
      [{ reason: "protected", count: 1 }],
    ]);
  });

  await t.test(
    "다른 렌더러의 화면에 있는 비밀번호 칸은 같은 렌더러의 화면과 똑같이 잠근다",
    async () => {
      const login =
        '<input type="password" aria-label="비밀번호" value="합성값"><button>확인</button>';
      const rows = [];
      for (const src of [NEAR, APART]) {
        await open(frame(src), {
          [src]: { body: login, headers: src === APART ? ALONE : undefined },
        });
        const { elements, text } = await read();
        assert.doesNotMatch(JSON.stringify([elements, text]), /합성값/);
        rows.push(
          elements.map((row) => ({
            ...row,
            ref: row.ref.replace(/^f\d+/, "f"),
          })),
        );
      }
      const secret = rows[0].find(
        ({ label }) => label === "비밀번호",
      ) as object;
      assert.deepEqual(rows[1], rows[0]);
      assert.equal((secret as { effect: string }).effect, "locked");
    },
  );

  await t.test("늦게 뜨는 같은 사이트의 화면은 기다려 읽는다", async () => {
    for (const src of [NEAR, APART]) {
      const headers = src === APART ? ALONE : undefined;
      await open(
        frame(src),
        { [src]: { body: inner, headers, wait: 400 } },
        "commit",
      );
      assert.deepEqual(await told(), [["바깥", "안쪽"], []]);
    }
  });

  await t.test(
    "기다려도 뜨지 않으면 뜨는 중이라고 알리고, 다른 사이트는 기다리지 않는다",
    async () => {
      await open(frame(NEAR), { [NEAR]: { body: "", wait: null } }, "commit");
      assert.deepEqual(await told(), [
        ["바깥"],
        [{ reason: "loading", count: 1 }],
      ]);
      await open(frame(OTHER), { [OTHER]: { body: "", wait: null } }, "commit");
      const started = performance.now();
      assert.deepEqual(await told(), [
        ["바깥"],
        [{ reason: "other_site", count: 1, sites: ["pay.example.net"] }],
      ]);
      assert.ok(performance.now() - started < 900);
    },
  );

  await t.test("읽는 사이 바뀐 화면은 뜨는 중이라고 알린다", async () => {
    await open(frame(NEAR), { [NEAR]: inner, [NEAR + "next"]: inner });
    const { frameTree } = await session.send("Page.getFrameTree");
    const { id } = frameTree.childFrames![0].frame;
    let world = 0;
    const changing = {
      send: async (method: string, params: never) => {
        const { contextId, frameId } = (params ?? {}) as Record<
          string,
          unknown
        >;
        if (world && contextId === world) {
          await page.evaluate((src) => {
            document.querySelector("iframe")!.src = src;
          }, NEAR + "next");
          await until(async () => page.frames()[1].url() === NEAR + "next");
        }
        const answer = await session.send(method as never, params);
        if (method === "Page.createIsolatedWorld" && frameId === id)
          world = (answer as { executionContextId: number }).executionContextId;
        return answer;
      },
    } as unknown as CDPSession;
    const value = await read(false, changing);
    assert.deepEqual(
      [value.elements.map(({ label }) => label), value.unread_frames],
      [["바깥"], [{ reason: "loading", count: 1 }]],
    );
  });

  await t.test(
    "다른 렌더러의 화면에 있는 단추를 번호로 누르고 칸에 글자를 넣는다",
    async () => {
      await open(frame(APART), {
        [APART]: alone(
          `<button onclick="document.title='눌림'">안쪽</button><input aria-label="메모">`,
        ),
      });
      const act = async (label: string, text?: string) => {
        const driver = playwrightDriver(
          page,
          session,
          "fosunread",
          false,
          () => 3_000,
          undefined,
          { ownedSites: [] },
        );
        const value = (await driver.read()) as unknown as Seen & {
          url: string;
          document: string;
        };
        const row = screenRows(value as never, () => true).find(
          (each) => each.label === label,
        )!;
        assert.match(row.ref, /^f\d+e\d+$/);
        return runAct(
          driver,
          {
            documentUrl: value.url,
            document: value.document,
            steps: [
              {
                action: text ? "type" : "click",
                effect: "write",
                text,
                target: {
                  ref: row.ref,
                  kind: row.kind,
                  label,
                  human: row.human,
                  state: row.state,
                },
              },
            ],
          } as never,
          { ownedSites: [] },
          () => false,
          () => 5_000,
        );
      };
      const inside = page.frames()[1];
      assert.equal(((await act("안쪽")) as { done: number }).done, 1);
      assert.equal(await inside.title(), "눌림");
      assert.equal(
        ((await act("메모", "합성 글")) as { done: number }).done,
        1,
      );
      assert.equal(await inside.locator("input").inputValue(), "합성 글");
    },
  );

  await t.test(
    "비서의 조작을 판정하는 로그인 읽기는 다른 렌더러의 화면도 본다",
    async () => {
      const login =
        '<label>아이디 <input name="userid"></label><button>간편 로그인</button>';
      await open(frame(NEAR) + frame(APART), {
        [NEAR]: inner,
        [APART]: alone(login),
      });
      const digest = async (whole: boolean, refs: string[] = []) => {
        const request = {
          tabId: "A",
          purpose: "work",
          site: "example.org",
          host: "www.example.org",
          refs,
        } as unknown as LoginRequest;
        const reader = new LoginPage(
          session,
          new AbortController().signal,
          request,
          new Set(),
          async () => {},
          whole ? page : undefined,
        );
        return (await reader.read()).result();
      };
      const shown = async (whole: boolean) =>
        (await digest(whole)).frames.map(({ screen }) =>
          screen.elements.map(({ label }) => label),
        );
      assert.deepEqual(await shown(false), [["바깥"], ["안쪽"]]);
      assert.deepEqual(await shown(true), [
        ["바깥"],
        ["안쪽"],
        ["아이디", "간편 로그인"],
      ]);
      // 읽기가 준 번호의 요소는 판정이 본 화면의 요소다
      const { elements } = await read();
      const { ref } = elements.find(({ label }) => label === "간편 로그인")!;
      const { documents, frames } = await digest(true, [ref]);
      assert.equal(
        `f${frameNumber(documents[2].id, documents[2].loader)}`,
        ref.replace(/e\d+$/, ""),
      );
      assert.deepEqual(
        frames.map(({ screen }) => screen.refs?.map((each) => each.ref)),
        [[], [], [ref]],
      );
    },
  );
});

/** 테스트마다 새로 만드는 인증서로 https 합성 사이트를 연다. */
async function secureSite(
  pages: Map<string, { body: string; headers?: Record<string, string> }>,
) {
  const directory = mkdtempSync(join(tmpdir(), "fos-secure-site-"));
  const [key, cert] = ["key.pem", "cert.pem"].map((name) =>
    join(directory, name),
  );
  execFileSync(
    "openssl",
    `req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 1 -subj /CN=example.com -keyout ${key} -out ${cert}`.split(
      " ",
    ),
    { stdio: "ignore" },
  );
  const requests: string[] = [];
  const server = createServer(
    { key: readFileSync(key), cert: readFileSync(cert) },
    (request, response) => {
      requests.push(`${request.method} ${request.url}`);
      const { body = "<p>빈 화면</p>", headers } =
        pages.get(request.headers.host!.split(":")[0] + request.url!) ?? {};
      response.writeHead(200, {
        "content-type": "text/html; charset=utf-8",
        ...headers,
      });
      response.end(`<!doctype html><body>${body}`);
    },
  ).listen(0, "127.0.0.1");
  await once(server, "listening");
  return {
    requests,
    port: (server.address() as AddressInfo).port,
    stop: () => {
      server.closeAllConnections();
      server.close();
      rmSync(directory, { recursive: true });
    },
  };
}

test(
  "서비스로 읽은 다른 렌더러의 단추를 누르고, 그 화면이 보내는 이동도 같은 판정으로 막는다",
  { skip, timeout: 90_000 },
  async (t) => {
    const pages = new Map<
      string,
      { body: string; headers?: Record<string, string> }
    >();
    const site = await secureSite(pages);
    t.after(site.stop);
    const live = await LiveBrowser.start(
      [],
      [
        "--ignore-certificate-errors",
        // 합성 사이트는 이 컴퓨터 안에 있다. 환경의 프록시로 보내지 않는다
        "--no-proxy-server",
        `--host-resolver-rules=MAP *.example.com 127.0.0.1:${site.port}`,
      ],
    );
    t.after(() => live.stop());
    const ADMIN = "https://www.example.com/admin";
    const say = "document.querySelector('p').textContent=";
    pages.set("www.example.com/admin", {
      body: `<p>관리 메뉴</p><iframe src="https://office.example.com/list" width="600" height="400"></iframe>`,
    });
    pages.set("office.example.com/list", {
      headers: ALONE,
      body: `<p>본문</p><button onclick="${say}'등록됨'">글 등록</button>
        <form method="post" action="/save"><button>저장</button></form>
        <form method="post" action="/next" onsubmit="this.action='/payment/approve'"><button>보내기</button></form>
        <select aria-label="보기" onchange="this.form.submit()" form="sort"><option>전체</option><option>최근</option></select>
        <form id="sort" method="post" action="/sorted"></form>`,
    });
    pages.set("office.example.com/save", {
      headers: ALONE,
      body: "<p>저장한 화면</p>",
    });
    const call = async (operation: string, data: object) =>
      live.call(operation, data, { deadline: 15_000 });
    const enter = async () => {
      const moved = await call("screen.navigate", {
        url: ADMIN,
        ownedSites: [],
        excludedTabIds: [],
        closeAlerts: true,
      });
      assert.equal(moved.ok, true, JSON.stringify(moved));
    };
    const look = (text: string) =>
      until(async () => {
        const { result } = await call("screen.read", RULES);
        return result?.page?.text.includes(text) && result;
      });
    const press = async (seen: Result, label: string) => {
      const row = seen.page.elements.find((each) => each.label === label)!;
      assert.match(row.ref, /^f\d+e\d+$/, label);
      return call("screen.act", {
        ...RULES,
        actId: crypto.randomUUID(),
        tabId: seen.tabId,
        documentUrl: seen.page.url,
        document: seen.page.document,
        steps: [
          {
            action: "click",
            effect: "write",
            target: {
              ref: row.ref,
              kind: row.kind,
              label,
              human: row.human_only === true,
              state: "",
            },
          },
        ],
      });
    };
    await enter();
    const first = await press(await look("본문"), "글 등록");
    assert.equal(first.result?.done, 1, JSON.stringify(first));
    await look("등록됨");
    const saved = await press(await look("등록됨"), "저장");
    assert.equal(saved.result?.done, 1, JSON.stringify(saved));
    await look("저장한 화면");
    assert.ok(site.requests.includes("POST /save"));
    await enter();
    // 누른 뒤에야 결제 주소로 바뀌는 양식이다. 읽을 때는 알 수 없어 이동을 멈춰 세워야 막는다
    const sent = await press(await look("본문"), "보내기");
    assert.equal(sent.result?.done, 1, JSON.stringify(sent));
    await look("본문");
    assert.deepEqual(
      site.requests.filter((each) => each.includes("/payment")),
      [],
    );
  },
);
