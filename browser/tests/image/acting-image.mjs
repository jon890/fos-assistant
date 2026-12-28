// 실제 이미지에서 주소로 가기, 승인 없는 누르기, 묶음 조작, 멈춤을 합성 페이지로 확인한다. 화면은 컨테이너 안에서 꾸미고 들여다본다.
// 승인 카드의 요청과 승인 없이 열 수 있는 요소를 구분해 서버가 보내는 효과를 재현한다.
const act = (body, deadline = 15000) => {
  const steps = body.steps.map(
    ({ target: { effect, ...target }, ...step }) => ({
      ...step,
      target,
      effect: step.free ? effect : "approved",
    }),
  );
  return call("screen.act", { ...rules, ...body, steps }, "tool", deadline);
};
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
      expanded: row.expanded,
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
    return { ...made, effect: row.effect, ...change };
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
  <form><input aria-label="이름" value="앞 글"></form>
  <select aria-label="지역"><option>서울</option><option>부산</option></select>
  <div contenteditable="true" aria-label="본문" style="min-height:40px;border:1px solid"></div>
  <input type="checkbox" aria-label="동의">
  <button onclick="window.saved=(window.saved||0)+1">저장</button>
  <button id="pay" aria-expanded="false" onclick="window.paid=(window.paid||0)+1">결제하기</button>
  <button onclick="document.getElementById('gone').remove()">지우기</button><button id="gone" onclick="window.late=1">사라질 단추</button>
  <button id="covered" onclick="window.coveredClicks=(window.coveredClicks||0)+1" style="position:relative">가려진 단추</button>`;
try {
  await until(() => page.evaluate("document.readyState === 'complete'"));
  await page.evaluate(
    "document.body.innerHTML=" + JSON.stringify(html) + "; true",
  );

  // 승인 없는 누르기: 펼치기 단추는 free 로 눌리고 실제 마우스 사건이다. 쓰기 단추는 free 로 눌리지 않는다
  let now = await screen();
  const expanded = await act({
    ...now.base,
    actId: actId(),
    steps: [{ action: "click", target: now.target("펼치기"), free: true }],
  });
  assert.deepEqual(
    [expanded.result?.done, expanded.result?.stopped],
    [1, undefined],
    JSON.stringify(expanded),
  );
  assert.equal(expanded.result.steps[0].beforeUrl, privateUrl);
  assert.deepEqual(
    await page.evaluate(
      "[document.querySelector('[aria-expanded]').getAttribute('aria-expanded'), window.trusted]",
    ),
    ["true", true],
  );
  const notFree = await act({
    ...now.base,
    actId: actId(),
    steps: [{ action: "click", target: now.target("저장"), free: true }],
  });
  assert.deepEqual(
    [
      notFree.result.done,
      notFree.result.stopped,
      await page.evaluate("window.saved"),
    ],
    [0, "changed", undefined],
  );

  // 묶음 조작: 글자 넣기, 고르기, 편집기의 문단 나눔, 체크 칸, 누르기를 요청 한 번으로 한다
  now = await screen();
  const batch = await act({
    ...now.base,
    actId: actId(),
    steps: [
      {
        action: "type",
        target: now.target("이름"),
        text: "probe-private-text",
      },
      { action: "select", target: now.target("지역"), option: "부산" },
      { action: "type", target: now.target("본문"), text: "첫 줄\n둘째 줄" },
      { action: "click", target: now.target("동의") },
      { action: "click", target: now.target("저장") },
    ],
  });
  assert.deepEqual(
    [batch.result?.done, batch.result?.stopped, batch.result?.steps.length],
    [5, undefined, 5],
    JSON.stringify(batch),
  );
  assert.ok(
    !JSON.stringify(batch).includes("probe-private-text"),
    "넣은 글이 응답에 들어갔다",
  );
  const filled =
    await page.evaluate(`[document.querySelector('[aria-label="이름"]').value, document.querySelector('select').value,
    document.querySelector('[contenteditable]').innerText.trim().split(/\\n+/), document.querySelector('[type=checkbox]').checked, window.saved]`);
  assert.deepEqual(filled, [
    "probe-private-text",
    "부산",
    ["첫 줄", "둘째 줄"],
    true,
    1,
  ]);

  // 같은 양식에 인증 칸이 생기면 앞서 승인한 일반 입력도 멈춘다. 대상을 사람 몫이 아니라고 꾸며 보내도 하지 않는다.
  await page.evaluate(
    `document.querySelector("form").insertAdjacentHTML("beforeend", '<input type="password" aria-label="비밀번호">'); true`,
  );
  const locked = await act({
    ...now.base,
    actId: actId(),
    steps: [{ action: "type", target: now.target("이름"), text: "바꿈" }],
  });
  assert.deepEqual([locked.result.done, locked.result.stopped], [0, "changed"]);
  // 결제 수단을 펼치는 단추가 실제 결제 단추로 바뀌면 일반 저장도 잠긴다.
  await page.evaluate(
    "document.getElementById('pay').removeAttribute('aria-expanded'); true",
  );
  now = await screen();
  const saveOnOrder = await act({
    ...now.base,
    actId: actId(),
    steps: [{ action: "click", target: now.target("저장") }],
  });
  assert.deepEqual(
    [saveOnOrder.result.done, await page.evaluate("window.saved")],
    [0, 1],
  );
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
  // 검사 코드는 값을 JSON 으로 받아 없는 값이 null 로 온다
  assert.deepEqual(
    await page.evaluate(
      "[window.paid, document.querySelector('[type=password]').value]",
    ),
    [null, ""],
  );
  await page.evaluate(
    "document.querySelector('[type=password]').remove(); true",
  );
  now = await screen();
  const allowed = await act({
    ...now.base,
    actId: actId(),
    steps: [
      { action: "click", target: now.target("결제하기"), allowHuman: true },
    ],
  });
  assert.deepEqual(
    [allowed.result.done, await page.evaluate("window.paid")],
    [0, undefined],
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
      await page.evaluate("window.paid"),
    ],
    [0, "changed", undefined],
  );
  await page.evaluate(
    "[RegExp.prototype.test, Element.prototype.getAttribute] = window.kept; document.getElementById('pay').setAttribute('aria-expanded', 'false'); true",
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
    ["page_changed", [true, 1]],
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
    [1, "changed", 1],
  );
  assert.deepEqual(await page.evaluate("[window.late, window.saved]"), [
    null,
    1,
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

  // 다른 요소에 가려진 단추는 상한까지 기다린 뒤 failed 로 멈춘다. 식으로 누르던 때와 달리 눌리지 않는다
  await page.evaluate(`(() => { const cover = document.createElement("div"); cover.id = "cover";
    cover.style.cssText = "position:fixed;inset:0;z-index:99;background:rgba(0,0,0,.1)"; document.body.append(cover); return true; })()`);
  now = await screen();
  const covered = await act(
    {
      ...now.base,
      actId: actId(),
      steps: [{ action: "click", target: now.target("가려진 단추") }],
    },
    2500,
  );
  assert.deepEqual(
    [
      covered.result.done,
      covered.result.stopped,
      covered.result.steps.length,
      await page.evaluate("window.coveredClicks"),
    ],
    [0, "failed", 1, undefined],
  );

  // 멈춤: 도는 조작은 하던 단계까지만 하고, 멈춤이 먼저 닿은 번호의 조작은 시작하지 않는다
  const running = actId();
  await page.evaluate(
    "setTimeout(() => document.getElementById('cover').remove(), 1200); true",
  );
  const pending = act({
    ...now.base,
    actId: running,
    steps: [
      { action: "click", target: now.target("가려진 단추") },
      { action: "click", target: now.target("보내기") },
    ],
  });
  await delay(300);
  const stopStart = performance.now();
  assert.deepEqual(await call("screen.stop", { actId: running }), {
    ok: true,
    result: {},
  });
  const stopMs = performance.now() - stopStart;
  assert.ok(
    stopMs < 500,
    "멈춤이 조작의 줄을 섰다: " + Math.round(stopMs) + "ms",
  );
  const stopped = await pending;
  assert.deepEqual(
    [
      stopped.result.done,
      stopped.result.stopped,
      await page.evaluate("[window.coveredClicks, window.saved]"),
    ],
    [1, "taken", [1, 1]],
  );
  const early = actId();
  await call("screen.stop", { actId: early });
  const refused = await act({
    ...now.base,
    actId: early,
    steps: [{ action: "click", target: now.target("보내기") }],
  });
  assert.deepEqual(
    [refused.result, await page.evaluate("window.saved")],
    [{ tabId, done: 0, stopped: "taken", steps: [] }, 1],
  );

  // 가려져 기다리는 사이 문서가 바뀌어 번호와 이름이 같은 단추가 새로 생겨도 그 단추를 누르지 않는다
  const cover = `(() => { const cover = document.createElement("div"); cover.id = "cover";
    cover.style.cssText = "position:fixed;inset:0;z-index:99;background:rgba(0,0,0,.1)"; document.body.append(cover); return true; })()`;
  await page.evaluate(cover);
  now = await screen();
  const waiting = act(
    {
      ...now.base,
      actId: actId(),
      steps: [{ action: "click", target: now.target("가려진 단추") }],
    },
    3000,
  );
  await delay(300);
  await page.evaluate("location.reload(); true").catch(() => {});
  await delay(100);
  await until(() =>
    page
      .evaluate(
        "document.readyState === 'complete' && !document.getElementById('covered')",
      )
      .catch(() => false),
  );
  await page.evaluate(
    "document.body.innerHTML=" + JSON.stringify(html) + "; true",
  );
  const replaced = await waiting;
  assert.deepEqual(
    [
      replaced.result.done,
      replaced.result.stopped !== undefined,
      await page.evaluate("window.coveredClicks"),
    ],
    [0, true, undefined],
    JSON.stringify(replaced),
  );

  // 빠르기: 같은 페이지에서 동작마다 10번씩 잰 중앙값이다. 세 단계 조작은 체크 칸을 세 번 누른다
  await page.evaluate(
    "document.body.innerHTML=" + JSON.stringify(html) + "; true",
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
      steps: [{ action: "click", target: at.target("펼치기"), free: true }],
    });
    assert.equal(done.result?.done, 1, JSON.stringify(done));
  });
  medians.act_3_steps = await median(async () => {
    const at = await screen();
    const done = await act({
      ...at.base,
      actId: actId(),
      steps: [
        { action: "type", target: at.target("이름"), text: "가나다" },
        { action: "select", target: at.target("지역"), option: "부산" },
        { action: "click", target: at.target("저장") },
      ],
    });
    assert.equal(done.result?.done, 3, JSON.stringify(done));
  });

  // 링크의 목적지로 가기: 지금 목적지가 받은 주소와 같을 때만 간다
  now = await screen();
  const next = new URL("/next?from=probe", site).href;
  const wrong = await act({
    ...now.base,
    actId: actId(),
    steps: [
      {
        action: "goto",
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
    steps: [
      { action: "goto", target: now.target("다음 글"), href: next, free: true },
    ],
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
  await fetch(internalCdp + "/json/close/" + tabId);
}
