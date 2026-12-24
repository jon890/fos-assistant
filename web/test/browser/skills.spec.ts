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

test("주인이 스킬과 참고 파일을 만들고 고치고 지우며, 저장하기 전에 바뀐 점을 비교한다", async ({
  page,
}) => {
  await test.step("만들고 고쳐도 참고 파일이 남고 지우면 사라진다", async () => {
    try {
      await page.goto(`/agents/${PERSONA_AGENT_CODE}`);
      await skillsSection(page)
        .getByRole("link", { name: "스킬 추가" })
        .click();
      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}/skills/new$`),
      );

      await page.getByLabel("스킬 이름").fill(NAME);
      await page
        .getByRole("textbox", { name: "SKILL.md 본문" })
        .fill(skillMd(NAME, "이번 주 계획을 세워요"));
      await page.getByLabel("참고 파일 올리기").setInputFiles({
        name: "guide.md",
        mimeType: "text/markdown",
        buffer: Buffer.from("월요일은 장보기"),
      });
      await expect(
        page
          .getByRole("region", { name: "참고 파일" })
          .getByText("references/guide.md", { exact: true }),
      ).toBeVisible();
      await page.getByRole("button", { name: "저장", exact: true }).click();

      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}$`),
      );
      const row = skillRow(page, NAME);
      await expect(row.getByText("올린 스킬")).toBeVisible();
      await expect(row.getByText("이번 주 계획을 세워요")).toBeVisible();

      // 설명만 고치고 저장한다. 손대지 않은 참고 파일은 내용을 다시 보내지 않고 목록에 남아야 한다.
      await row.getByRole("link", { name: `${NAME} 편집` }).click();
      await expect(
        page
          .getByRole("region", { name: "참고 파일" })
          .getByText("references/guide.md", { exact: true }),
      ).toBeVisible();
      await page
        .getByRole("textbox", { name: "SKILL.md 본문" })
        .fill(skillMd(NAME, "다음 주 계획을 세워요"));
      await page.getByRole("button", { name: "저장", exact: true }).click();

      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}$`),
      );
      await expect(
        skillRow(page, NAME).getByText("다음 주 계획을 세워요"),
      ).toBeVisible();
      const saved = await page.request.get(
        `/api/agents/${PERSONA_AGENT_CODE}/skills/${NAME}`,
      );
      const detail = (await saved.json()) as {
        files: { path: string; size: number }[];
      };
      expect(detail.files).toEqual([
        {
          path: "references/guide.md",
          size: Buffer.byteLength("월요일은 장보기"),
          content: "월요일은 장보기",
        },
      ]);

      await skillRow(page, NAME)
        .getByRole("link", { name: `${NAME} 편집` })
        .click();
      await expect(
        page
          .getByRole("region", { name: "참고 파일" })
          .getByText("references/guide.md", { exact: true }),
      ).toBeVisible();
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
    } finally {
      await removeSkill(page, PERSONA_AGENT_CODE, NAME);
    }
  });

  await test.step("본문과 참고 파일을 고치고 더하고 지우며 비교한다", async () => {
    const name = "editable-files";
    try {
      await page.request.put(
        `/api/agents/${PERSONA_AGENT_CODE}/skills/${name}`,
        {
          data: {
            skillMd: skillMd(name, "고치기 전"),
            files: [
              { path: "references/guide.md", content: "원래 안내" },
              { path: "templates/remove.md", content: "지울 양식" },
            ],
          },
        },
      );
      await page.goto(`/agents/${PERSONA_AGENT_CODE}`);
      await skillRow(page, name)
        .getByRole("link", { name: `${name} 내용 고치기` })
        .click();
      await page
        .getByRole("textbox", { name: "SKILL.md 본문" })
        .fill(skillMd(name, "고친 뒤"));
      await page
        .getByText("references/guide.md 내용 고치기", { exact: true })
        .click();
      await expect(
        page.getByRole("textbox", { name: "references/guide.md 본문" }),
      ).toHaveValue("원래 안내");
      await page
        .getByRole("textbox", { name: "references/guide.md 본문" })
        .fill("고친 안내");
      await page
        .getByRole("button", { name: "templates/remove.md 빼기" })
        .click();
      await page.getByLabel("참고 파일 올리기").setInputFiles({
        name: "new.md",
        mimeType: "text/markdown",
        buffer: Buffer.from("새 양식"),
      });
      await page.getByLabel("new.md 위치").selectOption("templates");
      const changes = page.getByRole("region", { name: "저장 전 바뀐 점" });
      await expect(
        changes.getByText("SKILL.md · 수정", { exact: true }),
      ).toBeVisible();
      await expect(
        changes.getByText("templates/remove.md · 삭제", { exact: true }),
      ).toBeVisible();
      await expect(
        changes.getByText("templates/new.md · 추가", { exact: true }),
      ).toBeVisible();
      await changes
        .getByText("references/guide.md · 수정", { exact: true })
        .click();
      await expect(
        changes.getByText("원래 안내", { exact: true }),
      ).toBeVisible();
      await expect(
        changes.getByText("고친 안내", { exact: true }),
      ).toBeVisible();
      await page.getByRole("button", { name: "저장", exact: true }).click();
      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}$`),
      );
      await skillRow(page, name)
        .getByRole("link", { name: `${name} 편집` })
        .click();
      await expect(
        page.getByRole("textbox", { name: "SKILL.md 본문" }),
      ).toHaveValue(skillMd(name, "고친 뒤"));
      await page
        .getByText("references/guide.md 내용 고치기", { exact: true })
        .click();
      await expect(
        page.getByRole("textbox", { name: "references/guide.md 본문" }),
      ).toHaveValue("고친 안내");
      const saved = await page.request.get(
        `/api/agents/${PERSONA_AGENT_CODE}/skills/${name}`,
      );
      expect((await saved.json()).files).toEqual([
        {
          path: "references/guide.md",
          size: Buffer.byteLength("고친 안내"),
          content: "고친 안내",
        },
        {
          path: "templates/new.md",
          size: Buffer.byteLength("새 양식"),
          content: "새 양식",
        },
      ]);
    } finally {
      await removeSkill(page, PERSONA_AGENT_CODE, name);
    }
  });
});

test("규칙에 어긋난 스킬은 저장 요청을 보내지 않고 한국어 오류를 보인다", async ({
  page,
}) => {
  await test.step("앞머리 이름이 스킬 이름과 다르다", async () => {
    const puts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "PUT") puts.push(request.url());
    });
    try {
      await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
      await page.getByLabel("스킬 이름").fill("name-mismatch");
      await page
        .getByRole("textbox", { name: "SKILL.md 본문" })
        .fill(skillMd("another-name", "이름이 달라요"));
      await page.getByRole("button", { name: "저장", exact: true }).click();

      await expect(
        page
          .getByRole("alert")
          .filter({ hasText: "앞머리의 name 이 스킬 이름과 같아야 해요." }),
      ).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`/skills/new$`));
      expect(puts).toEqual([]);
      const missing = await page.request.get(
        `/api/agents/${PERSONA_AGENT_CODE}/skills/name-mismatch`,
      );
      expect(missing.status()).toBe(404);
    } finally {
      await removeSkill(page, PERSONA_AGENT_CODE, "name-mismatch");
    }
  });

  await test.step("앞머리가 없거나 description 이 비어 있다", async () => {
    const puts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "PUT") puts.push(request.url());
    });
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await page.getByLabel("스킬 이름").fill("no-frontmatter");
    const editor = page.getByRole("textbox", { name: "SKILL.md 본문" });

    await editor.fill("# 앞머리가 없어요\n");
    await page.getByRole("button", { name: "저장", exact: true }).click();
    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "SKILL.md 맨 위에 --- 로 감싼 앞머리가 필요해요." }),
    ).toBeVisible();

    await editor.fill(
      "---\nname: no-frontmatter\ndescription: \n---\n# 설명이 비었어요\n",
    );
    await page.getByRole("button", { name: "저장", exact: true }).click();
    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "앞머리에 description 을 적어 주세요." }),
    ).toBeVisible();
    expect(puts).toEqual([]);
  });

  await test.step("앞머리만 있고 본문이 없다", async () => {
    const puts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "PUT") puts.push(request.url());
    });
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await page.getByLabel("스킬 이름").fill("no-body");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill("---\nname: no-body\ndescription: 본문이 없어요\n---\n\n  \n");
    await page.getByRole("button", { name: "저장", exact: true }).click();

    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "SKILL.md 앞머리 아래에 스킬 본문을 적어 주세요." }),
    ).toBeVisible();
    expect(puts).toEqual([]);
  });

  await test.step("description 이 1,024자를 넘는다", async () => {
    const puts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "PUT") puts.push(request.url());
    });
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await page.getByLabel("스킬 이름").fill("long-description");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("long-description", "가".repeat(1025)));
    await page.getByRole("button", { name: "저장", exact: true }).click();

    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "description 은 1,024자까지 쓸 수 있어요." }),
    ).toBeVisible();
    expect(puts).toEqual([]);
  });

  await test.step("텍스트가 아닌 파일은 참고 파일로 올리지 못한다", async () => {
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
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
    await expect(
      page
        .getByRole("region", { name: "참고 파일" })
        .getByText("아직 참고 파일이 없어요."),
    ).toBeVisible();
  });

  await test.step("참고 파일이 20개나 10만 자, 합계 1MB 를 넘는다", async () => {
    const puts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "PUT") puts.push(request.url());
    });
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await page.getByLabel("스킬 이름").fill("over-limit");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("over-limit", "한도를 넘어요"));
    const upload = page.getByLabel("참고 파일 올리기");
    const save = page.getByRole("button", { name: "저장", exact: true });

    await upload.setInputFiles(
      Array.from({ length: 21 }, (_, i) => ({
        name: `f${i + 1}.md`,
        mimeType: "text/markdown",
        buffer: Buffer.from("x"),
      })),
    );
    await expect(
      page.getByText("references/f21.md", { exact: true }),
    ).toBeVisible();
    await save.click();
    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "참고 파일은 20개까지 둘 수 있어요." }),
    ).toBeVisible();

    await page.reload();
    await page.getByLabel("스킬 이름").fill("over-limit");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("over-limit", "한도를 넘어요"));
    await upload.setInputFiles({
      name: "long.md",
      mimeType: "text/markdown",
      buffer: Buffer.from("x".repeat(100_001)),
    });
    await expect(
      page.getByText("references/long.md", { exact: true }),
    ).toBeVisible();
    await save.click();
    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "long.md 파일이 100,000자를 넘어요." }),
    ).toBeVisible();

    await page.reload();
    await page.getByLabel("스킬 이름").fill("over-limit");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("over-limit", "한도를 넘어요"));
    await upload.setInputFiles(
      Array.from({ length: 11 }, (_, i) => ({
        name: `big${i + 1}.md`,
        mimeType: "text/markdown",
        buffer: Buffer.from("x".repeat(100_000)),
      })),
    );
    await expect(
      page.getByText("references/big11.md", { exact: true }),
    ).toBeVisible();
    await save.click();
    await expect(
      page
        .getByRole("alert")
        .filter({ hasText: "합쳐 1MB 까지 저장할 수 있어요." }),
    ).toBeVisible();
    expect(puts).toEqual([]);
  });

  // 목록 응답을 바꾸므로 맨 뒤에 둔다
  await test.step("올린 스킬이 한도만큼 있다", async () => {
    const puts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "PUT") puts.push(request.url());
    });
    await page.route(
      `**/api/agents/${PERSONA_AGENT_CODE}/skills`,
      async (route) => {
        if (route.request().method() !== "GET") return route.fallback();
        await route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({
            skills: Array.from({ length: 30 }, (_, i) => ({
              name: `filled-${i + 1}`,
              description: "한도를 채워요",
              source: "UPLOADED",
              enabled: true,
            })),
            editable: true,
            skillsToolsetEnabled: true,
            uploadLimit: 30,
          }),
        });
      },
    );
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await page.getByLabel("스킬 이름").fill("one-too-many");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("one-too-many", "서른한 번째예요"));
    await page.getByRole("button", { name: "저장", exact: true }).click();

    await expect(
      page
        .getByRole("alert")
        .filter({
          hasText: "스킬은 에이전트마다 최대 30개까지 만들 수 있어요.",
        }),
    ).toBeVisible();
    expect(puts).toEqual([]);
  });
});

test("설명 60자와 플로 매핑은 저장하고, 이미 있는 이름과 서버의 거절은 한국어 오류로 알린다", async ({
  page,
}) => {
  await test.step("새 스킬의 description 은 60자까지 저장한다", async () => {
    const name = "sixty-chars";
    const puts: string[] = [];
    page.on("request", (request) => {
      if (request.method() === "PUT") puts.push(request.url());
    });
    try {
      await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
      await page.getByLabel("스킬 이름").fill(name);
      const editor = page.getByRole("textbox", { name: "SKILL.md 본문" });
      const save = page.getByRole("button", { name: "저장", exact: true });

      await editor.fill(skillMd(name, "가".repeat(61)));
      await save.click();
      await expect(
        page.getByRole("alert").filter({
          hasText:
            "새 스킬의 description 은 60자까지 쓸 수 있어요. 지금은 61자예요. 자세한 설명은 본문에 적어 주세요.",
        }),
      ).toBeVisible();
      expect(puts).toEqual([]);

      await editor.fill(skillMd(name, "가".repeat(60)));
      await save.click();
      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}$`),
      );
      expect(puts).toHaveLength(1);
    } finally {
      await removeSkill(page, PERSONA_AGENT_CODE, name);
    }
  });

  await test.step("플로 매핑 앞머리는 서버가 읽어 저장한다", async () => {
    const name = "flow-mapping";
    try {
      await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
      await page.getByLabel("스킬 이름").fill(name);
      await page
        .getByRole("textbox", { name: "SKILL.md 본문" })
        .fill(
          `---\n{name: ${name}, description: 플로 매핑으로 적어요}\n---\n# 본문\n`,
        );
      await page.getByRole("button", { name: "저장", exact: true }).click();

      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}$`),
      );
      const saved = await page.request.get(
        `/api/agents/${PERSONA_AGENT_CODE}/skills/${name}`,
      );
      expect(saved.status()).toBe(200);
      expect(
        ((await saved.json()) as { description: string }).description,
      ).toBe("플로 매핑으로 적어요");
    } finally {
      await removeSkill(page, PERSONA_AGENT_CODE, name);
    }
  });

  await test.step("서버가 거절하면 영어 원문 대신 한국어 문구를 보인다", async () => {
    await page.route(
      `**/api/agents/${PERSONA_AGENT_CODE}/skills/server-rejects`,
      async (route) => {
        if (route.request().method() !== "PUT") return route.fallback();
        await route.fulfill({
          status: 400,
          contentType: "application/json",
          body: JSON.stringify({
            code: "VALIDATION_FAILED",
            message: "SKILL.md frontmatter is not valid YAML",
          }),
        });
      },
    );
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await page.getByLabel("스킬 이름").fill("server-rejects");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("server-rejects", "서버가 거절해요"));
    await page.getByRole("button", { name: "저장", exact: true }).click();

    const alert = page.getByRole("alert").filter({
      hasText:
        "스킬 내용이 저장 규칙에 맞지 않아요. 앞머리와 파일을 확인해 주세요.",
    });
    await expect(alert).toBeVisible();
    await expect(page.getByText("frontmatter")).toHaveCount(0);
  });

  await test.step("이미 올린 이름을 덮어쓰지 않는다", async () => {
    const name = "existing-skill";
    try {
      await putSkill(page, PERSONA_AGENT_CODE, name, "먼저 올린 설명");
      await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
      await page.getByLabel("스킬 이름").fill(name);
      await page
        .getByRole("textbox", { name: "SKILL.md 본문" })
        .fill(skillMd(name, "덮어쓰려는 설명"));
      await page.getByRole("button", { name: "저장", exact: true }).click();

      await expect(
        page
          .getByRole("alert")
          .filter({ hasText: "이미 같은 이름의 스킬이 있어요" }),
      ).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`/skills/new$`));
      const kept = await page.request.get(
        `/api/agents/${PERSONA_AGENT_CODE}/skills/${name}`,
      );
      expect(((await kept.json()) as { description: string }).description).toBe(
        "먼저 올린 설명",
      );
    } finally {
      await removeSkill(page, PERSONA_AGENT_CODE, name);
    }
  });

  await test.step("Hermes 기본 스킬과 같은 이름은 저장하지 않는다", async () => {
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await page.getByLabel("스킬 이름").fill("hermes-help");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("hermes-help", "겹치는 이름"));
    await page.getByRole("button", { name: "저장", exact: true }).click();

    await expect(
      page.getByRole("alert").filter({
        hasText: "이미 쓰고 있는 이름이에요. 다른 스킬 이름을 골라 주세요.",
      }),
    ).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`/skills/new$`));
  });
});

test("참고 파일의 위치를 templates 로 바꿔 저장하고, 미리보기는 앞머리와 들어온 HTML 을 그리지 않는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("위치를 고르는 상자의 배치와 저장", async () => {
    const name = "template-skill";
    try {
      await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
      await page.getByLabel("스킬 이름").fill(name);
      await page
        .getByRole("textbox", { name: "SKILL.md 본문" })
        .fill(skillMd(name, "양식을 쓰는 스킬"));
      await page.getByLabel("참고 파일 올리기").setInputFiles({
        name: "form.txt",
        mimeType: "text/plain",
        buffer: Buffer.from("양식"),
      });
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
      await page.getByRole("button", { name: "저장", exact: true }).click();

      await expect(page).toHaveURL(
        new RegExp(`/agents/${PERSONA_AGENT_CODE}$`),
      );
      const saved = await page.request.get(
        `/api/agents/${PERSONA_AGENT_CODE}/skills/${name}`,
      );
      expect(
        ((await saved.json()) as { files: { path: string }[] }).files.map(
          (file) => file.path,
        ),
      ).toEqual(["templates/form.txt"]);
    } finally {
      await removeSkill(page, PERSONA_AGENT_CODE, name);
    }
  });

  await test.step("미리보기", async () => {
    await page.goto(`/agents/${PERSONA_AGENT_CODE}/skills/new`);
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(
        "---\nname: preview-skill\ndescription: 미리보기 설명\n---\n# 미리보기 제목\n\n<b>굵게</b> 글\n",
      );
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
    ).toHaveValue(/name: preview-skill/);
  });
});

test("Hermes 기본 스킬은 관리자 영역에서만 보이고 끄고 켜며, 일반 사용자에게 관리자 경로는 닫힌다 @both", async ({
  context,
  page,
}) => {
  await test.step("관리자 영역에서 끄고 켠다", async () => {
    await page.goto(`/admin/agents/${PERSONA_AGENT_CODE}`);
    const row = skillRow(page, "hermes-help");
    await expect(row.getByText("기본 스킬")).toBeVisible();
    // Hermes 기본 스킬에는 편집과 삭제가 없다.
    await expect(row.getByRole("link", { name: /편집/ })).toHaveCount(0);
    await expect(row.getByRole("button", { name: /삭제/ })).toHaveCount(0);
    try {
      await expect(row.getByRole("switch")).toHaveAttribute(
        "aria-checked",
        "true",
      );
      await row.getByRole("switch").click();
      await expect(row.getByRole("switch")).toHaveAttribute(
        "aria-checked",
        "false",
      );
      await page.reload();
      await expect(
        skillRow(page, "hermes-help").getByRole("switch"),
      ).toHaveAttribute("aria-checked", "false");
    } finally {
      const restore = await page.request.put(
        `/api/admin/agents/${PERSONA_AGENT_CODE}/skills/hermes-help/enabled`,
        {
          data: { enabled: true },
        },
      );
      expect(restore.ok()).toBeTruthy();
    }
  });

  await test.step("점과 밑줄이 든 이름도 끄고 켠다", async () => {
    const name = "note_taking.v2";
    await page.goto(`/admin/agents/${PERSONA_AGENT_CODE}`);
    const row = skillRow(page, name);
    await expect(row.getByText("기본 스킬")).toBeVisible();
    try {
      await expect(row.getByRole("switch")).toHaveAttribute(
        "aria-checked",
        "true",
      );
      await row.getByRole("switch").click();
      await expect(row.getByRole("switch")).toHaveAttribute(
        "aria-checked",
        "false",
      );
      await page.reload();
      await expect(skillRow(page, name).getByRole("switch")).toHaveAttribute(
        "aria-checked",
        "false",
      );
    } finally {
      const restore = await page.request.put(
        `/api/admin/agents/${PERSONA_AGENT_CODE}/skills/${name}/enabled`,
        {
          data: { enabled: true },
        },
      );
      expect(restore.ok()).toBeTruthy();
    }
  });

  // 로그인한 사람을 바꾸므로 맨 뒤에 둔다
  await test.step("일반 화면에는 없고 일반 사용자의 관리자 경로는 403 이다", async () => {
    await page.goto(`/agents/${PERSONA_AGENT_CODE}`);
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
    await setSession(context, {
      email: "member@example.com",
      name: "일반 사용자",
    });
    expect((await page.request.get("/api/me")).ok()).toBeTruthy();
    expect(
      (
        await page.request.get(`/api/admin/agents/${PERSONA_AGENT_CODE}/skills`)
      ).status(),
    ).toBe(403);
    expect(
      (
        await page.request.put(
          `/api/admin/agents/${PERSONA_AGENT_CODE}/skills/hermes-help/enabled`,
          {
            data: { enabled: false },
          },
        )
      ).status(),
    ).toBe(403);
  });
});

test("일반 사용자가 자기 에이전트에 스킬을 만들고 고치고 지운다 @both", async ({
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
  try {
    await page.goto(`/agents/${code}`);
    await expect(skillsSection(page).getByText("기본 스킬")).toHaveCount(0);
    await skillsSection(page).getByRole("link", { name: "스킬 추가" }).click();
    await page.getByLabel("스킬 이름").fill("my-plan");
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("my-plan", "내 계획"));
    await page.getByRole("button", { name: "저장", exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/agents/${code}$`));
    await skillRow(page, "my-plan")
      .getByRole("link", { name: "my-plan 내용 고치기" })
      .click();
    await page
      .getByRole("textbox", { name: "SKILL.md 본문" })
      .fill(skillMd("my-plan", "고친 계획"));
    await page.getByRole("button", { name: "저장", exact: true }).click();
    await expect(page).toHaveURL(new RegExp(`/agents/${code}$`));
    await expect(
      skillRow(page, "my-plan").getByText("고친 계획"),
    ).toBeVisible();
    expect(
      (
        await page.request.put(
          `/api/agents/${code}/skills/hermes-help/enabled`,
          { data: { enabled: false } },
        )
      ).status(),
    ).toBe(404);
    await skillRow(page, "my-plan")
      .getByRole("button", { name: "my-plan 삭제" })
      .click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();
    await expect(skillRow(page, "my-plan")).toHaveCount(0);
  } finally {
    await removeSkill(page, code, "my-plan");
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
