import { shoot } from "./warm-screenshot.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import {
  expect,
  PERSONA_AGENT_CODE,
  PERSONA_GROUP_AGENT_CODE,
  setAgentVisibility,
  setSession,
  test,
} from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";

const NAME = "weekly-plan";

function skillMd(name: string, description: string): string {
  return `---\nname: ${name}\ndescription: ${description}\n---\n# 주간 계획\n\n요일별로 할 일을 나눠요.\n`;
}

function skillsSection(page: Page) {
  return page.getByRole("region", { name: "스킬", exact: true });
}

function skillRow(page: Page, name: string) {
  return skillsSection(page).locator("li").filter({ hasText: name });
}

async function putSkill(
  page: Page,
  code: string,
  name: string,
  description: string,
) {
  const response = await page.request.put(
    `/api/agents/${code}/skills/${name}`,
    {
      data: { skillMd: skillMd(name, description), files: [] },
    },
  );
  if (!response.ok())
    throw new Error(
      `스킬을 올리지 못했다: ${name} ${response.status()} ${await response.text()}`,
    );
}

/** 검사가 남긴 스킬을 지운다. 없으면 그대로 둔다. */
async function removeSkill(page: Page, code: string, name: string) {
  await page.request.delete(`/api/agents/${code}/skills/${name}`);
}

/** 스킬 이름과 본문을 채운다. */
async function fillSkill(page: Page, name: string, body: string) {
  await page.getByLabel("스킬 이름").fill(name);
  await page.getByRole("textbox", { name: "SKILL.md 본문" }).fill(body);
}

function saveButton(page: Page) {
  return page.getByRole("button", { name: "저장", exact: true });
}

async function uploadFiles(page: Page, files: Record<string, string>) {
  await page.getByLabel("참고 파일 올리기").setInputFiles(
    Object.entries(files).map(([name, content]) => ({
      name,
      mimeType: name.endsWith(".md") ? "text/markdown" : "text/plain",
      buffer: Buffer.from(content),
    })),
  );
}

async function readSkill(page: Page, code: string, name: string) {
  const response = await page.request.get(`/api/agents/${code}/skills/${name}`);
  expect(response.status()).toBe(200);
  return (await response.json()) as {
    description: string;
    files: { path: string; size: number; content: string }[];
  };
}

function savedFile(path: string, content: string) {
  return { path, size: Buffer.byteLength(content), content };
}

test("일반 사용자가 자기 에이전트에 스킬과 참고 파일을 만들고, 바뀐 점을 비교하며 고치고, 지운다", async ({
  context,
  page,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  const created = await page.request.post("/api/agents", {
    data: { name: "스킬 편집 비서" },
  });
  expect(created.ok()).toBeTruthy();
  const { code } = (await created.json()) as { code: string };
  const detail = new RegExp(`/agents/${code}$`);
  const files = page.getByRole("region", { name: "참고 파일" });
  const guide = page.getByRole("textbox", { name: "references/guide.md 본문" });
  const openGuide = () =>
    page.getByText("references/guide.md 내용 고치기", { exact: true }).click();
  try {
    await test.step("새 스킬의 설명은 60자까지 저장한다", async () => {
      await page.goto(`/agents/${code}/skills/new`);
      const description = "이번 주 계획을 세워요".padEnd(60, "요");
      await fillSkill(page, NAME, skillMd(NAME, description));
      await uploadFiles(page, {
        "guide.md": "원래 안내",
        "keep.md": "월요일은 장보기",
        "remove.md": "지울 안내",
      });
      await expect(
        files.getByText("references/remove.md", { exact: true }),
      ).toBeVisible();
      await saveButton(page).click();
      await expect(page).toHaveURL(detail);
      const row = skillRow(page, NAME);
      await expect(row.getByText("올린 스킬")).toBeVisible();
      await expect(row.getByText(description)).toBeVisible();
      await expect(skillsSection(page).getByText("기본 스킬")).toHaveCount(0);
    });

    await test.step("본문과 참고 파일을 고치고 더하고 지우며 비교한다", async () => {
      await skillRow(page, NAME)
        .getByRole("link", { name: `${NAME} 편집` })
        .click();
      await page
        .getByRole("textbox", { name: "SKILL.md 본문" })
        .fill(skillMd(NAME, "다음 주 계획을 세워요"));
      await openGuide();
      await expect(guide).toHaveValue("원래 안내");
      await guide.fill("고친 안내");
      await page
        .getByRole("button", { name: "references/remove.md 빼기" })
        .click();
      await uploadFiles(page, { "new.md": "새 양식" });
      await page.getByLabel("new.md 위치").selectOption("templates");

      const changes = page.getByRole("region", { name: "저장 전 바뀐 점" });
      await expect(changes.locator("summary")).toHaveText([
        "SKILL.md · 수정",
        "references/guide.md · 수정",
        "references/remove.md · 삭제",
        "templates/new.md · 추가",
      ]);
      await changes
        .getByText("references/guide.md · 수정", { exact: true })
        .click();
      await expect(
        changes.getByText("원래 안내", { exact: true }),
      ).toBeVisible();
      await expect(
        changes.getByText("고친 안내", { exact: true }),
      ).toBeVisible();
      await saveButton(page).click();
      await expect(page).toHaveURL(detail);
      await expect(
        skillRow(page, NAME).getByText("다음 주 계획을 세워요"),
      ).toBeVisible();
      // 손대지 않은 참고 파일은 내용을 다시 보내지 않아도 남는다.
      expect((await readSkill(page, code, NAME)).files).toEqual([
        savedFile("references/guide.md", "고친 안내"),
        savedFile("references/keep.md", "월요일은 장보기"),
        savedFile("templates/new.md", "새 양식"),
      ]);
    });

    await test.step("다시 열면 고친 내용이 있고, 취소하고 지운다", async () => {
      await skillRow(page, NAME)
        .getByRole("link", { name: `${NAME} 내용 고치기` })
        .click();
      await expect(
        page.getByRole("textbox", { name: "SKILL.md 본문" }),
      ).toHaveValue(skillMd(NAME, "다음 주 계획을 세워요"));
      await openGuide();
      await expect(guide).toHaveValue("고친 안내");
      await page.getByRole("link", { name: "취소", exact: true }).click();

      await skillRow(page, NAME)
        .getByRole("button", { name: `${NAME} 삭제` })
        .click();
      const dialog = page.getByRole("alertdialog", {
        name: `${NAME} 스킬을 지울까요?`,
      });
      await dialog.getByRole("button", { name: "지우기" }).click();
      await expect(dialog).toBeHidden();
      await expect(skillRow(page, NAME)).toHaveCount(0);
    });
  } finally {
    await removeSkill(page, code, NAME);
    await page.request.delete(`/api/agents/${code}`);
  }
});

test("저장할 수 없는 스킬은 까닭을 한국어로 알리고 편집기에 남으며, 고치면 저장한다", async ({
  page,
}) => {
  // 규칙과 한도마다의 문구는 skill-editor.test.ts 가 본다. 여기서는 오류가 보이는 자리와 서버와 맞닿는 것만 본다.
  const existing = "existing-skill";
  const flow = "flow-mapping";
  const puts: string[] = [];
  page.on("request", (request) => {
    if (request.method() === "PUT") puts.push(request.url());
  });
  const expectRefused = async (message: string) => {
    await saveButton(page).click();
    await expect(
      page.getByRole("alert").filter({ hasText: message }),
    ).toBeVisible();
    await expect(page).toHaveURL(/\/skills\/new$/);
  };
  try {
    await putSkill(page, PERSONA_AGENT_CODE, existing, "먼저 올린 설명");
    await page.goto(`/agents/${PERSONA_AGENT_CODE}`);
    await skillsSection(page).getByRole("link", { name: "스킬 추가" }).click();
    await expect(page).toHaveURL(
      new RegExp(`/agents/${PERSONA_AGENT_CODE}/skills/new$`),
    );

    await test.step("텍스트가 아닌 파일은 올리지 못한다", async () => {
      await page.getByLabel("참고 파일 올리기").setInputFiles({
        name: "photo.png",
        mimeType: "image/png",
        buffer: Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x00]),
      });
      await expect(
        page
          .getByRole("alert")
          .filter({ hasText: "photo.png: 텍스트 파일만 올릴 수 있어요." }),
      ).toBeVisible();
      await expect(page.getByText("아직 참고 파일이 없어요.")).toBeVisible();
    });

    await test.step("앞머리 이름이 다르거나 이미 올린 이름이면 저장 요청을 보내지 않는다", async () => {
      await fillSkill(
        page,
        "name-mismatch",
        skillMd("another-name", "이름이 달라요"),
      );
      await expectRefused("앞머리의 name 이 스킬 이름과 같아야 해요.");
      await fillSkill(page, existing, skillMd(existing, "덮어쓰려는 설명"));
      await expectRefused("이미 같은 이름의 스킬이 있어요");
      expect(puts).toEqual([]);
      const missing = await page.request.get(
        `/api/agents/${PERSONA_AGENT_CODE}/skills/name-mismatch`,
      );
      expect(missing.status()).toBe(404);
      expect(
        (await readSkill(page, PERSONA_AGENT_CODE, existing)).description,
      ).toBe("먼저 올린 설명");
    });

    await test.step("Hermes 기본 스킬과 같은 이름은 서버가 거절한다", async () => {
      await fillSkill(
        page,
        "hermes-help",
        skillMd("hermes-help", "겹치는 이름"),
      );
      await expectRefused(
        "이미 쓰고 있는 이름이에요. 다른 스킬 이름을 골라 주세요.",
      );
    });

    await test.step("플로 매핑 앞머리는 서버가 읽어 저장한다", async () => {
      await fillSkill(
        page,
        flow,
        `---\n{name: ${flow}, description: 플로 매핑으로 적어요}\n---\n# 본문\n`,
      );
      await saveButton(page).click();
      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}$`),
      );
      expect(
        (await readSkill(page, PERSONA_AGENT_CODE, flow)).description,
      ).toBe("플로 매핑으로 적어요");
    });
  } finally {
    for (const name of ["name-mismatch", existing, flow])
      await removeSkill(page, PERSONA_AGENT_CODE, name);
  }
});

test("참고 파일의 위치를 templates 로 바꿔 저장하고, 미리보기는 앞머리와 들어온 HTML 을 그리지 않는다 @both", async ({
  page,
}, testInfo) => {
  const name = "template-skill";
  const body = `---\nname: ${name}\ndescription: 미리보기 설명\n---\n# 미리보기 제목\n\n<b>굵게</b> 글\n`;
  try {
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await fillSkill(page, name, body);

    await test.step("미리보기", async () => {
      await page.getByRole("button", { name: "미리보기" }).click();
      const preview = page.getByRole("region", { name: "SKILL.md 미리보기" });
      await expect(
        preview.getByRole("heading", { name: "미리보기 제목" }),
      ).toBeVisible();
      await expect(preview.getByText("미리보기 설명")).toHaveCount(0);
      await expect(preview.locator("b")).toHaveCount(0);
      await page.getByRole("button", { name: "편집" }).click();
      await expect(
        page.getByRole("textbox", { name: "SKILL.md 본문" }),
      ).toHaveValue(body);
    });

    await test.step("위치를 고르는 상자의 배치와 저장", async () => {
      await uploadFiles(page, { "form.txt": "양식" });
      const location = page.getByLabel("form.txt 위치");
      const selectBox = (await location.boundingBox())!;
      const arrowBox = (await location
        .locator("..")
        .locator("svg")
        .boundingBox())!;
      expect(arrowBox.x, "화살표는 선택 상자 안에 있다").toBeGreaterThan(
        selectBox.x,
      );
      expect(
        arrowBox.y + arrowBox.height / 2,
        "화살표는 선택 상자 높이의 가운데에 있다",
      ).toBeCloseTo(selectBox.y + selectBox.height / 2, 0);
      const rightGap =
        selectBox.x + selectBox.width - arrowBox.x - arrowBox.width;
      expect(
        rightGap,
        "화살표가 오른쪽 테두리를 벗어나지 않는다",
      ).toBeGreaterThan(0);
      expect(
        rightGap,
        "화살표는 선택 상자의 오른쪽 여백에 붙어 있다",
      ).toBeLessThan(arrowBox.width);
      await location.focus();
      await shoot(
        page,
        testInfo,
        "skill-select",
        page.getByRole("region", { name: "참고 파일" }),
      );
      await location.selectOption("templates");
      await saveButton(page).click();
      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}$`),
      );
      const saved = await readSkill(page, PERSONA_AGENT_CODE, name);
      expect(saved.files.map((file) => file.path)).toEqual([
        "templates/form.txt",
      ]);
    });
  } finally {
    await removeSkill(page, PERSONA_AGENT_CODE, name);
  }
});

test("관리자는 Hermes 기본 스킬을 끄고 켜며, 점과 밑줄이 든 이름도 같다", async ({
  page,
}) => {
  const names = ["hermes-help", "note_taking.v2"];
  try {
    await page.goto(`/admin/agents/${PERSONA_AGENT_CODE}`);
    for (const name of names) {
      const row = skillRow(page, name);
      await expect(row.getByText("기본 스킬")).toBeVisible();
      // Hermes 기본 스킬에는 편집과 삭제가 없다.
      await expect(row.getByRole("link", { name: /편집/ })).toHaveCount(0);
      await expect(row.getByRole("button", { name: /삭제/ })).toHaveCount(0);
      const toggle = row.getByRole("switch");
      await expect(toggle).toHaveAttribute("aria-checked", "true");
      await toggle.click();
      await expect(toggle).toHaveAttribute("aria-checked", "false");
    }
    await page.reload();
    for (const name of names)
      await expect(skillRow(page, name).getByRole("switch")).toHaveAttribute(
        "aria-checked",
        "false",
      );
  } finally {
    for (const name of names) {
      const restore = await page.request.put(
        `/api/admin/agents/${PERSONA_AGENT_CODE}/skills/${name}/enabled`,
        { data: { enabled: true } },
      );
      expect(restore.ok()).toBeTruthy();
    }
  }
});

test("Hermes 기본 스킬은 일반 화면에 없고, 일반 사용자가 끄고 켜는 경로는 닫힌다 @both", async ({
  context,
  page,
  isolatedMember,
}) => {
  await page.goto(`/agents/${PERSONA_AGENT_CODE}`);
  // 목록을 다 그린 뒤에 없는 것을 본다.
  await expect(
    skillsSection(page).getByRole("link", { name: "스킬 추가" }),
  ).toBeVisible();
  await expect(skillRow(page, "hermes-help")).toHaveCount(0);
  await expect(skillRow(page, "note_taking.v2")).toHaveCount(0);
  const listed = await page.request.get(
    `/api/agents/${PERSONA_AGENT_CODE}/skills`,
  );
  expect(
    (await listed.json()).skills.every(
      (skill: { source: string }) => skill.source === "UPLOADED",
    ),
  ).toBeTruthy();

  await setSession(context, isolatedMember);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  const adminSkills = `/api/admin/agents/${PERSONA_AGENT_CODE}/skills`;
  expect((await page.request.get(adminSkills)).status()).toBe(403);
  const disable = { data: { enabled: false } };
  expect(
    (
      await page.request.put(`${adminSkills}/hermes-help/enabled`, disable)
    ).status(),
  ).toBe(403);
  // 자기 에이전트에도 일반 경로로는 끄지 못한다.
  const created = await page.request.post("/api/agents", {
    data: { name: "기본 스킬 확인 비서" },
  });
  expect(created.ok()).toBeTruthy();
  const { code } = (await created.json()) as { code: string };
  try {
    expect(
      (
        await page.request.put(
          `/api/agents/${code}/skills/hermes-help/enabled`,
          disable,
        )
      ).status(),
    ).toBe(404);
  } finally {
    await page.request.delete(`/api/agents/${code}`);
  }
});

test("그룹 에이전트를 다른 사용자가 열면 목록과 부르는 방법만 있고 편집 단추가 없다 @both", async ({
  context,
  page,
}) => {
  const name = "shared-skill";
  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await setSession(context, { email: TEST_EMAIL, name: "브라우저 테스트" });
  await putSkill(page, PERSONA_GROUP_AGENT_CODE, name, "함께 쓰는 스킬");
  await setAgentVisibility(PERSONA_GROUP_AGENT_CODE, "GROUP");
  try {
    await setSession(context, {
      email: "member@example.com",
      name: "가족 사용자",
    });
    await page.goto(`/agents/${PERSONA_GROUP_AGENT_CODE}`);

    const section = skillsSection(page);
    await expect(
      skillRow(page, name).getByText("함께 쓰는 스킬"),
    ).toBeVisible();
    await expect(section.getByText("으로 부를 수 있어요.")).toBeVisible();
    await expect(skillRow(page, "hermes-help")).toHaveCount(0);
    await expect(section.getByRole("link", { name: "스킬 추가" })).toHaveCount(
      0,
    );
    await expect(section.getByRole("link", { name: /편집/ })).toHaveCount(0);
    await expect(section.getByRole("button")).toHaveCount(0);
  } finally {
    await setSession(context, { email: TEST_EMAIL, name: "브라우저 테스트" });
    await removeSkill(page, PERSONA_GROUP_AGENT_CODE, name);
    await setAgentVisibility(PERSONA_GROUP_AGENT_CODE, "PRIVATE");
  }
});
