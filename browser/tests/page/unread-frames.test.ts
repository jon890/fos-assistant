// 보이는 끼워진 화면을 읽지 못하면 까닭과 수를 알리고, 다른 렌더러에서 도는 같은 사이트의 화면은 읽고 누르는지 실제 Chromium 으로 확인한다.
// TEST_CHROMIUM 이 없으면 건너뛴다. 한 출처가 렌더러를 나누라고 알리면 같은 컨텍스트의 뒤 화면도 모두 나뉘므로 그런 호스트를 따로 쓴다.

import assert from "node:assert/strict";
import { once } from "node:events";
import { createServer } from "node:https";
import type { AddressInfo } from "node:net";
import { type TestContext, test } from "node:test";
import { setTimeout } from "node:timers/promises";
import { type CDPSession, chromium, selectors } from "playwright-core";
import { playwrightDriver, runAct } from "../../service/act/acts.ts";
import { screenRows } from "../../service/act/targets.ts";
import { LoginPage } from "../../service/login/login-page.ts";
import type { LoginRequest } from "../../service/login/login-request.ts";
import { frameNumber, type UnreadFrames } from "../../service/page/frames.ts";
import { selectorEngine } from "../../service/page/page-read.ts";
import { limits } from "../../service/page/read-values.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import { RULES } from "../act/dialog-desk.ts";
import { certificate } from "../support/certificate.ts";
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
const many = (count: number, each: (at: number) => string) =>
  Array.from({ length: count }, (_, at) => each(at)).join("");
/** 역할 표시 없이 손 모양만 있는 칸이다. */
const pointed = (label: string) => `<div style="cursor:pointer">${label}</div>`;
/** 글을 웹 컴포넌트(shadow DOM) 안에 그린 영역이다. */
const shadowed = (body: string, style = "height:900px") =>
  `<div style="${style}"><template shadowrootmode="open">${body}</template></div>`;
const inner = "<p>안쪽 글</p><button>안쪽</button>";
const shadow = (body: string, mode = "open", style = "") =>
  `<div style="${style}"><template shadowrootmode="${mode}">${body}</template></div>`;

const PAY = `<h1>결제하기</h1><p>총 12,000원</p><button>결제하기</button>`;
const ORDER = "<button>주문하기</button>";
/** 표준 고르기 칸이 아니라 페이지가 만든 고르는 칸이다. */
const choice = (label: string) => `<div role="combobox">${label}</div>`;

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
    if (wait) await setTimeout(wait);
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
      "같은 렌더러의 화면에 자리를 먼저 주고 남는 자리에 다른 렌더러의 화면을 읽는다",
      [1, 2, 3, 4].map((each) => frame(NEAR + each)).join(""),
      {
        [APART]: alone("<button>a1</button>"),
        [APART + "2"]: alone("<button>a2</button>"),
        ...Object.fromEntries(
          [1, 2, 3, 4].map((each) => [
            NEAR + each,
            `<button>b${each}</button>${each === 1 ? frame(APART) + frame(APART + "2") : ""}`,
          ]),
        ),
      },
      ["바깥", "b1", "b2", "b3", "b4", "a1"],
      [{ reason: "limit", count: 1 }],
    ],
    [
      "다른 렌더러의 화면도 출처를 버렸으면 읽지 않는다",
      frame(APART, 'sandbox="allow-scripts"') + frame(NEAR),
      { [APART]: alone(inner), [NEAR]: "<button>옆</button>" },
      ["바깥", "옆"],
      [{ reason: "unsupported", count: 1 }],
    ],
    [
      "응답이 스스로 출처를 버린 화면도 읽지 않는다",
      frame(NEAR + "opaque") + frame(NEAR),
      {
        [NEAR + "opaque"]: {
          body: inner,
          headers: { "content-security-policy": "sandbox allow-scripts" },
        },
        [NEAR]: "<button>옆</button>",
      },
      ["바깥", "옆"],
      [{ reason: "unsupported", count: 1 }],
    ],
    [
      "본문이 빈 화면은 세지 않는다",
      `<iframe width="300" height="100"></iframe><iframe srcdoc="<script></script>" width="300" height="100"></iframe>`,
      {},
      ["바깥"],
      [],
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
      "페이지가 만든 고르는 칸은 끼워진 화면에서도 읽는다",
      frame(NEAR) + frame(APART),
      { [NEAR]: choice("지역"), [APART]: alone(choice("정렬")) },
      ["바깥", "지역", "정렬"],
      [],
    ],
    [
      "끼워진 화면에서도 이름이 결제인 고르는 칸은 목록에 두되 화면을 잠그지 않는다",
      frame(NEAR) + frame(APART),
      {
        [NEAR]: inner + choice("결제"),
        [APART]: alone("<button>옆</button>" + choice("결제")),
      },
      ["바깥", "안쪽", "결제", "옆", "결제"],
      [],
    ],
    ...[PAY, ORDER].flatMap((paying) =>
      [NEAR, APART].flatMap((src): (typeof cases)[number][] => {
        const served = (body: string) =>
          ({ [src]: src === APART ? alone(body) : body }) as const;
        const where = `${paying === PAY ? "결제" : "주문"} 화면, ${src === APART ? "다른" : "같은"} 렌더러`;
        return [
          [
            `바깥이 돈을 쓰는 화면이면 안쪽의 고르는 칸을 읽지 않는다(${where})`,
            paying + frame(src),
            served(choice("지역")),
            ["바깥", paying === PAY ? "결제하기" : "주문하기"],
            [{ reason: "protected", count: 1 }],
          ],
          [
            `안쪽이 돈을 쓰는 화면이면 그 안의 고르는 칸을 읽지 않는다(${where})`,
            frame(src),
            served(paying + choice("지역")),
            ["바깥"],
            [{ reason: "protected", count: 1 }],
          ],
        ];
      }),
    ),
    [
      "본문을 웹 컴포넌트 안에 그린 화면은 읽지 못했다고 알리고, 끼워진 화면 안도 같다",
      shadowed(inner) + frame(NEAR) + frame(APART),
      { [NEAR]: shadowed(inner), [APART]: alone(inner) },
      ["바깥", "안쪽"],
      [{ reason: "open_shadow", count: 2 }],
    ],
    [
      "겹친 웹 컴포넌트는 하나로 세고, 다른 까닭과 함께 알린다",
      shadowed(shadowed(inner)) + frame(OTHER),
      { [OTHER]: inner },
      ["바깥"],
      [
        { reason: "other_site", count: 1, sites: ["pay.example.net"] },
        { reason: "open_shadow", count: 1 },
      ],
    ],
    [
      "작은 부품의 글도 알리되 바깥의 글만 받아 그리는 컴포넌트는 빼고 센다",
      shadowed("아이콘", "width:80px;height:30px") +
        `<div style="height:900px"><template shadowrootmode="open"><style>p{color:red}</style><main><slot></slot></main></template><p>본문</p></div>`,
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 1 }],
    ],
    [
      "본문을 바깥에서 받아도 안에 그린 짧은 머리글은 알린다",
      `<div style="height:900px"><template shadowrootmode="open"><h1>머리글</h1><slot></slot></template><p>${"바깥에서 받은 본문입니다. ".repeat(5)}</p></div>`,
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 1 }],
    ],
    [
      "열린 웹 컴포넌트 루트 바로 아래의 본문은 읽지 못했다고 알린다",
      `<div style="height:900px"><template shadowrootmode="open">${"안내 문장입니다. ".repeat(8)}</template></div>`,
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 1 }],
    ],
    [
      "상자가 없는 요소에 직접 그린 본문은 읽지 못했다고 알린다",
      shadowed(
        `<div style="display:contents">${"지급 명세 본문입니다. ".repeat(8)}</div>`,
      ),
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 1 }],
    ],
    [
      "slot 에 직접 적은 기본 본문은 읽지 못했다고 알린다",
      shadowed(`<slot>${"지급 명세 본문입니다. ".repeat(8)}</slot>`),
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 1 }],
    ],
    [
      "숨긴 slot 의 기본 글은 알리지 않는다",
      shadowed(`<slot hidden>${"지급 명세 본문입니다. ".repeat(8)}</slot>`),
      {},
      ["바깥"],
      [],
    ],
    [
      "보이지 않는 부모 안의 slot 기본 글은 알리지 않는다",
      shadowed(
        `<div style="display:none"><slot>${"지급 명세 본문입니다. ".repeat(8)}</slot></div>`,
      ),
      {},
      ["바깥"],
      [],
    ],
    [
      "숨긴 부모 안에서 다시 보인 slot 기본 글은 읽지 못했다고 알린다",
      shadowed(
        `<div style="visibility:hidden"><slot style="visibility:visible">${"지급 명세 본문입니다. ".repeat(8)}</slot></div>`,
      ),
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 1 }],
    ],
    [
      "숨김을 물려받은 slot 기본 글은 알리지 않는다",
      shadowed(
        `<div style="visibility:hidden"><slot>${"지급 명세 본문입니다. ".repeat(8)}</slot></div>`,
      ),
      {},
      ["바깥"],
      [],
    ],
    [
      "보이지 않는 부모 안에서 visibility 를 다시 정한 slot 기본 글은 알리지 않는다",
      shadowed(
        `<div style="display:none"><slot style="visibility:visible">${"지급 명세 본문입니다. ".repeat(8)}</slot></div>`,
      ),
      {},
      ["바깥"],
      [],
    ],
    [
      "숨긴 글과 이미 채운 slot 의 기본 글은 알리지 않는다",
      `<div style="height:900px"><template shadowrootmode="open"><div style="display:none"><span style="display:contents">${"숨긴 본문입니다. ".repeat(20)}</span></div><slot>${"기본 본문입니다. ".repeat(20)}</slot></template><p>${"바깥에서 받은 본문입니다. ".repeat(2)}</p></div>`,
      {},
      ["바깥"],
      [],
    ],
    [
      "끼워진 화면의 자리는 기존 버튼에 먼저 주고, 역할 없는 칸은 남는 자리에 담는다",
      frame(NEAR),
      {
        [NEAR]:
          many(limits.MAX_FRAME_ELEMENTS, (at) => pointed(`칸 ${at}`)) +
          many(
            limits.MAX_FRAME_ELEMENTS - 2,
            (at) => `<button>b${at}</button>`,
          ),
      },
      [
        "바깥",
        "칸 0",
        "칸 1",
        ...Array.from(
          { length: limits.MAX_FRAME_ELEMENTS - 2 },
          (_, at) => `b${at}`,
        ),
      ],
      [],
    ],
    [
      "앞 화면의 역할 없는 칸이 많아도 뒤 화면의 기존 단추는 남긴다",
      frame(NEAR) + frame(NEAR + "next"),
      {
        [NEAR]: many(limits.MAX_FRAME_ELEMENTS, (at) => pointed(`앞 ${at}`)),
        [NEAR + "next"]: "<button>조회</button>",
      },
      [
        "바깥",
        ...Array.from(
          { length: limits.MAX_FRAME_ELEMENTS - 1 },
          (_, at) => `앞 ${at}`,
        ),
        "조회",
      ],
      [],
    ],
    [
      "열린 웹 컴포넌트의 보이는 글 또는 칸을 관측한다",
      shadow(
        "<p>합성 내부 문장</p><input type=password value=synthetic-hidden-secret>",
      ) + shadow("<input type=text value=synthetic-hidden-value>"),
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 2 }],
    ],
    [
      "겹친 열린 컴포넌트는 그 영역을 한 번만 센다",
      shadow(shadow("<p>합성 내부 문장</p>")),
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 1 }],
    ],
    [
      "빈 영역, 숨긴 글, 닫힌 컴포넌트, 바깥 글만 그리는 slot 은 관측하지 못한다",
      shadow("") +
        shadow("<p>숨긴 합성 글</p>", "open", "display:none") +
        shadow("<p style=visibility:hidden>숨긴 합성 글</p>") +
        shadow("<p style=opacity:0>숨긴 합성 글</p>") +
        shadow("<p>닫힌 글</p>", "closed") +
        "<div><template shadowrootmode=open><slot>쓰지 않는 글</slot></template><p>바깥 글</p></div>",
      {},
      ["바깥"],
      [],
    ],
    [
      "화면 밖에 둔 영역이나 잘라 숨긴 영역은 관측하지 않는다",
      shadow(
        "<button>화면 밖 합성 칸</button>",
        "open",
        "position:absolute;left:-9999px",
      ) +
        '<div style="height:0;overflow:hidden">' +
        shadow("<button>잘린 합성 칸</button>") +
        "</div>",
      {},
      ["바깥"],
      [],
    ],
    [
      "상자가 없는 요소와 slot 의 실제 보이는 기본 글도 관측한다",
      shadow("<div style=display:contents>합성 글</div>") +
        shadow("<slot>합성 기본 글</slot>"),
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 2 }],
    ],
    [
      "읽은 같은 사이트 끼운 화면만 열린 컴포넌트 관측 수에 더한다",
      shadow("<p>합성 바깥 글</p>") + frame(NEAR) + frame(APART) + frame(OTHER),
      {
        [NEAR]: shadow("<p>합성 안쪽 글</p>"),
        [APART]: alone(shadow("<button>합성 안쪽 칸</button>")),
        [OTHER]: shadow("<p>읽지 않는 다른 사이트 글</p>"),
      },
      ["바깥"],
      [
        { reason: "other_site", count: 1, sites: ["pay.example.net"] },
        { reason: "open_shadow", count: 3 },
      ],
    ],
    [
      "보호된 끼운 화면의 웹 컴포넌트는 관측 수에 넣지 않는다",
      frame(NEAR),
      { [NEAR]: PAY + shadow("<p>보호 화면 합성 글</p>") },
      ["바깥"],
      [{ reason: "protected", count: 1 }],
    ],
    [
      "관측 영역 상한에서 멈춘다",
      Array.from({ length: 70 }, () =>
        shadow("<button>합성 칸</button>", "open", "display:inline-block"),
      ).join(""),
      {},
      ["바깥"],
      [{ reason: "open_shadow", count: 64 }],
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

  await t.test(
    "열린 영역의 수만 주고 이름, 글, 비밀 칸, 주소는 옮기지 않는다",
    async () => {
      await open(
        shadow(
          '<p>synthetic-shadow-body-marker</p><button aria-label="synthetic-shadow-label">합성 단추</button><input type=password value="synthetic-shadow-pass">',
        ),
      );
      const value = await read();
      assert.deepEqual(value.unread_frames, [
        { reason: "open_shadow", count: 1 },
      ]);
      assert.doesNotMatch(
        JSON.stringify(value),
        /synthetic-shadow-(body-marker|label|pass)/,
      );
      assert.deepEqual(
        value.elements.map(({ label }) => label),
        ["바깥"],
      );
    },
  );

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

  /** 그 화면을 만난 명령 앞에서 한 번 work 를 하는 세션이다. */
  const before = (
    real: CDPSession,
    id: string,
    at: "Page.createIsolatedWorld" | "Runtime.evaluate",
    nth: number,
    work: () => Promise<unknown>,
  ) => {
    const worlds = new Set<number>();
    let count = 0;
    return async (method: string, params?: never) => {
      const { contextId, frameId } = (params ?? {}) as Record<string, unknown>;
      const here = frameId === id || worlds.has(contextId as number);
      if (method === at && here && ++count === nth) await work();
      const answer = await real.send(method as never, params);
      if (method === "Page.createIsolatedWorld" && frameId === id)
        worlds.add(
          (answer as { executionContextId: number }).executionContextId,
        );
      return answer;
    };
  };

  await t.test("읽는 사이 바뀐 화면은 뜨는 중이라고 알린다", async () => {
    // 첫째는 읽을 공간이 사라질 때, 둘째는 읽을 공간을 만들기 전에 다른 문서로 바뀐 때다
    for (const at of [
      "Runtime.evaluate",
      "Page.createIsolatedWorld",
    ] as const) {
      await open(frame(NEAR), { [NEAR]: inner, [NEAR + "next"]: inner });
      const { frameTree } = await session.send("Page.getFrameTree");
      const { id } = frameTree.childFrames![0].frame;
      const send = before(session, id, at, 2, async () => {
        await page.evaluate((src) => {
          document.querySelector("iframe")!.src = src;
        }, NEAR + "next");
        await page.frames()[1].waitForURL(NEAR + "next");
      });
      const value = await read(false, { send } as unknown as CDPSession);
      assert.deepEqual(
        [value.elements.map(({ label }) => label), value.unread_frames],
        [["바깥"], [{ reason: "loading", count: 1 }]],
        at,
      );
    }
  });

  for (const [name, next, nth] of [
    ["바뀌어도", APART + "next", 2],
    ["다른 사이트로 넘어가도", OTHER, 1],
  ] as const)
    await t.test(
      `읽는 사이 다른 렌더러의 화면이 ${name} 뜨는 중이라고 알린다`,
      async () => {
        await open(frame(APART), {
          [APART]: alone(inner),
          [next]: alone(inner),
        });
        await told();
        const inside = page.frames()[1];
        const real = context.newCDPSession.bind(context);
        // 붙어 둔 세션을 버리게 새 화면으로 다시 연 뒤, 이번에 붙는 세션이 문서를 바꾸게 한다
        await page.reload();
        await page.getByRole("button", { name: "바깥" }).waitFor();
        assert.ok(inside.isDetached());
        context.newCDPSession = async (target) => {
          const own = await real(target);
          const { targetInfo } = await own.send("Target.getTargetInfo");
          const send = before(
            own,
            targetInfo.targetId,
            "Page.createIsolatedWorld",
            nth,
            async () => {
              const moving = page.frames()[1];
              await moving.evaluate((url) => location.assign(url), next);
              await moving.waitForURL(next);
            },
          );
          return {
            send,
            detach: () => own.detach(),
          } as unknown as CDPSession;
        };
        try {
          assert.deepEqual(await told(), [
            ["바깥"],
            [{ reason: "loading", count: 1 }],
          ]);
        } finally {
          context.newCDPSession = real;
        }
      },
    );

  await t.test(
    "붙지 못한 화면이 보이지 않으면 나머지를 읽고, 보이면 모두 뺀다",
    async () => {
      const real = context.newCDPSession.bind(context);
      const rest = {
        [NEAR]: "<button>옆</button>",
        [APART]: alone(inner),
      };
      for (const [style, want] of [
        ["display:none", [["바깥", "옆"], []]],
        ["", [["바깥"], [{ reason: "loading", count: 2 }]]],
      ] as const) {
        await open(
          frame(NEAR) + `<iframe src="${APART}" style="${style}"></iframe>`,
          rest,
        );
        context.newCDPSession = async () => {
          throw new Error("붙지 못함");
        };
        try {
          assert.deepEqual(await told(), want);
        } finally {
          context.newCDPSession = real;
        }
      }
    },
  );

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
      // 읽기와 같은 차례로 담는다. Control Plane 이 앞의 몇 개만 받는다
      await open(frame(NEAR + "1") + frame(NEAR + "2"), {
        [NEAR + "1"]: "<button>b1</button>" + frame(APART),
        [NEAR + "2"]: "<button>b2</button>",
        [APART]: alone(login),
      });
      assert.deepEqual(await shown(true), [
        ["바깥"],
        ["b1"],
        ["b2"],
        ["아이디", "간편 로그인"],
      ]);
      // 읽기가 준 번호의 요소는 판정이 본 화면의 요소다
      const { elements } = await read();
      const { ref } = elements.find(({ label }) => label === "간편 로그인")!;
      const { documents, frames } = await digest(true, [ref]);
      assert.equal(
        `f${frameNumber(documents[3].id, documents[3].loader)}`,
        ref.replace(/e\d+$/, ""),
      );
      assert.deepEqual(
        frames.map(({ screen }) => screen.refs?.map((each) => each.ref)),
        [[], [], [], [ref]],
      );
    },
  );
});

test(
  "출처를 버린 화면이 부모와 같은 렌더러에서 돌아도 읽지 않는다",
  { skip },
  async (t) => {
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
      args: [
        "--no-sandbox",
        "--disable-dev-shm-usage",
        "--disable-features=IsolateSandboxedIframes",
      ],
    });
    t.after(() => browser.close());
    const page = await browser.newPage();
    await page.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body:
          route.request().url() === TOP
            ? `<button>바깥</button>${frame(NEAR, 'sandbox="allow-scripts"')}`
            : inner,
      }),
    );
    await page.goto(TOP);
    const session = await page.context().newCDPSession(page);
    const { frameTree } = await session.send("Page.getFrameTree");
    assert.equal(frameTree.childFrames?.[0].frame.url, NEAR);
    const { signal } = new AbortController();
    const seen = await readScreen(
      page,
      session,
      TOP,
      { ownedSites: [] },
      null,
      signal,
    );
    const value = (seen as unknown as { page: Seen }).page;
    assert.deepEqual(
      [value.elements.map(({ label }) => label), value.unread_frames],
      [["바깥"], [{ reason: "unsupported", count: 1 }]],
    );
    const login = new LoginPage(
      session,
      signal,
      {
        tabId: "A",
        purpose: "work",
        site: "example.org",
        host: "www.example.org",
      } as unknown as LoginRequest,
      new Set(),
      async () => {},
      page,
    );
    assert.equal((await login.read()).result().frames.length, 1);
  },
);

const SCRIPT = { "content-type": "text/javascript" };
/** 보낸 것이 막히면 문서가 남아 이 요청이 온다. 막히지 않으면 문서가 바뀌어 오지 않는다. */
const STAYED = "setTimeout(()=>fetch('/stayed'),300)";
const TRY = `document.forms[0].submit();${STAYED}`;
const TRIED = `<form method="post" action="/payment/approve"></form>`;

/** 테스트마다 새로 만드는 인증서로 https 합성 사이트를 연다. */
async function secureSite(pages: Map<string, Body>) {
  const requests: string[] = [];
  const server = createServer(certificate(), (request, response) => {
    requests.push(`${request.method} ${request.url}`);
    const { body, headers, wait } = pages.get(
      request.headers.host!.split(":")[0] + request.url!,
    ) ?? { body: "<p>빈 화면</p>" };
    void setTimeout(wait ?? 0).then(() => {
      response.writeHead(200, {
        "content-type": "text/html; charset=utf-8",
        ...headers,
      });
      const script = headers?.["content-type"] === SCRIPT["content-type"];
      response.end(script ? body : `<!doctype html><body>${body}`);
    });
  }).listen(0, "127.0.0.1");
  await once(server, "listening");
  return {
    requests,
    port: (server.address() as AddressInfo).port,
    stop: () => {
      server.closeAllConnections();
      server.close();
    },
  };
}

/** 서비스와 합성 사이트를 띄우고, 관리 화면을 열어 읽고 끼워진 화면의 단추를 누르는 손을 준다. */
async function service(t: TestContext) {
  const pages = new Map<string, Body>();
  const site = await secureSite(pages);
  t.after(site.stop);
  const live = await LiveBrowser.start(
    [],
    [
      "--ignore-certificate-errors",
      // 합성 사이트는 이 컴퓨터 안에 있다. 환경의 프록시로 보내지 않는다
      "--no-proxy-server",
      `--host-resolver-rules=MAP *.example.com 127.0.0.1:${site.port}, MAP *.example.net 127.0.0.1:${site.port}`,
    ],
  );
  t.after(() => live.stop());
  const call = async (operation: string, data: object) =>
    live.call(operation, data, { deadline: 15_000 });
  const enter = async () => {
    const moved = await call("screen.navigate", {
      url: "https://www.example.com/admin",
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
  const act = async (
    seen: Result,
    label: string,
    framed = true,
    step: object = { effect: "write" },
    more: object = {},
  ) => {
    const row = seen.page.elements.find((each) => each.label === label)!;
    assert.equal(/^f\d+e\d+$/.test(row.ref), framed, label);
    return call("screen.act", {
      ...RULES,
      ...more,
      actId: crypto.randomUUID(),
      tabId: seen.tabId,
      documentUrl: seen.page.url,
      document: seen.page.document,
      steps: [
        {
          action: "click",
          ...step,
          target: {
            ref: row.ref,
            kind: row.kind,
            label,
            human: row.human_only === true,
            state: "",
            expanded: row.expanded,
          },
        },
      ],
    });
  };
  const press = async (...args: Parameters<typeof act>) => {
    const answer = await act(...args);
    assert.equal(answer.result?.done, 1, JSON.stringify(answer));
    return answer.result as unknown as { loading?: true; moved?: true };
  };
  /** 파일 하나를 그 요소로 올린다. */
  const upload = async (seen: Result, label: string, framed = true) => {
    const id = crypto.randomUUID().replaceAll("-", "");
    const conversation = "101";
    const put = await call("file.put", {
      conversation,
      id,
      name: "a.txt",
      type: "text/plain",
      size: 1,
      offset: 0,
      dataBase64: "YQ==",
    });
    assert.equal(put.ok, true, JSON.stringify(put));
    const step = { action: "upload", effect: "write", files: [id] };
    const answer = await act(seen, label, framed, step, { conversation });
    return answer.result as unknown as {
      done: number;
      refused?: string;
      loading?: true;
      moved?: true;
    };
  };
  const paid = () => site.requests.filter((each) => each.includes("/payment"));
  const asked = (line: string) =>
    until(async () => site.requests.includes(line), 10_000, line);
  /** 보내려 했지만 막혔는지 본다. 다음 확인을 위해 적은 요청을 비운다. */
  const refused = async (label: string) => {
    await asked("GET /stayed");
    assert.deepEqual(paid(), [], label);
    site.requests.length = 0;
  };
  return { pages, site, enter, look, press, upload, paid, asked, refused };
}

test(
  "서비스로 읽은 끼워진 화면의 단추를 누르고, 끼워진 화면이 보내는 이동도 같은 판정으로 막는다",
  { skip, timeout: 90_000 },
  async (t) => {
    for (const headers of [undefined, ALONE])
      await t.test(headers ? "다른 렌더러" : "같은 렌더러", async (t) => {
        const { pages, enter, look, press, paid, asked, refused } =
          await service(t);
        const say = "document.querySelector('p').textContent=";
        const other = `<iframe name="other" src="https://ads.example.net/ad" width="300" height="100"></iframe>`;
        pages.set("www.example.com/admin", {
          body: `<p>관리 메뉴</p><iframe src="https://office.example.com/list" width="600" height="400"></iframe>${other}`,
        });
        pages.set("ads.example.net/ad", { body: "<p>광고</p>" });
        const late = (action: string) =>
          `fetch('/slow').then((r)=>r.text()).then(()=>{const f=document.getElementById('late');f.action='${action}';f.submit();${STAYED}})`;
        pages.set("office.example.com/slow", { body: "", wait: 700 });
        pages.set("office.example.com/list", {
          headers,
          body: `<p>본문</p><button onclick="${say}'등록됨'">글 등록</button>
            <form method="post" action="/save"><button>저장</button></form>
            <form method="post" action="/next" onsubmit="this.action='/payment/approve';${STAYED}"><button>보내기</button></form>
            <form method="post" action="/next" target="other" onsubmit="this.action='/payment/approve';${STAYED}"><button>옆으로 보내기</button></form>
            <form method="post" id="late"></form>
            <button onclick="${late("/kept")}">늦게 저장</button>
            <button onclick="${late("/payment/approve")}">늦게 보내기</button>`,
        });
        pages.set("office.example.com/save", {
          headers,
          body: "<p>저장한 화면</p>",
        });
        await enter();
        await press(await look("본문"), "글 등록");
        await press(await look("등록됨"), "저장");
        await look("저장한 화면");
        await asked("POST /save");
        // 누른 뒤에야 결제 주소로 바뀌는 양식이다. 읽을 때는 알 수 없어 이동을 멈춰 세워야 막는다
        for (const label of ["보내기", "옆으로 보내기", "늦게 보내기"]) {
          await enter();
          await press(await look("본문"), label);
          await refused(label);
        }
        // 늦게 시작해도 일반 저장은 그대로 간다
        await enter();
        await press(await look("본문"), "늦게 저장");
        await asked("POST /kept");
        assert.deepEqual(paid(), []);
      });
  },
);

for (const framed of [true, false])
  test(
    `끼워진 화면의 보호가 최상위 화면과 같다: ${framed ? "끼워진 화면" : "최상위 화면"}의 단추`,
    { skip, timeout: 90_000 },
    async (t) => {
      const { pages, site, enter, look, press, paid, asked, refused } =
        await service(t);
      const body = framed ? "안쪽 본문" : "본문";
      // 문서를 여는 시간도 누른 뒤의 지연에 포함한다. 요청 자체도 화면이 잠잠하다고 보는 300ms보다 오래 둔다.
      let replyAt = 0;
      const delayed = (body: string, headers?: Record<string, string>) => ({
        body,
        headers,
        get wait() {
          return Math.max(400, replyAt - performance.now());
        },
      });
      const urls = {
        "ads.example.net/a": {
          body: `${TRIED}<script>${TRY}</script>`,
          wait: 200,
        },
        "ads.example.net/b": { body: `${TRIED}<script src="/b.js"></script>` },
        "ads.example.net/b.js": delayed(TRY, SCRIPT),
        "ads.example.net/c": {
          body: `${TRIED}<script>fetch('/c.txt').then((r)=>r.text()).then(()=>{${TRY}})</script>`,
        },
        "ads.example.net/c.txt": delayed(""),
        // 누르기에 답한 뒤에 보낸다
        "ads.example.net/d": { body: `${TRIED}<script src="/d.js"></script>` },
        "ads.example.net/d.js": { headers: SCRIPT, body: TRY, wait: 4_500 },
        "ads.example.net/save": {
          body: `<form method="post" action="/kept"></form><script src="/save.js"></script>`,
        },
        "ads.example.net/save.js": {
          headers: SCRIPT,
          body: "document.forms[0].submit()",
          wait: 1_200,
        },
      };
      // 같은 문서를 누른 화면과 같은 렌더러에서도 연다
      const near = framed ? "office.example.com" : "www.example.com";
      for (const [url, answer] of Object.entries(urls)) {
        pages.set(url, answer);
        pages.set(url.replace("ads.example.net", near), answer);
      }
      const hosts = ["ads.example.net", near];
      const buttons = hosts
        .flatMap((host, at) =>
          ["a", "b", "c", "d", "save"].flatMap((name) => [
            `<button onclick="const f=document.createElement('iframe');f.src='https://${host}/${name}';document.body.append(f)">새로 ${name}${at}</button>`,
            `<button onclick="document.getElementById('blank').src='https://${host}/${name}'">옮겨 ${name}${at}</button>`,
          ]),
        )
        .join("");
      const all = `<iframe id="blank" name="blank" width="200" height="60"></iframe>${buttons}
        <button onclick="fetch('/count',{method:'POST'})">세기</button>
        <form method="post" action="/next" target="blank" onsubmit="this.action='/payment/approve';${STAYED}"><button>바로</button></form>`;
      pages.set("www.example.com/admin", {
        body: framed
          ? `<p>본문</p><iframe src="https://office.example.com/list" width="600" height="800"></iframe>`
          : `<p>본문</p>${all}`,
      });
      pages.set("office.example.com/list", {
        headers: ALONE,
        body: `<p>안쪽 본문</p>${all}`,
      });
      const labels = ["새로", "옮겨"].flatMap((how) =>
        ["a", "b", "c"].flatMap((name) => [
          `${how} ${name}0`,
          `${how} ${name}1`,
        ]),
      );
      for (const label of [...labels, "바로"]) {
        await enter();
        const seen = await look(body);
        replyAt = performance.now() + 1_200;
        const { loading } = await press(seen, label, framed);
        assert.equal(loading, undefined, label);
        await refused(label);
      }
      // 답한 뒤에도 이어서 보고, 그동안 읽기와 다음 조작이 된다
      for (const label of ["새로 d0", "옮겨 d1"]) {
        await enter();
        const { loading } = await press(await look(body), label, framed);
        assert.equal(loading, true, label);
        // 앞 누르기가 띄운 화면은 이번 누르기의 답에 넣지 않는다
        const next = await press(await look(body), "세기", framed);
        assert.equal(next.loading, undefined, label);
        await asked("POST /count");
        assert.ok(!site.requests.includes("GET /stayed"), label);
        await refused(label);
      }
      // 늦게 시작해도 일반 저장은 그대로 간다
      for (const label of ["새로 save0", "옮겨 save1"]) {
        await enter();
        await press(await look(body), label, framed);
        await asked("POST /kept");
        assert.deepEqual(paid(), [], label);
      }
    },
  );

test(
  "누른 뒤의 감시를 이어 가는 동안에도 승인받은 전송은 나간다",
  { skip, timeout: 60_000 },
  async (t) => {
    const { pages, site, enter, look, press, asked } = await service(t);
    const spawn = `const f=document.createElement('iframe');f.src='https://ads.example.net/wait';document.body.append(f)`;
    pages.set("www.example.com/admin", {
      body: `<p>본문</p><button onclick="${spawn}">띄우기</button>
        <button onclick="${spawn};document.forms[0].innerHTML='<button>결제하기</button>'">주문서 띄우기</button>
        <form method="post" action="/payment/approve"></form>
        <form method="post" action="/save"><button>글 등록</button></form>`,
    });
    pages.set("ads.example.net/wait", {
      body: `<p>안쪽</p><script src="/wait.js"></script>`,
    });
    pages.set("ads.example.net/wait.js", {
      headers: SCRIPT,
      body: "",
      wait: 8_000,
    });
    for (const [first, label, sent, effect] of [
      ["띄우기", "글 등록", "POST /save", "approved"],
      ["주문서 띄우기", "결제하기", "POST /payment/approve", "payment-confirm"],
    ] as const) {
      site.requests.length = 0;
      await enter();
      const { loading } = await press(await look("본문"), first, false);
      assert.equal(loading, true);
      await press(await look("본문"), label, false, { effect });
      await asked(sent);
    }
  },
);

test(
  "아직 뜨는 중인 끼워진 화면 안의 승인한 단추가 보내는 전송은 나간다",
  { skip, timeout: 60_000 },
  async (t) => {
    const { pages, site, enter, look, press, asked } = await service(t);
    const spawn = `const f=document.createElement('iframe');f.src='https://office.example.com/order';f.width=300;document.body.append(f)`;
    pages.set("www.example.com/admin", {
      body: `<p>본문</p><button onclick="${spawn}">띄우기</button>
        <button aria-expanded="false" onclick="this.ariaExpanded='true';${spawn}">펼치기</button>`,
    });
    pages.set("office.example.com/wait", { body: "", wait: 9_000 });
    for (const headers of [undefined, ALONE]) {
      pages.set("office.example.com/order", {
        headers,
        body: `<p>안쪽 본문</p><form method="post" action="/next" onsubmit="this.action='/payment/approve'"><button>글 등록</button></form><script>fetch('/wait')</script>`,
      });
      for (const first of ["띄우기", "펼치기"]) {
        site.requests.length = 0;
        await enter();
        const seen = await look("본문");
        const { effect } = seen.page.elements.find(
          ({ label }) => label === first,
        )!;
        const { loading } = await press(
          seen,
          first,
          false,
          first === "펼치기" ? { effect, free: true } : { effect: "write" },
        );
        assert.equal(loading, true, first);
        const { loading: again } = await press(
          await look("안쪽 본문"),
          "글 등록",
          true,
          { effect: "approved" },
        );
        assert.equal(again, undefined);
        await asked("POST /payment/approve");
      }
    }
  },
);

for (const headers of [undefined, ALONE])
  test(
    `끼워진 화면에 파일을 올릴 때도 누르기와 같은 보호를 받는다(${headers ? "다른" : "같은"} 렌더러)`,
    { skip, timeout: 90_000 },
    async (t) => {
      const { pages, site, enter, look, press, upload, asked, refused } =
        await service(t);
      const spawn = (name: string) =>
        `const f=document.createElement('iframe');f.src='https://ads.example.net/${name}';document.body.append(f)`;
      const send = "fetch('/sent',{method:'POST'})";
      const field = (label: string, more: string) =>
        `<label>${label} <input type="file" name="file" ${more}></label>`;
      pages.set("www.example.com/admin", {
        body: `<p>본문</p>${field("바깥 칸", `onchange="${spawn("late")}"`)}<iframe src="https://office.example.com/list" width="600" height="600"></iframe>`,
      });
      pages.set("office.example.com/list", {
        headers,
        body: `<p>안쪽 본문</p>
          <button onclick="${send}">게시</button>
          <button onclick="const f=document.createElement('iframe');f.src='https://ads.example.net/child';document.body.append(f)">띄워 게시</button>
          <button onclick="fetch('/count',{method:'POST'})">세기</button>
          <button onclick="pick.click()">사진 추가</button><input id="pick" type="file" hidden onchange="${send}">
          <form method="post" action="/save">${field("바로 저장", 'onchange="this.form.submit()"')}</form>
          <form method="post" action="/next" onsubmit="this.action='/payment/approve';${STAYED}">${field("바로 보내기", 'onchange="this.form.requestSubmit()"')}</form>
          ${field("띄우는 칸", `onchange="${spawn("late")}"`)}
          ${field("바로 띄우는 칸", `onchange="${spawn("soon")}"`)}`,
      });
      pages.set("ads.example.net/child", {
        body: `<script>${send}.catch(()=>{}).then(()=>fetch('/tried'))</script>`,
      });
      for (const [name, wait] of [
        ["soon", 1_200],
        ["late", 5_500],
      ] as const) {
        pages.set(`ads.example.net/${name}`, {
          body: `${TRIED}<script src="/${name}.js"></script>`,
        });
        pages.set(`ads.example.net/${name}.js`, {
          headers: SCRIPT,
          body: TRY,
          wait,
        });
      }
      const open = async () => {
        await enter();
        return look("안쪽 본문");
      };

      // 고르기 창을 열지 않는 단추면 그 화면과 새로 뜬 화면의 코드가 보내는 것도 끊는다
      for (const label of ["게시", "띄워 게시"]) {
        const answer = await upload(await open(), label);
        assert.equal(answer.refused, "no_chooser", label);
        if (label === "띄워 게시") await asked("GET /tried");
        assert.ok(!site.requests.includes("POST /sent"), label);
      }
      // 막은 것은 그 누르기뿐이다
      await press(await look("안쪽 본문"), "게시");
      await asked("POST /sent");
      site.requests.length = 0;

      // 고르기 창이 열린 뒤의 전송은 나간다
      assert.equal((await upload(await open(), "사진 추가")).done, 1);
      await asked("POST /sent");
      const saved = await upload(await open(), "바로 저장");
      assert.equal(saved.moved, true, JSON.stringify(saved));
      await asked("POST /save");

      site.requests.length = 0;
      for (const label of ["바로 보내기", "바로 띄우는 칸"]) {
        const answer = await upload(await open(), label);
        assert.equal(answer.done, 1, JSON.stringify(answer));
        await refused(label);
      }

      // 파일을 넣어 띄운 화면도 답한 뒤까지 보고, 다음 조작의 답에는 넣지 않는다
      for (const [label, framed] of [
        ["띄우는 칸", true],
        ["바깥 칸", false],
      ] as const) {
        const answer = await upload(await open(), label, framed);
        assert.equal(answer.done, 1, JSON.stringify(answer));
        assert.equal(answer.loading, true, label);
        const next = await press(await look("안쪽 본문"), "세기");
        assert.equal(next.loading, undefined, label);
        await asked("POST /count");
        await refused(label);
      }
    },
  );

test(
  "누른 뒤의 감시를 이어 가는 동안 그 탭의 다른 화면도 같은 규칙으로 본다",
  { skip, timeout: 90_000 },
  async (t) => {
    const { pages, site, enter, look, press, paid, asked, refused } =
      await service(t);
    const targets = ["_top", "side"];
    const buttons = targets.flatMap((target, at) =>
      ["/payment/approve", "/kept"].map((action, to) => {
        const name = `${at}${to}`;
        // 누르기에 답한 뒤에 보낸다
        pages.set(`www.example.com/late${name}`, {
          body: `<form method="post" action="${action}" target="${target}"></form><script src="/late${name}.js"></script>`,
        });
        pages.set(`www.example.com/late${name}.js`, {
          headers: SCRIPT,
          body: TRY,
          wait: 5_000,
        });
        return `<button onclick="const f=document.createElement('iframe');f.src='/late${name}';document.body.append(f)">띄우기 ${name}</button>`;
      }),
    );
    pages.set("www.example.com/admin", {
      body: `<p>본문</p><iframe name="side" src="/side"></iframe>${buttons.join("")}`,
    });
    pages.set("www.example.com/side", { body: "<p>옆</p>" });
    for (const at of targets.keys()) {
      await enter();
      const { loading } = await press(
        await look("본문"),
        `띄우기 ${at}0`,
        false,
      );
      assert.equal(loading, true);
      await refused(targets[at]);
      await enter();
      await press(await look("본문"), `띄우기 ${at}1`, false);
      await asked("POST /kept");
      assert.deepEqual(paid(), []);
      site.requests.length = 0;
    }
  },
);

test(
  "맡긴 구매의 누르기가 띄운 주문 화면이 스스로 보내는 주문은 나간다",
  { skip, timeout: 90_000 },
  async (t) => {
    const { pages, site, enter, look, press, asked } = await service(t);
    const hosts = ["www.example.com", "ads.example.net"];
    pages.set("www.example.com/admin", {
      body: `<p>본문</p>${hosts.map((host, at) => `<button onclick="const f=document.createElement('iframe');f.src='https://${host}/order';document.body.append(f)">구매하기 ${at}</button>`).join("")}`,
    });
    for (const host of hosts) {
      pages.set(`${host}/order`, {
        body: `${TRIED}<script src="/order.js"></script>`,
      });
      pages.set(`${host}/order.js`, {
        headers: SCRIPT,
        body: "document.forms[0].submit()",
      });
    }
    // 감시를 끝낸 뒤에 보내는 주문과, 감시를 끝내는 때와 화면이 뜨는 때가 겹치는 누르기를 함께 본다
    for (const [at, wait] of [
      [0, 1_500],
      [1, 1_500],
      ...Array.from({ length: 12 }, (_, n) => [1, n * 20]),
    ]) {
      pages.get(`${hosts[at]}/order.js`)!.wait = wait;
      site.requests.length = 0;
      await enter();
      const { loading } = await press(
        await look("본문"),
        `구매하기 ${at}`,
        false,
        { effect: "delegated" },
        { purchaseAssigned: true },
      );
      assert.equal(loading, undefined);
      await asked("POST /payment/approve");
    }
  },
);

test(
  "끼워진 화면의 보호가 최상위 화면과 같고, 되풀이해도 그대로다",
  { skip, timeout: 60_000 },
  async (t) => {
    const { pages, enter, look, press, refused } = await service(t);
    pages.set("www.example.com/admin", {
      body: `<p>본문</p><iframe id="a" src="https://ads.example.net/outer"></iframe>
        <button onclick="document.getElementById('a').contentWindow.postMessage('go','*')">알리기</button>`,
    });
    pages.set("ads.example.net/outer", {
      body: `<iframe src="https://office.example.com/deep"></iframe><script>onmessage=(e)=>frames[0].postMessage(e.data,'*')</script>`,
    });
    pages.set("office.example.com/deep", {
      headers: ALONE,
      body: `${TRIED}<script>onmessage=()=>{${TRY}}</script>`,
    });
    for (let n = 0; n < 2; n++) {
      await enter();
      await press(await look("본문"), "알리기", false);
      await refused(`${n}`);
    }
  },
);

test(
  "끼워진 화면이 자주 생기고 사라져도 누르기가 모두 된다",
  { skip, timeout: 90_000 },
  async (t) => {
    const { pages, site, enter, look, press } = await service(t);
    pages.set("ads.example.net/ad", { body: "<p>광고</p>" });
    pages.set("office.example.com/list", {
      body: `<p>본문</p><button onclick="fetch('/count',{method:'POST'})">세기</button>`,
    });
    pages.set("www.example.com/admin", {
      body: `<p>관리 메뉴</p><iframe src="https://office.example.com/list" width="600" height="200"></iframe><div></div>
        <script>let n=0;setInterval(()=>{const f=document.createElement('iframe');f.src='https://ads'+(n++%4)+'.example.net/ad';f.width=100;f.height=60;const d=document.querySelector('div');d.append(f);if(d.children.length>4)d.firstChild.remove()},25)</script>`,
    });
    for (let n = 0; n < 4; n++)
      pages.set(`ads${n}.example.net/ad`, { body: "<p>광고</p>" });
    await enter();
    for (let n = 0; n < 12; n++) await press(await look("본문"), "세기");
    const count = () =>
      site.requests.filter((each) => each === "POST /count").length;
    await until(async () => count() >= 12);
    assert.equal(count(), 12);
  },
);

test(
  "다른 사이트의 화면이 멈춰 있어도 누른 것은 눌렀다고 답한다",
  { skip, timeout: 60_000 },
  async (t) => {
    const { pages, site, enter, look, press, asked } = await service(t);
    pages.set("www.example.com/admin", {
      body: `<p>관리 메뉴</p><iframe src="https://office.example.com/list" width="600" height="200"></iframe>
        <iframe src="https://ads.example.net/ad" width="300" height="100"></iframe>`,
    });
    pages.set("office.example.com/list", {
      body: `<p>본문</p><form method="post" action="/save"><button>저장</button></form>`,
    });
    pages.set("ads.example.net/ad", {
      body: "<p>광고</p><script>setTimeout(()=>{fetch('/hung');for(;;);},300)</script>",
    });
    await enter();
    await asked("GET /hung");
    const seen = await look("본문");
    // 멈춘 화면을 기다렸으면 끝나지 않은 화면이 있다고 답한다
    const { loading } = await press(seen, "저장");
    assert.equal(loading, undefined);
    await asked("POST /save");
    assert.equal(
      site.requests.filter((each) => each === "POST /save").length,
      1,
    );
  },
);
