import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";
import {
  cleanupMemories,
  confirmDelete,
  createDocument,
  expectNoHorizontalOverflow,
  memoryRow,
  openDocumentTab,
  openRow,
} from "./memory-page.ts";

test("문서 탭에서 문서를 눌러 열고 고치고 지운다", async ({ page }, testInfo) => {
  const key = `profile-${testInfo.project.name}`;
  const title = `지원서 공통 프로필 ${testInfo.project.name}`;
  try {
    await createDocument(page, { collection: "identity", documentKey: key, title, content: "평문-표식-7391" });
    await page.goto("/memory");
    // 기억 탭에는 문서가 섞이지 않는다.
    await expect(memoryRow(page, title)).toHaveCount(0);
    await openDocumentTab(page);

    const row = memoryRow(page, title);
    await expect(row).toBeVisible();
    await expect(row.getByText("민감", { exact: true })).toHaveCount(0);
    await expect(row.getByText("신원")).toBeVisible();
    await expect(page.getByText("평문-표식-7391")).toHaveCount(0);

    await openRow(page, title);
    await expect(row.getByText("평문-표식-7391")).toBeVisible();
    await expect(row.getByText("1번째 판")).toBeVisible();

    await row.getByRole("button", { name: "고치기" }).click();
    await row.getByRole("textbox").fill("평문-표식-8802");
    await row.getByRole("button", { name: "저장" }).click();
    await expect(row.getByText("2번째 판")).toBeVisible();

    // 접으면 받은 본문을 버린다.
    await row.getByRole("button", { name: title }).click();
    await expect(page.getByText("평문-표식-8802")).toHaveCount(0);

    await page.reload();
    await openDocumentTab(page);
    await openRow(page, title);
    await memoryRow(page, title).getByRole("button", { name: "지우기" }).click();
    await expect(page.getByText("이 문서를 지울까요?")).toBeVisible();
    await page.getByRole("alertdialog").getByRole("button", { name: "취소" }).click();
    await expect(page.getByRole("alertdialog")).toHaveCount(0);
    await confirmDelete(page, title);
    await expect(memoryRow(page, title)).toHaveCount(0);
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("그사이 바뀐 문서는 다시 열게 하고 쓰던 글을 남긴다", async ({ page }, testInfo) => {
  const key = `race-${testInfo.project.name}`;
  const title = `경합 검사 ${testInfo.project.name}`;
  try {
    const { id } = await createDocument(page, { documentKey: key, title, content: "평문-표식-2200" });
    await page.goto("/memory");
    await openDocumentTab(page);
    const row = memoryRow(page, title);
    await openRow(page, title);
    await expect(row.getByText("평문-표식-2200")).toBeVisible();

    const bumped = await page.request.put(`/api/memory-documents/${id}`, {
      data: { content: "평문-표식-2201", expectedRevision: 1 },
    });
    expect(bumped.ok()).toBe(true);

    await row.getByRole("button", { name: "고치기" }).click();
    await row.getByRole("textbox").fill("평문-표식-2202");
    await row.getByRole("button", { name: "저장" }).click();
    await expect(row.getByText("그사이 문서가 바뀌었어요. 문서를 다시 열어 주세요.")).toBeVisible();
    await expect(row.getByText("쓰던 글은 아래 입력 칸에 그대로 있어요.", { exact: false })).toBeVisible();
    await expect(row.getByRole("textbox")).toHaveValue("평문-표식-2202");

    // 안내대로 취소하고 접었다 다시 펼치면 새 판을 읽어 이어서 고칠 수 있다.
    await row.getByRole("button", { name: "취소" }).click();
    await row.getByRole("button", { name: title }).click();
    await openRow(page, title);
    await expect(row.getByText("평문-표식-2201")).toBeVisible();
    await row.getByRole("button", { name: "고치기" }).click();
    await row.getByRole("textbox").fill("평문-표식-2203");
    await row.getByRole("button", { name: "저장" }).click();
    await expect(row.getByText("3번째 판")).toBeVisible();
    await expect(row.getByText("평문-표식-2203")).toBeVisible();
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("긴 문서를 펼쳐도 좁은 화면에서 넘치지 않는다", async ({ page }, testInfo) => {
  const key = `wide-${testInfo.project.name}`;
  const title = `넘침 검사 ${testInfo.project.name} ${"아주 긴 제목 ".repeat(6)}`.trim();
  try {
    await createDocument(page, { documentKey: key, title, content: "평문-표식-3300 ".repeat(40) });
    await page.goto("/memory");
    await openDocumentTab(page);
    await openRow(page, title);
    await expect(memoryRow(page, title).getByText("평문-표식-3300", { exact: false })).toBeVisible();
    await expectNoHorizontalOverflow(page);
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("문서 목록 응답은 본문을 싣지 않는다", async ({ page }, testInfo) => {
  const key = `list-${testInfo.project.name}`;
  const title = `목록 검사 ${testInfo.project.name}`;
  try {
    await createDocument(page, { documentKey: key, title, content: "평문-표식-4400" });
    const listed = await (await page.request.get("/api/memory-documents")).text();
    expect(listed).toContain(key);
    expect(listed).not.toContain("평문-표식-4400");
    expect(listed).not.toContain('"content"');
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("지식 링크와 주소로 문서를 열고 보관한 문서를 되살린다", async ({ page }, testInfo) => {
  const suffix = `${testInfo.project.name}-${testInfo.repeatEachIndex}`;
  const targetKey = `budget-${suffix}`;
  const title = `이사 준비 ${suffix}`;
  const targetTitle = `이사 예산 ${suffix}`;
  try {
    const target = await createDocument(page, {
      collection: "knowledge", documentKey: targetKey, title: targetTitle, content: "예산 본문",
    });
    const source = await createDocument(page, {
      collection: "knowledge", documentKey: `move-${suffix}`, title,
      content: `[[${targetKey}]] [[unknown]] <script>외부 글</script>`,
    });
    await page.goto(`/memory?memory=${source.id}`);
    await expect(page.getByRole("tab", { name: "문서" })).toHaveAttribute("aria-selected", "true");
    const sourceRow = memoryRow(page, title);
    await expect(sourceRow.getByText("unknown (없는 문서)", { exact: true })).toBeVisible();
    await expect(sourceRow.getByRole("link")).toHaveCount(1);
    await expect(sourceRow.getByText("<script>외부 글</script>", { exact: false })).toBeVisible();
    await sourceRow.getByRole("link", { name: targetTitle }).click();

    const targetRow = memoryRow(page, targetTitle);
    await expect(page).toHaveURL(new RegExp(`memory=${target.id}$`));
    await expect(targetRow.getByText("예산 본문")).toBeVisible();
    await clickAndWaitForResponse(page, targetRow.getByRole("button", { name: "보관", exact: true }), "POST",
      new RegExp(`^/api/memory-documents/${target.id}/archive$`));
    await expect(page.getByRole("list", { name: "보관한 문서" })).toContainText(targetTitle);

    await page.reload();
    await expect(targetRow.getByText("보관됨")).toBeVisible();
    await expect(targetRow.getByText("예산 본문")).toBeVisible();
    await clickAndWaitForResponse(page, targetRow.getByRole("button", { name: "되살리기", exact: true }), "POST",
      new RegExp(`^/api/memory-documents/${target.id}/restore$`));
    await expect(page.getByRole("list", { name: "문서 목록", exact: true })).toContainText(targetTitle);
    await expectNoHorizontalOverflow(page);

    await page.request.delete(`/api/memories/${target.id}`);
    await page.reload();
    await expect(page.getByText("찾을 수 없는 문서", { exact: true })).toBeVisible();
  } finally {
    await cleanupMemories(page, [title, targetTitle]);
  }
});
