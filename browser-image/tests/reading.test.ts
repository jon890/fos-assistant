import assert from "node:assert/strict";
import test from "node:test";
import sites from "./fixtures/service/sites.json" with { type: "json" };
import { allowSite, siteHost } from "../service/sites.ts";
import { safePhoto } from "../service/screenshot.ts";
import { pageExpression } from "../service/page-read.ts";
import { limits } from "../service/read-values.ts";

test("플러그인이 맡는 사이트는 첫 일치 항목으로 거절하고, 앞 Control Plane 이 보낸 그룹 차단 목록은 읽지 않는다", () => {
  const url = "https://x.example.org/home?q=hidden";
  const ownedSites = [
    { host: "example.org", connectorId: "first" },
    { host: "x.example.org", connectorId: "second" },
  ];
  assert.throws(() => allowSite(url, { ownedSites }), {
    code: "owned_site",
    detail: { connectorId: "first" },
  });
  assert.equal(
    allowSite(url, { blockedSites: ["example.org"], ownedSites: [] } as never),
    "x.example.org",
  );
  assert.equal(
    siteHost("https://user@Example.org.:443/search?q=a|b"),
    "example.org",
  );
});

test("사진의 비밀 칸이나 잘린 프레임 목록은 사진을 거절한다", () => {
  for (const flags of [
    { secret_filled: true },
    { frames_truncated: true },
    { frames: null },
  ]) {
    assert.equal(
      safePhoto(
        { frames: [], secret_filled: false, frames_truncated: false, ...flags },
        () => true,
      ),
      false,
    );
  }
});

test("도구와 공유하는 견본에서 사이트 이름과 내부 주소 거절, 소유 판정이 같다", () => {
  for (const entry of sites) {
    assert.equal(siteHost(entry.url), entry.host);
    if (!entry.error) assert.equal(allowSite(entry.url, entry), entry.host);
    else
      assert.throws(() => allowSite(entry.url, entry), {
        code: entry.error,
        detail: entry.connectorId ? { connectorId: entry.connectorId } : {},
      });
  }
});

test(
  "격리 Chromium에서 글 칸의 현재 값과 잘림을 읽고 비밀번호·인증번호·카드번호·주민등록번호·전화·이메일을 가린다",
  { skip: !process.env.TEST_CHROMIUM },
  async () => {
    const { chromium } = await import("playwright-core");
    const browser = await chromium.launch({
      executablePath: process.env.TEST_CHROMIUM,
    });
    try {
      const context = await browser.newContext({ offline: true });
      const page = await context.newPage();
      await page.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: "<title>편집</title>",
        }),
      );
      await page.goto("https://example.org/form");
      const session = await context.newCDPSession(page);
      const { frameTree } = await session.send("Page.getFrameTree");
      const { executionContextId } = await session.send(
        "Page.createIsolatedWorld",
        { frameId: frameTree.frame.id },
      );
      const read = async (purchaseAssigned = false) => {
        const { result, exceptionDetails } = await session.send(
          "Runtime.evaluate",
          {
            contextId: executionContextId,
            expression: pageExpression({
              op: "read",
              fieldValues: true,
              purchaseAssigned,
            }),
            returnByValue: true,
          },
        );
        assert.equal(exceptionDetails, undefined);
        return result.value;
      };
      await page.setContent(`
        <label>제목<input value="옛 제목"></label>
        <label>소개<textarea>옛 소개</textarea></label>
        <label>경력<textarea>${"경".repeat(limits.MAX_FIELD_VALUE + 1)}</textarea></label>
        <label>프로젝트<textarea>${"일".repeat(limits.MAX_FIELD_VALUE)}</textarea></label>
      `);
      await page.getByLabel("제목").fill("새 제목");
      await page.getByLabel("소개").fill("첫 줄\n둘째 줄");
      const plain = await read();
      assert.equal(plain.elements[0].value, "새 제목");
      assert.equal(plain.elements[1].value, "첫 줄\n둘째 줄");
      assert.ok(!JSON.stringify(plain.login_context).includes("새 제목"));
      assert.ok(!JSON.stringify(plain.login_context).includes("둘째 줄"));
      assert.equal(plain.login_context.timeOrigin, Number(plain.document));
      assert.equal(plain.elements[2].value.length, limits.MAX_FIELD_VALUE);
      assert.equal(plain.elements[2].value_truncated, true);
      assert.equal(plain.elements[3].value_truncated, true);
      assert.equal(
        plain.elements.reduce((length, item) => length + item.value.length, 0),
        limits.MAX_FIELD_VALUES,
      );

      const secrets = [
        ["<input type=password>", "probe-password"],
        ["<input autocomplete=one-time-code>", "787878"],
        ["<input autocomplete=cc-number>", "4111-1111-1111-1111"],
        ["<label>주민등록번호<input></label>", "주민번호견본"],
        ["<input inputmode=tel>", "010-0000-1212"],
        ["<input type=email>", "probe@example.invalid"],
        [
          '<span id="private">전화번호</span><input aria-labelledby="private" aria-label="연락 수단">',
          "010-0000-4343",
        ],
        ["<label>기타<textarea></textarea></label>", "900101-1234567"],
        ["<label>기타<textarea></textarea></label>", "5555 5555 5555 4444"],
      ];
      for (const [html, secret] of secrets) {
        await page.setContent(html);
        await page.locator("input,textarea").fill(secret);
        const result = await read();
        assert.ok(!JSON.stringify(result).includes(secret));
        assert.equal(result.elements[0].value_secret, true);
        assert.equal(result.elements[0].value_present, true);
        assert.equal(result.elements[0].value_truncated, undefined);
        assert.equal(result.secret_filled, html !== "<input type=password>");
      }

      for (const [html, purchase] of [
        [
          "<h1>로그인</h1><input type=password><input value=must-not-read>",
          false,
        ],
        [
          "<h1>주문서</h1><input value=must-not-read><button>결제하기</button>",
          true,
        ],
        [
          "<h1>이체 확인</h1><input value=must-not-read><button>확인</button>",
          false,
        ],
      ] as const) {
        await page.setContent(html);
        const result = await read(purchase);
        assert.ok(!JSON.stringify(result).includes("must-not-read"));
        assert.ok(result.elements.every((row) => !("value" in row)));
      }
    } finally {
      await browser.close();
    }
  },
);
