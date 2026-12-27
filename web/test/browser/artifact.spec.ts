import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { openStart, waitForStartComposer } from "./helpers.ts";
import {
  ARTIFACT_PROBE,
  ARTIFACT_SAME_NAME_PROBE,
} from "../../../test/e2e/fake-hermes.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

/** 새 대화에서 결과물을 만드는 글을 보내고, 답 아래 결과물 줄이 뜰 때까지 기다린다. */
async function sendProbe(page: Page) {
  await openStart(page);
  await waitForStartComposer(page);
  return askProbe(page, ARTIFACT_PROBE, 1);
}

/** 열어 둔 대화에 글을 보내고, 마지막 답 아래 결과물 줄이 그 수만큼 뜰 때까지 기다린다. */
async function askProbe(page: Page, text: string, count: number) {
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
  await expect(page).toHaveURL(CONVERSATION_URL);
  const rows = page
    .getByTestId("assistant-message")
    .last()
    .getByTestId("message-artifact");
  await expect(rows).toHaveCount(count, { timeout: 30_000 });
  return rows;
}

/** API 로 대화 하나를 만들고 그 답까지 받는다. */
async function createConversation(page: Page, text: string): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text, agentCode: "browser" },
  });
  expect(
    created.ok(),
    `대화를 만들지 못했다: ${created.status()}`,
  ).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

/** 메일로 보낼 수 있는 크기의 상한이다. 서버가 연결마다 주는 값의 대역이다. */
const MAIL_LIMIT = 17 * 1024 * 1024;

/** 파일 줄에서 본인에게 보낸다. 확인 창을 거쳐야 보내고, 결과를 모르면 다시 보내라고 하지 않는다. */
async function sendToSelf(page: Page, row: Locator) {
  const previews: unknown[] = [];
  const sends: unknown[] = [];
  let answer: { status?: number; json: object } = {
    json: { confirmed: true, address: "me@example.com" },
  };
  await page.route("**/api/file-sends/previews", (route) => {
    previews.push(route.request().postDataJSON());
    return route.fulfill({
      json: {
        ticket: `ticket-${previews.length}`,
        address: "me@example.com",
        fileName: "가계부.xlsx",
        byteSize: 2048,
      },
    });
  });
  await page.route("**/api/file-sends", (route) => {
    sends.push(route.request().postDataJSON());
    return route.fulfill(answer);
  });
  const dialog = page.getByTestId("file-send-dialog");
  const button = row.getByRole("button", {
    name: "내 Gmail 로 보내기: 11월 가계부",
  });
  const open = () => button.click();
  const send = () => dialog.getByRole("button", { name: "보내기" }).click();
  const close = async () => {
    await dialog.getByRole("button", { name: "닫기" }).click();
    await expect(dialog).toHaveCount(0);
    await expect(button).toBeFocused();
  };

  await open();
  await expect(dialog).toContainText("me@example.com");
  await expect(dialog).toContainText("가계부.xlsx");
  await expect(dialog).toContainText("2.0 KB");
  await dialog.getByRole("button", { name: "취소" }).click();
  await expect(dialog).toHaveCount(0);
  expect(sends, "취소했는데 보냈다").toEqual([]);

  await open();
  await send();
  await expect(dialog).toContainText("me@example.com 로 보냈어요");
  await close();
  expect(previews).toEqual([
    { connectorId: "gmail", fileId: 31 },
    { connectorId: "gmail", fileId: 31 },
  ]);
  expect(sends, "표 말고 다른 값을 넘겼다").toEqual([{ ticket: "ticket-2" }]);

  for (const [response, message] of [
    [
      { json: { confirmed: false, address: "me@example.com" } },
      "보냈는지 확인하지 못했어요",
    ],
    [{ status: 502, json: { code: "X" } }, "보낸 편지함을 먼저 확인해 주세요"],
    [
      { status: 410, json: { code: "FILE_SEND_EXPIRED" } },
      "보내지 않았어요. 닫고 다시 눌러 주세요",
    ],
    [
      { status: 400, json: { code: "CONNECTOR_CREDENTIAL_REJECTED" } },
      "외부 서비스 연결에서 다시 연결해 주세요",
    ],
  ] as const) {
    answer = response;
    await open();
    await send();
    await expect(dialog).toContainText(message);
    await expect(dialog.getByRole("button", { name: "보내기" })).toHaveCount(0);
    await close();
  }
}

test("결과물은 스크립트가 막힌 창에서 열리고 내 파일에 넣은 파일은 받거나 찾아갈 수 있다 @both", async ({
  page,
}) => {
  await test.step("비서가 내 파일에 넣은 파일은 답 아래에 제목과 내려받기, 내 파일에서 보기, 확인을 거치는 보내기로 보이고, 보낼 수 있는 크기를 넘는 파일은 단추 대신 까닭과 내려받으라는 안내가 보이고, 지운 파일은 안내만 보인다", async () => {
    const conversationId = await createConversation(
      page,
      `파일 줄 검사 ${Date.now()}`,
    );
    const file = (extra: Record<string, unknown>) => ({
      path: "reports/가계부.xlsx",
      byteSize: 2048,
      deleted: false,
      autoVault: null,
      autoVaultError: null,
      kind: "FILE",
      prompt: null,
      vaultItemId: 31,
      title: "11월 가계부",
      ...extra,
    });
    await page.route(
      `**/api/chat/conversations/${conversationId}/messages/page*`,
      async (route) => {
        const response = await route.fetch();
        const messages = (await response.json()).messages as {
          role: string;
          artifacts: unknown[];
        }[];
        const answer = messages.findLast(
          (message) => message.role === "ASSISTANT",
        );
        if (answer)
          answer.artifacts = [
            file({}),
            file({ path: "", vaultItemId: 32, deleted: true, title: null }),
            file({ vaultItemId: 33, byteSize: MAIL_LIMIT, title: "딱 맞음" }),
            file({
              path: "발급/주민등록표-등본-전체-발급본.pdf",
              vaultItemId: 34,
              byteSize: MAIL_LIMIT + 1,
              title: null,
            }),
          ];
        await route.fulfill({ response, json: asPage(messages) });
      },
    );
    await page.route("**/api/file-sends/targets", (route) =>
      route.fulfill({
        json: [
          {
            connectorId: "gmail",
            label: "내 Gmail 로 보내기",
            maxBytes: MAIL_LIMIT,
          },
        ],
      }),
    );
    await page.goto(`/chat/${conversationId}`);

    const rows = page
      .getByTestId("assistant-message")
      .last()
      .getByTestId("message-put-file");
    await expect(rows).toHaveCount(4);
    await expect(rows.nth(0)).toContainText("11월 가계부");
    await expect(rows.nth(0)).toContainText("표");
    await expect(
      rows.nth(0).getByRole("link", { name: "내려받기" }),
    ).toHaveAttribute("href", "/api/artifact-vault/31/content?download=1");
    await expect(
      rows.nth(0).getByRole("link", { name: "내 파일에서 보기" }),
    ).toHaveAttribute("href", "/files?item=31");
    await expect(rows.nth(1)).toHaveText(/내 파일에서 지운 파일이에요/);
    await expect(rows.nth(1).getByRole("link")).toHaveCount(0);
    await expect(rows.nth(1).getByRole("button")).toHaveCount(0);
    // 상한과 같은 크기까지는 보낼 수 있다
    await expect(rows.nth(2).getByRole("button")).toHaveText(
      "내 Gmail 로 보내기",
    );
    const large = rows.nth(3);
    await expect(large.getByTestId("file-send-too-large")).toHaveText(
      "파일이 17.0 MB 를 넘어 「내 Gmail 로 보내기」 를 쓸 수 없어요. 내려받아 주세요.",
    );
    await expect(large.getByRole("button")).toHaveCount(0);
    await expect(large.getByRole("link", { name: "내려받기" })).toHaveAttribute(
      "href",
      "/api/artifact-vault/34/content?download=1",
    );
    expect(
      await large.evaluate((row) => row.scrollWidth <= row.clientWidth),
      "안내가 줄 밖으로 넘친다",
    ).toBe(true);
    await sendToSelf(page, rows.nth(0));
    // 넣은 파일은 결과물 패널로 여는 줄로 그리지 않는다.
    await expect(
      page
        .getByTestId("assistant-message")
        .last()
        .getByTestId("message-artifact"),
    ).toHaveCount(0);
  });

  await test.step("답 아래 결과물을 누르면 스크립트가 막힌 iframe 에 사진과 함께 뜬다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 평문 HTTP 에서 제공되지 않는 API 없이도 패널을 열 수 있어야 한다.
    await page.addInitScript(() => {
      Object.defineProperty(window.crypto, "randomUUID", { value: undefined });
    });
    const rows = await sendProbe(page);
    // 자동 보관을 켠 다른 테스트와 겹치면 줄 끝에 보관 상태가 붙으므로 이름 단추만 본다.
    await expect(rows.first().getByRole("button")).toHaveText("초안");

    await rows.first().getByRole("button").click();
    const panel = page.getByTestId("artifact-panel");
    await expect(panel.getByRole("heading", { name: "초안" })).toBeVisible();
    const frame = page.getByTestId("artifact-frame");
    await expect(frame).toBeVisible();
    const sandbox = await frame.getAttribute("sandbox");
    expect(sandbox, "iframe 이 스크립트를 허용한다").not.toContain(
      "allow-scripts",
    );
    expect(sandbox).toContain("allow-same-origin");

    // 상대 경로 사진이 로그인 쿠키와 함께 읽혔는지 본다. 깨진 이미지면 naturalWidth 가 0 이다.
    const document = frame.contentFrame();
    const image = document.locator("img");
    await expect(image).toBeVisible();
    await expect
      .poll(() =>
        image.evaluate((img) => (img as HTMLImageElement).naturalWidth),
      )
      .toBeGreaterThan(0);
    // 대역 HTML 의 스크립트는 제목을 「스크립트가 돌았다」 로 바꾸려 한다. 돌지 않았으면 원래 제목이 남는다.
    const inner = await (await frame.elementHandle())?.contentFrame();
    expect(await inner?.title(), "iframe 안에서 스크립트가 돌았다").toBe(
      "초안",
    );

    // 주소를 직접 열어도 스크립트가 돌지 않도록 응답 머리글이 옮겨져 있어야 한다.
    const src = await frame.getAttribute("src");
    expect(src).toBeTruthy();
    const openedUrl = new URL(src!, page.url());
    expect(openedUrl.searchParams.get("open")).toBeTruthy();
    await expect(panel.getByTestId("artifact-open-tab")).toHaveAttribute(
      "href",
      src!,
    );
    const direct = await page.request.get(src!);
    expect(direct.status()).toBe(200);
    const headers = direct.headers();
    expect(headers["content-type"]).toContain("text/html");
    expect(headers["content-security-policy"]).toContain("sandbox");
    expect(headers["content-security-policy"]).not.toContain("allow-scripts");
    expect(headers["x-content-type-options"]).toBe("nosniff");
    // 옮기는 목록 밖의 머리글이 붙으면 같은 출처 iframe 이 막힌다.
    expect(headers["x-frame-options"]).toBeUndefined();

    // 조건부 요청이 Control Plane 까지 가서 304 로 돌아와야 한다. 본문은 비고 캐시 지시는 그대로 붙는다.
    const etag = headers["etag"];
    const lastModified = headers["last-modified"];
    expect(etag, "ETag 가 옮겨지지 않았다").toBeTruthy();
    expect(lastModified, "Last-Modified 가 옮겨지지 않았다").toBeTruthy();
    const byEtag = await page.request.get(src!, {
      headers: { "If-None-Match": etag },
    });
    expect(byEtag.status()).toBe(304);
    expect((await byEtag.body()).length).toBe(0);
    expect(byEtag.headers()["cache-control"]).toBe("private, no-cache");
    const byDate = await page.request.get(src!, {
      headers: { "If-Modified-Since": lastModified },
    });
    expect(byDate.status()).toBe(304);

    await panel.getByRole("button", { name: "결과물 닫기" }).click();
    await expect(panel).toHaveCount(0);

    // 같은 파일을 다시 열어도 이전 응답의 차단 머리글이 남은 캐시 주소를 쓰지 않는다.
    await rows.first().getByRole("button").click();
    await expect(frame).toBeVisible();
    const reopenedSrc = await frame.getAttribute("src");
    expect(reopenedSrc).not.toBe(src);
    expect(new URL(reopenedSrc!, page.url()).pathname).toBe(openedUrl.pathname);
    await expect(panel.getByTestId("artifact-open-tab")).toHaveAttribute(
      "href",
      reopenedSrc!,
    );
    await expect(frame.contentFrame().locator("img")).toBeVisible();
  });
});

test("답 아래 결과물은 이름과 보관 상태, 실패한 까닭을 보이고 작업 과정 패널과 겹치지 않는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("결과물 패널을 연 채 작업 과정 패널을 열면 결과물 패널이 닫힌다", async () => {
    const rows = await sendProbe(page);
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await expect(block).toBeVisible();
    await block.getByTestId("activity-toggle").click();

    await rows.first().getByRole("button").click();
    await expect(page.getByTestId("artifact-panel")).toBeVisible();

    const openActivity = block.getByTestId("activity-open-panel");
    if (testInfo.project.name === "desktop") {
      await openActivity.click();
    } else {
      // 좁은 폭의 결과물 패널은 대화를 덮어 사람이 누를 수 없다. 누른 것과 같은 사건을 보내 패널이 하나만 남는지 본다.
      await openActivity.dispatchEvent("click");
    }
    await expect(page.getByTestId("activity-panel")).toBeVisible();
    await expect(page.getByTestId("artifact-panel")).toHaveCount(0);
    await page
      .getByTestId("activity-panel")
      .getByRole("button", { name: "작업 과정 닫기" })
      .click();
    await expect(page.getByTestId("activity-panel")).toHaveCount(0);
  });

  await test.step("보관에 실패한 까닭과 주소를 링크 없이 표시한다", async () => {
    const address = "https://cdn.example.test/blocked.png?v=2";
    await page.route("**/api/artifact-vault", (route) =>
      route.fulfill({
        status: 422,
        json: {
          code: "ARTIFACT_VAULT_UNSUPPORTED",
          reason: "image_blocked",
          reference: address,
        },
      }),
    );
    const row = page
      .getByTestId("assistant-message")
      .last()
      .getByTestId("message-artifact")
      .first();
    await row.getByRole("button").click();
    const panel = page.getByTestId("artifact-panel");
    await panel.getByTestId("artifact-vault").click();
    const alert = panel.getByRole("alert");
    await expect(alert).toHaveText(
      `서버에서 접근할 수 없는 이미지 주소예요. ${address}`,
    );
    await expect(alert.getByRole("link")).toHaveCount(0);
  });

  await test.step("파일 공간에 자동 보관 스위치가 없고 답 아래 결과물 옆에 보관 상태가 보인다", async () => {
    const conversationUrl = page.url();
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.goto("/files");
    await expect(page.getByTestId("my-files")).toBeVisible();
    await expect(
      page.getByRole("switch", { name: "결과물 자동 보관" }),
    ).toHaveCount(0);

    // 화면 검사의 Control Plane 은 사용자 데이터 key 를 두지 않아 보관 자체는 끝나지 않는다. 보관이 끝나는 것은
    // backend 의 ArtifactAutoVaultTest 가 본다. 여기서는 스위치 없이도 결과물 옆에 상태가 보이는지만 본다.
    await page.goto(conversationUrl);
    const status = page
      .getByTestId("assistant-message")
      .last()
      .getByTestId("message-artifact")
      .first()
      .getByTestId("artifact-auto-vault");
    await expect(status).toHaveText(/보관 중|보관 완료|보관 실패/, {
      timeout: 10_000,
    });
  });

  await test.step("폴더 이름이 같은 결과물은 답 아래 줄과 패널 머리가 같은 이름을 보인다", async () => {
    const rows = await askProbe(page, ARTIFACT_SAME_NAME_PROBE, 2);
    // 줄 순서는 Control Plane 이 정하므로 이름만 본다.
    await expect(rows.filter({ hasText: "가/초안" })).toHaveCount(1);
    await expect(rows.filter({ hasText: "나/초안" })).toHaveCount(1);

    for (const name of ["가/초안", "나/초안"]) {
      await rows.filter({ hasText: name }).getByRole("button").click();
      const panel = page.getByTestId("artifact-panel");
      await expect(panel.getByRole("heading")).toHaveText(name);
      await panel.getByRole("button", { name: "결과물 닫기" }).click();
      await expect(panel).toHaveCount(0);
    }
  });
});
