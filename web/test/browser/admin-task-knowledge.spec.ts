import { expect, setSession, test } from "./fixtures.ts";
import { clickAndWaitForResponse, openAdminMenu } from "./helpers.ts";

const ROOT = "/api/admin/task-knowledge/playbooks/naver-shopping";
const FILE = `${ROOT}?path=references%2Faccess.md`;
const MAIN = `${ROOT}?path=PLAYBOOK.md`;
const ENDPOINT = /^\/api\/admin\/task-knowledge\/playbooks\/naver-shopping$/;

test("관리자가 공용 파일의 충돌을 확인한 뒤 저장하고 이전 원문을 되돌린다", async ({ page }, testInfo) => {
  await page.goto("/admin/quality");
  await (await openAdminMenu(page, testInfo)).getByRole("link", { name: "작업 지식", exact: true }).click();
  await expect(page).toHaveURL(/\/admin\/task-knowledge$/);
  await page.getByRole("combobox", { name: "사이트", exact: true }).selectOption("naver-shopping");
  await page.getByRole("combobox", { name: "파일", exact: true }).selectOption("references/access.md");

  const original = await (await page.request.get(FILE)).json();
  const main = await (await page.request.get(MAIN)).json();
  const editor = page.getByRole("textbox", { name: "Markdown 원문" });
  await expect(editor).toHaveValue(original.content);
  const other = `${original.content}\n다른 관리자가 접근 절차를 확인했다.\n`;
  const draft = `${original.content}\n화면을 다시 열어 접근 절차를 확인한다.\n`;
  try {
    const competing = await page.request.patch(FILE, { data: { expectedRevision: original.revision, content: other } });
    expect(competing.ok()).toBeTruthy();

    await editor.fill(draft);
    const rejection = page.waitForResponse((response) => response.request().method() === "PATCH" && ENDPOINT.test(new URL(response.url()).pathname));
    await page.getByRole("button", { name: "저장", exact: true }).click();
    expect((await rejection).status()).toBe(409);
    const conflict = page.getByRole("region", { name: "저장 충돌" });
    await expect(conflict.getByRole("alert")).toHaveText("다른 관리자가 먼저 저장했어요.");
    await expect(conflict.locator("pre")).toContainText("다른 관리자가 접근 절차를 확인했다.");
    await expect(editor).toHaveValue(draft);
    await expect(page.getByRole("button", { name: "저장", exact: true })).toBeDisabled();

    await page.getByRole("button", { name: "최신 버전 확인" }).click();
    const saved = await clickAndWaitForResponse(page, page.getByRole("button", { name: "저장", exact: true }), "PATCH", ENDPOINT);
    const savedFile = await saved.json();
    expect(savedFile.revision).toBe(original.revision + 2);
    const previous = page.getByRole("region", { name: "파일 이력" }).locator(`details[data-revision="${original.revision}"]`);
    await previous.locator("summary").click();
    await expect(previous.locator("pre")).toHaveText(original.content.trim());
    await expect(previous.locator("summary")).toHaveText(/버전\s+\d+\s+·\s+.+\s+·\s+.+\d/);

    const restored = await clickAndWaitForResponse(page, previous.getByRole("button", { name: "이 원문으로 되돌리기" }), "POST", ENDPOINT);
    expect((await restored.json()).revision).toBe(original.revision + 3);
    await expect(editor).toHaveValue(original.content);
    expect((await (await page.request.get(MAIN)).json()).revision).toBe(main.revision);
  } finally {
    const latest = await (await page.request.get(FILE)).json();
    if (latest.content !== original.content) {
      await page.request.post(FILE, { data: { expectedRevision: latest.revision, restoreRevision: original.revision } });
    }
  }
});

test("일반 사용자는 공용 원문과 이력을 읽고 관리자 편집 경로는 거절된다", async ({ page, context }) => {
  await setSession(context, { email: "member@example.com", name: "가족 사용자" });
  await page.goto("/memory?knowledge");
  const group = page.getByRole("region", { name: "네이버 쇼핑", exact: true });
  await group.getByRole("button", { name: /PLAYBOOK\.md/ }).click();
  await expect(group.getByText(/지난 구매 찾기/)).toBeVisible();
  await expect(group.getByRole("button", { name: "고치기" })).toHaveCount(0);
  await expect(group.getByRole("button", { name: "지우기" })).toHaveCount(0);
  await group.getByRole("button", { name: "이력 보기" }).click();
  await expect(group.getByLabel("이전 버전")).toBeVisible();
  expect((await page.request.get(FILE)).status()).toBe(403);
});
