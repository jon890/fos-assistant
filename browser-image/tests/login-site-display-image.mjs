const displayUrl = "https://site1.test/site-display";
const displayHost = new URL(displayUrl).hostname;
const opened = await fetch(
  internalCdp + "/json/new?" + encodeURIComponent(displayUrl),
  { method: "PUT" },
);
assert.equal(opened.status, 200);
const displaySource = await opened.json();
let displayTab;
let displayPage;

try {
  const source = await cdp("/devtools/page/" + displaySource.id);
  try {
    await source.evaluate(
      "document.readyState === 'complete' || new Promise(r => addEventListener('load', () => r(true), {once:true}))",
    );
    assert.equal(await source.evaluate("location.href"), displayUrl);
  } finally {
    source.close();
  }

  const address = { site: displayHost, host: displayHost };
  const login = await call(
    "login.open",
    {
      ...address,
      tabId: displaySource.id,
      purpose: "work",
      url: displayUrl,
      opening: randomBytes(18).toString("base64url"),
    },
    "login",
  );
  assert.equal(login.ok, true);
  displayTab = login.result.tabId;
  const dedicated = { ...address, tabId: displayTab, purpose: "login" };
  assert.equal(
    (await call("login.reopen", { ...dedicated, url: displayUrl }, "login")).ok,
    true,
  );
  displayPage = await cdp("/devtools/page/" + displayTab);
  await displayPage.evaluate(
    "document.readyState === 'complete' || new Promise(r => addEventListener('load', () => r(true), {once:true}))",
  );
  const counts = () =>
    displayPage.evaluate(
      "fetch('/display-count').then(response => response.json())",
    );
  const before = await counts();
  assert.ok(before.frames >= 2);

  assert.deepEqual(await call("login.site-display", dedicated, "login"), {
    ok: true,
    result: {
      siteName: "probe-display-name",
      title: "probe-display-title",
      iconUrls: ["https://site1.test/display-icon"],
    },
  });
  assert.deepEqual(await counts(), before);
  console.log(JSON.stringify({ login_site_display: true }));
} finally {
  displayPage?.close();
  if (displayTab) {
    const closed = await call(
      "login.close",
      { tabId: displayTab, purpose: "login" },
      "login",
    );
    assert.equal(closed.ok, true);
  }
  await fetch(internalCdp + "/json/close/" + displaySource.id);
}
