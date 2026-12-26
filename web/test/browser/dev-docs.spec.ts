import type { Page } from "../../node_modules/@playwright/test/index.js";
import {
  DEV_DOCS_COMMIT,
  FLOW_FILL,
  FORM_COMMENT,
  KOREAN_ADR_TITLE,
  OTHER_TITLE,
  ROADMAP_ITEM,
  SAMPLE_SECTION,
  SAMPLE_SPEC_TITLE,
  SAMPLE_TITLE,
} from "./dev-docs-fixture.ts";
import { expect, HOME_URL, setSession, test } from "./fixtures.ts";

const REPO = "https://github.com/jon890/fos-assistant";

function catalog(page: Page) {
  return page.getByRole("navigation", { name: "문서 목록" });
}

function article(page: Page) {
  return page.locator("article");
}

/** 문서 하나의 주소다. 기능 폴더 아래의 문서도 첫 화면과 같은 문을 지난다. */
const DOC_URLS = ["/dev-docs", "/dev-docs/docs/features/chat/sample/README.md"];

/** 화면을 옮길 때와 미리 읽을 때 브라우저가 붙이는 헤더다. 빈 것은 주소를 바로 여는 요청이다. */
const REQUEST_KINDS: Record<string, Record<string, string>> = {
  "주소 열기": {},
  "화면 옮기기": { RSC: "1" },
  "미리 읽기": { RSC: "1", "Next-Router-Prefetch": "1" },
  "조각 미리 읽기": {
    RSC: "1",
    "Next-Router-Prefetch": "1",
    "Next-Router-Segment-Prefetch": "/_tree",
  },
};

/** 문서와 목록에만 있는 글자다. 하나라도 응답에 있으면 문서가 나간 것이다. */
const DOC_TEXTS = [
  ROADMAP_ITEM,
  SAMPLE_TITLE,
  SAMPLE_SPEC_TITLE,
  OTHER_TITLE,
  SAMPLE_SECTION,
  KOREAN_ADR_TITLE,
];

/** 넘기는 응답 자체의 본문을 본다. 서버가 넘긴 곳까지 따라가면 앞 응답에 실린 글을 놓친다. */
async function leakedTexts(
  page: Page,
  url: string,
  headers: Record<string, string>,
): Promise<string[]> {
  const leaked: string[] = [];
  let next = url;
  for (let hop = 0; hop < 5; hop += 1) {
    const response = await page.request.get(next, { headers, maxRedirects: 0 });
    const body = await response.text();
    leaked.push(...DOC_TEXTS.filter((text) => body.includes(text)));
    const location = response.headers()["location"];
    if (!location) return leaked;
    next = location;
  }
  throw new Error(`${url} 이 계속 넘어간다`);
}

test("관리자가 아니면 개발 문서의 주소가 대화로, 로그인하지 않았으면 로그인 화면으로 가고 어느 응답에도 문서 내용이 없다 @both", async ({
  context,
  page,
  isolatedMember,
}) => {
  await test.step("관리자에게는 같은 요청이 문서 내용을 돌려준다", async () => {
    for (const url of DOC_URLS)
      for (const kind of ["주소 열기", "화면 옮기기"])
        expect(
          await leakedTexts(page, url, REQUEST_KINDS[kind]!),
          `${url} ${kind}`,
        ).toContain(SAMPLE_TITLE);
  });

  await test.step("관리자가 아닌 사용자는 설정에 줄이 없고 주소를 열면 대화로 간다", async () => {
    await setSession(context, isolatedMember);
    await page.goto("/settings");
    const menu = page.getByRole("navigation", { name: "설정 메뉴" });
    await expect(
      menu.getByRole("link", { name: "데이터 보관 안내" }),
    ).toBeVisible();
    await expect(menu.getByRole("link", { name: "개발 문서" })).toHaveCount(0);
    for (const url of [...DOC_URLS, "/dev-docs/docs/nope.md"]) {
      await page.goto(url);
      await expect(page).toHaveURL(HOME_URL);
      for (const [kind, headers] of Object.entries(REQUEST_KINDS))
        expect(await leakedTexts(page, url, headers), `${url} ${kind}`).toEqual(
          [],
        );
    }
  });

  await test.step("로그인하지 않았으면 로그인 화면으로 간다", async () => {
    await context.clearCookies();
    for (const url of DOC_URLS) {
      await page.goto(url);
      await expect(page).toHaveURL(/\/signin/);
      for (const [kind, headers] of Object.entries(REQUEST_KINDS))
        expect(await leakedTexts(page, url, headers), `${url} ${kind}`).toEqual(
          [],
        );
    }
  });
});

test("개발 문서는 찾기와 링크, 그림을 화면 안에서 보이고 본문의 HTML 은 돌지 않는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("본문의 HTML 은 돌지 않고 링크는 화면 안, 같은 커밋 GitHub, 한글 절로 간다", async () => {
    await page.goto("/dev-docs/docs/features/chat/other/README.md");
    await expect(
      article(page).getByRole("heading", { name: OTHER_TITLE, level: 1 }),
    ).toBeVisible();
    expect(
      await page.evaluate(
        () => (window as unknown as { __devDocsXss?: number }).__devDocsXss,
      ),
    ).toBeUndefined();
    // 본문의 HTML 은 요소로 만들어지지 않는다. 이벤트 속성 탐침도 돌지 않는다.
    await expect(article(page).locator("script, img")).toHaveCount(0);
    await expect(
      article(page).getByRole("link", { name: "막힌 링크" }),
    ).toHaveCount(0);
    await expect(article(page).getByText("막힌 링크")).toBeVisible();

    const code = article(page).getByRole("link", { name: "코드 파일" });
    await expect(code).toHaveAttribute(
      "href",
      `${REPO}/blob/${DEV_DOCS_COMMIT}/web/src/app/layout.tsx`,
    );
    await expect(code).toHaveAttribute("target", "_blank");
    const picture = article(page).getByRole("link", {
      name: "그림: 구조 그림",
    });
    await expect(picture).toHaveAttribute(
      "href",
      `${REPO}/blob/${DEV_DOCS_COMMIT}/docs/images/x.png`,
    );
    await expect(article(page).locator("img")).toHaveCount(0);

    await article(page).getByRole("link", { name: "절로 가기" }).click();
    await expect(page).toHaveURL(
      /\/dev-docs\/docs\/features\/chat\/sample\/README\.md#/,
    );
    await expect(
      article(page).getByRole("heading", { name: SAMPLE_SECTION }),
    ).toBeInViewport();

    const missing = await page.request.get("/dev-docs/docs/nope.md");
    expect(missing.status()).toBe(404);
  });

  await test.step("관리자 요약 화면의 「개발 문서」 로 로드맵과 커밋이 관리자 틀에 보이고 고치는 단추가 없다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.goto("/admin");
    await page
      .getByRole("main")
      .getByRole("link", { name: "개발 문서", exact: true })
      .click();
    await expect(page).toHaveURL(/\/dev-docs$/);
    await expect(
      page.getByRole("link", { name: "사용 화면으로 돌아가기" }),
    ).toBeVisible();

    await expect(
      article(page).getByRole("heading", { name: "로드맵" }),
    ).toBeVisible();
    await expect(
      article(page).getByRole("cell", { name: ROADMAP_ITEM }),
    ).toBeVisible();
    await expect(article(page).getByText("로드맵이 아닌 절")).toHaveCount(0);
    await expect(article(page).getByText(FORM_COMMENT)).toHaveCount(0);

    const commit = page.getByRole("link", {
      name: DEV_DOCS_COMMIT.slice(0, 7),
      exact: true,
    });
    await expect(commit).toHaveAttribute(
      "href",
      `${REPO}/commit/${DEV_DOCS_COMMIT}`,
    );
    await expect(page.getByRole("button", { name: /고치기|편집/ })).toHaveCount(
      0,
    );

    // 로드맵 표 안 링크는 화면 안 문서로 간다.
    await article(page)
      .getByRole("link", { name: "견본", exact: true })
      .click();
    await expect(page).toHaveURL(
      /\/dev-docs\/docs\/features\/chat\/sample\/README\.md$/,
    );
    await expect(
      article(page).getByRole("heading", { name: SAMPLE_TITLE, level: 1 }),
    ).toBeVisible();
    await expect(
      page.getByRole("link", { name: "GitHub 에서 보기" }),
    ).toHaveAttribute(
      "href",
      `${REPO}/blob/${DEV_DOCS_COMMIT}/docs/features/chat/sample/README.md`,
    );
  });

  await test.step("찾기는 제목에 맞는 줄만 남기고 스펙 제목만 맞으면 기능 줄을 펼친다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.goto("/dev-docs");
    const search = catalog(page).getByRole("searchbox", { name: "문서 찾기" });

    await search.fill("다른");
    await expect(
      catalog(page).getByRole("link", { name: OTHER_TITLE }),
    ).toBeVisible();
    await expect(
      catalog(page).getByRole("link", { name: SAMPLE_TITLE }),
    ).toHaveCount(0);

    await search.fill("스펙 문서");
    await expect(
      catalog(page).getByRole("link", { name: SAMPLE_TITLE }),
    ).toBeVisible();
    await expect(
      catalog(page).getByRole("link", { name: SAMPLE_SPEC_TITLE }),
    ).toBeVisible();

    await search.fill("기억은 주입");
    await expect(
      catalog(page).getByRole("link", { name: new RegExp(KOREAN_ADR_TITLE) }),
    ).toBeVisible();

    await search.fill("맞지 않는 글자");
    await expect(catalog(page).getByText("맞는 문서가 없어요")).toBeVisible();
  });

  await test.step("mermaid 는 flowchart 를 손그림과 classDef 색으로, sequence 를 기본 모양으로 그리고 틀린 블록만 원문을 남긴다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.addInitScript(() => localStorage.setItem("theme", "dark"));
    await page.goto("/dev-docs/docs/features/chat/other/README.md");
    const diagrams = article(page).getByTestId("mermaid-diagram");
    await expect(diagrams).toHaveCount(2);

    const flow = diagrams.nth(0);
    await expect(flow.locator("svg")).toBeVisible();
    // 손그림 노드는 mermaid 가 data-look="handDrawn" 과 rough-node 로 그린다.
    await expect(
      flow.locator('svg .rough-node[data-look="handDrawn"]'),
    ).toHaveCount(2);
    // 손그림은 classDef 의 fill 을 그 색의 빗금 선(stroke)으로 칠한다.
    const strokes = await flow
      .locator("svg .rough-node.warm path")
      .evaluateAll((nodes) =>
        nodes.map((node) => node.getAttribute("stroke")?.toLowerCase()),
      );
    expect(strokes).toContain(FLOW_FILL);

    await expect(diagrams.nth(1).locator("svg")).toBeVisible();
    // 어두운 테마여도 흰 바탕이다. 테마 전환 애니메이션이 끝날 때까지 다시 본다.
    await expect(page.locator("html")).toHaveClass(/\bdark\b/);
    await expect(flow).toHaveCSS("background-color", "rgb(255, 255, 255)");

    await expect(
      article(page).getByText("그림을 그리지 못했어요"),
    ).toBeVisible();
    await expect(article(page).getByText("A[[[ 틀린 문법")).toBeVisible();
  });

  await test.step("mermaid 그림을 누르면 화면을 덮는 창에서 원래 크기로 보이고 Esc 와 바깥 누르기로 닫힌다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto("/dev-docs/docs/features/chat/other/README.md");
    const flow = article(page)
      .getByRole("button", { name: "그림 크게 보기" })
      .first();
    await expect(flow.locator("svg")).toBeVisible();

    await flow.click();
    const dialog = page.getByRole("dialog", { name: "그림 크게 보기" });
    await expect(dialog).toBeVisible();
    const dialogBox = (await dialog.boundingBox())!;
    expect(dialogBox.width).toBeGreaterThan(1440 * 0.9);
    // 창 안의 그림은 viewBox 폭 그대로 그린다. 본문 폭에 맞춰 줄이지 않는다.
    // 창이 0.96 배에서 커지며 열리므로 움직임이 끝날 때까지 다시 잰다.
    const diagram = dialog.getByTestId("mermaid-dialog-diagram").locator("svg");
    await expect
      .poll(() =>
        diagram.evaluate((svg) =>
          Math.abs(
            svg.getBoundingClientRect().width -
              (svg as SVGSVGElement).viewBox.baseVal.width,
          ),
        ),
      )
      .toBeLessThanOrEqual(1);

    await page.keyboard.press("Escape");
    await expect(dialog).toHaveCount(0);
    await expect(flow).toBeFocused();

    await flow.click();
    await expect(dialog).toBeVisible();
    await page.mouse.click(4, 4);
    await expect(dialog).toHaveCount(0);

    await flow.click();
    await dialog.getByRole("button", { name: "그림 닫기" }).click();
    await expect(dialog).toHaveCount(0);
  });
});
