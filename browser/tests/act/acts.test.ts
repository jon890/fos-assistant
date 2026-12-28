// 묶음 조작이 받은 대상이 지금 화면에 그대로일 때만 단계를 하고, 멈춤과 사람 몫을 지키는지 대역 화면으로 확인한다.
// 실제 브라우저에서의 누르기와 글자 넣기는 이미지 검사(tests/image/acting-image.mjs)가 본다.

import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import { readFileSync } from "node:fs";
import test from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import {
  type ActDriver,
  type ActRequest,
  parseAct,
  playwrightDriver,
  readableAddress,
  runAct,
  untilExpired,
} from "../../service/act/acts.ts";
import { submittableAddress } from "../../service/page/page-address.ts";
import {
  elementSelector,
  pageExpression,
  selectorEngine,
} from "../../service/page/page-read.ts";
import type { OpenDialogs } from "../../service/act/dialogs.ts";
import { DeadlineExceeded } from "../../service/server/operations.ts";
import { FilledValues } from "../../service/act/filled-values.ts";
import { ApartFrames } from "../../service/act/apart-frames.ts";
import { KeptFrames } from "../../service/act/followed-frames.ts";
import type { ScreenCdp } from "../../service/stream/stream-cdp.ts";
import { ScreenService } from "../../service/server/screen-service.ts";
import { readScreen } from "../../service/page/screenshot.ts";
import { allowSite } from "../../service/server/sites.ts";
import {
  locate,
  parseTarget,
  screenRows,
  targetRow,
  unchanged,
} from "../../service/act/targets.ts";
import { BrowserWindows } from "../../service/server/windows.ts";
import { idleOpenings } from "../support/idle-openings.ts";
import { until } from "../support/live-browser.ts";

const fixture = JSON.parse(
  readFileSync(
    new URL("../fixtures/service/targets.json", import.meta.url),
    "utf8",
  ),
);
const publicUrl = (url: string) => {
  try {
    allowSite(url, { ownedSites: [] });
    return true;
  } catch {
    return false;
  }
};
const URL_NOW = "https://shop.example.org/form";
const DOCUMENT = "1765238400000.5";

type Element = Record<string, unknown>;
const target = (
  ref: string,
  kind: string,
  label: string,
  extra: object = {},
) => ({ ref, kind, label, human: false, state: "", ...extra });

/** 대역 화면이다. 한 일을 차례로 적고, 단계가 끝날 때마다 after 로 화면을 바꾼다. */
function fakeScreen(
  elements: Element[],
  options: {
    after?: (
      calls: string[],
      page: { elements: Element[]; url: string; document: string },
    ) => void;
  } = {},
) {
  const page = { elements, url: URL_NOW, document: DOCUMENT };
  const calls: string[] = [];
  const did = (call: string) => {
    calls.push(call);
    options.after?.(calls, page);
  };
  const driver: ActDriver = {
    read: async () => structuredClone(page),
    click: async (command) => {
      did(
        `click ${command.ref}${command.free ? " free" : ""}${command.allow_human ? " human" : ""}`,
      );
      return "ok";
    },
    focus: async (command) => {
      did(`focus ${command.ref}`);
      return "ok";
    },
    insert: async (text) => did(`insert ${text}`),
    command: async (command) => {
      did(`${command.op} ${command.ref} ${command.option ?? command.after}`);
      return { ok: true };
    },
    goto: async (url) => did(`goto ${url}`),
  };
  return { page, calls, driver };
}

function request(steps: object[]): ActRequest {
  const parsed = parseAct({ documentUrl: URL_NOW, document: DOCUMENT, steps });
  assert.ok(parsed, "조작 요청의 모양이 틀렸다");
  return parsed;
}

const run = (
  driver: ActDriver,
  act: ActRequest,
  taken = () => false,
  remaining = () => 60_000,
) => runAct(driver, act, { ownedSites: [] }, taken, remaining);

test("Control Plane 과 공유하는 견본에서 읽기 식의 원값이 같은 대상 줄이 된다", () => {
  for (const each of fixture.cases) {
    assert.deepEqual(
      screenRows(each.page, publicUrl).map(targetRow),
      each.rows,
      each.name,
    );
  }
});

test("주소와 이름에 넣은 값이 보이는 화면도 가려서 읽고 이어서 누르며, 그 사이 이름이 바뀌었으면 누르지 않는다", async () => {
  const filled = new FilledValues();
  filled.note("acts-pw-1");
  for (const [renamed, done] of [
    [false, 1],
    [true, 0],
  ] as const) {
    const screen = fakeScreen([
      { ref: "e1", kind: "button", label: "acts-pw-1 지우기" },
    ]);
    screen.page.url = "https://shop.example.org/form?pw=acts-pw-1";
    const read = filled.mask(structuredClone(screen.page));
    assert.ok(!JSON.stringify(read).includes("acts-pw-1"));
    const act = {
      ...request([
        {
          action: "click",
          target: target("e1", "button", String(read.elements[0].label)),
        },
      ]),
      documentUrl: read.url,
    };
    if (renamed) screen.page.elements[0].label = "다른 단추";
    const acted = run(screen.driver, filled.restore(act));
    if (renamed) await assert.rejects(acted, { code: "page_changed" });
    else assert.equal((await acted).done, done);
    assert.equal(screen.calls.length, done);
  }
});

test("누르기, 글자 넣기, 고르기, 링크 목적지로 가기를 차례로 하고 단계마다 직전에 본 주소와 문서, 대상 줄을 돌려준다", async () => {
  const screen = fakeScreen([
    { ref: "e1", kind: "input", label: "이름" },
    { ref: "e2", kind: "select", label: "지역" },
    { ref: "e3", kind: "button", label: "저장" },
    {
      ref: "e4",
      kind: "link",
      label: "주문서",
      href: "https://shop.example.org/checkout",
      free_click: true,
    },
  ]);
  const result = await run(
    screen.driver,
    request([
      {
        action: "type",
        target: target("e1", "input", "이름"),
        text: "probe-private-text",
      },
      {
        action: "select",
        target: target("e2", "select", "지역"),
        option: "서울",
      },
      { action: "click", target: target("e3", "button", "저장") },
      {
        action: "goto",
        target: target("e4", "link", "주문서"),
        href: "https://shop.example.org/checkout",
        free: true,
      },
    ]),
  );
  assert.deepEqual(screen.calls, [
    "focus e1",
    "insert probe-private-text",
    "select e2 서울",
    "click e3",
    "goto https://shop.example.org/checkout",
  ]);
  assert.equal(result.done, 4);
  assert.equal(result.stopped, undefined);
  assert.deepEqual(result.steps[2], {
    beforeUrl: URL_NOW,
    document: DOCUMENT,
    target: target("e3", "button", "저장"),
  });
  assert.ok(
    !JSON.stringify(result).includes("probe-private-text"),
    "넣은 글이 응답에 들어갔다",
  );
});

test("편집기의 줄바꿈은 조각 사이에 문단 나눔으로 넣고, 그 사이 글이 비면 cleared 로 멈춘다", async () => {
  const editor = [{ ref: "e1", kind: "editor", label: "본문" }];
  const step = [
    {
      action: "type",
      target: target("e1", "editor", "본문"),
      text: "첫 줄\n\n셋째 줄",
    },
  ];
  const screen = fakeScreen(editor);
  assert.equal((await run(screen.driver, request(step))).done, 1);
  assert.deepEqual(screen.calls, [
    "focus e1",
    "insert 첫 줄",
    "paragraph e1 첫 줄",
    "paragraph e1 첫 줄",
    "insert 셋째 줄",
  ]);

  const cleared = fakeScreen(editor);
  cleared.driver.command = async () => ({ ok: false, cleared: true });
  const result = await run(cleared.driver, request(step));
  assert.deepEqual(
    [result.done, result.stopped, result.steps.length],
    [0, "cleared", 1],
  );
  assert.deepEqual(cleared.calls, ["focus e1", "insert 첫 줄"]);
});

test("승인 뒤 대상이 바뀐 화면은 첫 단계 전이면 아무것도 하지 않고 page_changed 로 끝난다", async () => {
  const steps = [
    { action: "click", target: target("e1", "button", "다음") },
    { action: "click", target: target("e2", "button", "저장") },
  ];
  const changed: Element[][] = [
    [
      { ref: "e1", kind: "button", label: "다음" },
      { ref: "e2", kind: "button", label: "삭제" },
    ],
    [{ ref: "e1", kind: "button", label: "다음" }],
    [
      { ref: "e1", kind: "button", label: "광고" },
      { ref: "e2", kind: "button", label: "다음" },
      { ref: "e3", kind: "button", label: "저장" },
    ],
    [
      { ref: "e1", kind: "button", label: "다음" },
      {
        ref: "e2",
        kind: "button",
        label: "저장",
        human_only: true,
        reason: "payment",
      },
    ],
    [
      { ref: "e1", kind: "button", label: "다음" },
      { ref: "e2", kind: "button", label: "저장" },
      { ref: "e3", kind: "button", label: "저장" },
    ],
  ];
  for (const elements of changed) {
    const screen = fakeScreen(elements);
    await assert.rejects(run(screen.driver, request(steps)), {
      code: "page_changed",
    });
    assert.deepEqual(screen.calls, []);
  }
  const moved = fakeScreen([
    { ref: "e1", kind: "button", label: "다음" },
    { ref: "e2", kind: "button", label: "저장" },
  ]);
  moved.page.document = "다른 문서";
  await assert.rejects(run(moved.driver, request(steps)), {
    code: "page_changed",
  });
  const failed = fakeScreen([]);
  failed.page.url = "chrome-error://chromewebdata/";
  await assert.rejects(run(failed.driver, request(steps)), {
    code: "page_unreachable",
  });
});

const sizeButton = {
  kind: "button",
  label: "펼치기",
  effect: "blocked",
  click_key: "상품 선택",
};
const sizeClick = {
  action: "click",
  target: target("e1", sizeButton.kind, sizeButton.label, {
    clickMatch: { key: sizeButton.click_key, names: 1 },
  }),
  effect: "write",
};

test("화면이 그대로면 이름과 주변 글이 같은 단추가 여럿이어도 지정한 번호를 누른다", async () => {
  const screen = fakeScreen([
    { ...sizeButton, ref: "e1" },
    { ...sizeButton, ref: "e2" },
  ]);
  const steps = [
    {
      ...sizeClick,
      target: {
        ...sizeClick.target,
        ref: "e2",
        rows: [
          ["e1", "button", sizeButton.label, false],
          ["e2", "button", sizeButton.label, false],
        ],
        clickMatch: { key: sizeButton.click_key, names: 2 },
      },
    },
  ];
  assert.equal((await run(screen.driver, request(steps))).done, 1);
  assert.deepEqual(screen.calls, ["click e2"]);
});

test("화면 요소가 늘어 번호가 밀려도 이름과 주변 글이 같은 단추를 누른다", async () => {
  const screen = fakeScreen([
    { kind: "link", ref: "e1", label: "새 소식" },
    { ...sizeButton, ref: "e2" },
  ]);
  assert.equal((await run(screen.driver, request([sizeClick]))).done, 1);
  assert.deepEqual(screen.calls, ["click e2"]);
});

test("단추의 번호와 이름이 그대로면 주변 글이 바뀌어도 원래 번호로 누른다", async () => {
  const screen = fakeScreen([
    { ...sizeButton, ref: "e1", click_key: "수량 2" },
  ]);
  const click = screen.driver.click;
  screen.driver.click = (command, timeout) => {
    assert.equal(command.requireClickKey, false);
    return click(command, timeout);
  };

  assert.equal((await run(screen.driver, request([sizeClick]))).done, 1);
  assert.deepEqual(screen.calls, ["click e1"]);
});

test("일반 클릭의 대상이 사라지면 아무것도 누르지 않는다", async () => {
  const screen = fakeScreen([
    { ...sizeButton, ref: "e2", click_key: "배송 안내" },
  ]);
  await assert.rejects(run(screen.driver, request([sizeClick])), {
    code: "page_changed",
  });
  assert.deepEqual(screen.calls, []);
});

test("일반 클릭의 대상과 같은 이름의 단추가 늘어나면 아무것도 누르지 않는다", async () => {
  const screen = fakeScreen([
    { ...sizeButton, ref: "e1" },
    { ...sizeButton, ref: "e2", click_key: "배송 안내" },
  ]);
  await assert.rejects(run(screen.driver, request([sizeClick])), {
    code: "page_changed",
  });
  assert.deepEqual(screen.calls, []);
});

test("결제 화면과 승인한 클릭 요청에는 대상 다시 찾기를 적용하지 않는다", async () => {
  const screen = fakeScreen([{ ...sizeButton, ref: "e2" }]);
  Object.assign(screen.page, { payment_screen: true });
  await assert.rejects(run(screen.driver, request([sizeClick])), {
    code: "page_changed",
  });
  assert.deepEqual(screen.calls, []);
  assert.equal(
    parseAct({
      documentUrl: URL_NOW,
      document: DOCUMENT,
      steps: [{ ...sizeClick, effect: "approved" }],
    }),
    null,
  );
});

test("켜짐 상태가 승인 때와 다르거나 이름이 같은 요소의 줄이 달라졌으면 하지 않는다", async () => {
  const toggle = [
    { ref: "e1", kind: "input", label: "동의", toggle: true, checked: true },
  ];
  await assert.rejects(
    run(
      fakeScreen(toggle).driver,
      request([
        {
          action: "click",
          target: target("e1", "input", "동의", { state: false }),
        },
      ]),
    ),
    { code: "page_changed" },
  );
  assert.equal(
    (
      await run(
        fakeScreen(toggle).driver,
        request([
          {
            action: "click",
            target: target("e1", "input", "동의", { state: true }),
          },
        ]),
      )
    ).done,
    1,
  );

  const twins = [
    { ref: "e1", kind: "button", label: "담기" },
    { ref: "e2", kind: "button", label: "담기" },
  ];
  const rows = [
    ["e1", "button", "담기", false],
    ["e2", "button", "담기", false],
  ];
  assert.equal(
    (
      await run(
        fakeScreen(twins).driver,
        request([
          { action: "click", target: target("e2", "button", "담기", { rows }) },
        ]),
      )
    ).done,
    1,
  );
  const shifted = [
    { ref: "e1", kind: "button", label: "광고" },
    ...twins.map((row, index) => ({ ...row, ref: "e" + (index + 2) })),
  ];
  await assert.rejects(
    run(
      fakeScreen(shifted).driver,
      request([
        { action: "click", target: target("e2", "button", "담기", { rows }) },
      ]),
    ),
    { code: "page_changed" },
  );
  await assert.rejects(
    run(
      fakeScreen(twins).driver,
      request([{ action: "click", target: target("e2", "button", "담기") }]),
    ),
    { code: "page_changed" },
  );
});

test("중간에 화면이 바뀌면 남은 단계를 하지 않고, 번호만 밀린 대상은 이름으로 다시 찾는다", async () => {
  const elements = [
    { ref: "e1", kind: "button", label: "펼치기" },
    { ref: "e2", kind: "button", label: "저장" },
  ];
  const steps = [
    { action: "click", target: target("e1", "button", "펼치기") },
    { action: "click", target: target("e2", "button", "저장") },
  ];

  const shifted = fakeScreen(elements, {
    after: (calls, page) => {
      if (calls.length === 1)
        page.elements = [
          elements[0],
          { ref: "e2", kind: "input", label: "새 칸" },
          { ...elements[1], ref: "e3" },
        ];
    },
  });
  const found = await run(shifted.driver, request(steps));
  assert.deepEqual(shifted.calls, ["click e1", "click e3"]);
  assert.deepEqual([found.done, found.steps[1].target.ref], [2, "e3"]);

  const gone = fakeScreen(elements, {
    after: (_calls, page) => {
      page.elements = [elements[0]];
    },
  });
  const stopped = await run(gone.driver, request(steps));
  assert.deepEqual(gone.calls, ["click e1"]);
  assert.deepEqual(
    [stopped.done, stopped.stopped, stopped.steps.length],
    [1, "changed", 1],
  );

  const navigated = fakeScreen(elements, {
    after: (_calls, page) => {
      page.document = "다음 문서";
    },
  });
  assert.deepEqual(
    (await run(navigated.driver, request(steps))).stopped,
    "changed",
  );
  assert.deepEqual(navigated.calls, ["click e1"]);
});

test("앞 단계가 문서는 두고 주소만 바꿨으면 남은 단계를 이어서 하고, 바뀐 주소가 맡는 사이트면 멈춘다", async () => {
  const elements = [
    { ref: "e1", kind: "button", label: "글쓰기" },
    { ref: "e2", kind: "input", label: "제목" },
  ];
  const steps = [
    { action: "click", target: target("e1", "button", "글쓰기") },
    { action: "type", target: target("e2", "input", "제목"), text: "제목 글" },
  ];
  // 누르면 pushState 로 주소만 /form 에서 /form/write 로 바뀌는 사이트다
  const moved = fakeScreen(structuredClone(elements), {
    after: (calls, page) => {
      if (calls.length === 1) page.url = URL_NOW + "/write";
    },
  });
  const result = await run(moved.driver, request(steps));
  assert.equal(result.done, 2);
  assert.equal(result.stopped, undefined);
  assert.deepEqual(
    result.steps.map((step) => step.beforeUrl),
    [URL_NOW, URL_NOW + "/write"],
  );

  // 바뀐 주소가 플러그인이 맡는 사이트면 남은 단계를 하지 않는다
  const owned = fakeScreen(structuredClone(elements), {
    after: (calls, page) => {
      if (calls.length === 1) page.url = "https://owned.example.net/write";
    },
  });
  const stopped = await runAct(
    owned.driver,
    request(steps),
    { ownedSites: [{ host: "owned.example.net", connectorId: "probe" }] },
    () => false,
    () => 60_000,
  );
  assert.deepEqual(
    [stopped.done, stopped.stopped, owned.calls],
    [1, "changed", ["click e1"]],
  );
});

test("예전 허락 표시를 붙여도 결제 단추와 비밀 칸은 조작하지 않는다", async () => {
  const elements = [
    {
      ref: "e1",
      kind: "button",
      label: "결제하기",
      human_only: true,
      reason: "payment",
    },
    {
      ref: "e2",
      kind: "input",
      label: "비밀번호",
      human_only: true,
      reason: "secret",
    },
    {
      ref: "e3",
      kind: "button",
      label: "글 삭제",
      human_only: true,
      reason: "delete",
    },
  ];
  const human = { human: true };
  const attempts = [
    { action: "click", target: target("e1", "button", "결제하기", human) },
    {
      action: "type",
      target: target("e2", "input", "비밀번호", human),
      text: "probe-secret",
    },
    {
      action: "type",
      target: target("e2", "input", "비밀번호", human),
      text: "probe-secret",
      allowHuman: true,
    },
    {
      action: "click",
      target: target("e3", "button", "글 삭제", human),
      allowHuman: true,
    },
  ];
  for (const step of attempts) {
    const screen = fakeScreen(elements);
    const result = await run(screen.driver, request([step]));
    assert.deepEqual(
      [result.done, result.stopped, screen.calls],
      [0, "changed", []],
    );
  }
  const allowed = fakeScreen(elements);
  assert.equal(
    (
      await run(
        allowed.driver,
        request([
          {
            action: "click",
            target: target("e1", "button", "결제하기", human),
            allowHuman: true,
          },
        ]),
      )
    ).done,
    0,
  );
  assert.deepEqual(allowed.calls, []);
});

test("승인 없는 누르기는 free_click 이 그대로일 때만 하고, 링크는 지금 목적지가 받은 주소와 같을 때만 간다", async () => {
  const elements = [
    { ref: "e1", kind: "button", label: "더 보기", free_click: true },
    { ref: "e2", kind: "button", label: "보내기" },
    {
      ref: "e3",
      kind: "link",
      label: "소식",
      href: "https://shop.example.org/news",
      free_click: true,
    },
  ];
  const free = fakeScreen(elements);
  assert.equal(
    (
      await run(
        free.driver,
        request([
          {
            action: "click",
            target: target("e1", "button", "더 보기"),
            free: true,
          },
        ]),
      )
    ).done,
    1,
  );
  assert.deepEqual(free.calls, ["click e1 free"]);
  const write = fakeScreen(elements);
  assert.equal(
    (
      await run(
        write.driver,
        request([
          {
            action: "click",
            target: target("e2", "button", "보내기"),
            free: true,
          },
        ]),
      )
    ).stopped,
    "changed",
  );
  const swapped = fakeScreen(elements);
  const result = await run(
    swapped.driver,
    request([
      {
        action: "goto",
        target: target("e3", "link", "소식"),
        href: "https://shop.example.org/other",
        free: true,
      },
    ]),
  );
  assert.deepEqual(
    [result.stopped, write.calls, swapped.calls],
    ["changed", [], []],
  );
  const owned = fakeScreen(elements);
  const step = request([
    {
      action: "goto",
      target: target("e3", "link", "소식"),
      href: "https://shop.example.org/news",
      free: true,
    },
  ]);
  assert.equal(
    await runAct(
      owned.driver,
      step,
      { ownedSites: [{ host: "example.org", connectorId: "probe" }] },
      () => false,
      () => 60_000,
    ).catch((error) => error.code),
    "owned_site",
  );
  assert.deepEqual(owned.calls, []);
});

test("멈춤을 받으면 남은 단계를 하지 않고, 동작이 실패하거나 마감이 모자라면 failed 로 멈춘다", async () => {
  const elements = [
    { ref: "e1", kind: "button", label: "하나" },
    { ref: "e2", kind: "button", label: "둘" },
  ];
  const steps = [
    { action: "click", target: target("e1", "button", "하나") },
    { action: "click", target: target("e2", "button", "둘") },
  ];
  const taken = fakeScreen(elements);
  const stopped = await run(
    taken.driver,
    request(steps),
    () => taken.calls.length > 0,
  );
  assert.deepEqual(
    [stopped.done, stopped.stopped, taken.calls],
    [1, "taken", ["click e1"]],
  );

  const covered = fakeScreen(elements);
  covered.driver.click = async () => "failed";
  const failed = await run(covered.driver, request(steps));
  assert.deepEqual(
    [failed.done, failed.stopped, failed.steps.length],
    [0, "failed", 1],
  );

  const thrown = fakeScreen(elements);
  thrown.driver.click = async () => {
    throw new Error("probe-private-screen");
  };
  assert.deepEqual(
    (await run(thrown.driver, request(steps))).stopped,
    "failed",
  );

  const late = fakeScreen(elements);
  const short = await run(
    late.driver,
    request(steps),
    () => false,
    () => 100,
  );
  assert.deepEqual(
    [short.done, short.stopped, short.steps.length, late.calls],
    [0, "failed", 0, []],
  );
});

test("초점 옮기기가 마감 뒤에 끝나면 글자를 넣지 않고 남은 단계도 하지 않는다", async () => {
  const screen = fakeScreen([
    { ref: "e1", kind: "input", label: "이름" },
    { ref: "e2", kind: "button", label: "저장" },
  ]);
  let expired = false;
  const late = Promise.withResolvers<void>();
  // 초점 옮기기가 늦게 끝나는 화면이다. 그 사이 마감이 지난다
  const slow: ActDriver = {
    ...screen.driver,
    focus: async (command) => {
      await late.promise;
      return screen.driver.focus(command, 0);
    },
  };
  const running = run(
    untilExpired(slow, () => expired),
    request([
      {
        action: "type",
        target: target("e1", "input", "이름"),
        text: "probe-private-text",
      },
      { action: "click", target: target("e2", "button", "저장") },
    ]),
  );
  await new Promise((resolve) => setImmediate(resolve));
  expired = true;
  late.resolve();
  const result = await running;
  assert.deepEqual(
    [result.done, result.stopped, screen.calls],
    [0, "failed", ["focus e1"]],
  );
});

test("조작 요청은 정한 모양만 받는다", () => {
  const good = { action: "click", target: target("e1", "button", "저장") };
  const body = (steps: unknown) => ({
    documentUrl: URL_NOW,
    document: DOCUMENT,
    steps,
  });
  assert.ok(parseAct(body([good])));
  for (const steps of [
    [],
    "e1",
    [{ ...good, action: "press" }],
    [{ ...good, target: { ...good.target, ref: "1" } }],
    [{ ...good, target: { ...good.target, state: "on" } }],
    [{ ...good, action: "type" }],
    [{ ...good, action: "select" }],
    [{ ...good, action: "goto" }],
    [{ ...good, free: "yes" }],
    [{ ...good, target: { ...good.target, rows: [["e1", "button", "저장"]] } }],
  ]) {
    assert.equal(parseAct(body(steps)), null, JSON.stringify(steps));
  }
  assert.equal(parseAct({ document: DOCUMENT, steps: [good] }), null);
  assert.equal(parseTarget({ ...good.target, human: "false" }), null);
  const rows = screenRows(
    { elements: [{ ref: "e1", kind: "button", label: "저장" }] },
    publicUrl,
  );
  assert.equal(unchanged(rows, good.target)?.ref, "e1");
  assert.equal(locate(rows, { ...good.target, ref: "e9" })?.ref, "e1");
});

test("선택자는 요소 명령을 선택자 문법의 글자 없이 담고, 엔진 소스는 읽기 식과 같은 함수로 요소를 센다", () => {
  const selector = elementSelector("fos1", {
    ref: "e1",
    kind: "button",
    label: "a >> b \"c\" 'd' 가",
    intent: "click",
  });
  assert.match(selector, /^fos1=[A-Za-z0-9_-]+$/);
  assert.equal(
    JSON.parse(Buffer.from(selector.slice(5), "base64url").toString()).label,
    "a >> b \"c\" 'd' 가",
  );
  const source = selectorEngine();
  // Bun은 선택자 상수를 호출 자리에 넣기도 한다. 변수 이름 대신 화면 읽기 함수 전체를 대조한다.
  const expression = pageExpression();
  const args = expression.lastIndexOf(")(null,");
  assert.ok(args > 0);
  assert.ok(source.includes(expression.slice(1, args)));
  assert.ok(source.includes('op: "locate"'));
});

/** 화면 서비스의 창 대역이다. 지금 화면 하나와 그 화면의 대역 손을 준다. */
function fakeWindows(
  elements: Element[],
  calls: string[],
  hooks: {
    onClick?: () => void;
    hang?: () => boolean;
    /** 읽기가 답하기 전에 기다릴 것이다. */
    held?: () => Promise<void> | undefined;
    events?: EventEmitter;
    onBinding?: (name: string) => void;
  } = {},
) {
  // hang 이 참이면 답하지 않는 렌더러처럼 읽기가 끝나지 않는다
  const read = async () => {
    await hooks.held?.();
    return hooks.hang?.()
      ? new Promise<never>(() => {})
      : { result: { value: { elements, url: URL_NOW, document: DOCUMENT } } };
  };
  const events = hooks.events ?? new EventEmitter();
  const session = {
    send: async (
      method: string,
      params?: {
        name: string;
        requestId: string;
        patterns?: { urlPattern: string }[];
      },
    ) => {
      if (method === "Runtime.addBinding") hooks.onBinding?.(params!.name);
      if (method.startsWith("Fetch."))
        // 문서 요청을 멈춰 세우는 켜기와, 아무 주소도 멈추지 않는 끄기를 나눠 적는다
        calls.push(
          params?.requestId
            ? method + " " + params.requestId
            : params?.patterns?.[0].urlPattern === "*"
              ? "guard on"
              : "guard off",
        );
      return method === "Page.getFrameTree"
        ? { frameTree: { frame: { id: "frame" } } }
        : method === "Page.createIsolatedWorld"
          ? { executionContextId: 1 }
          : read();
    },
    on: events.on.bind(events),
    off: events.off.bind(events),
    detach: async () => {},
  };
  const page = {
    url: () => URL_NOW,
    // 끼워진 화면이 없는 화면이다
    frames: () => [page],
    on: () => {},
    off: () => {},
    locator: () => ({
      click: async () => {
        calls.push("click");
        hooks.onClick?.();
      },
      count: async () => 1,
    }),
  };
  return {
    order: { order: ["A"], ancestors: () => [] },
    crashed: new Set<string>(),
    connection: { isCrashed: async () => false, known: () => true },
    openings: idleOpenings,
    exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
    snapshot: async () => ({
      currentTabId: "A",
      tabs: [{ id: "A", url: URL_NOW }],
    }),
    closeOpened: async () => {
      calls.push("watch");
      return async () => {
        calls.push("unwatch");
        return 0;
      };
    },
    kept: () => new KeptFrames(),
    // 끼워진 화면이 없는 창의 연결이다
    apartFrames: async () =>
      new ApartFrames(
        { send: async () => ({}) } as unknown as ScreenCdp,
        () => {},
      ),
    watchOpened: async () => ({
      any: false,
      sync: async () => {},
      strays: async () => [],
      settle: async () => false,
      close: async () => {},
    }),
    session: async () => ({
      page,
      session,
      engine: "fos1",
      drop: async () => {
        calls.push("drop");
      },
    }),
  } as unknown as BrowserWindows;
}

const actBody = (extra: object = {}) => ({
  actId: "act-1",
  tabId: "A",
  documentUrl: URL_NOW,
  document: DOCUMENT,
  ownedSites: [],
  pluginTabs: [],
  excludedTabIds: [],
  busyRootTabIds: { relay: [], login: [] },
  steps: [
    { action: "click", target: target("e1", "button", "하나") },
    { action: "click", target: target("e2", "button", "둘") },
  ],
  ...extra,
});
const two = [
  { ref: "e1", kind: "button", label: "하나" },
  { ref: "e2", kind: "button", label: "둘" },
];
const signal = () => new AbortController().signal;

for (const [name, failing, taking, stopped, closed] of [
  ["누르지 않고 멈추며 그 창을 닫는다", false, false, "changed", ["닫기 AD"]],
  ["켜지 못했으면 오류로 끝내고 그 창을 닫는다", true, false, "", ["닫기 AD"]],
  ["그사이 사람이 넘겨받았으면 닫지 않는다", false, true, "taken", []],
] as const)
  test(`새 창 감시를 켜는 동안 창이 열리면 ${name}`, async () => {
    const calls: string[] = [];
    let born!: (id: string) => boolean;
    let any = false;
    const windows = Object.assign(fakeWindows(two, calls), {
      closeOpened: async (_id: string, keep: (id: string) => boolean) => {
        born = keep;
        return async () => 0;
      },
      watchOpened: async () => {
        assert.equal(born("AD"), true, "멈춘 채일 수 있는 창을 바로 닫았다");
        if (taking)
          await service.run(
            "screen.stop",
            { actId: "act-1" },
            "tool",
            signal(),
          );
        if (failing) throw new Error("cdp");
        return {
          get any() {
            return any;
          },
          sync: async () => {},
          strays: async (ids: string[]) => {
            any = true;
            return ids.splice(0);
          },
          settle: async () => false,
          close: async () => {},
        };
      },
      hide: () => () => {},
      closeChild: async (id: string) => void calls.push("닫기 " + id),
    });
    const service = new ScreenService(windows as unknown as BrowserWindows);
    const steps = actBody().steps.map((step) => ({ ...step, effect: "write" }));
    const acting = service.run(
      "screen.act",
      actBody({ steps }),
      "tool",
      signal(),
    );
    if (failing) await assert.rejects(acting);
    else {
      const { done, stopped: why } = await acting;
      assert.deepEqual([done, why], [0, stopped]);
    }
    assert.ok(!calls.includes("click"), "가려진 탭을 눌렀다");
    assert.deepEqual(
      calls.filter((call) => call.startsWith("닫기")),
      closed,
    );
  });

test("멈춤이 먼저 닿은 번호의 조작은 시작하지 않고, 마감 상한이 지나면 그 번호를 잊는다", async () => {
  const calls: string[] = [];
  let now = 0;
  const service = new ScreenService(fakeWindows(two, calls), () => now);
  assert.deepEqual(
    await service.run("screen.stop", { actId: "act-1" }, "tool", signal()),
    {},
  );
  assert.deepEqual(
    await service.run("screen.act", actBody(), "tool", signal()),
    { tabId: "A", done: 0, stopped: "taken", steps: [] },
  );
  assert.deepEqual(calls, []);
  const other = await service.run(
    "screen.act",
    actBody({ actId: "act-2" }),
    "tool",
    signal(),
  );
  assert.deepEqual(
    [other.done, other.stopped, calls],
    [2, undefined, ["click", "click"]],
  );
  now += 120_001;
  assert.equal(
    (await service.run("screen.act", actBody(), "tool", signal())).done,
    2,
  );
  await assert.rejects(
    service.run("screen.stop", { actId: "틀린 번호" }, "tool", signal()),
    { code: "internal" },
  );
});

test("도는 조작에 멈춤이 닿으면 하던 단계까지만 하고 taken 으로 답한다. 멈춤은 조작의 줄을 서지 않는다", async () => {
  const calls: string[] = [];
  const made: { service?: ScreenService } = {};
  const windows = fakeWindows(two, calls, {
    onClick: () =>
      void made.service!.run(
        "screen.stop",
        { actId: "act-1" },
        "tool",
        signal(),
      ),
  });
  const service = (made.service = new ScreenService(windows));
  const result = await service.run("screen.act", actBody(), "tool", signal());
  assert.deepEqual(
    [result.done, result.stopped, calls],
    [1, "taken", ["click"]],
  );
});

/** 탭이 늘 같은 이동의 응답을 기다린다고 알리는 시작 프로세스의 대역이다. */
const waitingTab: OpenDialogs = {
  current: () => undefined,
  moving: () => false,
  waiting: () => 7,
  sending: () => false,
  stopped: () => {},
  watch: () => () => {},
  dismiss: async () => false,
  agentAnswer: async () => "changed",
};

test("단계를 시작한 뒤 화면이 멈추면 이동을 기다린다고 알려 와도 하지 않았다고 답하지 않는다", async () => {
  const calls: string[] = [];
  let hang = false;
  const service = new ScreenService(
    fakeWindows(two, calls, {
      onClick: () => (hang = true),
      hang: () => hang,
    }),
    undefined,
    waitingTab,
  );
  await assert.rejects(
    service.run("screen.act", actBody(), "tool", AbortSignal.timeout(900), 900),
    DeadlineExceeded,
  );
  assert.equal(calls.filter((each) => each === "click").length, 1);
});

test("아무것도 하지 못했다고 답한 조작은 그 뒤에 화면이 풀려도 누르지 않는다", async () => {
  const calls: string[] = [];
  const held = Promise.withResolvers<void>();
  const service = new ScreenService(
    fakeWindows(two, calls, { held: () => held.promise }),
    undefined,
    waitingTab,
  );
  await assert.rejects(
    service.run("screen.act", actBody(), "tool", AbortSignal.timeout(900), 900),
    { code: "page_waiting" },
  );
  held.resolve();
  await pause(300);
  assert.ok(!calls.includes("click"));
});

test("렌더러가 답하지 않아 조작이 끝나지 않으면 마감에 세션을 떼고 끝내서 다음 요청이 돈다", async () => {
  const calls: string[] = [];
  let hang = true;
  const service = new ScreenService(
    fakeWindows(two, calls, { hang: () => hang }),
  );
  const deadline = new AbortController();
  const stuck = service.run("screen.act", actBody(), "tool", deadline.signal);
  await new Promise((resolve) => setImmediate(resolve));
  deadline.abort();
  await assert.rejects(stuck, DeadlineExceeded);
  assert.deepEqual(calls, ["drop"]);
  hang = false;
  assert.equal(
    (
      await service.run(
        "screen.act",
        actBody({ actId: "act-2" }),
        "tool",
        signal(),
      )
    ).done,
    2,
  );
});

test("조작은 Control Plane 이 읽은 창과 지금 화면이 다르거나 쓰는 중인 창이면 아무것도 하지 않는다", async () => {
  const calls: string[] = [];
  const service = new ScreenService(fakeWindows(two, calls));
  await assert.rejects(
    service.run("screen.act", actBody({ tabId: "B" }), "tool", signal()),
    { code: "page_changed" },
  );
  await assert.rejects(
    service.run(
      "screen.act",
      actBody({ excludedTabIds: ["A"] }),
      "tool",
      signal(),
    ),
    { code: "tab_in_use" },
  );
  await assert.rejects(
    service.run(
      "screen.act",
      actBody({ ownedSites: [{ host: "example.org", connectorId: "probe" }] }),
      "tool",
      signal(),
    ),
    { code: "owned_site" },
  );
  await assert.rejects(
    service.run("screen.act", actBody({ steps: [] }), "tool", signal()),
    { code: "internal" },
  );
  assert.deepEqual(calls, []);
});

const entryBody = (extra: object = {}) => ({
  actId: "entry-1",
  tabId: "A",
  documentUrl: URL_NOW,
  document: DOCUMENT,
  site: "example.org",
  target: target("e1", "button", "간편인증"),
  ownedSites: [],
  pluginTabs: [],
  excludedTabIds: [],
  busyRootTabIds: { relay: [], login: [] },
  ...extra,
});
const entryScreen = [{ ref: "e1", kind: "button", label: "간편인증" }];

test("여는 항목 누르기는 이동을 끊는 장치와 새 창 감시를 켠 뒤에 누르고, 끈 다음 누른 뒤의 주소를 함께 답한다", async () => {
  const calls: string[] = [];
  const service = new ScreenService(fakeWindows(entryScreen, calls));
  const result = await service.run(
    "screen.entry",
    entryBody(),
    "tool",
    signal(),
  );
  assert.deepEqual(result, {
    tabId: "A",
    clicked: true,
    cut: 0,
    closed: 0,
    beforeUrl: URL_NOW,
    document: DOCUMENT,
    target: target("e1", "button", "간편인증"),
    afterUrl: URL_NOW,
  });
  assert.deepEqual(calls, [
    "guard on",
    "watch",
    "click",
    "unwatch",
    "guard off",
  ]);
});

test("여는 항목 누르기는 읽은 창과 지금 화면이 다르거나 쓰는 중인 창이면 아무것도 하지 않고, 멈춤이 먼저 닿았으면 누르지 않는다", async () => {
  const calls: string[] = [];
  const service = new ScreenService(fakeWindows(entryScreen, calls));
  await assert.rejects(
    service.run("screen.entry", entryBody({ tabId: "B" }), "tool", signal()),
    { code: "page_changed" },
  );
  await assert.rejects(
    service.run(
      "screen.entry",
      entryBody({ excludedTabIds: ["A"] }),
      "tool",
      signal(),
    ),
    { code: "tab_in_use" },
  );
  await assert.rejects(
    service.run("screen.entry", entryBody({ document: "0" }), "tool", signal()),
    { code: "page_changed" },
  );
  for (const broken of [{ site: undefined }, { actId: undefined }])
    await assert.rejects(
      service.run("screen.entry", entryBody(broken), "tool", signal()),
      { code: "internal" },
    );
  await service.run("screen.stop", { actId: "entry-1" }, "tool", signal());
  const taken = await service.run(
    "screen.entry",
    entryBody(),
    "tool",
    signal(),
  );
  assert.deepEqual([taken.clicked, taken.stopped], [false, "taken"]);
  assert.deepEqual(calls, []);
});

test("여는 항목을 누른 뒤 지키는 사이 마감이 오면 장치와 새 창 감시를 끄고 끝낸다", async () => {
  const calls: string[] = [];
  const deadline = new AbortController();
  const service = new ScreenService(
    fakeWindows(entryScreen, calls, { onClick: () => deadline.abort() }),
  );
  await assert.rejects(
    service.run("screen.entry", entryBody(), "tool", deadline.signal),
    DeadlineExceeded,
  );
  assert.deepEqual(calls.toSorted(), [
    "click",
    "drop",
    "guard off",
    "guard on",
    "unwatch",
    "watch",
  ]);
});

test("읽은 뒤 폼 전송 방식이 바뀌거나 모델이 결제 단추를 검색이라고 적어도 누르지 않는다", async () => {
  for (const effect of ["blocked", "search:post", "link:other"]) {
    const screen = fakeScreen([
      { ref: "e1", kind: "button", label: "검색", effect },
    ]);
    const result = await run(
      screen.driver,
      request([
        {
          action: "click",
          target: target("e1", "button", "검색"),
          effect: "search:get",
        },
      ]),
    );
    assert.deepEqual(
      [result.done, result.stopped, screen.calls],
      [0, "changed", []],
    );
  }
});

test("HTTP와 결제 내역 주소를 열고 계정 정보가 든 웹 주소는 거절한다", () => {
  assert.equal(
    readableAddress("http://pay.example.com/checkout/history?pay=1"),
    true,
  );
  assert.equal(readableAddress("https://shop.example.org/주문서#결제"), true);
  assert.equal(readableAddress("https://user@example.org/checkout"), false);
  assert.equal(
    readableAddress("http://user:password@example.org/checkout"),
    false,
  );
  assert.equal(readableAddress("file:///checkout"), false);
});

test("일반 탭에서 여는 주문서 주소라도 양식 제출의 목적지로는 거절한다", () => {
  const shop = "https://shop.example.test/";
  for (const url of [
    shop + "order/submit",
    shop + "item?submit_order=true",
    shop + "item?%70ay=1",
    shop + "%2573ubmit",
    shop + "#/order/sheet",
    shop + "주문하기",
    shop + "결제하기",
    shop + "orderSheet",
    shop + "paymentForm",
    shop + "Checkout.html",
    shop + "onestepcheckout/",
    shop + "onepagecheckout",
    shop + "checkoutv2",
    shop + "paymentmethods",
    shop + "order_draw_sheet",
    shop + "order-draw-sheet",
    shop + "12345/checkouts/abc",
    shop + "payments/new",
    "https://checkout.example.com/",
    "https://pay.example.com/",
    "https://pay.example.com/pc/history?pay=1",
    "https://pay.example.com/pc/history/submit",
    "https://pay.checkout.example.com/pc/history",
  ]) {
    assert.equal(readableAddress(url), true, url);
    assert.equal(submittableAddress(url), false, url);
  }
});

test("주문 내역과 일반 주소는 양식 제출의 목적지로 허용한다", () => {
  const shop = "https://shop.example.test/";
  for (const url of [
    shop + "주문내역",
    shop + "?next=%2Forder",
    shop + "item?confirm=true",
    shop + "order",
    shop + "usb-c-charger",
    shop + "#/order",
    "https://border.example.com/",
    "https://pay.example.com/pc/history",
    "https://pay.example.com/pc/history?keyword=milk&page=1",
  ]) {
    assert.equal(submittableAddress(url), true, url);
  }
});

test("카드로 허락한 일반 입력도 다음 단계 전에 인증 화면이 되면 멈춘다", async () => {
  const { driver, calls } = fakeScreen(
    [
      { ref: "e1", kind: "input", label: "이름", effect: "blocked" },
      {
        ref: "e2",
        kind: "button",
        label: "저장",
        effect: "blocked",
      },
    ],
    {
      after: (_, page) => {
        page.elements[1].effect = "locked";
      },
    },
  );
  const steps = [
    {
      action: "type",
      target: target("e1", "input", "이름"),
      text: "김하나",
      effect: "approved",
    },
    {
      action: "click",
      target: target("e2", "button", "저장"),
      effect: "approved",
    },
  ];
  const result = await run(driver, request(steps));
  assert.equal(result.done, 1);
  assert.equal(result.stopped, "changed");
  assert.deepEqual(calls, ["focus e1", "insert 김하나"]);
});

test(
  "격리 Chromium에서 읽기 범위 밖 단추를 대조한다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fosoverflow";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({ offline: true });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<main></main><section><input readonly placeholder="사이즈"><button hidden>닫기</button><button aria-label="펼치기" onclick="this.dataset.open='yes'">▼</button></section>`,
        }),
      );
      const page = await context.newPage();
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const read = async () =>
        (await driver.read()) as {
          document: string;
          elements: {
            ref: string;
            kind: string;
            label: string;
            disabled?: boolean;
            click_key?: string;
          }[];
        };
      await t.test(
        "긴 목록에서 같은 이름의 단추가 범위 밖에도 있어도 같은 번호를 반복해서 누를 수 있다",
        async () => {
          await page.goto(URL_NOW);
          await page.locator("body").evaluate((node) => {
            node.innerHTML = Array.from(
              { length: 151 },
              (_, i) =>
                `<section>상품 ${i}<button onclick="this.dataset.count=Number(this.dataset.count||0)+1">찜하기</button></section>`,
            ).join("");
          });
          const first = await read();
          const key = first.elements[0].click_key;
          assert.ok(key);
          const click = async (screen: typeof first) => {
            const item = screen.elements[0];
            const act = parseAct({
              documentUrl: URL_NOW,
              document: screen.document,
              steps: [
                {
                  ...sizeClick,
                  target: target(item.ref, item.kind, item.label, {
                    rows: screen.elements.map((row) => [
                      row.ref,
                      row.kind,
                      row.label,
                      false,
                    ]),
                    ...(item.click_key
                      ? {
                          clickMatch: {
                            key: item.click_key,
                            names: screen.elements.length,
                          },
                        }
                      : {}),
                  }),
                },
              ],
            });
            assert.ok(act);
            assert.equal((await run(driver, act)).done, 1);
          };
          // 첫 읽기 때 보낸 표지가 있어도 원래 번호의 대조가 통하면 누른다.
          await click(first);
          for (let i = 0; i < 4; i++) {
            const observed = await read();
            const current = await read();
            assert.equal(observed.elements[0].click_key, undefined);
            assert.equal(current.elements[0].click_key, undefined);
            await click(current);
          }
          assert.equal(
            await page.locator("button").first().getAttribute("data-count"),
            "5",
          );
          assert.equal(await page.locator("button[data-count]").count(), 1);
        },
      );
      await t.test(
        "이름이 같은 색상과 사이즈 단추가 켜져 있고 번호가 밀려도 각각의 입력칸으로 찾는다",
        async () => {
          await page.goto(URL_NOW);
          await page.locator("section").evaluate((node) => {
            const color = node.cloneNode(true) as HTMLElement;
            color.querySelector("input")!.placeholder = "색상";
            node.before(color);
          });
          const before = await read();
          const buttons = before.elements.filter(
            (row) => row.kind === "button",
          );
          assert.equal(buttons.length, 2);
          assert.ok(buttons.every((row) => !row.disabled && row.click_key));
          assert.notEqual(buttons[0].click_key, buttons[1].click_key);
          await page.locator("main").evaluate((node) => {
            node.innerHTML = "<a href='/'>추천</a>".repeat(200);
          });
          for (const [index, item] of buttons.entries()) {
            const act = parseAct({
              documentUrl: URL_NOW,
              document: before.document,
              steps: [
                {
                  ...sizeClick,
                  target: target(item.ref, item.kind, item.label, {
                    clickMatch: { key: item.click_key, names: 2 },
                    rows: before.elements.map((row) => [
                      row.ref,
                      row.kind,
                      row.label,
                      false,
                    ]),
                  }),
                },
              ],
            });
            assert.ok(act);
            assert.equal((await run(driver, act)).done, 1);
            assert.equal(
              await page
                .locator("section button:visible")
                .nth(index)
                .getAttribute("data-open"),
              "yes",
            );
            assert.equal(
              await page.locator("button[data-open]").count(),
              index + 1,
            );
          }
        },
      );
      await t.test(
        "같은 이름의 후보가 늘어도 단추 상태는 유지하고 앞서 본 클릭만 거절한다",
        async () => {
          await page.goto(URL_NOW);
          const before = await read();
          const item = before.elements[1];
          await page
            .locator("section")
            .evaluate((node) =>
              node.insertAdjacentHTML("afterend", "<button>펼치기</button>"),
            );
          for (let i = 0; i < 2; i++) {
            const buttons = (await read()).elements.filter(
              (row) => row.kind === "button",
            );
            assert.equal(buttons.length, 2);
            assert.ok(buttons.every((row) => !row.disabled));
          }
          const act = parseAct({
            documentUrl: URL_NOW,
            document: before.document,
            steps: [
              {
                ...sizeClick,
                target: target(item.ref, item.kind, item.label, {
                  clickMatch: { key: item.click_key, names: 1 },
                }),
              },
            ],
          });
          assert.ok(act);
          await assert.rejects(run(driver, act), /page_changed/);
          assert.equal(await page.locator("button[data-open]").count(), 0);
        },
      );
      await t.test(
        "앞서 읽은 메뉴 단추가 한도보다 많아도 입력칸과 한 쌍인 펼침 단추부터 남긴다",
        async () => {
          await page.goto(URL_NOW);
          await page.locator("main").evaluate((node) => {
            node.innerHTML = Array.from(
              { length: 8 },
              (_, i) => `<button>메뉴 ${i}</button>`,
            ).join("");
          });
          const before = await read();
          const key = before.elements.find(
            (row) => row.label === "펼치기",
          )?.click_key;
          assert.ok(key);
          await page.locator("main").evaluate((node) => {
            node.insertAdjacentHTML(
              "afterbegin",
              "<a href='/'>추천</a>".repeat(200),
            );
          });
          const after = await read();
          assert.ok(after.elements.some((row) => row.label === "사이즈"));
          assert.ok(
            after.elements.some(
              (row) => row.label === "펼치기" && row.click_key === key,
            ),
          );
        },
      );
      await t.test(
        "읽기 전용 칸이 많아도 앞쪽 링크를 보존하고 대조할 수 없는 묶음을 제외한다",
        async () => {
          await page.goto(URL_NOW);
          await page.locator("body").evaluate((node) => {
            node.innerHTML =
              "<a href='/'>추천</a>".repeat(150) +
              Array.from(
                { length: 200 },
                (_, i) =>
                  `<section><input readonly placeholder="날짜 ${i}"><button>달력 ${i}</button></section>`,
              ).join("");
          });
          for (let i = 0; i < 3; i++) {
            const rows = (await read()).elements;
            assert.ok(rows.filter((row) => row.kind === "link").length >= 144);
            assert.ok(rows.some((row) => row.kind === "button"));
          }
          await page.locator("button").evaluateAll((buttons) =>
            buttons.forEach((button) => {
              button.textContent = "달력";
            }),
          );
          assert.ok(
            (await read()).elements.every((row) => row.kind === "link"),
          );
        },
      );
      await t.test(
        "읽기 뒤와 재방문 때 범위 밖의 펼침 단추를 찾고 동명 후보가 늘면 거절한다",
        async () => {
          await page.goto(URL_NOW);
          // 일반 입력칸은 첫 읽기 우선 대상이 아니므로 직전 화면의 이름을 기억해야 한다.
          await page
            .locator("input")
            .evaluate((el) => el.removeAttribute("readonly"));
          const session = await context.newCDPSession(page);
          const before = (await playwrightDriver(
            page,
            session,
            engine,
          ).read()) as {
            document: string;
            elements: { ref: string; click_key: string }[];
          };
          await session.detach();
          const item = before.elements[1];
          assert.ok(item.click_key);
          const act = parseAct({
            documentUrl: URL_NOW,
            document: before.document,
            steps: [
              {
                ...sizeClick,
                target: target(item.ref, "button", "펼치기", {
                  clickMatch: { key: item.click_key, names: 1 },
                }),
              },
            ],
          });
          assert.ok(act);
          await page.locator("main").evaluate((node) => {
            node.innerHTML =
              "<button>추천</button>".repeat(752) + "<button>구매하기</button>";
          });
          const now = screenRows(await driver.read(), publicUrl);
          assert.ok(
            now.some((row) => row.ref === "e753" && row.label === "구매하기"),
          );
          assert.equal(
            now.find((row) => row.ref === "e755")?.clickKey,
            item.click_key,
          );
          const button = page.locator("section button:visible");
          await page
            .locator("input")
            .evaluate((el) => el.setAttribute("placeholder", "색상"));
          await assert.rejects(run(driver, act), /page_changed/);
          await page
            .locator("input")
            .evaluate((el) => el.setAttribute("placeholder", "사이즈"));
          await page.locator("main").evaluate((node) => {
            node.innerHTML =
              "<button>추천</button>".repeat(148) +
              '<input type="password" placeholder="비밀번호"><button>구매하기</button>' +
              "<button>추천</button>".repeat(603);
          });
          const protectedRows = screenRows(await driver.read(), publicUrl);
          assert.ok(
            protectedRows.some((row) => row.ref === "e149" && row.human),
          );
          assert.ok(
            protectedRows.some(
              (row) => row.ref === "e150" && row.label === "구매하기",
            ),
          );
          assert.equal((await run(driver, act)).done, 1);
          assert.equal(await button.getAttribute("data-open"), "yes");
          await button.evaluate((el) => el.removeAttribute("data-open"));
          await page
            .locator("section")
            .evaluate((el) =>
              el.insertAdjacentHTML("afterend", "<button>펼치기</button>"),
            );
          await assert.rejects(run(driver, act), /page_changed/);
          assert.equal(await button.getAttribute("data-open"), null);

          // 재방문하면 첫 읽기 전에 추천 목록이 이미 다 떠 있다.
          await page.reload();
          await page.locator("main").evaluate((node) => {
            node.innerHTML =
              "<button>추천</button>".repeat(148) +
              '<input type="password" placeholder="비밀번호"><button>구매하기</button>' +
              "<button>추천</button>".repeat(603);
          });
          const revisit = (await driver.read()) as { document: string };
          const first = screenRows(revisit, publicUrl);
          assert.ok(first.some((row) => row.ref === "e149" && row.human));
          assert.ok(
            first.some((row) => row.ref === "e150" && row.label === "구매하기"),
          );
          assert.ok(
            first.some((row) => row.ref === "e754" && row.label === "사이즈"),
          );
          assert.equal(
            first.find((row) => row.ref === "e755")?.clickKey,
            item.click_key,
          );
          const again = { ...act, document: revisit.document };
          assert.equal((await run(driver, again)).done, 1);
          assert.equal(await button.getAttribute("data-open"), "yes");
          await button.evaluate((el) => el.removeAttribute("data-open"));
          await page.locator("main").evaluate((node) => {
            node.innerHTML = "<button>구매하기</button>".repeat(150);
          });
          await assert.rejects(run(driver, again), /page_changed/);
          assert.equal(await button.getAttribute("data-open"), null);
        },
      );
    } finally {
      await browser.close();
    }
  },
);

test(
  "격리 Chromium에서 같은 번호면 주변 글이 바뀌어도 누르고 번호가 밀리면 주변 글로 다시 찾는다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fosrebind";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({ offline: true });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<main><section>상품 선택 <button onclick=\"this.dataset.open='yes'\">펼치기</button></section><section>배송 안내 <button>펼치기</button></section></main>",
        }),
      );
      const page = await context.newPage();
      await page.goto(URL_NOW);
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const before = (await driver.read()) as {
        document: string;
        elements: {
          ref: string;
          kind: string;
          label: string;
          click_key: string;
        }[];
      };
      const item = before.elements[0];
      assert.ok(item.click_key);
      assert.notEqual(item.click_key, before.elements[1].click_key);
      const act = parseAct({
        documentUrl: URL_NOW,
        document: before.document,
        steps: [
          {
            action: "click",
            target: target(item.ref, item.kind, item.label, {
              clickMatch: { key: item.click_key, names: 2 },
              rows: before.elements.map(({ ref, kind, label }) => [
                ref,
                kind,
                label,
                false,
              ]),
            }),
            effect: "write",
          },
        ],
      });
      assert.ok(act);
      const section = page.locator("section").first();
      const button = section.getByRole("button");
      const click = driver.click;
      driver.click = async (command, timeout) => {
        await section.evaluate((node) => {
          node.firstChild!.textContent = "상품 선택 수량 2 ";
        });
        return click(command, timeout);
      };

      assert.equal((await run(driver, act)).done, 1);
      assert.equal(await button.getAttribute("data-open"), "yes");
      driver.click = click;
      await section.evaluate((node) => {
        node.firstChild!.textContent = "상품 선택 ";
        node.querySelector("button")!.removeAttribute("data-open");
      });
      await page
        .locator("main")
        .evaluate((node) =>
          node.insertAdjacentHTML("afterbegin", "<button>새 소식</button>"),
        );
      assert.equal((await run(driver, act)).done, 1);
      assert.equal(await button.getAttribute("data-open"), "yes");

      await t.test(
        "클릭 직전 같은 이름의 단추가 늘어나면 누르지 않는다",
        async () => {
          await button.evaluate((node) => node.removeAttribute("data-open"));
          driver.click = async (command, timeout) => {
            // 서비스가 읽은 화면을 대조하고 실제 클릭을 맡기는 시점에 바꾼다.
            await page.locator("main").evaluate((node) => {
              node.insertAdjacentHTML("beforeend", "<button>펼치기</button>");
            });
            return click(command, Math.min(timeout, 2_000));
          };

          const result = await run(driver, act);

          assert.equal(
            await page.getByRole("button", { name: "펼치기" }).count(),
            3,
          );
          assert.equal(await button.getAttribute("data-open"), null);
          assert.equal(result.done, 0);
          assert.equal(result.stopped, "changed");
        },
      );
    } finally {
      await browser.close();
    }
  },
);

test(
  "같은 이름과 주변 글의 구매 단추가 두 영역에 있고 무관한 시계 문구가 바뀌어도 읽은 영역의 단추만 누른다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fosrebindregions";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({ offline: true });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<main><button id="clock">할인 종료 10초</button>
          <section class="product"><div><div>상품 선택 <button onclick="this.dataset.open='yes'">구매하기</button></div></div></section>
          <section class="sticky"><div><div>상품 선택 <button onclick="this.dataset.open='yes'">구매하기</button></div></div></section></main>`,
        }),
      );
      const page = await context.newPage();
      await page.goto(URL_NOW);
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const before = (await driver.read()) as {
        document: string;
        elements: {
          ref: string;
          kind: string;
          label: string;
          click_key: string;
        }[];
      };
      const buttons = before.elements.filter((row) => row.label === "구매하기");
      assert.equal(buttons.length, 2);
      assert.ok(buttons[0].click_key);
      assert.notEqual(buttons[0].click_key, buttons[1].click_key);
      const chosen = buttons[0];
      const request = parseAct({
        documentUrl: URL_NOW,
        document: before.document,
        steps: [
          {
            action: "click",
            target: target(chosen.ref, chosen.kind, chosen.label, {
              clickMatch: { key: chosen.click_key, names: 2 },
              rows: before.elements.map(({ ref, kind, label }) => [
                ref,
                kind,
                label,
                false,
              ]),
            }),
            effect: "write",
          },
        ],
      });
      assert.ok(request);
      await page.locator("#clock").evaluate((node) => {
        node.textContent = "할인 종료 9초";
      });
      await page.locator(".product").evaluate((node) => {
        node.classList.add("active");
      });
      assert.equal((await run(driver, request)).done, 1);
      assert.equal(
        await page.locator(".product button").getAttribute("data-open"),
        "yes",
      );
      assert.equal(
        await page.locator(".sticky button").getAttribute("data-open"),
        null,
      );
    } finally {
      await browser.close();
    }
  },
);

test(
  "격리 Chromium에서 승인한 글 초안과 체크 칸, 브리핑 탭은 조작하고 인증 화면은 거절한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fosapproved";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<!doctype html><form><input aria-label="이름"></form><div contenteditable="true" aria-label="본문" style="height:40px"></div>
<select aria-label="지역"><option>서울</option><option>부산</option></select><input type="checkbox" aria-label="동의">
<button onclick="this.dataset.saved='yes'">저장</button><button role="tab" onclick="this.dataset.tab='yes'">주간</button>
<button aria-expanded="false" onclick="this.setAttribute('aria-expanded','true')">더 보기</button>`,
        }),
      );
      const page = await context.newPage();
      await page.goto(URL_NOW);
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const raw = (await driver.read()) as {
        document: string;
        elements: Element[];
      };
      const rows = screenRows(raw, publicUrl);
      const step = (idx: number, action: string, extra: object = {}) => ({
        action,
        target: targetRow(rows[idx]),
        effect: "approved",
        ...extra,
      });
      const perform = (steps: object[]) =>
        run(driver, { ...request(steps), document: raw.document });
      const batch = await perform([
        step(0, "type", { text: "홍길동" }),
        step(1, "type", { text: "초안" }),
        step(2, "select", { option: "부산" }),
        step(3, "click"),
        step(4, "click"),
      ]);
      assert.equal(batch.done, 5, JSON.stringify(batch));
      assert.equal(await page.getByLabel("이름").inputValue(), "홍길동");
      assert.equal(await page.getByLabel("본문").innerText(), "초안");
      assert.equal(await page.getByLabel("지역").inputValue(), "부산");
      assert.equal(await page.getByLabel("동의").isChecked(), true);
      assert.equal(
        await page.getByText("저장").getAttribute("data-saved"),
        "yes",
      );
      for (const idx of [5, 6]) {
        const result = await perform([
          step(idx, "click", {
            ...(idx === 5
              ? { effect: "write" }
              : { free: true, effect: raw.elements[idx].effect }),
          }),
        ]);
        assert.equal(result.done, 1, JSON.stringify(result));
      }
      assert.equal(
        await page.getByText("주간").getAttribute("data-tab"),
        "yes",
      );
      assert.equal(
        await page.getByText("더 보기").getAttribute("aria-expanded"),
        "true",
      );
      await page.evaluate(() =>
        document
          .querySelector("form")!
          .insertAdjacentHTML("beforeend", '<input type="password">'),
      );
      assert.equal(
        (await perform([step(0, "type", { text: "바뀜" })])).done,
        0,
      );
      assert.equal(await page.getByLabel("이름").inputValue(), "홍길동");
    } finally {
      await browser.close();
    }
  },
);

test(
  "격리 Chromium에서 메일과 주문 내역, 공동구매 상품, 로그인 상자 옆의 본문은 실제 결제 화면에 들어가기 전에 조작한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "foslocalguard";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body:
            route.request().url() === URL_NOW
              ? `<!doctype html><title>받은 편지함</title>
            <h1>받은 편지함</h1>
            <main><h2>[서비스] 인증번호 안내</h2>
            <button onclick="this.dataset.open='yes'">[쇼핑] 배송 시작 안내</button><p>비밀번호 변경 안내</p>
            <button role="tab" onclick="this.dataset.open='yes'">다음 쪽</button>
            <button aria-expanded="false" onclick="this.setAttribute('aria-expanded','true')">더 보기</button>
            <form action="/search"><input type="search" name="q" aria-label="검색어"><button>검색</button></form>
            <form><label>제목<input></label></form></main>`
              : `<!doctype html><title>[공동구매] 물티슈</title>
            <h1>[공동구매] 물티슈</h1><p>배송지: 서울</p><a href="/product">상품 상세</a>
            <form action="/search"><input type="search" name="q" aria-label="검색어"><button>검색</button></form>
            <h2>주문/결제</h2>
            <select aria-label="향"><option>기본</option><option>라벤더</option></select>
            <input type="number" aria-label="수량" value="1">
            <button role="tab" onclick="this.dataset.open='yes'">배송/교환/반품</button>
            <button aria-expanded="false" onclick="this.dataset.open='yes'">배송 정보 더보기</button>
            <button onclick="this.dataset.open='yes'">쿠폰 받기</button>`,
        }),
      );
      const page = await context.newPage();
      await page.goto(URL_NOW);
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const read = async () => {
        const raw = (await driver.read()) as {
          document: string;
          elements: Element[];
          url: string;
        };
        const rows = screenRows(raw, publicUrl);
        const step = (label: string, action: string, extra: object = {}) => {
          const idx = raw.elements.findIndex((row) => row.label === label);
          assert.notEqual(idx, -1, label);
          return {
            action,
            target: targetRow(rows[idx]),
            effect: raw.elements[idx].effect,
            ...extra,
          };
        };
        const perform = async (...steps: object[]) =>
          (
            await run(driver, {
              ...request(steps),
              document: raw.document,
              documentUrl: raw.url,
            })
          ).done;
        const row = (label: string) =>
          raw.elements.find((each) => each.label === label) as
            | (Element & { human_only?: boolean })
            | undefined;
        return { step, perform, row };
      };
      const { step, perform } = await read();
      assert.equal(
        await perform(
          step("다음 쪽", "click", { effect: "write" }),
          step("더 보기", "click", { free: true }),
        ),
        2,
      );
      assert.equal(
        await page.getByText("다음 쪽").getAttribute("data-open"),
        "yes",
      );
      assert.equal(
        await page.getByText("더 보기").getAttribute("aria-expanded"),
        "true",
      );
      assert.equal(
        await perform(
          step("제목", "type", { text: "초안", effect: "approved" }),
        ),
        1,
      );
      const mail = "[쇼핑] 배송 시작 안내";
      assert.equal(
        await perform(step(mail, "click", { effect: "approved" })),
        1,
      );
      assert.equal(await page.getByText(mail).getAttribute("data-open"), "yes");

      // 이름에 주문이 든 보기용 링크도 사람 몫이 아니라 비서가 그대로 연다(사용자 결정 2026-12-15)
      await page.setContent(
        `<a href="${new URL("/order/list", URL_NOW).href}">주문 내역 모아보기</a>`,
      );
      const orders = await read();
      assert.equal(orders.row("주문 내역 모아보기")?.human_only, undefined);
      assert.equal(
        await orders.perform(
          orders.step("주문 내역 모아보기", "goto", {
            free: true,
            href: new URL("/order/list", URL_NOW).href,
          }),
        ),
        1,
      );
      await page.waitForLoadState("domcontentloaded");
      assert.equal(new URL(page.url()).pathname, "/order/list");

      for (const title of [
        "주문 내역",
        "구매 후기",
        "결제 시스템 설계 회고",
        "커뮤니티",
      ]) {
        await page.setContent(`<!doctype html><title>${title}</title><h1>${title}</h1>
          <aside><form><input type="password"><button>로그인</button></form></aside>
          <main><details><summary>펼치기</summary>본문</details>
          <button aria-expanded="false" onclick="this.setAttribute('aria-expanded','true')">더 보기</button>
          <form><label>제목<input></label></form>
          <form action="/search"><input type="search" name="q" aria-label="검색어"><button>검색</button></form></main>
          <div><button>1</button><button onclick="this.dataset.open='yes'">2</button>
          <button role="tab" onclick="this.dataset.open='yes'">다음 쪽</button></div>`);
        const article = await read();
        assert.equal(
          await article.perform(
            article.step("2", "click", { effect: "write" }),
            article.step("다음 쪽", "click", { effect: "write" }),
            article.step("펼치기", "click", { free: true }),
            article.step("더 보기", "click", { free: true }),
            article.step("제목", "type", { effect: "approved", text: "초안" }),
          ),
          5,
          title,
        );
        assert.equal(
          await page.getByText("2", { exact: true }).getAttribute("data-open"),
          "yes",
        );
        assert.equal(
          await page.getByText("다음 쪽").getAttribute("data-open"),
          "yes",
        );
        assert.equal(
          await page
            .locator("details")
            .evaluate((el) => el.hasAttribute("open")),
          true,
        );
        assert.equal(
          await page.getByText("더 보기").getAttribute("aria-expanded"),
          "true",
        );
        assert.equal(await page.getByLabel("제목").inputValue(), "초안");
        assert.equal(
          await article.perform(
            article.step("로그인", "click", { effect: "approved" }),
          ),
          0,
        );
      }
      const auth = await read();
      assert.equal(
        await auth.perform(
          auth.step("검색어", "type", { text: "쿠폰" }),
          auth.step("검색", "click"),
        ),
        2,
      );
      await page.waitForLoadState("domcontentloaded");
      assert.equal(new URL(page.url()).searchParams.get("q"), "쿠폰");
      const product = await read();
      assert.equal(
        await product.perform(
          product.step("향", "select", { option: "라벤더" }),
          product.step("수량", "type", { text: "2" }),
          product.step("배송/교환/반품", "click", { effect: "write" }),
          product.step("배송 정보 더보기", "click", { free: true }),
          product.step("쿠폰 받기", "click", { effect: "approved" }),
        ),
        5,
      );
      assert.equal(await page.getByLabel("향").inputValue(), "라벤더");
      assert.equal(await page.getByLabel("수량").inputValue(), "2");
      for (const label of ["배송/교환/반품", "배송 정보 더보기", "쿠폰 받기"]) {
        assert.equal(
          await page.getByText(label).getAttribute("data-open"),
          "yes",
        );
      }
      assert.equal(
        await product.perform(
          product.step("검색어", "type", { text: "물티슈" }),
        ),
        1,
      );
      assert.equal(
        await product.perform(
          product.step("상품 상세", "goto", {
            free: true,
            href: new URL("/product", URL_NOW).href,
          }),
        ),
        1,
      );
      await page.waitForLoadState("domcontentloaded");
      assert.equal(new URL(page.url()).pathname, "/product");
      // 맡기지 않은 실행과 맡긴 실행에 같은 단추를 보여 준다. 인증 화면으로 바뀌면 예전 허락도 쓸 수 없다.
      for (const label of ["구매하기", "구매하기구매하기", "다음 단계"]) {
        await page.setContent(`<button onclick="document.querySelector('select').hidden=false">${label}</button>
          <select hidden><option>라벤더</option></select>`);
        // 이름에 구매가 들어도 사람 몫이 아니다. 돈이 나가는 단추인지는 모델이 판단한다(사용자 결정 2026-12-15)
        const options = await read();
        assert.equal(options.row(label)?.human_only, undefined);
        const open = options.step(label, "click", { effect: "delegated" });
        assert.equal(await options.perform(open), 1);
        assert.equal(await page.locator("select").isVisible(), true);
        await page.setContent(
          `<button>${label}</button><input autocomplete="one-time-code">`,
        );
        assert.equal(await options.perform(open), 0);
      }
      // 합성 판매처가 옵션 창을 예고했지만 곧바로 같은 주소에 주문서를 그린다.
      await page.setContent(`<button type="button" aria-haspopup="dialog" onclick="this.hidden=true;document.querySelector('section').hidden=false">구매하기</button>
        <section hidden><h2>결제 수단</h2><button onclick="this.dataset.submitted='yes'">결제하기</button></section>`);
      const dialog = await read();
      const buy = dialog.step("구매하기", "click", { effect: "delegated" });
      assert.equal(await dialog.perform(buy), 1);
      const sheet = (await driver.read()) as { payment_screen: boolean };
      assert.equal(sheet.payment_screen, true);
      const pay = (await read()).step("결제하기", "click");
      assert.equal(pay.target.human, true);
      assert.equal(pay.effect, "locked");
      assert.equal(
        await page.getByText("결제하기").getAttribute("data-submitted"),
        null,
      );
      // 실제 판매처로 나가지 않고 같은 모의 응답을 주문 내역과 일반 글 주소에서 연다.
      for (const destination of [
        "https://pay.naver.com/pc/history",
        "https://pay.naver.com/pc/history?keyword=milk&page=1",
        "https://mc.coupang.com/ssr/desktop/order/list",
        "https://11st.co.kr/my11st/order/OrderList.tmall",
        "https://wikipedia.org/wiki/Point_(geometry)",
        "https://example.org/how-to-buy-a-house",
        "https://example.org/src/address.ts",
      ]) {
        assert.equal(readableAddress(destination), true, destination);
        await page.setContent(`<a href="${destination}">내역</a>`);
        const link = await read();
        assert.equal(
          await link.perform(
            link.step("내역", "goto", { free: true, href: destination }),
          ),
          1,
          destination,
        );
        await page.waitForLoadState("domcontentloaded");
        assert.equal(page.url(), destination);
        await page.setContent(
          '<button role="tab" onclick="this.dataset.open=\'yes\'">다음 쪽</button>',
        );
        const history = await read();
        assert.equal(
          await history.perform(
            history.step("다음 쪽", "click", { effect: "write" }),
          ),
          1,
          destination,
        );
        assert.equal(
          await page.getByText("다음 쪽").getAttribute("data-open"),
          "yes",
        );
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "격리 Chromium의 주문서에서 결제 전용 명령만 거절과 확정을 한 번씩 누르고, 일반 조작과 키패드는 거절한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fospaymentguard";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<!doctype html><button>결제 확정</button>
          <div role="dialog"><button>혜택 포기하기</button><button>가입하기</button></div>
          <form><input type="password"><button type="button">인증 완료</button></form>
          <div>${Array.from({ length: 10 }, (_, n) => `<button>${n}</button>`).join("")}</div>
          <output></output><script>
            document.addEventListener("click", e => document.querySelector("output").textContent += e.target.textContent + "|");
          </script>`,
        }),
      );
      const page = await context.newPage();
      await page.goto("https://shop.example.org/checkout");
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const raw = (await driver.read()) as {
        url: string;
        document: string;
        elements: Element[];
      };
      const rows = screenRows(raw, publicUrl);
      const step = (label: string, effect?: string) => {
        const idx = raw.elements.findIndex((row) => row.label === label);
        assert.notEqual(idx, -1, label);
        return {
          action: "click",
          target: targetRow(rows[idx]),
          effect: effect ?? raw.elements[idx].effect,
        };
      };
      const perform = async (...steps: object[]) =>
        (
          await run(driver, {
            ...request(steps),
            document: raw.document,
            documentUrl: raw.url,
          })
        ).done;
      const confirm = step("결제 확정", "payment-confirm");
      const dismiss = step("혜택 포기하기", "payment-dismiss");
      assert.equal(await perform(step("결제 확정")), 0);
      assert.equal(
        await perform({ ...step("결제 확정"), allowHuman: true }),
        0,
      );
      assert.equal(await perform(step("혜택 포기하기")), 0);
      // 결제 화면 안에서는 이름과 상관없이 판단이 고른 단추를 확정으로 받는다. 어느 단추인지는 Control Plane 의 판단과 일회 권한이 정한다
      assert.equal(await perform(step("결제 확정", "payment-dismiss")), 0);
      assert.equal(await perform(step("7", "payment-confirm")), 0);
      assert.equal(await perform(step("7", "payment-dismiss")), 0);
      assert.equal(await perform(confirm, confirm), 0);
      assert.equal(await perform(dismiss), 1);
      assert.equal(await perform(confirm), 1);
      assert.equal(
        await page.locator("output").textContent(),
        "혜택 포기하기|결제 확정|",
      );
    } finally {
      await browser.close();
    }
  },
);

test(
  "격리 Chromium의 결제 화면에서 이름이 정확히 맞지 않는 결제 단추도 확정 명령으로 누르고, 결제 화면이 아니면 확정 명령을 거절한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fospaymentagree";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      const page = await context.newPage();
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<!doctype html><title>주문</title>",
        }),
      );
      await page.goto("https://shop.example.org/order/step2");
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const attempt = async (html: string) => {
        await page.setContent("<!doctype html>" + html);
        const raw = (await driver.read()) as {
          url: string;
          document: string;
          payment_screen: boolean;
          elements: Element[];
        };
        const rows = screenRows(raw, publicUrl);
        const idx = raw.elements.findIndex(
          (row) => row.label === "동의하고 결제하기",
        );
        assert.notEqual(idx, -1);
        const done = (
          await run(driver, {
            ...request([
              {
                action: "click",
                target: targetRow(rows[idx]),
                effect: "payment-confirm",
              },
            ]),
            document: raw.document,
            documentUrl: raw.url,
          })
        ).done;
        return { done, screen: raw.payment_screen };
      };
      const clicked = `<output></output><script>
        document.addEventListener("click", e => document.querySelector("output").textContent += e.target.textContent + "|");
      </script>`;
      // 결제 수단을 고르는 주문서다. 확정 단추 이름은 정확 일치 목록에 없다
      const sheet = await attempt(`<h2>결제 수단</h2>
        <label><input type="radio" name="pay" checked>카드</label>
        <button type="button">동의하고 결제하기</button>${clicked}`);
      assert.equal(sheet.screen, true);
      assert.equal(sheet.done, 1);
      assert.equal(
        await page.locator("output").textContent(),
        "동의하고 결제하기|",
      );
      // 결제 화면이 아닌 상품 화면에서는 같은 이름의 단추라도 확정 명령으로 누르지 않는다
      const product = await attempt(
        `<h1>상품</h1><button type="button">동의하고 결제하기</button>${clicked}`,
      );
      assert.equal(product.screen, false);
      assert.equal(product.done, 0);
      assert.equal(await page.locator("output").textContent(), "");
    } finally {
      await browser.close();
    }
  },
);

test(
  "격리 Chromium에서 비밀 칸과 그 양식, 양식 밖의 키패드를 승인 카드로 조작하지 못한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fossecretguard";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<!doctype html><title>장바구니</title>",
        }),
      );
      const page = await context.newPage();
      await page.goto("https://shop.example.org/cart/step2");
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const cases = [
        'type="password"',
        'autocomplete="one-time-code"',
        'autocomplete="cc-number"',
        'autocomplete="cc-name"',
        'aria-label="카드번호"',
        'aria-label="인증번호"',
      ].map((field) => {
        const keys =
          field === 'autocomplete="cc-name"'
            ? "<button></button><button></button>"
            : "<button>1</button><button>2</button>";
        return [
          field,
          `<div><form id="auth"><input ${field}><label>이름<input></label>
            <button>다음</button></form></div>
            <section><div>${keys}<button>확인</button></div></section>
            <button form="auth">제출</button>`,
        ];
      });
      cases.push([
        "양식 없는 로그인과 본문 끝 키패드",
        `
            <aside><label>비밀번호<input type="password"></label><button>로그인</button></aside>
            <main><p>관련 없는 게시물</p></main>
            <div style="position:fixed;bottom:0"><div><button>1</button><button>2</button></div><button>확인</button></div>`,
      ]);
      for (const [field, html] of cases) {
        await page.setContent("<!doctype html>" + html);
        const raw = (await driver.read()) as {
          url: string;
          document: string;
          elements: Element[];
        };
        const rows = screenRows(raw, publicUrl);
        assert.ok(rows.length > 0, field);
        for (const [idx, row] of rows.entries()) {
          assert.equal(
            raw.elements[idx].effect,
            "locked",
            field + " " + row.label,
          );
          const action =
            row.kind === "select"
              ? "select"
              : row.kind === "input"
                ? "type"
                : "click";
          const result = await run(driver, {
            ...request([
              {
                action,
                target: {
                  ...targetRow(row),
                  rows: rows.some(
                    (other) =>
                      other !== row &&
                      other.kind === row.kind &&
                      other.label === row.label,
                  )
                    ? rows.map(({ ref, kind, label, human }) => [
                        ref,
                        kind,
                        label,
                        human,
                      ])
                    : undefined,
                },
                effect: "approved",
                option: "할인",
                text: "8",
              },
            ]),
            documentUrl: raw.url,
            document: raw.document,
          });
          assert.equal(result.done, 0, field + " " + row.label);
        }
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "라디오와 체크 칸은 이름에 유효기간이 들거나 같은 양식에 비밀번호 칸이 있어도 고를 수 있고, 비밀번호 양식의 이름 칸과 제출 단추도 다룰 수 있다. 비밀 칸, 돈이나 본인 확인으로 이어지는 양식, 결제와 주문서 화면은 계속 잠근다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fosformtoggle";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<!doctype html><title>신청서</title>",
        }),
      );
      const page = await context.newPage();
      await page.goto("https://apply.example.org/form");
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        engine,
      );
      const choices = `<label><input type="radio" name="kind">선택 발급</label>
        <label><input type="radio" name="valid">유효기간 표시</label>
        <label><input type="checkbox" name="home">세대 구성 정보</label>`;
      for (const [field, secret] of [
        ["", false],
        ['<label>비밀번호<input type="password"></label>', true],
        ["<label>카드 유효기간<input></label>", true],
      ] as const) {
        await page.setContent(
          `<!doctype html><form>${choices}${field}<button>신청하기</button></form>`,
        );
        const raw = (await driver.read()) as {
          url: string;
          document: string;
          elements: Element[];
        };
        const rows = screenRows(raw, publicUrl);
        assert.equal(rows.length, field ? 5 : 4);
        for (const [idx, row] of rows.entries())
          assert.equal(
            raw.elements[idx].effect === "locked",
            secret &&
              !/발급|표시|정보/.test(row.label) &&
              !(row.label === "신청하기" && field.includes("password")),
            field + " " + row.label,
          );
        for (const row of rows.filter((each) =>
          /발급|표시|정보/.test(each.label),
        )) {
          const result = await run(driver, {
            ...request([
              { action: "click", target: targetRow(row), effect: "write" },
            ]),
            documentUrl: raw.url,
            document: raw.document,
          });
          assert.equal(result.done, 1, field + " " + row.label);
        }
        assert.equal(await page.locator(":checked").count(), 3);
        const submit = rows.find((each) => each.label === "신청하기")!;
        const sent = await run(driver, {
          ...request([
            { action: "click", target: targetRow(submit), effect: "write" },
          ]),
          documentUrl: raw.url,
          document: raw.document,
        });
        assert.equal(
          sent.done,
          field.includes("유효기간") ? 0 : 1,
          "카드 칸이 든 양식의 제출 단추만 사람이 누른다: " + field,
        );
      }
      // 고르는 칸처럼 꾸민 제출 단추는 고르기가 아니라 제출이다. 결제로 보내는 양식의 칸도 열지 않는다
      const password = '<label>비밀번호<input type="password"></label>';
      const effects = async (body: string, purchaseAssigned = false) => {
        await page.setContent("<!doctype html>" + body);
        const seen = (await page.evaluate(
          pageExpression({ op: "read", purchaseAssigned }),
        )) as { elements: Element[] };
        return seen.elements
          .filter((el) => el.label !== "비밀번호")
          .map((el) => el.effect === "locked");
      };
      const agree = '<label><input type="checkbox">안내 받기</label>';
      assert.deepEqual(
        await effects(
          `<form>${password}<button role="checkbox" aria-checked="false">바로 신청</button>${agree}</form>`,
        ),
        [true, false],
      );
      assert.deepEqual(
        await effects(
          `<form action="https://apply.example.org/checkout">${password}${agree}</form>`,
        ),
        [true],
      );
      // role 로 만든 칸에는 form 이 없다. 제출 단추 안에 있거나 결제로 보내는 양식 안에 있으면 조상을 보고 잠근다
      const role = '<div role="checkbox" aria-checked="false">안내 받기</div>';
      assert.deepEqual(
        await effects(
          `<form>${password}<button><span role="checkbox" aria-checked="false">동의하고 신청</span></button></form>`,
        ),
        [false, true],
      );
      assert.deepEqual(
        await effects(
          `<form action="https://apply.example.org/checkout">${password}${role}</form>`,
        ),
        [true],
      );
      assert.deepEqual(await effects(`<form>${password}${role}</form>`), [
        false,
      ]);
      // 비밀번호 칸과 한 양식인 단추는 제출 단추까지 연다. 돈이나 본인 확인으로 이어지는 양식과 키패드는 열지 않는다
      const buttons =
        '<button type="button">중복 확인</button><button>신청하기</button>';
      const group = '<div role="radio" aria-checked="false">문자</div>';
      const pay = 'action="https://apply.example.org/checkout"';
      for (const [name, body, expected] of [
        ["신청서", `<form>${password}${buttons}</form>`, [false, false]],
        [
          "form 없이 묶은 신청서",
          `<fieldset>${password}${buttons}</fieldset>`,
          [false, false],
        ],
        [
          "양식 밖에서 form 속성으로 묶은 제출 단추",
          `<form id="f">${password}</form><p>안내</p><button form="f">신청하기</button>`,
          [false],
        ],
        [
          "결제 주소로 보내는 양식",
          `<form ${pay}>${password}${agree}${role}${group}${buttons}</form>`,
          [true, true, true, true, true],
        ],
        [
          "제출 단추만 결제 주소로 보내는 양식",
          `<form>${password}<button form${pay}>신청하기</button></form>`,
          [true],
        ],
        [
          "보안 코드를 비밀번호 칸으로 만든 양식",
          `<form><label>CVC<input type="password"></label>${buttons}</form>`,
          [true, true, true],
        ],
        [
          "카드번호 칸이 함께 있는 양식",
          `<form>${password}<label>카드번호<input></label>${buttons}</form>`,
          [true, true, true],
        ],
        [
          "인증번호 화면",
          `<form><label>인증번호<input></label>${buttons}</form>`,
          [true, true, true],
        ],
        // 뜻이 분명하지 않은 비밀번호 칸이다. 이름을 늘어놓아 막지 않으므로 처음 보는 이름도 잠긴다
        ...[
          '<label>계좌 비밀번호<input type="password"></label>',
          '<label>간편 비밀번호<input type="password"></label>',
          '<label>승인 비밀번호<input type="password"></label>',
          '<label>Transfer password<input type="password"></label>',
          '<label>모임 비밀번호<input type="password"></label>',
          '<label>비밀번호<input type="password" placeholder="숫자 4자리"></label>',
          '<label>비밀번호<input type="password" name="accountPin"></label>',
          '<label>비밀번호<input type="password" name="transferPw"></label>',
          '<label>비밀번호<input type="password" name="user_card_pw"></label>',
          '<input type="password" name="user[password]">',
          '<input type="password">',
          '<input type="password" name="password" autocomplete="current-password">',
          '<p>핀 번호 입력</p><div><div><input type="password" name="pw"></div></div>',
          '<h2>계좌 비밀번호 입력</h2><div><div><input type="password"></div></div>',
          '<h2>이체 비밀번호 입력</h2><div><div><label>비밀번호<input type="password"></label></div></div>',
          '<table><tr><th>카드 비밀번호</th><td><input type="password" name="password"></td></tr></table>',
          '<label>비밀번호<input type="password"></label><label>승인 비밀번호<input type="password"></label>',
        ].map(
          (field) =>
            [
              field,
              `<form>${field}<label>이름<input></label>${buttons}</form>`,
              null,
            ] as const,
        ),
        ...["a href='#'", "div onclick='1'"].map(
          (key) =>
            [
              `${key} 로 만든 키패드`,
              `<form>${password}<p>${[1, 2, 3].map((n) => `<${key}>${n}</${key.split(" ")[0]}>`).join("")}</p>${buttons}</form>`,
              null,
            ] as const,
        ),
        ...[
          '<h1>글쓰기</h1><label>비밀번호<input type="password" name="password"></label>',
          '<table><tr><th>비밀번호 *</th><td><input type="password" name="pwd"></td></tr></table>',
          '<div>비밀번호</div><div><input type="password"></div>',
          `<h1>회원 가입</h1><label>새 비밀번호 (필수)<input type="password" autocomplete="new-password"></label>
            <label>비밀번호 확인<input type="password" name="password_confirm" placeholder="비밀번호를 다시 입력해 주세요"></label>`,
          '<label>Password<input type="password" placeholder="Enter your password"></label>',
          ...[
            "user[password]",
            "wr_password",
            "member_pw2",
            "signupPwdCheck",
          ].map(
            (key) =>
              `<label>비밀번호<input type="password" name="${key}"></label>`,
          ),
        ].map(
          (field) =>
            [
              field,
              `<form>${field}<label>이름<input></label>${buttons}</form>`,
              "open",
            ] as const,
        ),
        [
          "이름과 연락처, 남길 말이 있는 신청서",
          `<form>${password}<label>이름<input></label><label>통신사<select><option>가</option></select></label>
            <label>연락처<input type="tel"></label><label>남길 말<textarea></textarea></label>${buttons}</form>`,
          [false, false, false, false, false, false],
        ],
        [
          "결제 주소로 보내는 양식의 이름",
          `<form ${pay}>${password}<label>이름<input></label></form>`,
          [true],
        ],
        // 비밀번호 칸마다 이름 없는 보기 아이콘이 붙은 가입 양식이다. 아이콘이 한데 모이면 키패드일 수 있어 잠근다
        ...["button type='button'", "a href='#'"].flatMap((tag) => {
          const icon = `<${tag} style="display:inline-block;width:20px;height:20px"></${tag.split(" ")[0]}>`;
          const field = (label: string, icons: string) =>
            `<div><label>${label}<input type="password" autocomplete="new-password"></label>${icons}</div>`;
          return [
            [
              `칸마다 보기 아이콘이 있는 양식 ${tag}`,
              `<form>${field("비밀번호", icon)}${field("비밀번호 확인", icon)}<label>이름<input></label>${buttons}</form>`,
              "open",
            ],
            [
              `이름 없는 단추가 한 칸에 모인 양식 ${tag}`,
              `<form>${field("비밀번호", icon.repeat(3))}${buttons}</form>`,
              null,
            ],
            [
              `이름 없는 단추가 칸 밖에 하나씩 나뉜 양식 ${tag}`,
              `<form>${field("비밀번호", "")}<div>${`<span>${icon}</span>`.repeat(3)}</div>${buttons}</form>`,
              null,
            ],
          ] as const;
        }),
        ...["1", "", null].flatMap((alt) => {
          const keys = [1, 2, 3]
            .map(
              (n) =>
                `<input type="image" style="width:20px;height:20px"${alt === null ? "" : ` alt="${alt && n}"`}>`,
            )
            .join("");
          return [
            [
              `양식 안의 그림 입력 키패드 alt=${alt}`,
              `<form>${password}<div>${keys}</div>${buttons}</form>`,
              null,
            ],
            [
              `양식 옆의 그림 입력 키패드 alt=${alt}`,
              `<form>${password}</form><div>${keys}</div>`,
              null,
            ],
            [
              `따로 뜬 그림 입력 키패드 alt=${alt}`,
              `<form>${password}</form><p>안내</p><div style="position:fixed;top:200px">${keys}</div>`,
              null,
            ],
          ] as const;
        }),
        [
          "그림 제출 단추 하나만 있는 신청서",
          `<form>${password}<label>이름<input></label><input type="image" alt="신청하기" style="width:20px;height:20px"></form>`,
          [false, false],
        ],
        // 키가 아홉 개를 넘게 모이면 이름과 만든 방법을 보지 않고 양식째 잠근다
        ...(
          [
            ["숫자 1", (d: number) => `숫자 ${d}`],
            ["1번", (d: number) => `${d}번`],
            ["1 버튼", (d: number) => `${d} 버튼`],
            ["키패드 1", (d: number) => `키패드 ${d}`],
            ["일", (d: number) => "영일이삼사오육칠팔구"[d]],
            ["one", (d: number) => `key ${"abcdefghij"[d]}`],
            ["1", (d: number) => `${d}`],
          ] as const
        ).flatMap(([name, nameOf]) =>
          (
            [
              ["button type=button", "글자"],
              ["button type=button", "aria"],
              ["button type=button", "그림"],
              ["a href='#'", "글자"],
              ["a href='#'", "aria"],
              ["div role=button", "글자"],
              ["div onclick=1", "글자"],
              ["div tabindex=0", "글자"],
              ["div class=pointer", "글자"],
              ["div", "글자"],
              ["input type=button", "value"],
              ["input type=reset", "value"],
              ["input type=image", "alt"],
            ] as const
          ).map(([tag, how]) => {
            const keys = Array.from({ length: 10 }, (_, digit) => {
              const label = nameOf(digit);
              const style = `style="display:inline-block;width:36px;height:36px${tag.includes("pointer") ? ";cursor:pointer" : ""}"`;
              if (how === "value" || how === "alt")
                return `<${tag} ${how}="${label}" ${style}>`;
              const inner = {
                글자: label,
                aria: "",
                그림: `<img alt="${label}" width="20" height="20">`,
              }[how];
              return `<${tag} ${how === "aria" ? `aria-label="${label}"` : ""} ${style}>${inner}</${tag.split(" ")[0]}>`;
            }).join("");
            return [
              `열 개짜리 키패드 ${name} ${tag} ${how}`,
              `<form>${password}<div style="width:130px">${keys}</div>${buttons}</form>`,
              null,
            ] as const;
          }),
        ),
        // 양식이나 키패드를 감싼 상자가 누르기를 받아도 안의 키를 센다
        ...(
          [
            ['<div role="dialog" tabindex="-1">', "<div>"],
            ['<div onclick="1">', "<div>"],
            ["<div>", '<div tabindex="-1">'],
            ["<div>", '<div onclick="1">'],
          ] as const
        ).flatMap(([outer, inner]) =>
          ["", ";cursor:pointer"].map((cursor) => {
            const keys = Array.from(
              { length: 10 },
              (_, digit) =>
                `<div style="display:inline-block;width:36px;height:36px${cursor}">숫자 ${digit}</div>`,
            ).join("");
            return [
              `상자로 감싼 키패드 ${outer} ${inner} ${cursor}`,
              `${outer}<form>${password}${inner}${keys}</div>${buttons}</form></div>`,
              null,
            ] as const;
          }),
        ),
        // 누를 수 있다고 표시된 요소는 크기와 감싼 것에 상관없이 센다
        ...(
          [
            ["button type='button'", ""],
            ["a href='#'", ""],
            ["div role='button'", ""],
            ["input readonly onclick='1' aria-label='키'", "입력"],
          ] as const
        ).flatMap(([tag, field]) => {
          const pad = (width: (digit: number) => number) =>
            Array.from({ length: 10 }, (_, digit) => {
              const open = `<${tag} style="display:inline-block;width:${width(digit)}px;height:36px">`;
              return field
                ? open
                : `${open}숫자 ${digit}</${tag.split(" ")[0]}>`;
            }).join("");
          const even = pad(() => 36);
          return [
            ["label 로 감싼", `${password}<label>${even}</label>`],
            [
              "비밀번호 칸과 한 label 에 든",
              `<label>비밀번호<input type="password">${even}</label>`,
            ],
            ["메뉴 안의", `${password}<nav>${even}</nav>`],
            ["둘만 넓은", password + pad((digit) => (digit % 5 ? 36 : 110))],
            ["너비가 모두 다른", password + pad((digit) => 30 + digit * 25)],
          ].map(
            ([name, body]) =>
              [
                `${name} 키패드 ${tag}`,
                `<form>${body}${buttons}</form>`,
                null,
              ] as const,
          );
        }),
        [
          "단추 하나하나에 숨은 요소가 든 키패드",
          `<form>${password}${`<button type="button">키<i hidden tabindex="0"></i></button>`.repeat(10)}${buttons}</form>`,
          null,
        ],
        [
          "비밀번호 이름을 제목 칸에 적은 표의 숫자 키패드",
          `<form><table><tr><th>비밀번호</th><td>${password}</td></tr><tr>${[..."1234567890"].map((digit) => `<td>${digit}</td>`).join("")}</tr></table>${buttons}</form>`,
          null,
        ],
        [
          "초점을 받는 상자 안에서 키마다 비밀번호 칸의 이름표를 단 키패드",
          `<form><input type="password" id="pw" aria-label="비밀번호"><div tabindex="-1">${[..."1234567890"].map((digit) => `<label for="pw" style="display:inline-block;width:36px;height:36px">숫자 ${digit}</label>`).join("")}</div>${buttons}</form>`,
          null,
        ],
        [
          "초점을 받는 상자 안에서 키마다 체크 칸 하나의 이름표를 단 키패드",
          `<form>${password}<div tabindex="-1">${[..."1234567890"].map((digit) => `<label for="one" style="display:inline-block;width:36px;height:36px">숫자 ${digit}</label>`).join("")}</div><input type="checkbox" id="one" hidden>${buttons}</form>`,
          null,
        ],
        [
          "라디오 안의 상자 하나에 모은 키패드",
          `<form>${password}<div role="radio"><div onclick="1">${[..."1234567890"].map((digit) => `<div>숫자 ${digit}</div>`).join("")}</div></div>${buttons}</form>`,
          // 라디오 자체는 고를 수 있고 단추 둘은 잠긴다
          [false, true, true],
        ],
        // 키가 아닌 것이 여럿 있는 보통 양식은 그대로 열린다
        ...(
          [
            [
              "필수 표시가 많은 양식",
              Array.from(
                { length: 12 },
                (_, i) => `<div><span>항목 ${i}</span><em>*</em><input></div>`,
              ).join(""),
            ],
            [
              "짧은 항목 이름을 세로로 늘어놓은 양식",
              [..."가나다라마바사아자차"]
                .map(
                  (word) =>
                    `<div><div style="display:inline-block;width:80px">${word}명</div><input></div>`,
                )
                .join(""),
            ],
            [
              "시간표가 든 양식",
              `<table><tr><th>요일</th><th>시각</th><th>강의실</th></tr>${[..."월화수목"].map((day, i) => `<tr><td>${day}요일</td><td>1${i}:00</td><td>30${i}호</td></tr>`).join("")}</table>`,
            ],
            [
              "줄 번호가 있는 표가 든 양식",
              `<table>${Array.from({ length: 12 }, (_, i) => `<tr><td>${i + 1}</td><td>과목 이름이 조금 긴 줄</td></tr>`).join("")}</table>`,
            ],
            [
              "펼친 선택지가 있는 양식",
              `<ul role="listbox">${Array.from({ length: 12 }, (_, i) => `<li role="option" style="cursor:pointer">${i + 10}</li>`).join("")}</ul>`,
            ],
            ...["tabindex='0'", "onclick='1'"].flatMap(
              (attribute) =>
                [
                  [
                    `${attribute} 를 단 선택 목록이 펼쳐진 양식`,
                    `<ul role="listbox" ${attribute}>${Array.from({ length: 10 }, (_, i) => `<li role="option">${i}</li>`).join("")}</ul>`,
                  ],
                  [
                    `${attribute} 를 단 상자로 라디오 다섯을 묶은 양식`,
                    `<div role="radiogroup" ${attribute}>${[..."월화수목금"].map((day) => `<label><input type="radio" name="day"><span>${day}요일</span></label>`).join("")}</div>`,
                  ],
                  [
                    `${attribute} 를 단 상자로 라디오와 떨어진 이름표를 묶은 양식`,
                    `<div role="radiogroup" ${attribute}>${[..."월화수목금"].map((day, i) => `<input type="radio" name="day" id="day${i}"><label for="day${i}">${day}요일</label>`).join("")}</div>`,
                  ],
                ] as const,
            ),
            [
              "점수를 제목 줄에 적은 설문 표가 든 양식",
              `<table><tr>${Array.from({ length: 11 }, (_, i) => `<th>${i}</th>`).join("")}</tr><tr>${'<td><input type="radio" name="score"></td>'.repeat(11)}</tr></table>`,
            ],
            [
              "라디오마다 그림과 글의 이름표를 따로 단 양식",
              `<div role="radiogroup" tabindex="-1">${[..."가나다라"].map((word, i) => `<input type="radio" name="kind" id="kind${i}"><label for="kind${i}"><img alt="" width="40" height="40"></label><label for="kind${i}">${word}형</label>`).join("")}</div>`,
            ],
            [
              "단추가 여덟 개인 양식",
              Array.from(
                { length: 5 },
                (_, i) =>
                  `<button type="button" style="width:36px;height:36px">도구${i}</button>`,
              ).join(""),
            ],
          ] as const
        ).map(
          ([name, body]) =>
            [
              name,
              `<form>${password}${body}<label>이름<input></label>${buttons}</form>`,
              "open",
            ] as const,
        ),
        [
          "양식 안의 숫자 키패드",
          `<form>${password}<div>${[1, 2, 3].map((n) => `<button type="button">${n}</button>`).join("")}</div>${buttons}</form>`,
          null,
        ],
      ] as const) {
        const locks = await effects(body);
        if (expected === "open")
          // 이름과 단추 둘은 열리고, 이름표가 다른 비밀번호 칸만 잠긴다
          assert.deepEqual(locks.slice(-3), [false, false, false], name);
        else if (expected) assert.deepEqual(locks, expected, name);
        else assert.ok(!locks.includes(false), name);
      }
      // 표 밖의 td 는 스크립트로만 만들 수 있다. 그런 화면도 오류 없이 읽고 양식을 연다
      const loose = await effects(
        `<form>${password}<div id="loose"></div><label>이름<input></label>${buttons}</form><script>document.querySelector("#loose").append(Object.assign(document.createElement("td"), { textContent: "안내" }))</script>`,
      );
      assert.deepEqual(loose.slice(-3), [false, false, false], "표 밖의 td");
      // 이름은 실제로 넣고, 비밀번호 칸에는 넣지 않는다. "비밀번호 보기" 로 글자가 보이게 된 칸도 같다
      await page.setContent(
        `<!doctype html><form>${password}<label>이름<input name="n"></label></form>`,
      );
      for (const [label, done] of [
        ["이름", 1],
        ["비밀번호", 0],
      ] as const) {
        const seen = (await driver.read()) as {
          url: string;
          document: string;
          elements: Element[];
        };
        const row = screenRows(seen, publicUrl).find(
          (each) => each.label === label,
        )!;
        const typed = await run(driver, {
          ...request([
            {
              action: "type",
              target: targetRow(row),
              text: "홍길동",
              effect: "write",
            },
          ]),
          documentUrl: seen.url,
          document: seen.document,
        });
        assert.equal(typed.done, done, label);
      }
      assert.equal(await page.locator("[name=n]").inputValue(), "홍길동");
      assert.equal(await page.locator("[type=password]").inputValue(), "");
      await page.evaluate(() => {
        const field = document.querySelector("[type=password]")!;
        field.setAttribute("type", "text");
      });
      const shown = (await driver.read()) as { elements: Element[] };
      assert.equal(
        shown.elements.find((el) => el.label === "비밀번호")?.effect,
        "locked",
        "보이게 바꾼 비밀번호",
      );
      // 읽기만 하는 범위의 누르기 종류를 주지 않는다. 이 양식의 단추는 늘 쓰기다
      await page.setContent(
        `<!doctype html><fieldset>${password}<button type="button" aria-expanded="false">더 보기</button>${buttons}</fieldset>`,
      );
      const plain = (await driver.read()) as { elements: Element[] };
      assert.deepEqual(
        plain.elements
          .filter((el) => el.kind === "button")
          .map((el) => el.effect),
        ["blocked", "blocked", "blocked"],
      );
      for (const assigned of [false, true])
        assert.deepEqual(
          await effects(
            `<h1>주문서</h1><form>${password}${agree}<button>결제하기</button></form>`,
            assigned,
          ),
          [true, true],
          "주문서는 구매를 맡긴 탭에서도 잠근다",
        );
      // 카드번호가 든 선택지는 결제 제목이 있으면 결제 화면의 신호다
      await page.setContent(
        '<!doctype html><h1>결제 방법</h1><label><input type="checkbox">저장한 카드번호로 결제</label><button>다음</button>',
      );
      const payment = (await driver.read()) as { elements: Element[] };
      assert.deepEqual(
        payment.elements.map((el) => el.effect),
        ["locked", "locked"],
      );
    } finally {
      await browser.close();
    }
  },
);

test(
  "action 이름의 칸이 있어도 실제 제출 주소로 결제 양식만 잠근다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      const page = await context.newPage();
      await page.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<base href="https://example.org/payment/">
          <form method="post" action="submit"><input name="action"><button>저장</button></form>
          <form action="/edit"><input name="action"><button>수정</button></form>`,
        }),
      );
      await page.goto("https://example.org/edit");
      const driver = playwrightDriver(
        page,
        await context.newCDPSession(page),
        "unused",
      );
      const raw = (await driver.read()) as { elements: Element[] };
      assert.deepEqual(
        raw.elements.map((row) => row.effect === "locked"),
        [true, true, false, false],
      );
    } finally {
      await browser.close();
    }
  },
);

test(
  "링크 모양의 저장 단추와 스크립트 양식은 결제 단추가 사라지면 주문서 주소에서도 조작한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fosactionlinks";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      const html = `<script>function save(){document.querySelector("output").textContent += "저장"}</script>
        <form action="javascript:save()"><input aria-label="제목"><button>확인</button></form>
        <a href="#" onclick="save()">저장</a>
        <a href="javascript:save()">글쓰기</a>
        <a href="javascript:save()">결제하기</a>
        <output></output>`;
      await context.route("**/*", (route) =>
        route.fulfill({ contentType: "text/html; charset=utf-8", body: html }),
      );
      const page = await context.newPage();
      const session = await context.newCDPSession(page);
      const driver = playwrightDriver(page, session, engine);
      for (const slug of ["checkout", "edit"]) {
        await page.goto("https://example.org/" + slug);
        const raw = (await driver.read()) as {
          url: string;
          document: string;
          elements: Element[];
        };
        const rows = screenRows(raw, publicUrl);
        assert.deepEqual(
          rows.map((row) => row.human),
          [false, false, false, false, true],
        );
        const script = rows.find((row) => row.label === "글쓰기")!;
        assert.equal(script.free, false);
        assert.equal(script.href, "");
        const write = async (label: string) => {
          const row = rows.find((row) => row.label === label)!;
          return run(driver, {
            ...request([
              {
                action: row.kind === "input" ? "type" : "click",
                text: "공지",
                effect: "write",
                target: targetRow(row),
              },
            ]),
            documentUrl: raw.url,
            document: raw.document,
          });
        };
        assert.equal((await write("결제하기")).done, 0);
        // 결제 링크가 있으면 일반 주소라도 잠긴다. 링크를 뺀 뒤에는 주소와 관계없이 조작할 수 있다.
        assert.equal((await write("저장")).done, 0);
        await page
          .getByText("결제하기", { exact: true })
          .evaluate((el) => el.remove());
        for (const label of ["제목", "확인", "글쓰기", "저장"]) {
          assert.equal((await write(label)).done, 1, label);
        }
        assert.equal(await page.locator("input").inputValue(), "공지");
        assert.equal(
          await page.locator("output").textContent(),
          "저장저장저장",
        );
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "HTTP 주문서 모양의 주소에서 일반 글쓰기를 저장하고 결제 제출은 막는다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fosordinarywrite";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      const html = `<form method="post" action="/save">
        <input aria-label="제목" name="title">
        <div aria-label="본문" contenteditable="true" oninput="this.nextElementSibling.value=this.textContent">초안</div>
        <input type="hidden" name="body">
        <select aria-label="분류" onchange="this.nextElementSibling.value=this.value"><option>기본</option><option>소식</option></select>
        <input type="hidden" name="category">
        <input aria-label="표시 개수" type="number" name="count">
        <input aria-label="공개" type="checkbox" name="visible">
        <button>저장</button><button formaction="/payment">다음</button>
      </form>`;
      const submissions: string[] = [];
      await context.route("**/*", (route) => {
        const req = route.request();
        if (req.method() === "POST")
          submissions.push(req.url() + "?" + req.postData());
        return route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: html,
        });
      });
      const page = await context.newPage();
      const session = await context.newCDPSession(page);
      const driver = playwrightDriver(page, session, engine);
      const service = new ScreenService(
        Object.assign(fakeWindows([], []), {
          snapshot: async () => ({
            currentTabId: "A",
            tabs: [{ id: "A", url: page.url() }],
          }),
          session: async () => ({
            page,
            session,
            engine,
            drop: async () => {},
          }),
        }),
      );
      {
        const address = "http://example.org/checkout";
        await page.goto(address);
        const raw = (await driver.read()) as {
          url: string;
          document: string;
          elements: Element[];
        };
        const rows = screenRows(raw, publicUrl);
        const step = (label: string, action: string, fields = {}) => {
          const row = rows.find((row) => row.label === label);
          assert.ok(row, label);
          return { action, target: targetRow(row), effect: "write", ...fields };
        };
        const steps = [
          step("제목", "type", { text: "공지" }),
          step("본문", "type", { text: "내용" }),
          step("분류", "select", { option: "소식" }),
          step("표시 개수", "type", { text: "2" }),
          step("공개", "click"),
          step("저장", "click"),
        ];
        const act = (steps: object[]) =>
          service.run(
            "screen.act",
            actBody({
              documentUrl: raw.url,
              document: raw.document,
              steps,
            }),
            "tool",
            signal(),
          );
        assert.equal((await act([step("다음", "click")])).done, 0);
        assert.equal((await act(steps)).done, steps.length);
        const values = new URLSearchParams({
          title: "공지",
          body: "내용",
          category: "소식",
          count: "2",
          visible: "on",
        });
        assert.deepEqual(submissions, ["http://example.org/save?" + values]);
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "고르는 즉시 제출하는 양식의 일반 POST는 보내고 결제로 바뀐 목적지는 막는다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      for (const destination of ["save", "payment"]) {
        const page = await context.newPage();
        await page.route(
          "https://example.org/edit",
          (route) =>
            route.fulfill({
              contentType: "text/html; charset=utf-8",
              body: `<form method="post" action="/save">
            <select aria-label="분류" name="category" onchange="this.form.action='/${destination}';this.form.submit()">
              <option>기본</option><option>소식</option>
            </select></form>`,
            }),
          { times: 1 },
        );
        await page.goto("https://example.org/edit");
        const session = await context.newCDPSession(page);
        const answers: string[] = [];
        const send = session.send.bind(session);
        const guarded = new Proxy(session, {
          get(target, name) {
            if (name !== "send") return Reflect.get(target, name);
            return (method: string, params: object) => {
              if (
                method === "Fetch.continueRequest" ||
                method === "Fetch.failRequest"
              )
                answers.push(method);
              return send(method, params);
            };
          },
        });
        const service = new ScreenService(
          Object.assign(fakeWindows([], []), {
            snapshot: async () => ({
              currentTabId: "A",
              tabs: [{ id: "A", url: page.url() }],
            }),
            session: async () => ({
              page,
              session: guarded,
              engine: "unused",
              drop: async () => {},
            }),
          }),
        );
        const raw = await playwrightDriver(page, session, "unused").read();
        const [row] = screenRows(raw, publicUrl);
        const body = actBody({
          documentUrl: raw.url,
          document: raw.document,
          steps: [
            {
              action: "select",
              effect: "write",
              option: "소식",
              target: targetRow(row),
            },
          ],
        });
        // 외부 통신을 끈 브라우저라 허용한 요청도 네트워크에서는 실패한다. 전송 여부는 서비스의 응답으로 확인한다.
        const [request, result] = await Promise.all([
          page.waitForEvent("requestfailed", (req) => req.method() === "POST"),
          service.run("screen.act", body, "tool", signal()),
        ]);
        assert.equal(result.done, 1);
        assert.equal(request.url(), "https://example.org/" + destination);
        assert.equal(
          answers[0],
          destination === "save"
            ? "Fetch.continueRequest"
            : "Fetch.failRequest",
        );
        await page.close();
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "결제 확정의 제출 제한을 지키고 맡긴 상품 화면에서 스크립트 단추로 다른 출처의 주문서를 같은 탭과 새 탭에 연다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fosconfirmform";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );

    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({
        offline: true,
        serviceWorkers: "block",
      });
      const checkout = "https://shop.example.org/checkout";
      const submit = "https://shop.example.org/payment/submit";
      const receipt = "https://shop.example.org/payment/result";
      // 버튼이 값을 먼저 읽어도 브라우저가 실제 양식을 제출할 때까지 감시한다.
      const html = `<form method="post" action="${submit}"><input name="item" value="milk"><button onclick="new FormData(this.form)">결제 확정</button></form>
        <button onclick="document.forms[0].submit()">혜택 포기</button>
        <button onclick="location.href='${receipt}'">다음에</button>`;
      await context.route("**/*", (route) =>
        route.fulfill({ contentType: "text/html; charset=utf-8", body: html }),
      );
      const page = await context.newPage();
      await page.goto(checkout);
      const session = await context.newCDPSession(page);
      const sent: string[] = [];
      const denied: string[] = [];
      // 문서 요청을 실제로 멈춰 세운 뒤, 서비스가 보내기로 한 요청에만 모의 응답을 준다.
      const pending = new Map<string, string>();
      session.on("Fetch.requestPaused", (event) => {
        if (!event.responseStatusCode)
          pending.set(
            event.requestId,
            event.request.method + " " + event.request.url,
          );
      });
      const send = session.send.bind(session);
      /** 양식 제출의 요청이 멈췄다는 알림을 서비스에 늦게 주는 시간이다. */
      let late = 0;
      const guarded = new Proxy(session, {
        get(target, name) {
          if (name === "on")
            return (event: "Fetch.requestPaused", take: (e: never) => void) =>
              target.on(event, (each) => {
                const first =
                  event === "Fetch.requestPaused" &&
                  each.request.method === "POST" &&
                  each.responseStatusCode === undefined;
                if (late && first) setTimeout(take, late, each);
                else take(each as never);
              });
          if (name !== "send") return Reflect.get(target, name);
          return async (method: string, params: { requestId: string }) => {
            const key = pending.get(params?.requestId);
            if (key && method === "Fetch.failRequest") denied.push(key);
            if (key && method === "Fetch.continueRequest") {
              pending.delete(params.requestId);
              sent.push(key);
              const post = key.startsWith("POST ");
              return send("Fetch.fulfillRequest", {
                requestId: params.requestId,
                responseCode: post ? 303 : 200,
                responseHeaders: post
                  ? [{ name: "Location", value: receipt }]
                  : [
                      {
                        name: "Content-Type",
                        value: "text/html; charset=utf-8",
                      },
                    ],
                body: Buffer.from(post ? "" : html).toString("base64"),
              });
            }
            return send(method, params);
          };
        },
      });
      const windows = fakeWindows([], []);
      const service = new ScreenService(
        Object.assign(windows, {
          snapshot: async () => ({
            currentTabId: "A",
            tabs: [{ id: "A", url: page.url() }],
          }),
          session: async () => ({
            page,
            session: guarded,
            engine,
            drop: async () => {},
          }),
        }),
      );
      const driver = playwrightDriver(page, session, engine);
      const action = async (label: string, effect?: string) => {
        const raw = (await driver.read()) as {
          url: string;
          document: string;
          elements: Element[];
        };
        const row = screenRows(raw, publicUrl).find((el) => el.label === label);
        assert.ok(row, label);
        const body = actBody({
          documentUrl: raw.url,
          document: raw.document,
          steps: [
            {
              action: "click",
              target: targetRow(row),
              effect:
                effect ?? raw.elements.find((el) => el.ref === row.ref)?.effect,
            },
          ],
        });
        return () => service.run("screen.act", body, "tool", signal());
      };
      const confirm = await action("결제 확정", "payment-confirm");
      const ordinary = await action("결제 확정", "approved");
      assert.equal((await ordinary()).done, 0);
      assert.deepEqual(sent, []);
      assert.equal((await confirm()).done, 1);
      assert.deepEqual(sent, ["POST " + submit, "GET " + receipt]);
      assert.equal(page.url(), receipt);
      await assert.rejects(confirm(), { code: "page_changed" });
      for (const label of ["혜택 포기", "다음에"]) {
        await page.goto(checkout);
        const dismiss = await action(label, "payment-dismiss");
        await dismiss();
      }
      // 같은 주소라도 확정 양식의 제출을 취소하고 다른 양식을 보내면 거절한다.
      await page.goto(checkout);
      await page.setContent(`<form method="post" action="${submit}" onsubmit="new FormData(this);event.preventDefault();document.forms[1].submit()">
        <button>결제 확정</button></form><form method="post" action="${submit}"></form>`);
      const replaced = await action("결제 확정", "payment-confirm");
      await replaced();
      assert.deepEqual(denied, [
        "POST " + submit,
        "GET " + receipt,
        "POST " + submit,
      ]);
      assert.equal(sent.length, 2);
      // 확정 단추가 끼운 화면에 있으면 그 화면의 양식 제출과 리다이렉트만 보내고 바깥 화면은 두고 온다
      const pane = "https://shop.example.org/pane";
      await context.route(pane, (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<h2>결제 수단</h2><label><input type="radio" checked>카드</label>${html}`,
        }),
      );
      const framedAct = async (
        label: string,
        effect: string,
        deadline?: number,
      ) => {
        await page.goto(checkout);
        await page.setContent(
          `<h1>주문서</h1><iframe src="${pane}" width="600" height="300"></iframe>`,
        );
        const { page: seen } = (await service.run(
          "screen.read",
          { ...actBody(), frames: true },
          "tool",
          signal(),
        )) as unknown as {
          page: {
            url: string;
            document: string;
            frames: { page: { elements: Element[] } }[];
          };
        };
        const row = screenRows(seen.frames[0].page, publicUrl).find(
          (el) => el.label === label,
        );
        assert.ok(row, label);
        return service.run(
          "screen.act",
          actBody({
            documentUrl: seen.url,
            document: seen.document,
            frames: true,
            steps: [{ action: "click", target: targetRow(row), effect }],
          }),
          "tool",
          signal(),
          deadline,
        );
      };
      assert.equal((await framedAct("결제 확정", "payment-confirm")).done, 1);
      await until(async () => page.frames()[1].url() === receipt);
      assert.deepEqual(sent.slice(2), ["POST " + submit, "GET " + receipt]);
      assert.equal(page.url(), checkout);
      // 확정이 아닌 단추가 보낸 양식은 끼운 화면에서도 끊는다
      await framedAct("혜택 포기", "payment-confirm");
      assert.equal(sent.length, 4);
      assert.equal(denied.length, 4);
      // 제출이 시작됐으면 요청의 알림이 1초보다 늦어도 기다려 검사하고 보낸다
      late = 1500;
      assert.equal((await framedAct("결제 확정", "payment-confirm")).done, 1);
      await until(async () => page.frames()[1].url() === receipt);
      assert.deepEqual(sent.slice(4), ["POST " + submit, "GET " + receipt]);
      assert.equal(denied.length, 4);
      // 남은 시간까지 오지 않으면 마감 오류가 아니라 눌렀다고 답하고, 그 뒤에 온 요청은 보내지 않는다
      late = 6000;
      const started = performance.now();
      const waited = await framedAct("결제 확정", "payment-confirm", 4000);
      assert.equal(waited.done, 1);
      assert.equal(waited.stopped, undefined);
      assert.ok(performance.now() - started > 3000);
      await until(async () => denied.length === 5);
      assert.equal(sent.length, 6);
      late = 0;
      // 제출이 없는 단추는 남은 시간을 다 쓰지 않고 1초 상한에서 끝난다
      await context.route(pane, (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<h2>결제 수단</h2><label><input type="radio" checked>카드</label>
            <button onclick="window.pressedAt=Date.now()">결제하기</button>`,
        }),
      );
      assert.equal((await framedAct("결제하기", "payment-confirm")).done, 1);
      const answered = Date.now();
      const pressedAt = await page
        .frames()[1]
        .evaluate(() => (window as unknown as { pressedAt: number }).pressedAt);
      assert.ok(answered - pressedAt < 3000, `${answered - pressedAt}ms`);
      const product = "https://shop.example.org/product";
      const root = await browser.newBrowserCDPSession();
      await root.send("Target.setDiscoverTargets", { discover: true });
      const tab = (await session.send("Target.getTargetInfo")).targetInfo
        .targetId;
      Object.assign(windows, {
        targets: root,
        closeOpened: (_id: string, keep?: (id: string) => boolean) =>
          BrowserWindows.prototype.closeOpened.call(windows, tab, keep),
        cdp: {
          close: (targetId: string) =>
            root.send("Target.closeTarget", { targetId }),
        },
      });
      for (const destination of [
        "https://orders.pay.naver.com/ordersheet/seller/00000000-0000-4000-8000-000000000123",
        "https://pay.example.org/custom/session?step=checkout",
      ]) {
        await page.goto(product);
        await page.setContent(
          `<button onclick="location.href='${destination}'">구매하기</button>`,
        );
        assert.equal((await (await action("구매하기", "delegated"))()).done, 1);
        assert.equal(sent.at(-1), "GET " + destination);
        assert.equal(page.url(), destination);
        assert.equal(
          ((await driver.read()) as { payment_screen: boolean }).payment_screen,
          true,
        );
        await page.goto(product);
        await page.setContent(
          `<button onclick="window.open('${destination}')">구매하기</button>`,
        );
        const popup = page.waitForEvent("popup");
        const result = await (await action("구매하기", "delegated"))();
        const next = await popup;
        const child = await context.newCDPSession(next);
        assert.equal(
          result.openedTabId,
          (await child.send("Target.getTargetInfo")).targetInfo.targetId,
        );
        assert.equal(next.url(), destination);
        assert.equal(page.url(), product);
        await next.close();
      }
    } finally {
      await browser.close();
    }
  },
);

test("일반 저장을 누르는 동안에도 결제와 주문서로 바뀐 제출 목적지를 막는다", async () => {
  const events = new EventEmitter();
  const calls: string[] = [];
  const windows = fakeWindows(
    [{ ref: "e1", kind: "button", label: "저장", effect: "blocked" }],
    calls,
    {
      events,
      onClick: () => {
        for (const dest of ["save", "checkout", "payment"]) {
          events.emit("Fetch.requestPaused", {
            requestId: dest,
            frameId: "frame",
            request: {
              method: "POST",
              url: "https://example.org/" + dest,
              postData: "title=notice",
            },
          });
        }
      },
    },
  );
  const body = actBody({
    steps: [
      {
        action: "click",
        target: target("e1", "button", "저장"),
        effect: "write",
      },
    ],
  });
  await new ScreenService(windows).run("screen.act", body, "tool", signal());
  assert.deepEqual(
    calls.filter((call) => call.startsWith("Fetch.") && call.includes(" ")),
    [
      "Fetch.continueRequest save",
      "Fetch.failRequest checkout",
      "Fetch.failRequest payment",
    ],
  );
});

test("화면 서비스는 같은 탭과 문서의 제출 하나와 연결된 GET만 허용하고 두 번째 POST와 다른 이동은 거절한다", async () => {
  const calls: string[] = [];
  const events = new EventEmitter();
  const url = "https://shop.example.org/payment/submit";
  const result = "https://shop.example.org/payment/result";
  let name = "";
  const request = (
    requestId: string,
    method: string,
    address: string,
    redirectedRequestId?: string,
    frameId = "frame",
  ) =>
    events.emit("Fetch.requestPaused", {
      requestId,
      frameId,
      redirectedRequestId,
      request: { method, url: address },
    });
  const windows = fakeWindows(
    [
      {
        ref: "e1",
        kind: "button",
        label: "결제 확정",
        human_only: true,
        reason: "payment",
        effect: "locked",
      },
    ],
    calls,
    {
      events,
      onBinding: (value) => {
        name = value;
      },
      onClick: () => {
        events.emit("Runtime.bindingCalled", {
          name,
          executionContextId: 2,
          payload: url,
        });
        request("other-document", "POST", url);
        events.emit("Runtime.bindingCalled", {
          name,
          executionContextId: 1,
          payload: url,
        });
        request("iframe", "POST", url, undefined, "child");
        request("other", "POST", url + "-other");
        request("submit", "POST", url);
        events.emit("Runtime.bindingCalled", {
          name,
          executionContextId: 1,
          payload: url,
        });
        request("replay", "POST", url);
        request("repost", "POST", url, "submit");
        request("unrelated", "GET", result);
        request("redirect", "GET", result, "submit");
        request("repeat", "GET", result, "submit");
      },
    },
  );
  const service = new ScreenService(windows);
  const body = actBody({
    steps: [
      {
        action: "click",
        target: target("e1", "button", "결제 확정", { human: true }),
        effect: "payment-confirm",
      },
    ],
  });
  assert.equal(
    (await service.run("screen.act", body, "tool", signal())).done,
    1,
  );
  assert.deepEqual(
    calls.filter((c) => c.startsWith("Fetch.") && c.includes(" ")),
    [
      "Fetch.failRequest other-document",
      "Fetch.failRequest iframe",
      "Fetch.failRequest other",
      "Fetch.continueRequest submit",
      "Fetch.failRequest replay",
      "Fetch.failRequest repost",
      "Fetch.failRequest unrelated",
      "Fetch.continueRequest redirect",
      "Fetch.failRequest repeat",
    ],
  );
  assert.equal(events.listenerCount("Runtime.bindingCalled"), 0);
  // 끄기 직전에 시작해 늦게 멈춘 제출에도 답하되, 누르기가 끝난 뒤라 보내지 않는다
  request("late", "POST", url);
  assert.equal(calls.at(-1), "Fetch.failRequest late");
  // 보낸 제출의 응답이 누르기보다 늦게 와서 이어지는 GET 은 끝까지 보낸다
  request("late-redirect", "GET", result, "redirect");
  request("late-again", "GET", result, "late-redirect");
  assert.deepEqual(
    calls.filter((call) => call.includes(" late-")),
    ["Fetch.continueRequest late-redirect", "Fetch.continueRequest late-again"],
  );
});

test(
  "맡긴 주문서에서만 문구가 다른 결제 단추를 누르고 인증과 비밀 양식은 다시 검사한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const page = await browser.newPage({ offline: true });
      await page.route("**/*", (route) =>
        route.fulfill({ body: "<html></html>" }),
      );
      await page.goto("https://checkout.example.org/payment");
      const read = async (purchaseAssigned: boolean) =>
        (await page.evaluate(
          pageExpression({ op: "read", purchaseAssigned }),
        )) as {
          elements: {
            ref: string;
            label: string;
            kind: string;
            delegatable?: boolean;
          }[];
        };
      for (const label of ["18,900원 결제하기", "주문 확정"]) {
        await page.setContent(
          `<button onclick="document.title+='1'">${label}</button>`,
        );
        assert.ok(!(await read(false)).elements[0].delegatable);
        const row = (await read(true)).elements[0];
        assert.equal(row.delegatable, true);
        const command = {
          op: "click",
          ref: row.ref,
          kind: row.kind,
          label: row.label,
          effect: "delegated",
          purchaseAssigned: true,
        };
        await page.evaluate(pageExpression(command));
        assert.equal(await page.title(), "1");
        await page.setContent(
          `<form><input type="password"><button>${label}</button></form>`,
        );
        assert.ok((await read(true)).elements.every((row) => !row.delegatable));
        await page.setContent(
          `<h2>앱에서 승인해 주세요</h2><button>${label}</button>`,
        );
        assert.equal(
          ((await page.evaluate(pageExpression(command))) as { ok: boolean })
            .ok,
          false,
        );
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "공개 화면의 슬라이드 쪽 번호는 본인 인증으로 보지 않고, 본인 인증 화면과 인증을 말하는 제목 링크, 공개 화면 위에 뜬 인증 창은 그대로 막는다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const page = await browser.newPage({ offline: true });
      await page.route("**/*", (route) =>
        route.fulfill({ body: "<html></html>" }),
      );
      await page.goto(URL_NOW);
      const key = (name: string | number, extra = "") =>
        `<button ${extra} style="width:40px;height:40px;padding:0">${name}</button>`;
      const pages = (from: number, to: number, extra = "") =>
        Array.from({ length: to - from + 1 }, (_, index) =>
          key(from + index, extra),
        ).join("");
      const row = (inner: string, extra = "") =>
        `<div ${extra} style="display:flex">${inner}</div>`;
      const arrows = key("") + key("");
      const list = (titles: string[]) =>
        `<ul>${titles.map((title, index) => `<li><h3><a href="/board/${index}">${title}</a></h3></li>`).join("")}</ul>`;
      const news = [
        "가을 특별전을 엽니다",
        "전시 해설 신청",
        "주차장 이용 안내",
        "단체 관람 예약 방법",
      ];
      const slides = row(row(pages(1, 9, "role=tab"), "role=tablist") + arrows);
      const site = (body: string) =>
        `<title>가상 박물관</title><nav><a href="/reserve">통합예약</a><a href="/faq">자주하는 질문</a></nav>
        <a href="/login">로그인</a><h2>소식</h2>${body}`;
      const home = site(list(news) + slides);
      const layer = (body: string) =>
        `<div style="position:fixed;inset:40px;background:white">${body}</div>`;
      const read = async (html: string) => {
        await page.setContent("<!doctype html>" + html);
        return (await page.evaluate(pageExpression())) as {
          authentication_required: boolean;
          authentication_rule?: string;
          elements: { label: string; free_click?: boolean; reason?: string }[];
        };
      };

      const open: [string, string][] = [
        ["탭으로 밝힌 쪽 번호 아홉 개와 화살표", site(slides)],
        ["열두 쪽까지 이어진 번호와 화살표", site(row(pages(1, 12) + arrows))],
        ["글 목록과 쪽 번호가 함께 있는 첫 화면", home],
      ];
      for (const [name, html] of open) {
        const result = await read(html);
        assert.equal(result.authentication_required, false, name);
        assert.equal(result.authentication_rule, undefined, name);
        for (const label of ["통합예약", "자주하는 질문"])
          assert.equal(
            result.elements.find((each) => each.label === label)?.free_click,
            true,
            `${name} ${label}`,
          );
        assert.ok(
          result.elements.every((each) => each.reason !== "secret"),
          name,
        );
      }

      const code = '<input aria-label="인증번호 6자리">';
      const shuffled = Array.from("3817405926", (digit) => key(digit)).join("");
      const closed: [string, string, string][] = [
        [
          "휴대폰 본인 확인",
          `<title>휴대폰 본인확인</title><h1>본인확인</h1><input aria-label="휴대폰 번호">${code}<button>확인</button>`,
          "field",
        ],
        [
          "간편인증 승인 대기",
          "<h1>간편인증</h1><h2>인증 앱에서 승인해 주세요</h2><button>인증 완료</button>",
          "heading",
        ],
        [
          "새 기기 인증",
          '<h1>새로운 기기에서 로그인</h1><input autocomplete="one-time-code"><button>기기 등록</button>',
          "one_time_code",
        ],
        [
          "제목 링크가 결제 비밀번호 입력 하나인 화면",
          '<h2><a href="/pay/password">결제 비밀번호 입력</a></h2>',
          "heading",
        ],
        [
          "인증번호 입력 안내와 도움말 제목 링크가 있는 화면",
          `<p>문자로 받은 인증번호를 입력해 주세요</p><input><button>확인</button>
          <h3><a href="/help/code">인증번호가 오지 않아요</a></h3>${list(["이용 안내", "자주 묻는 질문"])}`,
          "heading",
        ],
        [
          "공개 글 목록에 인증번호를 말하는 제목 링크가 있는 화면",
          site(list([...news, "인증번호 문자가 오지 않아요"])),
          "heading",
        ],
        [
          "제목 링크로 인증 방법을 고르는 화면",
          `<h1>본인 확인 방법</h1>${list(["OTP 인증", "휴대폰", "우편", "방문"])}`,
          "heading",
        ],
        [
          "화면 제목 없이 인증 방법만 늘어놓은 화면",
          list(["OTP 인증", "휴대폰 인증", "공동인증서"]),
          "heading",
        ],
        [
          "0 이 있는 한 줄 키패드",
          site(row(pages(1, 9) + key(0) + arrows)),
          "keypad",
        ],
        [
          "0 의 이름이 없는 한 줄 키패드",
          site(row(pages(1, 9) + key(""))),
          "keypad",
        ],
        [
          "탭으로 밝힌 1~9 와 같은 탭 묶음 안의 이름 없는 0 과 지움 단추",
          site(row(pages(1, 9, "role=tab") + arrows, "role=tablist")),
          "keypad",
        ],
        [
          "탭으로 밝힌 1~9 의 다음 줄에 놓인 이름 없는 0 과 지움 단추",
          site(row(pages(1, 9, "role=tab"), "role=tablist") + row(arrows)),
          "keypad",
        ],
        [
          "탭으로 밝힌 1~9 옆에 단추가 있고 다음 줄에 0 이 있는 묶음",
          site(
            `<div>${row(row(pages(1, 9, "role=tab"), "role=tablist") + key(""))}</div>${row(key(0))}`,
          ),
          "keypad",
        ],
        [
          "숫자를 섞은 키패드에 두 자리 수를 더한 묶음",
          site(row(shuffled + pages(10, 12))),
          "keypad",
        ],
        [
          "여러 줄로 놓은 번호",
          site(
            `<div style="display:grid;grid-template-columns:repeat(3,40px)">${pages(1, 12)}${key("")}</div>`,
          ),
          "keypad",
        ],
        [
          "쪽 번호와 비밀번호 입력 안내",
          site(`<p>비밀번호를 입력해 주세요</p>${slides}`),
          "keypad",
        ],
        // 공개 화면 위에 인증 창이 함께 떴다
        [
          "첫 화면 위의 인증번호 창",
          home + layer(`<h2>휴대폰 본인확인</h2>${code}`),
          "field",
        ],
        [
          "첫 화면 위의 앱 승인 창",
          home + layer("<h2>인증 앱에서 승인해 주세요</h2>"),
          "heading",
        ],
        [
          "첫 화면 위의 이름 붙은 인증 창",
          home + '<div role="dialog" aria-label="인증번호 확인">확인</div>',
          "dialog",
        ],
        [
          "첫 화면 위의 링크 제목이 있는 인증 창",
          home + layer('<h2><a href="/auth">인증번호로 본인 확인</a></h2>'),
          "heading",
        ],
        [
          "첫 화면 위의 키패드 창",
          home +
            layer(
              `<div style="display:grid;grid-template-columns:repeat(3,40px)">${shuffled}</div>`,
            ),
          "keypad",
        ],
      ];
      for (const [name, html, rule] of closed) {
        const result = await read(html);
        assert.equal(result.authentication_required, true, name);
        assert.ok(
          result.authentication_rule?.split(",").includes(rule),
          `${name} ${result.authentication_rule}`,
        );
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "구매를 맡겨도 로그인 비밀번호와 결제 비밀번호, 카드번호, 키패드, 추가 인증은 직접 조작하지 않는다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const page = await browser.newPage({ offline: true });
      await page.route("**/*", (route) =>
        route.fulfill({ body: "<html></html>" }),
      );
      await page.goto(URL_NOW);
      for (const [html, verify] of [
        ['<input type="password" autocomplete="current-password">', false],
        ['<input autocomplete="cc-number">', false],
        ['<input type="password" aria-label="결제 비밀번호">', true],
        ['<input autocomplete="one-time-code">', true],
        ['<input aria-label="문자 인증번호">', true],
        ["<h2>앱에서 승인해 주세요</h2><button>계속</button>", true],
        ["<h2>간편인증 승인</h2><button>계속</button>", true],
        [
          "<div>" +
            Array.from(
              "0123456789",
              (digit) => `<button>${digit}</button>`,
            ).join("") +
            "</div>",
          true,
        ],
        ['<button aria-label="구매하기">결제확정</button>', false],
      ] as const) {
        await page.setContent(html);
        const read = (await page.evaluate(pageExpression())) as {
          authentication_required: boolean;
          elements: {
            kind: string;
            ref: string;
            label: string;
            delegatable?: boolean;
          }[];
        };
        assert.equal(read.authentication_required, verify, html);
        assert.ok(read.elements.length, html);
        for (const row of read.elements) {
          assert.ok(!row.delegatable, html);
          const result = (await page.evaluate(
            pageExpression({
              op: row.kind === "button" ? "click" : "focus",
              ref: row.ref,
              kind: row.kind,
              label: row.label,
              effect: "delegated",
            }),
          )) as { ok: boolean };
          assert.equal(result.ok, false, html);
        }
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "이름 없는 단추가 한 줄뿐이면 키패드로 보지 않고, 격자나 숫자 이름, 비밀 칸과 결제 신호가 있으면 키패드로 막는다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const page = await browser.newPage({ offline: true });
      await page.route("**/*", (route) =>
        route.fulfill({ body: "<html></html>" }),
      );
      await page.goto(URL_NOW);
      const key = (style = "", inner = "") =>
        `<button style="width:60px;height:60px;flex:none;${style}">${inner}</button>`;
      const keys = (count: number) =>
        Array.from({ length: count }, () => key());
      const line = (buttons: string[], width = 1280) =>
        `<div style="display:flex;width:${width}px;overflow-x:auto">${buttons.join("")}</div>`;
      const grid = (columns: number, buttons: string[]) =>
        `<div style="display:grid;grid-template-columns:repeat(${columns},60px)">${buttons.join("")}</div>`;
      const rows = (size: number, count: number) =>
        `<div>${Array.from({ length: count }, () => line(keys(size))).join("")}</div>`;
      const cases: [string, string, boolean][] = [
        ["한 줄 그림 단추 14개", line(keys(14)), false],
        ["화면 밖으로 이어진 가로 목록", line(keys(30), 400), false],
        [
          "한 줄이 조금 어긋남",
          line(
            keys(14).map((_, index) =>
              key(`position:relative;top:${index % 2 ? 8 : 0}px`),
            ),
          ),
          false,
        ],
        ["이름 없는 3×4 격자", grid(3, keys(12)), true],
        ["이름 없는 4×3 격자", grid(4, keys(12)), true],
        ["이름 없는 2×5 격자", grid(5, keys(10)), true],
        ["행마다 감싼 10개짜리 두 줄", rows(10, 2), true],
        [
          "줄이 조금 어긋난 격자",
          grid(
            3,
            keys(12).map((_, index) =>
              key(`position:relative;top:${(index % 3) * 8}px`),
            ),
          ),
          true,
        ],
        [
          "한 줄 숫자 키패드",
          line(Array.from("0123456789", (digit) => key("", digit))),
          true,
        ],
        [
          "그림의 대체 글이 숫자",
          line(Array.from("0123456789", (d) => key("", `<img alt="${d}">`))),
          true,
        ],
        [
          "비밀 칸이 있는 화면",
          `<div><input type="password"></div>${line(keys(14))}`,
          true,
        ],
        ["인증 제목", `<h2>결제 비밀번호 입력</h2>${line(keys(14))}`, true],
        ["결제 제목", `<h2>결제 수단</h2>${line(keys(14))}`, true],
        ["이체 제목", `<h2>계좌 이체</h2>${line(keys(14))}`, true],
        ...[
          "<p>비밀번호를</p><p>입력해 주세요</p>",
          "<p>비밀번호 6자리를</p><p>눌러 주세요</p>",
          "<p>핀번호를 입력하세요</p>",
          "<p>핀번호 6자리를 입력하세요</p>",
          "<p>비밀번호 6자리</p>",
          "<p>PIN 번호 6자리</p>",
          "<div>인증번호</div>",
          '<div role="textbox" aria-label="결제 비밀번호">&nbsp;</div>',
        ].map((guide): [string, string, boolean] => [
          `키와 떨어진 안내 ${guide}`,
          `<div>${guide}</div><section><div><div>${line(keys(12))}</div></div></section>`,
          true,
        ]),
        [
          "상품 글의 비밀번호, 인증번호 낱말",
          `<p>비밀번호 설정이 되는 도어록 특가</p><p>인증번호 문자 발송 서비스 상품</p>${line(keys(14))}`,
          false,
        ],
        ...[
          "<p>비밀번호 찾기</p><p>회원가입</p><p>검색어를 입력하세요</p>",
          "<p>아이디/비밀번호 찾기</p><p>쿠폰 번호 입력</p>",
          "<p>앱 다운로드</p><p>카드사 승인 안내</p>",
          "<p>여행용 비밀번호 3자리 자물쇠 특가</p>",
        ].map((text): [string, string, boolean] => [
          `막지 않는 상품 글 ${text}`,
          `${text}${line(keys(14))}`,
          false,
        ]),
        [
          "떨어진 곳의 작은 찜 단추 190개",
          `${line(keys(14))}${'<div><div><div><button style="width:24px;height:24px"></button></div></div></div>'.repeat(190)}`,
          false,
        ],
        ["한 묶음의 단추가 너무 많음", line(keys(201)), true],
        [
          "키 옆의 핀번호 낱말",
          `<div><span>핀번호 확인</span>${line(keys(12))}</div>`,
          true,
        ],
        [
          "키 둘레의 암호화 키패드 글",
          `<section><span>암호화 키패드</span>${line(keys(12))}</section>`,
          true,
        ],
        [
          "암호화 키패드 안내",
          `<p>보안 암호화 키패드가 적용되었습니다</p>${line(keys(12))}`,
          true,
        ],
        ...[
          "키패드 0",
          "버튼 1",
          "숫자키 1",
          "1 입력",
          "btn 1",
          "num_1",
          "key-1",
          "No.1",
          "1.png",
        ].map((name): [string, string, boolean] => [
          `숫자 이름 ${name}`,
          line(keys(12).map(() => key("", `<img alt="${name}">`))),
          true,
        ]),
        ...[
          ["36px 화면 네 개", 4, 36, 44],
          ["낮은 화면 한 개", 1, 200, 18],
        ].map(([name, count, width, height]): [string, string, boolean] => [
          String(name),
          `${`<iframe src="https://other.example.org/t" style="width:${width}px;height:${height}px;border:0"></iframe>`.repeat(Number(count))}${line(keys(12))}`,
          true,
        ]),
        [
          "한 겹 더 감싼 10개짜리 네 줄",
          `<div>${Array.from(
            { length: 4 },
            () =>
              `<ul style="display:flex;list-style:none;margin:0;padding:0">${keys(
                10,
              )
                .map((button) => `<li><span>${button}</span></li>`)
                .join("")}</ul>`,
          ).join("")}</div>`,
          true,
        ],
        [
          "겹친 두 줄",
          `<div style="position:relative;height:200px">${Array.from(
            { length: 12 },
            (_, index) =>
              key(
                `position:absolute;left:${Math.floor(index / 2) * 70}px;top:${(index % 2) * 25}px`,
              ),
          ).join("")}</div>`,
          true,
        ],
        [
          "상품 글에 결제와 네이버페이가 있는 한 줄 목록",
          `<p>네이버페이로 결제하면 적립. 간편 결제 혜택, 비밀 특가</p>${line(keys(14))}`,
          false,
        ],
        [
          "크기와 높이가 다른 화살표 단추가 섞인 목록",
          `<div>${line(keys(14))}<button style="width:32px;height:32px"></button></div>`,
          false,
        ],
        [
          "대체 글이 긴 상품 이름",
          line(
            keys(14).map(() =>
              key("", `<img alt="무선 이어폰 2세대 블랙 모델">`),
            ),
          ),
          false,
        ],
        ...["결제 비밀번호", "인증번호 입력"].flatMap((guide) =>
          ["div", "strong", "h4", "p"].map((tag): [string, string, boolean] => [
            `${tag} 안내 ${guide}`,
            `<${tag}>${guide}</${tag}>${line(keys(12))}`,
            true,
          ]),
        ),
        [
          "키 옆의 짧은 비밀번호 글",
          `<div><span>비밀번호</span>${line(keys(12))}</div>`,
          true,
        ],
        [
          "alertdialog 이름",
          `<div role="alertdialog" aria-label="결제 비밀번호 입력">${line(keys(12))}</div>`,
          true,
        ],
        [
          "숨긴 비밀번호 칸",
          `<input type="password" style="display:none">${line(keys(12))}`,
          true,
        ],
        [
          "끼워진 화면 안의 비밀번호 칸",
          `<iframe srcdoc="<input type=password>"></iframe>${line(keys(12))}`,
          true,
        ],
        [
          "shadow DOM 안의 비밀번호 칸",
          `<div><template shadowrootmode="open"><input type="password"></template></div>${line(keys(12))}`,
          true,
        ],
        [
          "키 옆의 다른 출처 화면",
          `<iframe src="https://other.example.org/pad"></iframe>${line(keys(12))}`,
          true,
        ],
        ...[
          ["title", "숫자 1"],
          ["title", "1번"],
          ["title", "１"],
        ].map(([attribute, value]): [string, string, boolean] => [
          `${attribute} ${value}`,
          line(
            keys(12).map((button, index) =>
              index
                ? button
                : button.replace("<button", `<button ${attribute}="${value}"`),
            ),
          ),
          true,
        ]),
        ...["<svg><title>1</title></svg>", '<span aria-label="1"></span>'].map(
          (inner): [string, string, boolean] => [
            `안쪽 이름 ${inner}`,
            line([key("", inner), ...keys(11)]),
            true,
          ],
        ),
        [
          "aria-labelledby 숫자",
          `<span id="one" hidden>1</span>${line([
            '<button aria-labelledby="one" style="width:60px;height:60px;flex:none"></button>',
            ...keys(11),
          ])}`,
          true,
        ],
      ];
      for (const [name, html, keypad] of cases) {
        await page.setContent("<!doctype html>" + html);
        const read = (await page.evaluate(pageExpression())) as {
          authentication_required: boolean;
          elements: { kind: string; reason?: string; effect: string }[];
        };
        const buttons = read.elements.filter((row) => row.kind === "button");
        assert.ok(buttons.length >= 10, name);
        assert.ok(
          buttons.every((row) => (row.reason === "secret") === keypad),
          name,
        );
        // 결제 제목만 있는 화면은 결제 화면 판정이 따로 있어 인증 여부는 키패드 표시를 따른다
        assert.equal(read.authentication_required, keypad, name);
      }
      // 구매를 맡긴 탭에 결제 단추가 있으면 한 줄 키도 키패드로 본다
      for (const [button, keypad] of [
        ["<button>결제하기</button>", true],
        ["<button>₩18,900 결제하기</button>", true],
        ["<button>결제 완료하기</button>", true],
        ['<a href="https://shop.example.org/pay">결제하기</a>', false],
        ["<button>구매하기</button>", false],
      ] as const) {
        await page.setContent("<!doctype html>" + line(keys(12)) + button);
        const read = (await page.evaluate(
          pageExpression({ op: "read", purchaseAssigned: true }),
        )) as { authentication_required: boolean };
        assert.equal(read.authentication_required, keypad, button);
      }
      // 비밀 칸 바로 옆의 한 줄 키 묶음은 조작하지 못하게 잠근다
      await page.setContent(
        `<!doctype html><div><form><input type="password"></form></div>${line(keys(14))}`,
      );
      const locked = (await page.evaluate(pageExpression())) as {
        elements: { kind: string; effect: string }[];
      };
      assert.ok(
        locked.elements
          .filter((row) => row.kind === "button")
          .every((row) => row.effect === "locked"),
      );
    } finally {
      await browser.close();
    }
  },
);

test(
  "날짜가 이어지는 달력은 키패드로 보지 않고, 달력이라고 확실하지 않은 숫자와 이름 없는 단추 묶음은 키패드로 막는다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const page = await browser.newPage({ offline: true });
      await page.route("**/*", (route) =>
        route.fulfill({ body: "<html></html>" }),
      );
      await page.goto(URL_NOW);
      const days = (from: number, to: number) =>
        Array.from({ length: to - from + 1 }, (_, index) => `${from + index}`);
      const button = (name: string) =>
        `<button style="width:40px;height:40px;padding:0;font-size:12px">${name}</button>`;
      const grid = (columns: number, names: string[]) =>
        `<div style="display:grid;grid-template-columns:repeat(${columns},40px)">${names.map((name) => button(name)).join("")}</div>`;
      const table = (names: string[]) => {
        const rows = [];
        for (let start = 0; start < names.length; start += 7)
          rows.push(
            `<tr>${names
              .slice(start, start + 7)
              .map((name) => `<td>${button(name)}</td>`)
              .join("")}</tr>`,
          );
        return `<table><tbody>${rows.join("")}</tbody></table>`;
      };
      // 한 글자 날짜가 다음 달 첫머리까지 합쳐 18개다
      const month = [...days(29, 30), ...days(1, 31), ...days(1, 9)];
      const short = [...days(29, 30), ...days(1, 31), ...days(1, 2)];
      const shuffled = [..."3817405926"];
      const blank = Array.from({ length: 12 }, () => "");
      const read = async (html: string) => {
        await page.setContent("<!doctype html>" + html);
        return (await page.evaluate(pageExpression())) as {
          authentication_required: boolean;
          elements: { kind: string; label: string; reason?: string }[];
        };
      };
      const secrets = (result: Awaited<ReturnType<typeof read>>) =>
        result.elements.filter((row) => row.reason === "secret").length;

      const calendars: [string, string][] = [
        ["앞뒤 달의 날짜가 있는 표 달력", table(month)],
        ["다음 달 날짜가 이틀뿐인 표 달력", table(short)],
        ["격자로 그린 달력", grid(7, month)],
        [
          "오늘 표시가 붙은 달력",
          grid(
            7,
            month.map((day) => (day === "24" ? "24<br>오늘" : day)),
          ),
        ],
        [
          "이름 없는 이전 달과 다음 달 단추가 있는 달력",
          `<div>${button("")}${button("")}${grid(7, days(1, 30))}</div>`,
        ],
        [
          "두 달을 나란히 놓은 달력",
          `<div style="display:flex">${grid(7, days(1, 31))}${grid(7, days(1, 28))}</div>`,
        ],
      ];
      for (const [name, html] of calendars) {
        const result = await read(html);
        assert.ok(result.elements.length >= 28, name);
        assert.equal(secrets(result), 0, name);
        assert.equal(result.authentication_required, false, name);
      }

      // 한 글자 숫자와 이름 없는 단추가 모두 사람 몫으로 남아야 한다
      const keypads: [string, string, number][] = [
        ["숫자를 섞은 키패드", grid(3, shuffled), 10],
        ["차례대로 놓은 키패드", grid(3, [...days(1, 9), "0"]), 10],
        ["이름 없는 키패드", grid(3, blank), 12],
        [
          "두 자리 수를 몇 개 섞은 키패드",
          grid(4, [...shuffled, "10", "11", "12"]),
          10,
        ],
        [
          "0 뒤에 두 자리 날짜를 모두 이은 키패드",
          grid(7, ["0", ...days(1, 31)]),
          10,
        ],
        [
          "숫자를 섞고 두 자리 날짜를 모두 이은 키패드",
          grid(7, [...shuffled, ...days(10, 31)]),
          10,
        ],
        [
          "날짜가 빠져 달력인지 확실하지 않은 묶음",
          grid(7, [...days(1, 14), ...days(16, 31), ...days(1, 9)]),
          18,
        ],
        ["달력처럼 이어지지만 일곱 칸 격자가 아닌 묶음", grid(5, month), 18],
        [
          "달력과 숫자를 섞은 키패드가 한 덩어리",
          grid(7, [...month, ...shuffled]),
          28,
        ],
        [
          "달력과 이름 없는 키패드가 한 덩어리",
          grid(7, [...month, ...blank]),
          30,
        ],
        [
          "이름 없는 단추가 세 개 붙은 달력",
          grid(7, [...month, "", "", ""]),
          21,
        ],
        [
          "말일까지 가지 않는 일곱 칸 번호와 이름 없는 단추",
          grid(7, [...days(1, 12), ""]),
          10,
        ],
        [
          "말일을 넘어 이어지는 일곱 칸 번호와 이름 없는 단추",
          grid(7, [...days(1, 45), ""]),
          10,
        ],
        [
          "7일 뒤 날짜가 같은 칸의 위에 있는 묶음",
          `<div style="display:flex;flex-wrap:wrap-reverse;width:280px">${month.map((day) => button(day)).join("")}</div>`,
          18,
        ],
        [
          "달력 바로 뒤에 1부터 9까지만 놓은 키패드",
          `<div>${grid(7, days(1, 31))}${grid(3, days(1, 9))}</div>`,
          18,
        ],
      ];
      for (const [name, html, count] of keypads) {
        const result = await read(html);
        assert.equal(secrets(result), count, name);
        assert.equal(result.authentication_required, true, name);
      }

      // 달력과 키패드가 따로 있으면 달력의 날짜만 풀고 키패드는 모두 막는다
      for (const [name, keys] of [
        ["섞은 숫자", grid(3, shuffled)],
        ["이름 없음", grid(3, blank)],
      ]) {
        const result = await read(
          `<section>${table(month)}</section><section>${keys}</section>`,
        );
        assert.equal(secrets(result), name === "섞은 숫자" ? 10 : 12, name);
        assert.equal(result.authentication_required, true, name);
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "결제하기 링크가 단추처럼 동작하면 제목이 일반 글이어도 쿠폰과 결제 수단, 동의 칸을 함께 잠근다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const page = await browser.newPage({ offline: true });
      await page.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<div>상품</div>",
        }),
      );
      await page.goto("https://shop.example.org/product");
      for (const link of [
        'href="#"',
        'href="javascript:;"',
        'href="/confirm" onclick="return false"',
        'onclick="return false"',
      ]) {
        await page.setContent(`<div>결제 수단</div><button>쿠폰 사용</button>
          <select aria-label="결제 수단"><option>카드</option></select>
          <label><input type="checkbox">동의</label><a ${link}>결제하기</a>`);
        const read = (await page.evaluate(pageExpression())) as {
          payment_screen: boolean;
          elements: { effect: string; label: string }[];
        };
        assert.equal(read.payment_screen, true, link);
        assert.deepEqual(
          read.elements.slice(0, 3).map((row) => row.effect),
          ["locked", "locked", "locked"],
          link,
        );
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "결제 내역의 메뉴 링크는 결제 확정을 막되 주문 상세 이동은 허용하고 주문서와 인증 화면은 보호한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({ offline: true });
      const engine = "foshistorylinks";
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<h1>합성 주문 내역</h1>",
        }),
      );
      const page = await context.newPage();
      const session = await context.newCDPSession(page);
      const driver = playwrightDriver(page, session, engine);
      await page.goto("https://shop.example.org/history");
      await page.setContent(`<nav><a href="#">결제</a><a href="/history">결제 현재 페이지</a>
        <a href="#">송금</a></nav><button>예약·주문</button>
        <a href="/history/detail">주문 상세 보기</a>`);
      const history = (await driver.read()) as {
        url: string;
        document: string;
        payment_screen: boolean;
        elements: Element[];
      };
      assert.equal(history.payment_screen, false);
      const rows = screenRows(history, publicUrl);
      const menu = rows.find((row) => row.label === "결제")!;
      assert.equal(menu.human, true);
      assert.equal(menu.reason, "payment");
      assert.equal(rows.find((row) => row.label === "송금")?.human, true);
      for (const effect of ["approved", "payment-confirm"]) {
        const refused = await run(driver, {
          ...request([{ action: "click", target: targetRow(menu), effect }]),
          document: history.document,
          documentUrl: history.url,
        });
        assert.equal(refused.done, 0, effect);
      }
      const detail = rows.find((row) => row.label === "주문 상세 보기")!;
      const effect = history.elements.find(
        (row) => row.ref === detail.ref,
      )?.effect;
      assert.ok(detail.free);
      assert.match(String(effect), /^link:/);
      const opened = await run(driver, {
        ...request([
          {
            action: "goto",
            target: targetRow(detail),
            href: detail.href,
            free: true,
            effect,
          },
        ]),
        document: history.document,
        documentUrl: history.url,
      });
      assert.equal(opened.done, 1);
      assert.equal(page.url(), "https://shop.example.org/history/detail");

      for (const markup of [
        "<button>결제</button>",
        '<a href="#">결제하기</a>',
        '<a href="#">결제확정</a>',
        '<a href="#">19,900원 결제</a>',
        '<a role="button" href="#">결제</a>',
        '<h2>주문/결제</h2><a href="#">결제</a>',
        '<h2>결제 수단</h2><select><option>카드</option></select><a href="#">결제</a>',
        '<select aria-label="결제 수단"><option>카드</option></select><a href="#">결제</a>',
        '<input autocomplete="cc-number"><a href="#">결제</a>',
        '<h2>결제 비밀번호 입력</h2><a href="#">결제</a>',
      ]) {
        await page.setContent(
          `${markup}<a href="/history/detail">주문 상세 보기</a>`,
        );
        const sheet = (await driver.read()) as {
          payment_screen: boolean;
          elements: Element[];
        };
        assert.equal(sheet.payment_screen, true, markup);
        assert.equal(
          sheet.elements.find((row) => row.label === "주문 상세 보기")?.effect,
          "locked",
          markup,
        );
      }
      await page.setContent(
        '<h2>결제 비밀번호 입력</h2><input type="password" aria-label="결제 비밀번호">',
      );
      const authentication = (await driver.read()) as {
        authentication_required: boolean;
        elements: Element[];
      };
      assert.equal(authentication.authentication_required, true);
      assert.equal(
        authentication.elements.find((row) => row.label === "결제 비밀번호")
          ?.human_only,
        true,
      );
    } finally {
      await browser.close();
    }
  },
);

test(
  "사이트 메뉴의 송금 분류 제목은 이체 화면으로 보지 않아 주문 상세를 열 수 있고, 이체 화면의 송금 제목은 그대로 잠근다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const page = await browser.newPage({ offline: true });
      await page.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<h1>합성 내역</h1>",
        }),
      );
      await page.goto("https://shop.example.org/history");
      const read = async (markup: string) => {
        await page.setContent(markup);
        return (await page.evaluate(pageExpression())) as {
          payment_screen: boolean;
          elements: { effect: string; label: string }[];
        };
      };
      const detail = '<a href="/history/detail">주문 상세 보기</a>';
      const header =
        '<header><h1><a href="/history?all=1">결제</a></h1></header>';
      const menu = (transfer: string, extra = "") =>
        `<div><div><h3>쇼핑</h3><ul><li><a href="/shop">쇼핑 홈</a></li></ul></div>
          <div>${transfer}</div>
          <div><h3>카드</h3><ul><li><a href="/card">카드 안내</a></li></ul></div>${extra}</div>`;
      const category =
        '<h3>송금</h3><ul><li><a href="/send">송금</a></li></ul>';

      const banner = '<div><iframe title="광고"></iframe></div>';
      const history = await read(header + detail + menu(category, banner));
      assert.equal(history.payment_screen, false);
      assert.match(
        String(
          history.elements.find((row) => row.label === "주문 상세 보기")
            ?.effect,
        ),
        /^link:/,
      );

      for (const [name, markup] of [
        ["제목 하나뿐인 송금 화면", `<div>${category}</div>`],
        [
          "목록이 없는 송금 제목",
          menu('<h3>송금</h3><a href="/send">송금</a>'),
        ],
        ["금액 칸이 있는 덩어리", menu(category, '<input aria-label="금액">')],
        [
          "제목이 든 칸에 끼운 화면",
          menu(category + '<iframe title="송금"></iframe>'),
        ],
        ["단추가 있는 덩어리", menu(category, "<button>다음</button>")],
        ["확인 링크가 있는 덩어리", menu(category, '<a href="/ok">확인</a>')],
        [
          "스크립트로 움직이는 링크",
          menu('<h3>송금</h3><ul><li><a href="#">송금</a></li></ul>'),
        ],
        [
          "대화 상자 안의 메뉴",
          `<div role="dialog" aria-label="안내">${menu(category)}</div>`,
        ],
        ["이체 확인 제목", menu(category) + "<h2>송금 확인</h2>"],
        [
          "메뉴 옆에 송금 양식이 있는 화면",
          menu(category) +
            '<section><h2>송금</h2><input aria-label="금액"><button>보내기</button></section>',
        ],
        [
          "메뉴 옆에 받는 사람을 묻는 화면",
          menu(category) +
            "<section><h2>홍길동님께 보낼까요?</h2><button>확인</button></section>",
        ],
        [
          "role=button 만 있는 덩어리",
          menu(category, '<div role="button">다음</div>'),
        ],
        [
          "onclick 만 있는 덩어리",
          menu(category, '<span onclick="return false">다음</span>'),
        ],
        [
          "onclick 이 붙은 링크",
          menu(category, '<a href="/next" onclick="return false">다음</a>'),
        ],
        [
          "다른 칸의 iframe 안에 있는 이체 화면",
          menu(
            category,
            '<div><iframe srcdoc="<h2>송금 확인</h2><button>확인</button>"></iframe></div>',
          ),
        ],
        [
          "메뉴 밖의 shadow DOM 안에 있는 이체 화면",
          menu(category) +
            '<div><template shadowrootmode="open"><h2>송금 확인</h2><button>확인</button></template></div>',
        ],
      ]) {
        const sheet = await read(header + detail + markup);
        assert.equal(sheet.payment_screen, true, name);
        assert.equal(
          sheet.elements.find((row) => row.label === "주문 상세 보기")?.effect,
          "locked",
          name,
        );
      }
    } finally {
      await browser.close();
    }
  },
);

/** 정상 사이트 메뉴다. 분류 제목 셋과 다른 화면으로 가는 링크만 있다. transfer 는 송금 칸, extra 는 덩어리 안에 더할 요소다. */
const siteMenu = (
  transfer = '<h3>송금</h3><ul><li><a href="/send">송금</a></li></ul>',
  extra = "",
) => `<div><div><h3>쇼핑</h3><ul><li><a href="/shop">쇼핑 홈</a></li></ul></div>
  <div>${transfer}</div>
  <div><h3>카드</h3><ul><li><a href="/card">카드 안내</a></li></ul></div>${extra}</div>`;

/** 메뉴가 없는 이체 확인 화면이다. 받는 분과 금액이 목록에 있고 확정 단추는 제목이 모인 덩어리 밖에 있다. */
const transferSheet = (button = "<button>확인</button>", hidden = "") =>
  `<main><h1>송금</h1>
    <ul><li>받는 분 홍길동 <a href="/edit">변경</a></li><li>금액 100,000원</li></ul>
    <h2${hidden}>안내</h2><h2${hidden}>유의사항</h2></main>
    <div>${button}</div>`;

/** 정상 메뉴 옆에 이체 정보를 확인하는 본문이 있는 화면이다. */
const menuWithTransfer = `${siteMenu()}<main><h2>이체 정보를 확인해 주세요</h2>
  <p>홍길동 100,000원</p><button>확인</button></main>`;

/** 합성 화면을 읽는 함수를 준다. 문서 주소는 https://shop.example.org/history 다. */
async function withHistoryPage(
  check: (
    read: (
      markup: string,
      command?: object,
    ) => Promise<{
      payment_screen: boolean;
      elements: Element[];
    }>,
  ) => Promise<void>,
) {
  const { chromium } = await import("playwright-core");
  const browser = await chromium.launch({
    executablePath: process.env.TEST_CHROMIUM,
  });
  try {
    const page = await browser.newPage({ offline: true });
    await page.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: "<h1>합성 내역</h1>",
      }),
    );
    await page.goto("https://shop.example.org/history");
    await check(async (markup, command) => {
      await page.setContent(
        `<a href="/history/detail">주문 상세 보기</a>${markup}`,
      );
      return (await page.evaluate(pageExpression(command))) as {
        payment_screen: boolean;
        elements: Element[];
      };
    });
  } finally {
    await browser.close();
  }
}

const effectOf = (elements: Element[], label: string) =>
  String(elements.find((row) => row.label === label)?.effect);

test(
  "이체 화면의 확인과 보내기 단추는 사이트 메뉴가 있거나 제목이 셋 이상이어도 잠근다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    await withHistoryPage(async (read) => {
      const confirm = "<button>확인</button>";
      const wrong: string[] = [];
      for (const [name, markup, label = "확인"] of [
        ["메뉴가 없는 이체 화면", transferSheet()],
        ["안내 제목이 숨은 이체 화면", transferSheet(confirm, " hidden")],
        [
          "단추 이름이 보내기인 이체 화면",
          transferSheet("<button>보내기</button>"),
          "보내기",
        ],
        ["메뉴 옆의 이체 정보 확인", menuWithTransfer],
        ["메뉴 옆의 일반 글 제목", `${siteMenu()}<p>송금 확인</p>${confirm}`],
        ["메뉴 옆의 h4 제목", `${siteMenu()}<h4>송금 확인</h4>${confirm}`],
        ["메뉴 옆의 즉시이체 제목", `${siteMenu()}<h2>즉시이체</h2>${confirm}`],
        [
          "메뉴 옆의 이름 없는 대화 상자",
          `${siteMenu()}<div role="dialog"><p>100,000원을 보낼까요?</p>${confirm}</div>`,
        ],
        [
          "양식 밖의 제출 단추",
          `${siteMenu()}<form id="f"></form><input type="submit" form="f" value="확인">`,
        ],
      ]) {
        const sheet = await read(markup);
        const effect = effectOf(sheet.elements, label);
        if (!sheet.payment_screen || effect !== "locked")
          wrong.push(`${name}: ${sheet.payment_screen} ${effect}`);
      }
      assert.deepEqual(wrong, []);
    });
  },
);

test(
  "정상 사이트 메뉴는 열고, 메뉴의 조건이 하나라도 어긋난 화면은 이체 화면으로 보고 잠근다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    await withHistoryPage(async (read) => {
      const send = '<a href="/send">송금</a>';
      const listed = (items: string) =>
        `<h3>송금</h3><ul><li>${items}</li></ul>`;
      const extra = (markup: string) => siteMenu(undefined, markup);
      const wrong: string[] = [];
      for (const [name, markup] of [
        ["기본 메뉴", siteMenu()],
        [
          "제목이 이체인 메뉴",
          siteMenu('<h3>이체</h3><ul><li><a href="/send">이체</a></li></ul>'),
        ],
        [
          "번호 목록을 쓰는 메뉴",
          siteMenu(`<h3>송금</h3><ol><li>${send}</li></ol>`),
        ],
        [
          "송금하기와 내역, 안내 링크가 있는 메뉴",
          siteMenu(
            listed(
              '<a href="/send">송금하기</a></li><li><a href="/sent">송금 내역</a></li><li><a href="/fee">이체 수수료 안내</a>',
            ),
          ),
        ],
        [
          "숨은 확인 단추가 있는 화면",
          `${siteMenu()}<div hidden><button>확인</button></div>`,
        ],
        [
          "닫힌 대화 상자에 이체 문구가 있는 화면",
          `${siteMenu()}<div role="dialog" hidden>송금할까요?<button>확인</button></div>`,
        ],
        [
          "메뉴 밖에 다른 화면으로 가는 송금 링크가 있는 화면",
          `<header>${send}</header>${siteMenu()}`,
        ],
        [
          "메뉴에 지금 보는 화면으로 가는 링크가 있는 화면",
          extra('<ul><li><a href="/history">결제내역</a></li></ul>'),
        ],
        [
          "메뉴에 다른 화면의 # 자리로 가는 링크가 있는 화면",
          extra('<a href="/shop#best">인기 상품</a>'),
        ],
        ...["hidden", 'style="visibility:hidden"'].map((hide) => [
          `송금 목록에 ${hide} 로 숨긴 글이 있는 메뉴`,
          siteMenu(listed(`${send}<span ${hide}>새 창</span>`)),
        ]),
        [
          "메뉴 밖의 이체 제목이 숨어 있는 화면",
          `${siteMenu()}<h4 hidden>즉시이체</h4><button>다음</button>`,
        ],
        ...["이체 내역", "송금 조회", "이체 수수료 안내"].map((title) => [
          `메뉴 밖에 ${title} 제목이 있는 화면`,
          `${siteMenu()}<h4>${title}</h4><button>다음</button>`,
        ]),
        ...[
          "배송금액",
          "총 배송금액",
          "운송금액",
          "방송금지 목록",
          "종이체인 만들기",
          "아이체중계",
          "어린이체험 상품",
          "어린이체육 교실",
          "발송금지 품목",
          "재발송금지 품목",
          "전송금지 파일",
          "수송금액",
        ].map((title) => [
          `메뉴 밖에 이체와 글자만 겹치는 ${title} 제목이 있는 주문 화면`,
          `${siteMenu()}<h3>${title}</h3><label><input type="radio" name="p">신용카드</label><button>주문 계속</button>`,
        ]),
        ...["배송금지 지역 보기", "어린이체험 담기"].map((label) => [
          `메뉴 밖에 이체와 글자만 겹치는 ${label} 단추가 있는 화면`,
          `${siteMenu()}<button>${label}</button>`,
        ]),
        [
          "이체와 글자만 겹치는 대화 상자가 있는 화면",
          `${siteMenu()}<div role="dialog"><p>배송금액이 바뀌었어요</p><button>닫기</button></div>`,
        ],
        ...[
          "계좌이체",
          "실시간 계좌이체",
          "계좌이체(수수료 없음)",
          "무통장 입금(계좌 이체)",
        ].flatMap((method) =>
          [
            `<label><input type="radio" name="p">${method}</label>`,
            `<label><input type="checkbox">${method}</label>`,
            `<span role="radio">${method}</span>`,
            `<span role="checkbox">${method}</span>`,
          ].map((choice) => [
            `결제 수단을 고르는 주문 화면: ${choice}`,
            `${siteMenu()}${choice}<button>주문 계속</button>`,
          ]),
        ),
        [
          "누르기를 받는 이름표 안에 계좌이체 라디오가 있는 주문 화면",
          `${siteMenu()}<label onclick="return true"><input type="radio" name="p">계좌이체</label><button>주문 계속</button>`,
        ],
        [
          "누르기를 세는 요소가 메뉴를 감싼 화면",
          `<div onclick="return true">${siteMenu()}</div>`,
        ],
      ]) {
        const page = await read(markup);
        const effect = effectOf(page.elements, "주문 상세 보기");
        if (page.payment_screen || !effect.startsWith("link:"))
          wrong.push(`잠겼다: ${name}`);
      }
      const order = await read(
        `${siteMenu()}<label><input type="radio" name="p">계좌이체</label><button>주문 계속</button>`,
        { op: "read", purchaseAssigned: true },
      );
      if (
        order.payment_screen ||
        effectOf(order.elements, "주문 계속") === "locked"
      )
        wrong.push("잠겼다: 구매를 맡긴 탭의 계좌이체 결제 수단");
      const confirmNames = [
        "100,000원 보내기",
        "송금 확정",
        "이체 확인",
        "confirm transfer",
        "확인",
      ];
      for (const [name, markup] of [
        [
          "제목이 송금하기다",
          siteMenu(`<h3>송금하기</h3><ul><li>${send}</li></ul>`),
        ],
        [
          "제목이 둘뿐이다",
          `<div><div>${listed(send)}</div><div><h3>카드</h3></div></div>`,
        ],
        [
          "제목 셋 가운데 하나가 숨어 있다",
          `<div><div>${listed(send)}</div><h3>카드</h3><h3 hidden>쇼핑</h3></div>`,
        ],
        ["양식 안에 있다", `<form>${siteMenu()}</form>`],
        ["dialog 안에 있다", `<dialog open>${siteMenu()}</dialog>`],
        ["role=dialog 안에 있다", `<div role="dialog">${siteMenu()}</div>`],
        [
          "role=alertdialog 안에 있다",
          `<div role="alertdialog">${siteMenu()}</div>`,
        ],
        [
          "목록이 ul 이나 ol 이 아니다",
          siteMenu(`<h3>송금</h3><div>${send}</div>`),
        ],
        [
          "목록에 링크가 없다",
          `<header>${send}</header>${siteMenu(listed(""))}`,
        ],
        [
          "목록에 링크가 아닌 글이 있다",
          siteMenu(listed(`${send} 홍길동 100,000원`)),
        ],
        ["select 가 있다", extra("<select></select>")],
        ["textarea 가 있다", extra("<textarea></textarea>")],
        ["form 이 있다", extra("<form></form>")],
        ["role=link 가 있다", extra('<span role="link">다음</span>')],
        ["role=tab 이 있다", extra('<span role="tab">다음</span>')],
        ["role=textbox 가 있다", extra('<div role="textbox">1</div>')],
        ["contenteditable 이 있다", extra("<div contenteditable>1</div>")],
        ["javascript: 링크가 있다", extra('<a href="javascript:;">다음</a>')],
        [
          "같은 문서의 다른 자리로 가는 링크가 있다",
          extra('<a href="/history#step2">다음</a>'),
        ],
        ...confirmNames.flatMap((label) => [
          [
            `메뉴 안에 ${label} 링크가 있다`,
            extra(`<a href="/next">${label}</a>`),
          ],
          [
            `메뉴 밖에 ${label} 링크가 있다`,
            `${siteMenu()}<a href="/next">${label}</a>`,
          ],
        ]),
        [
          "메뉴 밖에 송금하기 링크가 있다",
          `${siteMenu()}<a href="/next">송금하기</a>`,
        ],
        [
          "메뉴 밖의 송금 링크가 스크립트로 움직인다",
          `${siteMenu()}<a href="/send" onclick="return false">송금</a>`,
        ],
        [
          "메뉴 밖의 송금 링크가 같은 문서로 간다",
          `${siteMenu()}<a href="/history#send">송금</a>`,
        ],
        ...["button", "tab"].map((role) => [
          `메뉴 밖의 송금 링크가 role=${role} 이다`,
          `${siteMenu()}<a role="${role}" href="/run">송금</a>`,
        ]),
        [
          "메뉴 밖의 송금 링크가 javascript: 로 움직인다",
          `${siteMenu()}<a href="javascript:;">송금</a>`,
        ],
        [
          "메뉴의 송금 링크가 지금 보는 화면으로 간다",
          siteMenu(listed('<a href="/history">송금</a>')),
        ],
        [
          "메뉴 밖에 onclick 만 있는 확인 요소가 있다",
          `${siteMenu()}<div onclick="return false">확인</div>`,
        ],
        ...["즉시이체", "예약이체"].map((method) => [
          `메뉴 밖에 ${method} 라디오가 있다`,
          `${siteMenu()}<label><input type="radio" name="p">${method}</label><button>다음</button>`,
        ]),
        [
          "메뉴 밖에 이체에 동의하는 체크박스가 있다",
          `${siteMenu()}<label><input type="checkbox">계좌이체에 동의</label><button>다음</button>`,
        ],
        ...["다음", "승인", "완료"].flatMap((button) => [
          [
            `메뉴 밖의 즉시이체 제목 아래에 ${button} 단추가 있다`,
            `${siteMenu()}<h2>즉시이체</h2><p>100,000원</p><button>${button}</button>`,
          ],
          [
            `메뉴 밖의 h4 송금 제목 아래에 ${button} 단추가 있다`,
            `${siteMenu()}<h4>송금</h4><p>100,000원</p><button>${button}</button>`,
          ],
          [
            `메뉴 밖의 role=heading 송금 정보 제목 아래에 ${button} 단추가 있다`,
            `${siteMenu()}<div role="heading">송금 정보</div><p>100,000원</p><button>${button}</button>`,
          ],
        ]),
        ...["h5", "h6", "legend"].map((tag) => [
          `메뉴 밖의 ${tag} 제목이 송금을 알린다`,
          `${siteMenu()}<${tag}>송금 정보</${tag}><button>다음</button>`,
        ]),
        [
          "대화 상자의 이름만 송금을 알린다",
          `${siteMenu()}<div role="dialog" aria-label="송금 정보"><p>100,000원</p><button>다음</button></div>`,
        ],
        [
          "메뉴 밖의 영어 제목이 이체를 알린다",
          `${siteMenu()}<h4>Transfer money</h4><button>Next</button>`,
        ],
        ...["자동이체", "실시간이체", "해외송금"].map((title) => [
          `메뉴 밖의 붙여 쓴 ${title} 제목이 있다`,
          `${siteMenu()}<h4>${title} 신청</h4><button>다음</button>`,
        ]),
        // 앞에 처음 보는 말이 붙어도 이체로 본다. 글자만 겹치는 말과 함께 있어도 같다
        ...[
          "국제송금",
          "일괄이체",
          "대량이체",
          "연락처송금",
          "지연이체",
          "당발송금",
          "타발송금",
          "환전송금",
          "충전송금",
          "지방송금",
          "선배송금",
          "CMS이체",
          "이체중계좌",
          "아이체중계좌",
          "종이체인증",
          "배송금액과 국제송금",
        ].flatMap((word) =>
          [
            `<h2>${word}</h2><button>다음</button>`,
            `<button>${word} 진행</button>`,
            `<div role="dialog"><p>${word}</p><button>다음</button></div>`,
            `<div><template shadowrootmode="open"><p>${word}</p><button>다음</button></template></div>`,
            `<div><iframe srcdoc="<p>${word}</p><button>다음</button>"></iframe></div>`,
          ].map((screen) => [
            `메뉴 밖에 이체 낱말이 있다: ${screen}`,
            `${siteMenu()}${screen}`,
          ]),
        ),
        [
          "메뉴 밖에 지금 화면으로 가는 이체 실행 링크가 있다",
          `${siteMenu()}<a href="/history">이체 실행</a>`,
        ],
        [
          "제목이 aria-label 로만 송금을 알린다",
          `${siteMenu()}<h4 aria-label="송금">단계 2</h4><button>다음</button>`,
        ],
        [
          "메뉴 밖에 계좌이체 단추가 있다",
          `${siteMenu()}<button>계좌이체</button>`,
        ],
        [
          "메뉴 밖에 이체를 실행하는 # 링크가 있다",
          `${siteMenu()}<a href="#run">이체 실행</a>`,
        ],
        [
          "이체 내역을 확인하라는 제목이 있다",
          `${siteMenu()}<h4>이체 내역을 확인해 주세요</h4><button>다음</button>`,
        ],
        [
          "aria-modal 창이 이체를 알린다",
          `${siteMenu()}<div aria-modal="true"><p>이체를 진행합니다</p><button>네</button></div>`,
        ],
        [
          "본문이 보내겠는지 묻는다",
          `${siteMenu()}<p>이대로 보내시겠어요?</p><button>네</button>`,
        ],
        [
          "메뉴 없이 금액이 앞에 붙은 보내기 단추가 있다",
          "<button>100,000원 보내기</button>",
        ],
        [
          "메뉴 없이 금액이 뒤에 붙은 보내기 단추가 있다",
          "<button>보내기 100,000원</button>",
        ],
        [
          "메뉴 밖에 이체 낱말이 든 단추가 있다",
          `${siteMenu()}<button>즉시이체 실행</button>`,
        ],
        [
          "메뉴 밖의 단추가 그림으로만 확인이라고 적혀 있다",
          `${siteMenu()}<button><img alt="확인" width="40" height="20"></button>`,
        ],
        [
          "메뉴 밖에 이체 금액 칸이 있다",
          `${siteMenu()}<input aria-label="이체 금액">`,
        ],
        [
          "대화 상자가 이체를 알리고 단추 이름이 확정 이름이 아니다",
          `${siteMenu()}<div role="dialog"><p>이체를 진행합니다</p><button>네</button></div>`,
        ],
        [
          "본문이 보낼지 묻고 단추 이름이 확정 이름이 아니다",
          `${siteMenu()}<p>홍길동님께 100,000원을 보낼까요?</p><button>네</button>`,
        ],
      ]) {
        const page = await read(markup);
        const effect = effectOf(page.elements, "주문 상세 보기");
        if (!page.payment_screen || effect !== "locked")
          wrong.push(`열렸다: ${name}`);
      }
      assert.deepEqual(wrong, []);
    });
  },
);

test(
  "이체 화면의 확인 단추는 일반 승인이나 읽기용 누르기로 요청해도 누르지 않고, 정상 메뉴 화면의 주문 상세는 연다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium, selectors } = await import("playwright-core");
    const engine = "fostransferlock";
    await selectors.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({ offline: true });
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<h1>합성 내역</h1>",
        }),
      );
      const page = await context.newPage();
      const session = await context.newCDPSession(page);
      const driver = playwrightDriver(page, session, engine);
      await page.goto("https://shop.example.org/history");
      const show = async (markup: string) => {
        await page.setContent(markup);
        await page.evaluate(() => {
          document.title = "";
          document.addEventListener("click", () => {
            document.title = "눌렀다";
          });
        });
        const seen = (await driver.read()) as {
          url: string;
          document: string;
          elements: Element[];
        };
        return { seen, rows: screenRows(seen, publicUrl) };
      };
      for (const [name, markup, label = "확인"] of [
        ["메뉴가 없는 이체 화면", transferSheet()],
        ["메뉴 옆의 이체 정보 확인", menuWithTransfer],
        [
          "메뉴 옆의 즉시이체 제목과 다음 단추",
          `${siteMenu()}<h2>즉시이체</h2><p>100,000원</p><button>다음</button>`,
          "다음",
        ],
        [
          "메뉴 옆의 h4 송금 제목과 승인 단추",
          `${siteMenu()}<h4>송금</h4><p>100,000원</p><button>승인</button>`,
          "승인",
        ],
      ]) {
        const { seen, rows } = await show(markup);
        const row = rows.find((each) => each.label === label)!;
        // 잠기지 않은 화면에서 만들어지는 누르기 요청이다. 사람 몫 표시를 뺀 대상도 보낸다
        for (const extra of [{ effect: "approved" }, { effect: "write" }]) {
          for (const human of [row.human, false]) {
            const step = {
              action: "click",
              target: { ...targetRow(row), human },
              ...extra,
            };
            // 읽은 뒤 사람 몫으로 바뀐 대상은 page_changed 로 거절한다
            const done = await run(driver, {
              ...request([step]),
              document: seen.document,
              documentUrl: seen.url,
            }).then(
              (result) => result.done,
              (error) => {
                assert.equal(error.code, "page_changed", name);
                return 0;
              },
            );
            assert.equal(done, 0, `${name} ${extra.effect}`);
          }
        }
        // 이름이 확정 이름이면 사람 몫으로 표시하고, 아니면 화면 전체 잠금으로 막는다
        assert.equal(effectOf(seen.elements, label), "locked", name);
        if (label === "확인") assert.equal(row.reason, "payment", name);
        assert.equal(await page.title(), "", name);
      }

      const { seen, rows } = await show(
        `<a href="/history/detail">주문 상세 보기</a>${siteMenu()}`,
      );
      const detail = rows.find((each) => each.label === "주문 상세 보기")!;
      const opened = await run(driver, {
        ...request([
          {
            action: "goto",
            target: targetRow(detail),
            href: detail.href,
            free: true,
            effect: effectOf(seen.elements, "주문 상세 보기"),
          },
        ]),
        document: seen.document,
        documentUrl: seen.url,
      });
      assert.equal(opened.done, 1);
      assert.equal(page.url(), "https://shop.example.org/history/detail");
    } finally {
      await browser.close();
    }
  },
);

test(
  "결제 링크 안팎을 단추처럼 꾸민 요소는 사람 몫으로 두고, 주문서 신호가 하나라도 있으면 메뉴로 보지 않고 화면을 잠근다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({ offline: true });
      const engine = "fospaywrapped";
      await context.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<h1>합성 화면</h1>",
        }),
      );
      const page = await context.newPage();
      const session = await context.newCDPSession(page);
      const driver = playwrightDriver(page, session, engine);
      await page.goto("https://shop.example.org/page");
      type Sheet = {
        url: string;
        document: string;
        payment_screen: boolean;
        elements: Element[];
      };
      const pay = "document.title='paid'";
      // 결제 표시가 바깥 링크에만 있던 모양이다. 안쪽을 눌러도 바깥 링크의 결제가 실행된다
      for (const markup of [
        `<a href="#" onclick="${pay}"><span role="link" tabindex="0">결제</span></a>`,
        `<a href="#" onclick="${pay}"><span role="tab" tabindex="0">결제</span></a>`,
        `<nav><a href="#" onclick="${pay}"><span role="link" tabindex="0">결제</span></a></nav>`,
        `<nav><a href="#" aria-label="결제" onclick="${pay}"><span role="tab" tabindex="0">19,900원</span></a></nav>`,
        `<span role="link" tabindex="0" onclick="${pay}">결제</span>`,
        `<span role="tab" tabindex="0" onclick="${pay}">결제</span>`,
      ]) {
        await page.setContent(`${markup}<button>다른 단추</button>`);
        const sheet = (await driver.read()) as Sheet;
        assert.equal(sheet.payment_screen, true, markup);
        const rows = screenRows(sheet, publicUrl).filter(
          (row) => row.label !== "다른 단추",
        );
        assert.ok(rows.length > 0, markup);
        for (const row of rows) {
          assert.equal(row.human, true, `${markup} ${row.ref}`);
          const refused = await run(driver, {
            ...request([
              { action: "click", target: targetRow(row), effect: "approved" },
            ]),
            document: sheet.document,
            documentUrl: sheet.url,
          });
          assert.equal(refused.done, 0, markup);
        }
        assert.notEqual(await page.title(), "paid", markup);
      }

      // 내비게이션 안의 결제 링크라도 주문서 신호가 있으면 화면 전체를 잠근다
      const menu = '<nav><a href="#">결제</a></nav>';
      for (const markup of [
        "<h2>주문하기</h2>",
        "<h2>배송지 및 결제수단</h2>",
        "<h2>주문 확인</h2>",
        '<label><input type="radio" name="pay">무통장입금</label>',
        '<input type="radio" name="pay" style="display:none"><b>간편결제</b>',
        '<input type="radio" name="pay" style="width:0;height:0;margin:0;appearance:none"><b>머니</b>',
        "<select><option>문 앞에 놓아 주세요</option></select>",
      ]) {
        await page.setContent(`${menu}${markup}<button>다음</button>`);
        const sheet = (await driver.read()) as Sheet;
        assert.equal(sheet.payment_screen, true, markup);
        assert.equal(
          sheet.elements.find((row) => row.label === "다음")?.effect,
          "locked",
          markup,
        );
      }

      // 내비게이션도 내역 제목도 없으면 메뉴인지 알 수 없어 잠그고, 내역 제목이 있으면 링크 하나만 보호한다
      const link = '<a href="#">결제</a><a href="/detail">주문 상세 보기</a>';
      await page.setContent(link);
      assert.equal(((await driver.read()) as Sheet).payment_screen, true);
      await page.setContent(`<h2>결제 내역</h2>${link}`);
      const history = (await driver.read()) as Sheet;
      assert.equal(history.payment_screen, false);
      assert.equal(
        screenRows(history, publicUrl).find((row) => row.label === "결제")
          ?.human,
        true,
      );
      // 도움말의 탭 묶음에 있는 "결제" 와 "이체" 탭은 확정 단추가 아니다
      await page.setContent(
        '<div role="tablist"><span role="tab" tabindex="0">결제</span><span role="tab" tabindex="0">이체</span></div>',
      );
      const tabs = (await driver.read()) as Sheet;
      assert.equal(tabs.payment_screen, false);
      assert.deepEqual(
        screenRows(tabs, publicUrl).map((row) => row.human),
        [false, false],
      );
    } finally {
      await browser.close();
    }
  },
);

/** 단계 표시와 회차, 좌석, 결제로 넘어가는 링크를 한 화면에 둔 예매 화면이다. 결제 단계의 칸은 마지막에만 보인다. */
const bookingPage = `<ol><li>상영시간</li><li>인원/좌석</li><li>결제</li></ol>
  <div id="time"><a href="#" onclick="step('seat')">14:15</a><a href="#" onclick="step('seat')">인원/좌석 선택</a></div>
  <div id="seat" hidden><p>성인 <b id="count">0</b>명</p><button type="button" onclick="add()">성인 늘리기</button>
    <a href="#" onclick="pick(this)">F11</a><a href="#" onclick="pick(this)">F12</a></div>
  <div id="pay" hidden><h2>결제 수단</h2><label><input type="radio" name="method">카드</label>
    <label><input type="checkbox">결제 동의</label><button type="button" onclick="window.paid=1">결제하기</button></div>
  <footer>합계 <b id="total">0원</b> <a id="next" href="#" onclick="window.went=1;step('pay')">결제하기</a></footer>
  <script>
    const at = (id) => document.getElementById(id);
    function step(name) {
      for (const id of ["time", "seat", "pay"]) at(id).hidden = id !== name;
      at("next").hidden = name === "pay";
    }
    function add() { at("count").textContent = "1"; }
    function pick(seat) { seat.setAttribute("aria-label", seat.textContent + " 선택됨"); at("total").textContent = "16,000원"; }
  </script>`;

type Booking = {
  url: string;
  document: string;
  payment_screen: boolean;
  payment_rule?: string;
  elements: Element[];
};

async function withBookingPage(
  check: (
    page: import("playwright-core").Page,
    read: (purchaseAssigned?: boolean) => Promise<Booking>,
    press: (label: string, effect?: string) => Promise<number>,
  ) => Promise<void>,
) {
  const { chromium, selectors } = await import("playwright-core");
  const engine = "fosbooking" + Math.random().toString(36).slice(2);
  await selectors.register(
    engine,
    { content: selectorEngine() },
    { contentScript: true },
  );
  const browser = await chromium.launch({
    executablePath: process.env.TEST_CHROMIUM,
  });
  try {
    const context = await browser.newContext({ offline: true });
    await context.route("**/*", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: "<!doctype html><title>예매</title>" + bookingPage,
      }),
    );
    const page = await context.newPage();
    const driver = playwrightDriver(
      page,
      await context.newCDPSession(page),
      engine,
    );
    await page.goto("https://tickets.example.org/booking");
    const read = async (purchaseAssigned = false) =>
      (await page.evaluate(
        pageExpression({ op: "read", purchaseAssigned }),
      )) as Booking;
    await check(page, read, async (label, effect = "write") => {
      const seen = (await driver.read()) as Booking;
      const row = screenRows(seen, publicUrl).find(
        (each) => each.label === label,
      )!;
      assert.ok(row, label);
      return (
        await run(driver, {
          ...request([{ action: "click", target: targetRow(row), effect }]),
          document: seen.document,
          documentUrl: seen.url,
        })
      ).done;
    });
  } finally {
    await browser.close();
  }
}

test(
  "예매 화면에 결제로 넘어가는 단추가 미리 보여도 회차와 인원, 좌석을 고르고 그 단추 하나만 누르지 못한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    await withBookingPage(async (page, read, press) => {
      const time = await read();
      assert.equal(time.payment_screen, false, time.payment_rule);
      // 구매를 맡긴 읽기와 맡기지 않은 읽기가 같은 단추를 다르게 적으면 서버가 화면이 바뀌었다고 거절한다
      const named = (seen: Booking) =>
        seen.elements.find((row) => row.label === "인원/좌석 선택");
      assert.deepEqual(named(time), named(await read(true)));
      assert.equal(await press("인원/좌석 선택"), 1);
      const seat = await read();
      assert.equal(seat.payment_screen, false, seat.payment_rule);
      const pay = seat.elements.find((row) => row.label === "결제하기")!;
      assert.equal(pay.human_only, true);
      assert.equal(pay.reason, "payment");
      assert.equal(await press("성인 늘리기"), 1);
      assert.equal(await press("F12"), 1);
      assert.match(await page.locator("body").innerText(), /합계 16,000원/);
      // 낼 금액이 생기면 화면 전체를 다시 잠근다
      const due = await read();
      assert.equal(due.payment_rule, "payment_submit:due");
      assert.equal(await press("F11"), 0);
      for (const effect of ["write", "approved", "delegated"])
        assert.equal(await press("결제하기", effect), 0, effect);
      assert.equal(await page.evaluate("window.went ?? 0"), 0);
    });
  },
);

test(
  "예매의 결제 수단 화면으로 넘어가면 구매를 맡기지 않은 비서는 동의 칸과 제출 단추를 모두 누르지 못한다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    await withBookingPage(async (page, read, press) => {
      await page.evaluate("step('pay')");
      const sheet = await read();
      assert.equal(sheet.payment_screen, true);
      assert.ok(sheet.elements.every((row) => row.effect === "locked"));
      for (const label of ["결제 동의", "결제하기"])
        assert.equal(await press(label), 0, label);
      assert.equal(await page.evaluate("window.paid ?? 0"), 0);
    });
  },
);

test(
  "결제 단추와 함께 주문서 신호가 하나라도 보이면 화면 전체를 잠그고 어느 규칙인지 정해 둔 코드로 알린다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    await withHistoryPage(async (read) => {
      const pay = '<a href="#">결제하기</a>';
      const wrong: string[] = [];
      for (const [markup, rule] of [
        [
          `<h2>결제 수단</h2>${pay}`,
          "payment_submit:payment_area,order_signal,no_total",
        ],
        [`<h2>주문 확인</h2>${pay}`, "payment_submit:order_signal,no_total"],
        [
          `<label><input type="radio" style="display:none">간편결제</label>${pay}`,
          "payment_submit:choice,no_total",
        ],
        [`<input type="password">${pay}`, "payment_submit:secret,no_total"],
        [
          '<a href="#">16,000원 결제하기</a>',
          "payment_submit:amount,no_total,due",
        ],
        [
          '<form action="/next"><button>결제하기</button></form>',
          "payment_submit:form,no_total",
        ],
        [`<div role="dialog">${pay}</div>`, "payment_submit:dialog,no_total"],
        // 낼 금액이 0원인지 알 수 없거나, 금액이 있거나, 확인 창이 떠 있다
        [pay, "payment_submit:no_total"],
        [`<p>합계 0원</p>${pay}`, "payment_submit:no_total"],
        ["<a href='#'>0원 결제하기</a>", "payment_submit:no_total"],
        [`<p>합계 16,000원 ${pay}</p>`, "payment_submit:due"],
        [`<p>합계 1 6 , 0 0 0 원 ${pay}</p>`, "payment_submit:due"],
        [`<p>합계 0원 ${pay}</p><p>성인 16,000원</p>`, "payment_submit:due"],
        [
          `<p>합계 0원 ${pay}</p><p>정가 ￦１６０００</p>`,
          "payment_submit:due",
        ],
        [
          `<p>합계 0원 ${pay}</p><div role="alertdialog">예매할까요?<button>확인</button></div>`,
          "payment_submit:dialog",
        ],
        [
          `<form action="/next">합계 0원 <button type="button">결제하기</button><button>확인</button></form>`,
          "payment_submit:form",
        ],
        ["<button>10,000원 송금하기</button>", "transfer_submit"],
        [
          '<h2>결제 정보</h2><input autocomplete="cc-number">',
          "payment_area:secret,choice",
        ],
      ]) {
        const sheet = (await read(markup)) as unknown as Booking;
        if (!sheet.payment_screen || sheet.payment_rule !== rule)
          wrong.push(
            `${markup}: ${sheet.payment_screen} ${sheet.payment_rule}`,
          );
        if (effectOf(sheet.elements, "주문 상세 보기") !== "locked")
          wrong.push(`잠기지 않았다: ${markup}`);
      }
      // 합계가 0원인 것이 보이면 결제 단추와 합계 줄만 막는다. 아직 보이지 않는 결제 단계의 칸은 세지 않는다
      for (const markup of [
        `<p>합계 0원 ${pay}</p>`,
        `<p>총합계 <b>0</b> 원 ${pay}</p>`,
        `<div hidden><h2>결제 수단</h2><input type="radio"><select><option>카드</option></select>9,000원</div><p>합계 0원 ${pay}</p>`,
      ]) {
        const page = (await read(markup)) as unknown as Booking;
        if (page.payment_screen || page.payment_rule)
          wrong.push(`잠겼다: ${markup} ${page.payment_rule}`);
        if (page.elements.at(-1)?.reason !== "payment")
          wrong.push(`결제 단추가 열렸다: ${markup}`);
      }
      // 결제 단추를 감싼 요소를 눌러도 가운데의 결제 단추가 눌린다
      const wrapped = await read(
        `<p>합계 0원 <span role="button">이번 예매 ${pay}</span></p><button>다른 단추</button>`,
      );
      assert.deepEqual(
        wrapped.elements.slice(1).map((row) => !!row.human_only),
        [true, true, false],
      );
      assert.deepEqual(wrong, []);
    });
  },
);

test(
  "좌석처럼 이름이 비슷한 단추가 수백 개여도 그 뒤의 다른 단추를 목록에서 찾아 누른다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    await withBookingPage(async (page, read, press) => {
      const names = (seen: Booking) => seen.elements.map((row) => row.label);
      const menus = Array.from({ length: 20 }, (_, n) =>
        String.fromCharCode(0xac00 + n * 28),
      );
      const other = (count: number) =>
        Array.from(
          { length: count },
          (_, n) => `<a href="#">${String.fromCharCode(0xb098 + n)} 안내</a>`,
        ).join("");
      const seats = (tag: string, name: (n: number) => string) =>
        Array.from({ length: 289 }, (_, n) =>
          tag === "a"
            ? `<a href="#" onclick="window.seat=this.textContent">${name(n)}</a>`
            : `<button type="button" onclick="window.seat=this.textContent">${name(n)}</button>`,
        ).join("");
      const row = (n: number) =>
        String.fromCharCode(65 + Math.floor(n / 17)) + ((n % 17) + 1);
      const show = (body: string) =>
        page.locator("body").evaluate((node, html) => {
          node.innerHTML = html;
        }, body);
      const head = menus.map((name) => `<a href="#">${name}</a>`).join("");
      for (const [kind, block] of [
        ["숫자만 적힌 링크", seats("a", (n) => String((n % 17) + 1))],
        ["줄과 번호가 적힌 단추", seats("button", row)],
        [
          "글이 섞인 단추",
          seats("button", (n) => `${row(n)[0]}열 ${(n % 17) + 1}번`),
        ],
      ])
        for (const [tag, next] of [
          ["링크", '<a href="#" onclick="window.moved=1">인원/좌석 선택</a>'],
          [
            "단추",
            '<p>회차</p><button type="button" onclick="window.moved=1">인원/좌석 선택</button>',
          ],
        ])
          await t.test(`${kind} 뒤의 ${tag}`, async () => {
            await page.evaluate("window.moved = 0");
            await show(
              head +
                block +
                next +
                '<p>합계 0원 <a href="#">결제하기</a></p>' +
                "<button>닫기</button>" +
                other(60),
            );
            // 앞 읽기가 단추 이름을 기억한 뒤에도 같은 목록이어야 한다
            for (let i = 0; i < 3; i++) {
              const seen = await read();
              const listed = names(seen);
              assert.ok(listed.includes("인원/좌석 선택"), `${i}`);
              assert.ok(listed.includes("닫기"));
              assert.deepEqual(listed.slice(0, 20), menus);
              assert.ok(listed.filter((name) => /\d/.test(name)).length >= 65);
              assert.equal(
                seen.elements.filter((each) => !each.human_only).length,
                150,
              );
              const pay = seen.elements.find(
                (each) => each.label === "결제하기",
              );
              assert.deepEqual(
                [pay?.human_only, pay?.reason],
                [true, "payment"],
              );
              assert.equal(
                (seen as unknown as { elements_truncated: boolean })
                  .elements_truncated,
                true,
              );
            }
            assert.equal(await press("인원/좌석 선택"), 1);
            assert.equal(await page.evaluate("window.moved"), 1);
            for (const effect of ["write", "approved", "delegated"])
              assert.equal(await press("결제하기", effect), 0, effect);
          });
      // 극장 이름처럼 저마다 다른 목록이 먼저 자리를 거의 다 쓰거나 넘친 화면이다
      for (const count of [145, 200])
        await t.test(`다른 단추 ${count}개와 좌석 93개 뒤`, async () => {
          await page.evaluate("window.moved = 0");
          await show(
            other(count) +
              Array.from(
                { length: 93 },
                (_, n) => `<a href="#">${(n % 17) + 1}</a>`,
              ).join("") +
              '<a href="#" onclick="window.moved=1">인원/좌석 선택</a>' +
              "<button>닫기</button>",
          );
          const seen = await read();
          assert.equal(seen.elements.length, 150);
          assert.ok(names(seen).includes("인원/좌석 선택"));
          assert.equal(await press("인원/좌석 선택"), 1);
          assert.equal(await page.evaluate("window.moved"), 1);
        });
      await t.test("목록에 남은 좌석은 그대로 누른다", async () => {
        await show(head + seats("button", row) + "<button>닫기</button>");
        assert.equal(await press("A7"), 1);
        assert.equal(await page.evaluate("window.seat"), "A7");
      });
      await t.test(
        "이름이 저마다 다른 긴 목록은 지금처럼 앞에서부터 상한까지 보인다",
        async () => {
          await show(other(400) + "<button>처음 보는 단추</button>");
          const listed = (await read()).elements;
          assert.equal(listed.length, 150);
          assert.equal(listed.at(-1)?.ref, "e150");
        },
      );
    });
  },
);

test(
  "목록에서 잘린 좌석을 이름으로 찾아 누르고, 찾은 결제 단추와 비밀 칸은 여전히 다루지 못한다",
  { skip: !process.env.TEST_CHROMIUM },
  async (t) => {
    await withBookingPage(async (page, _read, press) => {
      const session = await page.context().newCDPSession(page);
      const read = async (find?: string, assigned = false) =>
        (
          await readScreen(
            page,
            session,
            page.url(),
            { ownedSites: [], pluginTabs: [] } as never,
            null,
            new AbortController().signal,
            assigned,
            find,
          )
        ).page as unknown as Booking;
      const labelled = (seen: Booking, label: string) =>
        seen.elements.filter((row) => row.label === label);
      const seat = (name: string) =>
        `<button type="button" onclick="window.seat=this.textContent">${name}</button>`;
      const seats = Array.from({ length: 289 }, (_, n) =>
        seat(String.fromCharCode(65 + Math.floor(n / 17)) + ((n % 17) + 1)),
      ).join("");
      const head = Array.from(
        { length: 100 },
        (_, n) => `<a href="#">${String.fromCharCode(0xb098 + n)} 안내</a>`,
      ).join("");
      const show = async (tail: string) => {
        await page.goto("https://tickets.example.org/booking");
        await page.locator("body").evaluate((node, html) => {
          node.innerHTML = html;
        }, tail);
      };

      await t.test("좌석 289개에서 H11 을 찾아 누른다", async () => {
        await show(head + seats);
        assert.equal(labelled(await read(), "H11").length, 0);
        const found = await read("h11");
        assert.equal(labelled(found, "H11").length, 1);
        assert.equal(found.elements.length, 150);
        // 서버가 누르기 전에 찾는 이름 없이 다시 읽어도 같은 번호로 남는다
        assert.deepEqual(
          labelled(await read(), "H11").map((row) => row.ref),
          labelled(found, "H11").map((row) => row.ref),
        );
        assert.equal(labelled(await read(undefined, true), "H11").length, 1);
        assert.equal(await press("H11"), 1);
        assert.equal(await page.evaluate("window.seat"), "H11");
        // 다른 이름을 찾으면 앞에서 찾은 것은 놓는다
        const next = await read("J3");
        assert.equal(labelled(next, "J3").length, 1);
        assert.equal(labelled(next, "H11").length, 0);
        assert.equal(await press("J3"), 1);
        assert.equal(await page.evaluate("window.seat"), "J3");
      });
      await t.test("이름이 같은 좌석은 모두 돌려준다", async () => {
        await show(
          head +
            Array.from({ length: 289 }, (_, n) =>
              seat(`${(n % 17) + 1}번`),
            ).join(""),
        );
        assert.equal(labelled(await read("7번"), "7번").length, 17);
      });
      await t.test("찾는 이름을 정규식으로 풀지 않는다", async () => {
        await show(head + seats + seat("별.*표"));
        const plain = (await read()).elements.map((row) => row.ref);
        assert.deepEqual(
          (await read("H1[0-9]")).elements.map((row) => row.ref),
          plain,
        );
        assert.equal(labelled(await read(".*"), "별.*표").length, 1);
      });
      await t.test("찾은 결제 단추와 비밀 칸은 사람 몫이다", async () => {
        await show(
          head +
            seats +
            '<a href="#" onclick="window.paid=1">결제하기</a><input type="password" aria-label="비밀번호">',
        );
        const pay = labelled(await read("결제하기"), "결제하기");
        assert.deepEqual(
          pay.map((row) => [row.human_only, row.reason]),
          [[true, "payment"]],
        );
        for (const effect of ["write", "approved", "delegated"])
          assert.equal(await press("결제하기", effect), 0, effect);
        assert.equal(await page.evaluate("window.paid ?? 0"), 0);
        const secret = labelled(await read("비밀번호"), "비밀번호");
        assert.deepEqual(
          secret.map((row) => [row.human_only, row.reason]),
          [[true, "secret"]],
        );
      });
      await t.test("결제 화면은 찾아도 잠긴 채다", async () => {
        await show(
          `<h2>결제 수단</h2><label><input type="radio" name="m">카드</label>${head}${seats}<button type="button" onclick="window.paid=1">결제하기</button>`,
        );
        const sheet = await read("결제하기");
        assert.equal(sheet.payment_screen, true);
        assert.equal(labelled(sheet, "결제하기")[0].reason, "payment");
        assert.equal(labelled(await read("H11"), "H11")[0].effect, "locked");
        assert.equal(await press("H11"), 0);
        assert.equal(await press("결제하기"), 0);
        assert.equal(await page.evaluate("window.paid ?? 0"), 0);
      });
    });
  },
);
