import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";
import {
  cleanupMemories,
  confirmDelete,
  createDocument,
  createMemory,
  expectNoHorizontalOverflow,
  memoryRow,
  openRow,
} from "./memory-page.ts";

test("지식 문서는 링크와 주소로 열고 보관한 것을 되살리며 그사이 바뀌면 쓰던 글을 남긴다 @both", async ({
  page,
}, testInfo) => {
  await test.step("지식 링크와 주소로 문서를 열고 보관한 문서를 되살린다", async () => {
    const suffix = `${testInfo.project.name}-${testInfo.repeatEachIndex}`;
    const targetKey = `budget-${suffix}`;
    const title = `이사 준비 ${suffix}`;
    const targetTitle = `이사 예산 ${suffix}`;
    const sameKeyTitle = `같은 key 문서 ${suffix}`;
    try {
      const target = await createDocument(page, {
        collection: "knowledge",
        documentKey: targetKey,
        title: targetTitle,
        content: "예산 본문",
      });
      // key 는 한 사람의 모든 영역에서 하나라 다른 영역에 같은 key 의 문서를 만들지 못하고, 링크는 그 문서 하나로만 간다.
      const sameKey = await page.request.post("/api/memory-documents", {
        data: {
          collection: "identity",
          documentKey: targetKey,
          title: sameKeyTitle,
          content: "다른 영역",
        },
      });
      expect(sameKey.status()).toBe(409);
      const source = await createDocument(page, {
        collection: "knowledge",
        documentKey: `move-${suffix}`,
        title,
        content: `[[${targetKey}]] [[unknown]] <script>외부 글</script>`,
      });
      await page.goto(`/memory?memory=${source.id}`);
      const sourceRow = memoryRow(page, title);
      await expect(sourceRow.getByTestId("knowledge-body")).toContainText(
        "unknown (없는 문서)",
      );
      await expect(sourceRow.getByRole("link")).toHaveCount(1);
      // 원문 HTML 은 대화 답과 같이 태그로 실행하지 않고 글자로 남긴다.
      await expect(sourceRow.locator("script")).toHaveCount(0);
      await expect(
        sourceRow.getByText("<script>외부 글</script>", { exact: false }),
      ).toBeVisible();
      await sourceRow.getByRole("link", { name: targetTitle }).click();

      const targetRow = memoryRow(page, targetTitle);
      await expect(page).toHaveURL(new RegExp(`memory=${target.id}$`));
      await expect(targetRow.getByText("예산 본문")).toBeVisible();
      await clickAndWaitForResponse(
        page,
        targetRow.getByRole("button", { name: "보관", exact: true }),
        "POST",
        new RegExp(`^/api/memories/${target.id}/archive$`),
      );
      await expect(
        page.getByRole("list", { name: "보관한 목록" }),
      ).toContainText(targetTitle);

      await page.reload();
      await expect(
        targetRow.getByText("보관해서 답에 넣지 않음"),
      ).toBeVisible();
      await expect(targetRow.getByText("예산 본문")).toBeVisible();
      await clickAndWaitForResponse(
        page,
        targetRow.getByRole("button", { name: "되살리기", exact: true }),
        "POST",
        new RegExp(`^/api/memories/${target.id}/restore$`),
      );
      await expect(
        page.getByRole("list", { name: "기억 목록", exact: true }),
      ).toContainText(targetTitle);
      await expectNoHorizontalOverflow(page);

      await page.request.delete(`/api/memories/${target.id}`);
      await page.reload();
      await expect(
        page.getByText("찾을 수 없는 문서", { exact: true }),
      ).toBeVisible();
    } finally {
      await cleanupMemories(page, [title, targetTitle, sameKeyTitle]);
    }
  });

  await test.step("그사이 바뀐 문서는 다시 열게 하고 쓰던 글을 남긴다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const key = `race-${testInfo.project.name}`;
    const title = `경합 검사 ${testInfo.project.name}`;
    try {
      const { id } = await createDocument(page, {
        documentKey: key,
        title,
        content: "평문-표식-2200",
      });
      await page.goto("/memory");
      const row = memoryRow(page, title);
      await openRow(page, title);
      await expect(row.getByText("평문-표식-2200")).toBeVisible();

      // 문서를 열어 고치는 사이에 다른 곳에서 문서가 바뀐다.
      await row.getByRole("button", { name: "고치기" }).click();
      await expect(row.getByRole("textbox")).toHaveValue("평문-표식-2200");
      const bumped = await page.request.put(`/api/memory-documents/${id}`, {
        data: { content: "평문-표식-2201", expectedRevision: 1 },
      });
      expect(bumped.ok()).toBe(true);

      await row.getByRole("textbox").fill("평문-표식-2202");
      await row.getByRole("button", { name: "저장" }).click();
      await expect(
        row.getByText("그사이 문서가 바뀌었어요. 문서를 다시 열어 주세요."),
      ).toBeVisible();
      await expect(
        row.getByText("쓰던 글은 아래 입력 칸에 그대로 있어요.", {
          exact: false,
        }),
      ).toBeVisible();
      await expect(row.getByRole("textbox")).toHaveValue("평문-표식-2202");

      // 안내대로 취소하고 다시 고치면 문서를 새로 열어 바뀐 본문에서 이어서 고칠 수 있다.
      await row.getByRole("button", { name: "취소" }).click();
      await row.getByRole("button", { name: "고치기" }).click();
      await expect(row.getByRole("textbox")).toHaveValue("평문-표식-2201");
      await row.getByRole("textbox").fill("평문-표식-2203");
      await row.getByRole("button", { name: "저장" }).click();
      await expect(row.getByText("평문-표식-2203")).toBeVisible();
    } finally {
      await cleanupMemories(page, [title]);
    }
  });
});

test("지식 문서는 목록에서 열어 고치고 긴 제목과 본문이 화면 안에 놓이며 출처를 보인다 @both", async ({
  page,
}, testInfo) => {
  await test.step("긴 제목은 카드 안에서 말줄이고 펼친 본문은 화면을 넘지 않는다", async () => {
    const key = `wide-${testInfo.project.name}`;
    const title =
      `넘침 검사 ${testInfo.project.name} ${"아주 긴 제목 ".repeat(12)}`.trim();
    try {
      await createDocument(page, {
        documentKey: key,
        title,
        content: "평문-표식-3300 ".repeat(40),
      });
      await page.goto("/memory");
      const label = memoryRow(page, title).getByText(title, { exact: true });
      await expect(label).toHaveCSS("text-overflow", "ellipsis");
      expect(
        await label.evaluate(
          (element) => element.scrollWidth > element.clientWidth,
        ),
      ).toBe(true);
      await openRow(page, title);
      await expect(
        memoryRow(page, title).getByText("평문-표식-3300", { exact: false }),
      ).toBeVisible();
      await expectNoHorizontalOverflow(page);
    } finally {
      await cleanupMemories(page, [title]);
    }
  });

  await test.step("지식 문서 본문은 제목과 목록과 굵은 글씨로 보이고 옛 줄바꿈은 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const suffix = `${testInfo.project.name}-${testInfo.repeatEachIndex}`;
    const title = `문서 모양 ${suffix}`;
    const plainTitle = `옛 기억 ${suffix}`;
    const targetTitle = `연결 문서 ${suffix}`;
    const targetKey = `link-${suffix}`;
    try {
      await createDocument(page, {
        collection: "knowledge",
        documentKey: targetKey,
        title: targetTitle,
        content: "연결 본문",
      });
      await createDocument(page, {
        collection: "knowledge",
        documentKey: `body-${suffix}`,
        title,
        content: `## 준비\n\n- 상자\n- 테이프\n\n**주의**\n\n첫째 줄\n둘째 줄\n\n[[${targetKey}]]`,
      });
      await createMemory(page, {
        scope: "USER",
        title: plainTitle,
        content: "## 그대로\n한 줄\n두 줄",
      });
      await page.goto("/memory");
      await openRow(page, title);
      const row = memoryRow(page, title);
      const body = row.getByTestId("knowledge-body");
      await expect(
        body.getByRole("heading", { name: "준비", exact: true }),
      ).toBeVisible();
      await expect(body.getByText("## 준비")).toHaveCount(0);
      await expect(
        body.getByRole("listitem").filter({ hasText: "상자" }),
      ).toBeVisible();
      await expect(
        body.getByRole("listitem").filter({ hasText: "테이프" }),
      ).toBeVisible();
      await expect(body.locator("strong", { hasText: "주의" })).toBeVisible();
      await expect(body.getByText("**주의**")).toHaveCount(0);
      expect(await body.innerText()).toMatch(/첫째 줄\n둘째 줄/);
      await expect(body.getByRole("link", { name: targetTitle })).toBeVisible();

      await openRow(page, plainTitle);
      const plain = memoryRow(page, plainTitle);
      await expect(plain.getByText("## 그대로")).toBeVisible();
      await expect(plain.getByTestId("knowledge-body")).toHaveCount(0);
      expect(await plain.innerText()).toMatch(/한 줄\n두 줄/);

      await openRow(page, title);
      await row.getByRole("button", { name: "고치기" }).click();
      await row.getByRole("textbox").fill("고친 본문");
      await row.getByRole("button", { name: "저장" }).click();
      await expect(row.getByText("고친 본문")).toBeVisible();
      await row.getByRole("button", { name: "이력 보기" }).click();
      const history = row.getByRole("list", { name: "이력 목록" });
      await expect(history.getByText("## 준비")).toBeVisible();
      await expect(history.getByRole("heading", { name: "준비" })).toHaveCount(
        0,
      );
      await expectNoHorizontalOverflow(page);
    } finally {
      await cleanupMemories(page, [title, plainTitle, targetTitle]);
    }
  });

  await test.step("한 목록에서 문서를 눌러 열고 고치고 지운다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const key = `profile-${testInfo.project.name}`;
    const title = `지원서 공통 프로필 ${testInfo.project.name}`;
    try {
      await createDocument(page, {
        collection: "identity",
        documentKey: key,
        title,
        content: "평문-표식-7391",
      });
      await page.goto("/memory");
      await expect(page.getByRole("tab")).toHaveCount(0);

      const row = memoryRow(page, title);
      await expect(row).toBeVisible();
      await expect(row.getByText("민감", { exact: true })).toHaveCount(0);
      await expect(row.getByText("신원")).toBeVisible();
      await expect(page.getByText("평문-표식-7391")).toHaveCount(0);

      await openRow(page, title);
      await expect(row.getByText("평문-표식-7391")).toBeVisible();
      await expect(row.getByText(key, { exact: true })).toBeVisible();

      await row.getByRole("button", { name: "고치기" }).click();
      await row.getByRole("textbox").fill("평문-표식-8802");
      await row.getByRole("button", { name: "저장" }).click();
      await expect(row.getByText("평문-표식-8802")).toBeVisible();

      // 접으면 본문을 그리지 않는다.
      await row.getByRole("button", { name: title }).click();
      await expect(page.getByText("평문-표식-8802")).toHaveCount(0);

      await page.reload();
      await openRow(page, title);
      await memoryRow(page, title)
        .getByRole("button", { name: "지우기" })
        .click();
      await expect(page.getByText("이 문서를 지울까요?")).toBeVisible();
      await page
        .getByRole("alertdialog")
        .getByRole("button", { name: "취소" })
        .click();
      await expect(page.getByRole("alertdialog")).toHaveCount(0);
      await confirmDelete(page, title);
      await expect(memoryRow(page, title)).toHaveCount(0);
    } finally {
      await cleanupMemories(page, [title]);
    }
  });

  await test.step("문서 목록 응답은 본문을 싣지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const key = `list-${testInfo.project.name}`;
    const title = `목록 검사 ${testInfo.project.name}`;
    try {
      await createDocument(page, {
        documentKey: key,
        title,
        content: "평문-표식-4400",
      });
      const listed = await (
        await page.request.get("/api/memory-documents")
      ).text();
      expect(listed).toContain(key);
      expect(listed).not.toContain("평문-표식-4400");
      expect(listed).not.toContain('"content"');
    } finally {
      await cleanupMemories(page, [title]);
    }
  });

  await test.step("문서 줄에 출처 표시를 보이고 펼치면 열 수 있는 대화에만 링크를 단다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 가장 좁은 폰 폭에서도 출처 문구가 줄을 넘지 않는지 본다. mobile 프로젝트 폭은 390 이다
    if (testInfo.project.name === "mobile")
      await page.setViewportSize({ width: 360, height: 800 });
    const key = `provenance-${testInfo.project.name}`;
    const title = `출처 문서 ${testInfo.project.name}`;
    try {
      const { id } = await createDocument(page, {
        documentKey: key,
        title,
        content: "평문-표식-4400",
      });
      // 서버가 그린 첫 목록은 바꿀 수 없어, 저장 뒤 다시 읽는 목록에 출처 표시를 넣는다.
      await page.route("**/api/memories", async (route) => {
        if (route.request().method() !== "GET") return route.fallback();
        const response = await route.fetch();
        const rows = (await response.json()) as { id: number }[];
        await route.fulfill({
          response,
          json: rows.map((row) =>
            row.id === id
              ? {
                  ...row,
                  provenance: [
                    {
                      kind: "EXTERNAL",
                      at: "2026-10-01T00:00:00Z",
                      conversationId: null,
                      executionId: 88,
                    },
                    {
                      kind: "UNATTENDED",
                      at: "2026-10-01T00:01:00Z",
                      conversationId: null,
                      executionId: null,
                    },
                  ],
                }
              : row,
          ),
        });
      });
      await page.goto("/memory");
      await openRow(page, title);
      const row = memoryRow(page, title);
      await row.getByRole("button", { name: "고치기" }).click();
      await row.getByRole("textbox").fill("평문-표식-4401");
      await row.getByRole("button", { name: "저장" }).click();

      await expect(row.getByTestId("memory-provenance-kind")).toHaveText([
        "메일이나 웹을 읽은 대화에서 기억함",
        "사람이 묻지 않은 실행에서 기억함",
      ]);
      const marks = row.getByTestId("memory-provenance");
      await expect(marks).toHaveCount(2);
      await expect(
        marks.nth(0).getByRole("link", { name: "실행 기록 보기" }),
      ).toHaveAttribute("href", "/executions/88");
      await expect(marks.nth(1).getByRole("link")).toHaveCount(0);
      await expectNoHorizontalOverflow(page);
    } finally {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await cleanupMemories(page, [title]);
    }
  });
});
