// 실제 이미지에서 간편인증 여는 항목 누르기(screen.entry)를 합성 페이지로 확인한다. 화면은 중계 손님으로 꾸미고 들여다본다.
// 확인한 요소만 누르는지, 누른 뒤 승인 주소와 다른 사이트로 가는 이동을 리다이렉트까지 끊는지, 새 창만 닫는지를 본다.
const entrySite = new URL(site).hostname;
const otherSite = site.replace("site1.", "site2.");
const authorize = site + "entry-oauth?client_id=probe&response_type=code";
const entryUrl = site + "entry-page?q=probe-private-query";
let entrySequence = 0;
const leaked = [];

async function until(work, ms = 4000) {
  const end = performance.now() + ms;
  for (;;) {
    const result = await work().catch(() => false);
    if (result) return result;
    if (performance.now() > end)
      throw new Error("여는 항목 검사 조건 대기 마감");
    await delay(20);
  }
}

const html = `
  <a href="javascript:void(window.opened=(window.opened||0)+1)" onclick="window.trusted=event.isTrusted">간편인증</a>
  <button onclick="window.renamed=(window.renamed||0)+1">공동인증서</button>
  <button onclick="location.href='${authorize}'">바로 승인</button>
  <button onclick="location.href='${otherSite}entry-far'">다른 사이트</button>
  <a href="/entry-hop">돌아서 승인</a>
  <a href="/entry-slow">늦게 다른 사이트</a>
  <button onclick="window.open('/entry-popup')">새 창</button>
  <a href="/entry-blank" target="_blank" rel="noopener">새 탭</a>
  <a href="/entry-next">같은 사이트</a>`;

const navigated = await call("screen.navigate", {
  url: entryUrl,
  ownedSites: [],
  pluginTabs: [],
});
assert.equal(navigated.code, undefined, "여는 항목 화면으로 가기 실패");
const tabId = navigated.result.tabId;
const page = await cdp("/devtools/page/" + tabId);

/** 화면을 새로 열어 꾸미고, 이름으로 고른 요소를 여는 항목으로 누른다. Control Plane 이 읽기 결과로 하는 일이다. */
async function press(label, { before, change = {}, extra = {} } = {}) {
  const went = await call("screen.navigate", {
    url: entryUrl,
    ownedSites: [],
    pluginTabs: extra.pluginTabs ?? [],
  });
  assert.equal(went.code, undefined, "여는 항목 화면으로 가기 실패");
  await until(() => page.evaluate("document.readyState === 'complete'"));
  // 결제 실행 링크가 있는 화면은 일반 인증 화면과 분리한다.
  const content =
    label === "결제하기"
      ? html + '<a href="javascript:void(window.paid=1)">결제하기</a>'
      : html;
  await page.evaluate(
    "document.body.innerHTML=" + JSON.stringify(content) + "; true",
  );
  const read = await call("screen.read", { ...rules, ...extra });
  assert.equal(read.code, undefined, "누르기 전 읽기 실패");
  assert.equal(read.result.tabId, tabId, "읽은 창이 여는 항목 화면이 아니다");
  const row = read.result.page.elements.find((each) => each.label === label);
  assert.ok(row, "화면에 없는 요소: " + label);
  await before?.();
  const started = performance.now();
  const answer = await call(
    "screen.entry",
    {
      ...rules,
      ...extra,
      actId: "probe-entry-" + ++entrySequence,
      tabId,
      documentUrl: read.result.documentUrl,
      document: read.result.page.document,
      site: entrySite,
      target: {
        ref: row.ref,
        kind: row.kind,
        label: row.label,
        // 목적지가 공개 웹 주소가 아닌 링크는 Control Plane 이 사람 몫으로 읽는다
        human: row.human_only === true || /^javascript:/.test(row.href ?? ""),
        state: "",
        ...change,
      },
    },
    "tool",
    15000,
  );
  if (answer.ok === false) leaked.push(JSON.stringify(answer));
  return { ...answer, ms: performance.now() - started };
}
const seen = () =>
  page.evaluate("fetch('/entry-seen').then((reply) => reply.json())");
const outcome = ({ result }) => [
  result?.clicked,
  result?.stopped,
  result?.cut,
  result?.closed,
];

try {
  // 정상 간편인증 항목: javascript: 목적지 링크가 실제 마우스 사건으로 한 번 눌린다
  const opened = await press("간편인증");
  assert.deepEqual(
    outcome(opened),
    [true, undefined, 0, 0],
    JSON.stringify(opened),
  );
  assert.equal(opened.result.beforeUrl, entryUrl);
  assert.equal(opened.result.afterUrl, entryUrl);
  assert.deepEqual(await page.evaluate("[window.opened, window.trusted]"), [
    1,
    true,
  ]);

  // 다시 읽은 요소가 결제로 분류되면 누르지 않는다. 대상을 꾸며 보내도 같다
  const paid = await press("결제하기");
  assert.deepEqual(
    [...outcome(paid), await page.evaluate("window.paid ?? null")],
    [false, "refused", 0, 0, null],
    JSON.stringify(paid),
  );

  // 확인 뒤 요소의 이름이 바뀌었으면 아무것도 하지 않는다
  const renamed = await press("공동인증서", {
    before: () =>
      page.evaluate(
        "document.querySelector('button').textContent='결제하기'; true",
      ),
  });
  assert.deepEqual(
    [renamed.code, await page.evaluate("window.renamed ?? null")],
    ["page_changed", null],
  );

  // 누른 뒤 승인 주소와 다른 사이트로 가는 이동은 끊기고 화면은 그대로 남는다
  for (const label of ["바로 승인", "다른 사이트"]) {
    const cut = await press(label);
    assert.deepEqual(outcome(cut), [true, undefined, 1, 0], label);
    assert.equal(cut.result.afterUrl, entryUrl, label);
    assert.equal(await page.evaluate("location.href"), entryUrl, label);
  }

  // 같은 사이트로 시작한 이동이 리다이렉트로 승인 주소에 가면 그 단계에서 끊긴다
  const hop = await press("돌아서 승인");
  assert.deepEqual(outcome(hop), [true, undefined, 1, 0], JSON.stringify(hop));
  assert.equal(await page.evaluate("location.href"), entryUrl);

  // 누른 뒤 정한 시간보다 늦게 온 리다이렉트도 시작한 이동이 끝날 때까지 지켜 끊는다
  const slow = await press("늦게 다른 사이트");
  assert.deepEqual(
    outcome(slow),
    [true, undefined, 1, 0],
    JSON.stringify(slow),
  );
  assert.ok(slow.ms >= 1500, "늦은 리다이렉트를 기다리지 않았다");
  assert.equal(await page.evaluate("location.href"), entryUrl);
  const requested = await seen();
  assert.ok(
    requested.includes("/entry-hop") && requested.includes("/entry-slow"),
    "리다이렉트의 첫 요청이 가지 않았다",
  );
  for (const blocked of ["/entry-oauth", "/entry-far"])
    assert.ok(
      !requested.some((each) => each.startsWith(blocked)),
      "끊은 주소에 요청이 갔다: " + blocked,
    );

  // 새 창: 누른 뒤 연 창은 닫고, 장치를 켜기 전에 그 창이 열어 둔 창은 그대로 둔다
  const pages = async () =>
    (await (await fetch(relay + "/json/list")).json()).filter(
      (each) => each.type === "page",
    );
  await page.evaluate("window.open('/entry-old'); true");
  const old = await until(async () =>
    (await pages()).find((each) => each.url.endsWith("/entry-old")),
  );
  // 먼저 열어 둔 창이 앞에 있으면 가려진 여는 항목 화면이 그려지지 않아 누르기가 끝나지 않는다. 여는 항목 화면을 앞으로 가져온다
  await page.send("Page.bringToFront");
  // 먼저 열어 둔 창이 지금 화면이 되지 않게 쓰지 않는 플러그인 창으로 알린다
  const aside = {
    pluginTabs: [{ id: old.id, active: false, guarded: false }],
  };
  // 앞 검사가 열어 둔 창도 있어서 누르기 전의 창 목록과 비교한다
  const ids = async () => (await pages()).map((each) => each.id).toSorted();
  const kept = await ids();
  assert.ok(kept.includes(old.id) && kept.includes(tabId));
  for (const label of ["새 창", "새 탭"]) {
    const popup = await press(label, { extra: aside });
    assert.deepEqual(
      outcome(popup),
      [true, undefined, 0, 1],
      JSON.stringify(popup),
    );
    assert.deepEqual(
      await ids(),
      kept,
      label + ": 새 창이 남았거나 먼저 있던 창이 닫혔다",
    );
  }
  await fetch(relay + "/json/close/" + old.id);

  // 같은 사이트의 공개 웹 주소로 가는 이동은 그대로 간다
  const next = await press("같은 사이트");
  assert.deepEqual(
    outcome(next),
    [true, undefined, 0, 0],
    JSON.stringify(next),
  );
  assert.equal(next.result.afterUrl, site + "entry-next");

  // 플러그인이 맡는 사이트의 화면에서는 아무것도 하지 않는다
  const owned = await press("간편인증", {
    before: async () => {
      rules.ownedSites = [{ host: entrySite, connectorId: "probe" }];
    },
  }).finally(() => {
    rules.ownedSites = [];
  });
  assert.equal(owned.code, "owned_site");

  for (const marker of ["probe-private", "간편인증", "결제하기"])
    assert.ok(
      !leaked.some((text) => text.includes(marker)),
      "실패 응답에 화면 내용이 들어갔다",
    );
  console.log(
    JSON.stringify({
      entry: true,
      failures_checked: leaked.length,
      slow_redirect_ms: Math.round(slow.ms),
      entry_ms: Math.round(opened.ms),
    }),
  );
} finally {
  page.close();
  await fetch(relay + "/json/close/" + tabId);
}
