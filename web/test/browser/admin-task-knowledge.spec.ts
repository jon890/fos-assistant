import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { expect, setSession, test } from "./fixtures.ts";
import {
  clickAndWaitForResponse,
  openAdminMenu,
  seedTaskProposal,
} from "./helpers.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET, TEST_EMAIL } from "./settings.ts";

const ROOT = "/api/admin/task-knowledge/playbooks/naver-shopping";
const FILE = `${ROOT}?path=references%2Faccess.md`;
const MAIN = `${ROOT}?path=PLAYBOOK.md`;
const ENDPOINT = /^\/api\/admin\/task-knowledge\/playbooks\/naver-shopping$/;

test("관리자가 공용 파일의 충돌을 확인한 뒤 저장하고 이전 원문을 되돌린다 @both", async ({
  page,
}, testInfo) => {
  await page.goto("/admin/quality");
  await (
    await openAdminMenu(page, testInfo)
  )
    .getByRole("link", { name: "작업 지식", exact: true })
    .click();
  await expect(page).toHaveURL(/\/admin\/task-knowledge$/);
  const tree = page.getByRole("tree", { name: "공용 파일" });
  const site = tree.getByRole("treeitem", { name: /^네이버 쇼핑/ });
  if ((await site.getAttribute("aria-expanded")) !== "true") await site.click();
  await expect(site).toHaveAttribute("aria-expanded", "true");
  const access = site.getByRole("treeitem", { name: /^access\.md/ });
  const playbook = site.getByRole("treeitem", { name: /^PLAYBOOK\.md/ });
  // 키보드로 PLAYBOOK.md 에서 아래로 내려가 references 폴더를 거쳐 access.md 를 고른다.
  await playbook.click();
  await expect(playbook).toHaveAttribute("aria-selected", "true");
  await expect(
    site.getByRole("treeitem", { name: /^references/ }),
  ).toHaveAttribute("aria-expanded", "true");
  await page.keyboard.press("ArrowDown");
  await page.keyboard.press("ArrowDown");
  await expect(access).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(access).toHaveAttribute("aria-selected", "true");

  const original = await (await page.request.get(FILE)).json();
  const main = await (await page.request.get(MAIN)).json();
  const editor = page.getByRole("textbox", { name: "Markdown 원문" });
  await expect(editor).toHaveValue(original.content);
  // 저장하지 않은 편집이 있으면 다른 파일을 고를 수 없다.
  await editor.fill(`${original.content}\n편집 중`);
  await expect(playbook).toHaveAttribute("aria-disabled", "true");
  // 막힌 항목을 눌러도 고른 파일이 바뀌지 않는지 보려고 강제로 누른다.
  await playbook.click({ force: true });
  await expect(access).toHaveAttribute("aria-selected", "true");
  await page.getByRole("button", { name: "편집 취소" }).click();
  await expect(playbook).not.toHaveAttribute("aria-disabled", "true");
  const other = `${original.content}\n다른 관리자가 접근 절차를 확인했다.\n`;
  const draft = `${original.content}\n화면을 다시 열어 접근 절차를 확인한다.\n`;
  try {
    const competing = await page.request.patch(FILE, {
      data: { expectedRevision: original.revision, content: other },
    });
    expect(competing.ok()).toBeTruthy();

    await editor.fill(draft);
    const rejection = page.waitForResponse(
      (response) =>
        response.request().method() === "PATCH" &&
        ENDPOINT.test(new URL(response.url()).pathname),
    );
    await page.getByRole("button", { name: "저장", exact: true }).click();
    expect((await rejection).status()).toBe(409);
    const conflict = page.getByRole("region", { name: "저장 충돌" });
    await expect(conflict.getByRole("alert")).toHaveText(
      "다른 관리자가 먼저 저장했어요.",
    );
    await expect(conflict.locator("pre")).toContainText(
      "다른 관리자가 접근 절차를 확인했다.",
    );
    await expect(editor).toHaveValue(draft);
    await expect(
      page.getByRole("button", { name: "저장", exact: true }),
    ).toBeDisabled();

    await page.getByRole("button", { name: "최신 버전 확인" }).click();
    const saved = await clickAndWaitForResponse(
      page,
      page.getByRole("button", { name: "저장", exact: true }),
      "PATCH",
      ENDPOINT,
    );
    const savedFile = await saved.json();
    expect(savedFile.revision).toBe(original.revision + 2);
    const previous = page
      .getByRole("region", { name: "파일 이력" })
      .locator(`details[data-revision="${original.revision}"]`);
    await previous.locator("summary").click();
    await expect(previous.locator("pre")).toHaveText(original.content.trim());
    await expect(previous.locator("summary")).toHaveText(
      /버전\s+\d+\s+·\s+.+\s+·\s+.+\d/,
    );

    const restored = await clickAndWaitForResponse(
      page,
      previous.getByRole("button", { name: "이 원문으로 되돌리기" }),
      "POST",
      ENDPOINT,
    );
    expect((await restored.json()).revision).toBe(original.revision + 3);
    await expect(editor).toHaveValue(original.content);
    expect((await (await page.request.get(MAIN)).json()).revision).toBe(
      main.revision,
    );
  } finally {
    const latest = await (await page.request.get(FILE)).json();
    if (latest.content !== original.content) {
      await page.request.post(FILE, {
        data: {
          expectedRevision: latest.revision,
          restoreRevision: original.revision,
        },
      });
    }
  }
});

test("일반 사용자의 작업 지식과 이력에 공용 파일이 나오지 않고 관리자 경로도 거절된다 @both", async ({
  page,
  context,
  isolatedMember,
}) => {
  const publicFile = await page.request.get(FILE);
  expect(publicFile.ok()).toBeTruthy();
  const { id } = await publicFile.json();
  await setSession(context, isolatedMember);
  await page.goto("/memory?knowledge");
  await expect(page.getByText("남겨 둔 작업 요령이 없어요.")).toBeVisible();
  expect(
    (await page.request.get(`/api/task-knowledge/${id}/revisions`)).status(),
  ).toBe(404);
  expect((await page.request.get(FILE)).status()).toBe(403);
  expect(
    (await page.request.get("/api/admin/task-knowledge/proposals")).status(),
  ).toBe(403);
});

test("관리자는 대상 절이 바뀐 제안을 표시로 알아보고 지금 원문에 반영하면 낸 사람의 기억 화면에서 사라진다", async ({
  page,
}, testInfo) => {
  const content = `접근 화면에서 메뉴를 확인한다. ${testInfo.project.name} ${testInfo.repeatEachIndex}`;
  const original = await (await page.request.get(FILE)).json();
  const id = await seedTaskProposal(TEST_EMAIL, {
    site: "naver-shopping",
    section: "access",
    content,
  });
  try {
    await page.goto("/admin/task-knowledge");
    await page.getByRole("tab", { name: "공용 제안" }).click();
    const listed = page
      .getByRole("region", { name: "naver-shopping" })
      .getByRole("button", { name: /access.*1명/ });
    await expect(listed).toBeVisible();
    await expect(listed).not.toContainText("대상 절이 바뀜");
    // 준비한 제안은 사용자가 말로 알려 준 사실이다.
    await expect(listed).toContainText("화면 미확인");

    // 제안한 뒤 다른 관리자가 같은 절을 고친다.
    const changed = original.content.replace(
      /(\{#access\}\n)/,
      "$1\n다른 관리자가 이 절을 고쳤다.\n",
    );
    expect(changed).not.toBe(original.content);
    const edited = await page.request.patch(FILE, {
      data: { expectedRevision: original.revision, content: changed },
    });
    expect(edited.ok()).toBeTruthy();
    await page.getByRole("button", { name: "목록 다시 읽기" }).click();
    await expect(listed).toContainText("대상 절이 바뀜");
    await listed.click();
    const review = page.getByRole("region", { name: "공용 제안 검토" });
    await expect(review).toContainText("제안한 뒤 대상 절이 바뀌었어요.");
    await expect(review).toContainText("사용자가 말로 알려 준 내용");
    await expect(review.getByText(content, { exact: true })).toBeVisible();
    const editor = review.getByRole("textbox", { name: "Markdown 원문" });
    await expect(editor).toHaveValue(changed);
    await editor.fill(`${changed}\n${content}\n`);
    const applied = await clickAndWaitForResponse(
      page,
      review.getByRole("button", { name: "반영하고 저장" }),
      "POST",
      new RegExp(`^/api/admin/task-knowledge/proposals/${id}/accept$`),
    );
    expect(applied.status()).toBe(204);
    await expect(page.getByRole("status")).toHaveText(
      "공용 파일에 반영했어요.",
    );
    expect((await (await page.request.get(FILE)).json()).content).toContain(
      content,
    );

    await page.goto("/memory?knowledge");
    await expect(
      page.getByRole("link", { name: "작업 지식", exact: true }),
    ).toHaveAttribute("aria-current", "page");
    await expect(page.getByText(/검토 전 제안/)).toHaveCount(0);
  } finally {
    const current = await (await page.request.get(FILE)).json();
    if (current.content !== original.content) {
      await page.request.post(FILE, {
        data: {
          expectedRevision: current.revision,
          restoreRevision: original.revision,
        },
      });
    }
    // 반영까지 갔으면 이미 닫혀 404 다.
    await page.request.delete(`/api/task-knowledge/proposals/${id}`);
  }
});

test("공용 요령은 공통을 맨 앞에 두고 겹친 줄과 저장 충돌에도 원문을 남긴다", async ({
  page,
}) => {
  await test.step("브라우저 공통 요령은 공용 파일 목록 맨 앞에 공통으로 보이고, 배포가 바꾼 이력은 배포로 보인다", async () => {
    const sites = (await (
      await page.request.get("/api/admin/task-knowledge/playbooks")
    ).json()) as Array<{ site: string; common?: boolean }>;
    expect(sites[0]).toMatchObject({ site: "browser", common: true });
    const file = (await (await page.request.get(FILE)).json()) as {
      revisions: Array<{ revision: number; deployed?: boolean }>;
    };
    const deployed = file.revisions.find((entry) => entry.deployed);
    expect(
      deployed,
      "배포 마이그레이션이 고치지 않은 접근 파일을 정리해 수정자 없는 이력을 남긴다",
    ).toBeDefined();

    await page.goto("/admin/task-knowledge");
    const tree = page.getByRole("tree", { name: "공용 파일" });
    const first = tree.locator(':scope > [role="treeitem"]').first();
    await expect(first).toHaveAccessibleName(/^브라우저 공통/);
    await expect(
      first.locator(':scope > span [data-variant="secondary"]'),
    ).toHaveText("공통");
    const site = tree.getByRole("treeitem", { name: /^네이버 쇼핑/ });
    if ((await site.getAttribute("aria-expanded")) !== "true")
      await site.click();
    await site.getByRole("treeitem", { name: /^access\.md/ }).click();
    const history = page
      .getByRole("region", { name: "파일 이력" })
      .locator(`details[data-revision="${deployed!.revision}"]`);
    await expect(history.locator("summary")).toContainText("배포");
  });

  await test.step("공용 정리 후보에서 브라우저 공통과 겹친 줄을 보고 파일을 열어 원문을 그대로 두기로 확인한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const original = await (await page.request.get(FILE)).json();
    const sites = "/api/admin/task-knowledge/playbooks";
    const review =
      /^\/api\/admin\/task-knowledge\/playbooks\/naver-shopping\/review$/;
    let reviewed = false;
    await page.route(`**${sites}/naver-shopping/review?*`, async (route) => {
      const result = await route.fetch();
      reviewed = result.ok();
      await route.fulfill({ response: result });
    });
    await page.route(`**${sites}`, async (route) => {
      const result = await route.fetch();
      const options = (await result.json()) as Array<{
        site: string;
        cleanupCandidates: unknown[];
      }>;
      const json = options.map((site) => ({
        ...site,
        cleanupCandidates:
          !reviewed && site.site === "naver-shopping"
            ? [
                {
                  path: "references/access.md",
                  reasons: ["FAILED", "COMMON_OVERLAP"],
                  overlapLines: [
                    "카드를 마쳤다고 하면 멈춘 화면을 한 번 다시 읽는다.",
                  ],
                },
              ]
            : [],
      }));
      await route.fulfill({ response: result, json });
    });
    await page.goto("/admin/task-knowledge");
    const folder = page.getByRole("treeitem", { name: /^네이버 쇼핑/ });
    if ((await folder.getAttribute("aria-expanded")) === "true")
      await folder.click();
    await expect(folder).toHaveAttribute("aria-expanded", "false");
    const candidates = page.getByRole("region", { name: "정리 후보" });
    await expect(candidates).toContainText(
      "실패가 이어짐 · 브라우저 공통과 겹친 줄이 남아 있음",
    );
    await expect(
      candidates
        .getByRole("listitem")
        .filter({ hasText: "멈춘 화면을 한 번 다시 읽는다." })
        .last(),
    ).toBeVisible();
    await candidates
      .getByRole("button", { name: /references\/access\.md/ })
      .click();
    await expect(
      folder.getByRole("treeitem", { name: /^access\.md/ }),
    ).toHaveAttribute("aria-selected", "true");
    const editor = page.getByRole("textbox", { name: "Markdown 원문" });
    await expect(editor).toHaveValue(original.content);
    const kept = await clickAndWaitForResponse(
      page,
      page.getByRole("button", { name: "그대로 두기" }),
      "POST",
      review,
    );
    expect(kept.status()).toBe(204);
    await expect(candidates).toHaveCount(0);
    await expect(editor).toHaveValue(original.content);
    expect((await (await page.request.get(FILE)).json()).revision).toBe(
      original.revision,
    );
  });

  await test.step("새 사이트의 원문은 저장 충돌에도 남고 편집을 취소해야 다른 제안을 열 수 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const proposal = (id: number, site: string, section: string) => ({
      id,
      revision: 1,
      site,
      kind: "NEW_PLAYBOOK",
      filePath: null,
      section,
      content: "사이트 메뉴를 열고 화면을 확인한다.",
      proposerCount: 1,
      rejectedBefore: false,
      rejectedReason: null,
      sectionChanged: false,
      includesHeard: false,
    });
    await page.route("**/api/admin/task-knowledge/proposals", (route) =>
      route.fulfill({
        json: [
          proposal(471, "first-example", "first-guide"),
          proposal(472, "second-example", "second-guide"),
        ],
      }),
    );
    await page.route(
      "**/api/admin/task-knowledge/proposals/471/accept",
      (route) =>
        route.fulfill({
          status: 409,
          json: {
            current: {
              revision: 2,
              path: "PLAYBOOK.md",
              content: "다른 관리자가 먼저 저장한 원문",
            },
          },
        }),
    );

    await page.goto("/admin/task-knowledge");
    await page.getByRole("tab", { name: "공용 제안" }).click();
    await page.getByRole("button", { name: /first-guide/ }).click();
    const form = page.getByRole("region", { name: "새 사이트의 공용 파일" });
    const main = form.getByRole("textbox", { name: "PLAYBOOK.md" });
    const original = await main.inputValue();
    const draft = `${original}새로 작성한 원문`;
    await main.fill(draft);
    const other = page.getByRole("button", { name: /second-guide/ });
    const reload = page.getByRole("button", { name: "목록 다시 읽기" });
    await expect(other).toBeDisabled();
    await expect(reload).toBeDisabled();
    for (const input of await form.getByRole("textbox").all()) {
      if ((await input.inputValue()) === "")
        await input.fill("검토할 참고 파일 원문");
    }

    await form.getByRole("button", { name: "사이트 만들고 반영" }).click();
    await expect(page.getByRole("region", { name: "저장 충돌" })).toBeVisible();
    await expect(main).toHaveValue(draft);
    await expect(other).toBeDisabled();
    const confirm = page.getByRole("button", { name: "최신 버전 확인" });
    await expect(confirm).toBeDisabled();

    await form.getByRole("button", { name: "편집 취소" }).click();
    await expect(main).toHaveValue(original);
    await expect(confirm).toBeEnabled();
    await expect(reload).toBeEnabled();
    await other.click();
    await expect(main).toHaveValue(/site: second-example/);
  });
});

test("관리자가 이름과 영향을 확인해야 사이트가 지워지고 그사이 파일이 바뀌면 지워지지 않는다 @both", async ({
  page,
}, testInfo) => {
  // 두 폭이 같은 서버를 함께 쓸 수 있어 폭마다 다른 사이트를 만든다. 하이픈이 든 도메인은 key 에 해시가 붙어 쓰지 않는다.
  const key = `delete${testInfo.project.name}${testInfo.repeatEachIndex}`
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "");
  const title = `삭제 검사 ${key}`;
  const url = `/api/admin/task-knowledge/playbooks/${key}-com`;
  const removal = new RegExp(`^${url}/delete$`);
  const token = await new SignJWT({ name: "브라우저 검사 사용자" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(TEST_EMAIL)
    .setIssuedAt()
    .setExpirationTime("2m")
    .sign(new TextEncoder().encode(JWT_SECRET));
  const created = await page.request.post(
    `${CONTROL_PLANE_BASE_URL}/api/v1/admin/task-knowledge/playbooks/${key}-com`,
    {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        files: {
          "PLAYBOOK.md": `---\nsite: ${key}-com\ntitle: ${title}\ndomains: [${key}.com]\n---\n## 이용 내역 {#history}\n내역 메뉴를 연다.\n`,
          "references/access.md": "## 접근 {#access}\n첫 화면을 연다.\n",
          "references/flow.md": "## 흐름 {#flow}\n메뉴에서 고른다.\n",
          "references/blocks.md": "## 막힘 {#blocks}\n새로 열어 확인한다.\n",
          "references/handoff.md":
            "## 넘기기 {#handoff}\n확인이 필요하면 알린다.\n",
        },
      },
    },
  );
  expect(created.status()).toBe(204);

  await page.goto("/admin/task-knowledge");
  const folder = page.getByRole("treeitem", { name: new RegExp(`^${title}`) });
  const remove = page.getByRole("button", { name: `${title} 삭제` });
  // 처음 고른 브라우저 공통 요령에는 삭제가 없다.
  await expect(folder).toBeVisible();
  await expect(page.getByRole("button", { name: /삭제$/ })).toHaveCount(0);
  await folder.click();
  await folder.getByRole("treeitem", { name: /^PLAYBOOK\.md/ }).click();

  const dialog = page.getByRole("alertdialog", {
    name: `${title} 작업 지식을 삭제할까요?`,
  });
  const confirm = dialog.getByRole("button", { name: "삭제", exact: true });
  await remove.click();
  await expect(dialog).toContainText("모든 사용자의 비서가 다음 실행부터");
  await expect(confirm).toBeEnabled();
  await dialog.getByRole("button", { name: "취소" }).click();
  await expect(dialog).toHaveCount(0);
  await expect(folder).toBeVisible();

  await remove.click();
  await expect(confirm).toBeEnabled();
  const flow = `${url}?path=references%2Fflow.md`;
  const { revision } = await (await page.request.get(flow)).json();
  const edited = await page.request.patch(flow, {
    data: {
      expectedRevision: revision,
      content: "## 흐름 {#flow}\n다른 관리자가 고쳤다.\n",
    },
  });
  expect(edited.ok()).toBeTruthy();
  const refused = page.waitForResponse((response) =>
    removal.test(new URL(response.url()).pathname),
  );
  await confirm.click();
  expect((await refused).status()).toBe(409);
  await expect(dialog.getByRole("alert")).toContainText("파일이 바뀌었습니다");
  await expect(confirm).toBeDisabled();
  await dialog.getByRole("button", { name: "취소" }).click();

  await remove.click();
  const deleted = await clickAndWaitForResponse(page, confirm, "POST", removal);
  expect(deleted.status()).toBe(204);
  await expect(
    page.getByText(`${title} 작업 지식을 삭제했어요.`),
  ).toBeVisible();
  await expect(folder).toHaveCount(0);
  expect((await page.request.get(`${url}?path=PLAYBOOK.md`)).status()).toBe(
    404,
  );
});
