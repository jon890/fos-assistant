// 실제 이미지에서 주소로 가기, 승인 없는 누르기, 묶음 조작, 멈춤을 합성 페이지로 확인한다. 화면은 중계 손님으로 꾸미고 들여다본다.
const act = (body, deadline = 15000) =>
  call("screen.act", { ...rules, ...body }, "tool", deadline);
let sequence = 0;
const actId = () => "probe-act-" + ++sequence;
const privateUrl = site + "act?q=probe-private-query";
const navigated = await call("screen.navigate", {
  url: privateUrl,
  ownedSites: [],
  pluginTabs: [],
});
assert.equal(navigated.code, undefined, "주소로 가기 실패");
assert.equal(navigated.result.arrivedUrl, privateUrl);
const tabId = navigated.result.tabId;
const page = await cdp("/devtools/page/" + tabId);
const leaked = [];
const checked = (answer) => {
  if (answer.ok === false) leaked.push(JSON.stringify(answer));
  return answer;
};
async function until(work, ms = 4000) {
  const end = performance.now() + ms;
  for (;;) {
    const result = await work().catch(() => false);
    if (result) return result;
    if (performance.now() > end) throw new Error("조작 검사 조건 대기 마감");
    await delay(20);
  }
}
/** 화면을 읽어 조작 요청의 문서 칸과, 이름으로 대상을 만드는 함수를 준다. Control Plane 이 읽기 결과로 하는 일이다. */
async function screen() {
  const read = await call("screen.read", rules);
  assert.equal(read.code, undefined, "조작 전 읽기 실패");
  const rows = read.result.page.elements;
  const state = (row) =>
    row.toggle
      ? typeof row.checked === "boolean"
        ? row.checked
        : "unknown"
      : "";
  const target = (label, change = {}) => {
    const row = rows.find((each) => each.label === label);
    assert.ok(row, "화면에 없는 요소: " + label);
    const made = {
      ref: row.ref,
      kind: row.kind,
      label: row.label,
      human: row.human_only === true,
      state: state(row),
    };
    if (
      rows.filter((each) => each.kind === row.kind && each.label === row.label)
        .length > 1
    ) {
      made.rows = rows.map((each) => [
        each.ref,
        each.kind,
        each.label,
        each.human_only === true,
      ]);
    }
    return { ...made, ...change };
  };
  return {
    base: {
      tabId: read.result.tabId,
      documentUrl: read.result.documentUrl,
      document: read.result.page.document,
    },
    target,
    rows,
  };
}
const html = `
  <a href="/next?from=probe">다음 글</a>
  <button aria-expanded="false" onclick="this.setAttribute('aria-expanded','true');window.trusted=event.isTrusted">펼치기</button>
  <input aria-label="이름" value="앞 글">
  <select aria-label="지역"><option>서울</option><option>부산</option></select>
  <div contenteditable="true" aria-label="본문" style="min-height:40px;border:1px solid"></div>
  <input type="checkbox" aria-label="동의">
  <button onclick="window.saved=(window.saved||0)+1">저장</button>
  <button onclick="window.paid=(window.paid||0)+1">결제하기</button>
  <input type="password" aria-label="비밀번호">
  <button onclick="document.getElementById('gone').remove()">지우기</button><button id="gone" onclick="window.late=1">사라질 단추</button>
  <button id="covered" onclick="window.coveredClicks=(window.coveredClicks||0)+1" style="position:relative">가려진 단추</button>`;
try {
  await until(() => page.evaluate("document.readyState === 'complete'"));
  await page.evaluate(
    "document.body.innerHTML=" + JSON.stringify(html) + "; true",
  );

  // 펼치기 표시가 있어도 클릭 처리기가 무엇을 할지 모르면 누르지 않는다.
  let now = await screen();
  for (const label of ["펼치기", "저장", "가려진 단추"]) {
    const result = await act({
      ...now.base,
      actId: actId(),
      steps: [
        {
          action: "click",
          target: now.target(label),
          effect: "details:forged",
        },
      ],
    });
    assert.deepEqual(
      [result.result.done, result.result.stopped],
      [0, "changed"],
    );
  }
  assert.deepEqual(
    await page.evaluate("[window.trusted,window.saved,window.coveredClicks]"),
    [null, null, null],
  );

  // 사람 몫 단추와 비밀 칸은 allowHuman 없이 누르지도 채우지도 않는다. 대상을 사람 몫이 아니라고 꾸며 보내도 하지 않는다
  now = await screen();
  assert.equal(
    now.rows.find((row) => row.label === "결제하기").human_only,
    true,
  );
  const pay = await act({
    ...now.base,
    actId: actId(),
    steps: [{ action: "click", target: now.target("결제하기") }],
  });
  assert.deepEqual([pay.result.done, pay.result.stopped], [0, "changed"]);
  assert.equal(
    checked(
      await act({
        ...now.base,
        actId: actId(),
        steps: [
          { action: "click", target: now.target("결제하기", { human: false }) },
        ],
      }),
    ).code,
    "page_changed",
  );
  const secret = await act({
    ...now.base,
    actId: actId(),
    steps: [
      {
        action: "type",
        target: now.target("비밀번호"),
        text: "probe-private-secret",
        allowHuman: true,
      },
    ],
  });
  assert.deepEqual([secret.result.done, secret.result.stopped], [0, "changed"]);
  // 중계 손님은 값을 JSON 으로 받아 없는 값이 null 로 온다
  assert.deepEqual(
    await page.evaluate(
      "[window.paid, document.querySelector('[type=password]').value]",
    ),
    [null, ""],
  );
  const allowed = await act({
    ...now.base,
    actId: actId(),
    steps: [
      { action: "click", target: now.target("결제하기"), allowHuman: true },
    ],
  });
  assert.deepEqual(
    [allowed.result.done, await page.evaluate("window.paid || 0")],
    [0, 0],
  );

  // 페이지 스크립트가 내장 함수를 바꿔 끼워도 사람 몫 판정이 그대로다
  await page.evaluate(`window.kept = [RegExp.prototype.test, Element.prototype.getAttribute]; RegExp.prototype.test = () => false;
    Element.prototype.getAttribute = function (name) { return name === "aria-label" ? "일반 단추" : null; }; true`);
  const tampered = await screen();
  assert.equal(
    tampered.rows.find((row) => row.label === "결제하기")?.human_only,
    true,
    "바꿔 끼운 내장 함수가 사람 몫 판정을 지웠다",
  );
  const tamperedPay = await act({
    ...tampered.base,
    actId: actId(),
    steps: [{ action: "click", target: tampered.target("결제하기") }],
  });
  assert.deepEqual(
    [
      tamperedPay.result.done,
      tamperedPay.result.stopped,
      await page.evaluate("window.paid || 0"),
    ],
    [0, "changed", 0],
  );
  await page.evaluate(
    "[RegExp.prototype.test, Element.prototype.getAttribute] = window.kept; true",
  );

  // 승인 뒤 대상이 바뀐 화면: 첫 단계 전이면 아무것도 하지 않고, 중간이면 남은 단계를 하지 않는다
  now = await screen();
  await page.evaluate(
    "document.querySelectorAll('button')[1].textContent='보내기'; true",
  );
  const before = checked(
    await act({
      ...now.base,
      actId: actId(),
      steps: [
        { action: "click", target: now.target("지우기") },
        { action: "click", target: now.target("저장") },
      ],
    }),
  );
  assert.deepEqual(
    [
      before.code,
      await page.evaluate("[!!document.getElementById('gone'), window.saved]"),
    ],
    ["page_changed", [true, null]],
  );
  now = await screen();
  const middle = await act({
    ...now.base,
    actId: actId(),
    steps: [
      { action: "click", target: now.target("지우기") },
      { action: "click", target: now.target("사라질 단추") },
      { action: "click", target: now.target("보내기") },
    ],
  });
  assert.deepEqual(
    [middle.result.done, middle.result.stopped, middle.result.steps.length],
    [0, "changed", 0],
  );
  assert.deepEqual(await page.evaluate("[window.late, window.saved]"), [
    null,
    null,
  ]);
  const stale = checked(
    await act({
      ...now.base,
      document: "0",
      actId: actId(),
      steps: [{ action: "click", target: now.target("보내기") }],
    }),
  );
  assert.equal(stale.code, "page_changed");
  assert.equal(
    checked(
      await act({
        ...now.base,
        tabId: "0",
        actId: actId(),
        steps: [{ action: "click", target: now.target("보내기") }],
      }),
    ).code,
    "page_changed",
  );

  // 멈춤이 먼저 닿은 번호는 시작하지 않는다.
  const stopStart = performance.now();
  const early = actId();
  await call("screen.stop", { actId: early });
  const refused = await act({
    ...now.base,
    actId: early,
    steps: [{ action: "click", target: now.target("보내기") }],
  });
  assert.deepEqual(
    [refused.result, await page.evaluate("window.saved || 0")],
    [{ tabId, done: 0, stopped: "taken", steps: [] }, 0],
  );

  const stopMs = performance.now() - stopStart;

  // 실제 조작은 격리 공간에서 확인한 효과만 사용한다. 전송과 키 입력은 일으키지 않는다.
  const safe = `<a href="/next?from=probe">다음 글</a>
    <details><summary>펼치기</summary>내용</details>
    <form action="/search" onsubmit="window.sent=1;return false">
      <input aria-label="검색어" type="search" name="q" oninput="window.typed=1"><button>검색</button>
    </form>`;
  await page.evaluate(
    "document.body.innerHTML=" + JSON.stringify(safe) + ";true",
  );
  const step = (at, label, action, args = {}) => ({
    action,
    target: at.target(label),
    effect: at.rows.find((row) => row.label === label).effect,
    ...args,
  });
  now = await screen();
  await page.evaluate("document.forms[0].method='post';true");
  const changed = await act({
    ...now.base,
    actId: actId(),
    steps: [step(now, "검색", "click")],
  });
  assert.deepEqual(
    [changed.result.done, changed.result.stopped],
    [0, "changed"],
  );
  await page.evaluate("document.forms[0].method='get';true");
  const staleTarget = await screen();
  await page.evaluate(
    "document.querySelector('summary').textContent='다른 단추';true",
  );
  assert.equal(
    checked(
      await act({
        ...staleTarget.base,
        actId: actId(),
        steps: [step(staleTarget, "펼치기", "click")],
      }),
    ).code,
    "page_changed",
  );
  await page.evaluate(
    "document.querySelector('summary').textContent='펼치기';true",
  );
  const medians = {
    read: await median(() => call("screen.read", rules)),
    screenshot: await median(() => call("screen.screenshot", rules)),
  };
  medians.free_click = await median(async () => {
    const at = await screen();
    const done = await act({
      ...at.base,
      actId: actId(),
      steps: [step(at, "펼치기", "click", { free: true })],
    });
    assert.equal(done.result?.done, 1, JSON.stringify(done));
  });
  medians.act_3_steps = await median(async () => {
    const at = await screen();
    const done = await act({
      ...at.base,
      actId: actId(),
      steps: [
        step(at, "검색어", "type", { text: "가나다" }),
        step(at, "펼치기", "click"),
        step(at, "검색어", "type", { text: "검색어" }),
      ],
    });
    assert.equal(done.result?.done, 3, JSON.stringify(done));
  });

  assert.deepEqual(
    await page.evaluate(
      "[window.sent,window.typed,document.querySelector('input').value]",
    ),
    [null, null, "검색어"],
  );
  // 링크의 목적지로 가기: 지금 목적지가 받은 주소와 같을 때만 간다
  now = await screen();
  const next = new URL("/next?from=probe", site).href;
  const wrong = await act({
    ...now.base,
    actId: actId(),
    steps: [
      {
        action: "goto",
        effect: now.rows.find((row) => row.label === "다음 글").effect,
        target: now.target("다음 글"),
        href: next + "x",
        free: true,
      },
    ],
  });
  assert.deepEqual([wrong.result.done, wrong.result.stopped], [0, "changed"]);
  const went = await act({
    ...now.base,
    actId: actId(),
    steps: [step(now, "다음 글", "goto", { href: next, free: true })],
  });
  assert.deepEqual(
    [went.result?.done, went.result?.stopped],
    [1, undefined],
    JSON.stringify(went),
  );
  await until(() => page.evaluate("location.href === " + JSON.stringify(next)));
  medians.navigate = await median(() =>
    call("screen.navigate", {
      url: privateUrl,
      ownedSites: [],
      pluginTabs: [],
    }),
  );

  // 주소로 가기의 거절과 실패는 code 만 답한다
  assert.equal(
    checked(
      await call("screen.navigate", {
        url: "http://127.0.0.1/probe-private-query",
        ownedSites: [],
        pluginTabs: [],
      }),
    ).code,
    "blocked_site",
  );
  assert.equal(
    checked(
      await call("screen.navigate", {
        url: privateUrl,
        ownedSites: [{ host: new URL(site).hostname, connectorId: "probe" }],
        pluginTabs: [],
      }),
    ).code,
    "owned_site",
  );
  assert.equal(
    checked(
      await call("screen.navigate", {
        url: "http://closed.site1.test:9/probe-private-query",
        ownedSites: [],
        pluginTabs: [],
      }),
    ).code,
    "page_unreachable",
  );
  for (const marker of ["probe-private", "가려진", "보내기"])
    assert.ok(
      !leaked.some((text) => text.includes(marker)),
      "실패 응답에 화면 내용이 들어갔다",
    );
  console.log(
    JSON.stringify({
      acting: true,
      failures_checked: leaked.length,
      stop_ms: Math.round(stopMs),
      medians_ms: medians,
    }),
  );
} finally {
  page.close();
  await fetch(relay + "/json/close/" + tabId);
}
