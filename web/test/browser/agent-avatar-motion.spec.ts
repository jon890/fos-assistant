import {
  CONVERSATION_URL,
  expect,
  hermesBaseUrl,
  setSession,
  test,
} from "./fixtures.ts";
import { SCRIPT_PAUSE_EVENT } from "../../../test/e2e/fake-hermes.ts";
import { finishScript } from "./new-person.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Locator,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 비서 젤리 캐릭터의 상태와 움직임을 본다(docs/features/chat/agent-avatar/spec.md 의 REQ4 부터 REQ8, assistant-presence 스펙 REQ4).
 *
 * <p>확인할 일이 남지 않은 새 사용자로 기본 대화를 연다. 메시지가 없는 새 대화 화면이라 첫 메시지를 보낸 뒤에 큰 얼굴이 나타난다. 상태는 캐릭터의 `data-mood`, 움직임은 `data-motion` 과 그려진 애니메이션 이름으로 본다.
 * 휴대폰은 스펙이 정한 360px 이고 위 막대 얼굴(`assistant-face`)을, 넓은 화면은 머리 줄 얼굴(`header-assistant-face`)을 본다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };
const MOODS = [
  "idle",
  "thinking",
  "tool",
  "browser",
  "waiting",
  "done",
  "failed",
] as const;

async function openRoomAsNewPerson(page: Page, testInfo: TestInfo) {
  const profile = `jelly${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name: "젤리 보는 사람" };
  await setSession(page.context(), ADMIN);
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: person.email,
      displayName: person.name,
      hermesProfile: profile,
    },
  });
  expect(
    added.ok(),
    `사람을 더하지 못했다: ${added.status()} ${await added.text()}`,
  ).toBeTruthy();
  await setSession(page.context(), person);
  // 실제 로그인은 로그인 완료 요청이 사용자와 기본 비서를 만든다. 검사는 세션만 심으므로 내 정보 읽기로 만든다.
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  await expect(page.locator("main").first()).toHaveAttribute(
    "aria-busy",
    "false",
  );
}

async function script(
  input: string,
  output: string,
  events: Record<string, unknown>[],
) {
  const response = await fetch((await hermesBaseUrl()) + "/__test/script", {
    method: "POST",
    body: JSON.stringify({ input, output, events }),
  });
  expect(response.ok).toBeTruthy();
}

async function send(page: Page, text: string) {
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill(text);
  await composer.press("Enter");
}

/** 보이는 쪽의 비서 얼굴 그림이다. 휴대폰은 위 막대, 넓은 화면은 머리 줄이다 */
function face(page: Page, testInfo: TestInfo): Locator {
  const id =
    testInfo.project.name === "mobile"
      ? "assistant-face"
      : "header-assistant-face";
  return page.getByTestId(id).locator("svg");
}

/** 답 자리 캐릭터 그림이다 */
function avatar(page: Page): Locator {
  return page.getByTestId("live-avatar");
}

async function expectLook(jelly: Locator, mood: string, motion: string) {
  await expect(jelly).toHaveAttribute("data-mood", mood);
  await expect(jelly).toHaveAttribute("data-motion", motion);
}

async function animationOf(jelly: Locator, selector: string): Promise<string> {
  return jelly
    .locator(selector)
    .first()
    .evaluate((node) => getComputedStyle(node).animationName);
}

/**
 * 화면을 라이트와 다크로 찍어 `warm-` 사진으로 남긴다. CI 가 통과한 검사의 이 사진을 산출물로 올린다(warm-companion 설계 "스크린샷 기준").
 * 움직임은 멈춘 채 찍는다.
 */
async function shoot(page: Page, testInfo: TestInfo, name: string) {
  for (const theme of ["light", "dark"] as const) {
    await page.evaluate(
      (dark) => document.documentElement.classList.toggle("dark", dark),
      theme === "dark",
    );
    const path = testInfo.outputPath(
      `warm-agent-avatar-${name}-${testInfo.project.name}-${theme}.png`,
    );
    await page.screenshot({ path, animations: "disabled" });
    await testInfo.attach(`${name}-${theme}`, {
      path,
      contentType: "image/png",
    });
  }
  await page.evaluate(() => document.documentElement.classList.remove("dark"));
}

test.describe("움직임을 켠 브라우저", () => {
  test.use({ reducedMotion: "no-preference" });

  test("비서의 얼굴은 답을 기다리고 도구를 쓰는 동안 하는 일에 맞게 움직인다 @both", async ({
    page,
    hermes,
  }, testInfo) => {
    await test.step("답을 기다리는 동안 답 자리에 생각 중 캐릭터가 움직이고, 답 자리가 보여도 큰 얼굴이 같은 모습으로 움직인다", async () => {
      await openRoomAsNewPerson(page, testInfo);
      // 새 대화 화면에서는 위 막대와 머리 줄 가운데에 얼굴이 없다(assistant-presence 스펙 DECISION21).
      await expect(face(page, testInfo)).toHaveCount(0);
      // 대본의 첫 줄에서 멈춰, 풀기 전에는 사건이 하나도 오지 않는다(rule-59).
      const input = `젤리 기다림 검사 ${testInfo.project.name}`;
      await script(input, "다 했어요.", [{ event: SCRIPT_PAUSE_EVENT }]);
      try {
        await send(page, input);
        // REQ4: 첫 사건 전에는 점 셋 대신 생각 중 캐릭터가 움직인다.
        const waiting = page.getByTestId("waiting-indicator");
        await expectLook(
          waiting.getByTestId("live-avatar"),
          "thinking",
          "loop",
        );
        await expect(waiting.locator(".animate-pulse")).toHaveCount(0);
        expect(await animationOf(avatar(page), ".jelly-jig")).toBe("jelly-jig");
        // assistant-presence 스펙 REQ4: 답 자리가 보이는 동안에도 큰 얼굴은 답 자리와 같은 상태로 움직인다.
        await expectLook(face(page, testInfo), "thinking", "loop");
        expect(await animationOf(face(page, testInfo), ".jelly-jig")).toBe(
          "jelly-jig",
        );
      } finally {
        await finishScript(hermes, page.getByTestId("assistant-message"), 1);
      }
    });

    await test.step("도구를 쓰는 동안 알약 앞 캐릭터가 하는 일에 따라 바뀌고, 답이 끝나면 사라진다", async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await openRoomAsNewPerson(page, testInfo);
      const input = `젤리 상태 검사 ${testInfo.project.name}`;
      // 사건 뒤의 멈춤은 그 사건이 화면에 닿았을 때 이미 걸려 있으므로, 화면을 확인한 뒤 한 번씩 푼다.
      await script(input, "다 했어요.", [
        { event: "tool.started", tool: "web_search", preview: "서울 날씨" },
        { event: SCRIPT_PAUSE_EVENT },
        {
          event: "tool.completed",
          tool: "web_search",
          duration: 0.2,
          error: false,
        },
        { event: "tool.started", tool: "browser_page_read", preview: "" },
        { event: SCRIPT_PAUSE_EVENT },
        {
          event: "tool.completed",
          tool: "browser_page_read",
          duration: 0.2,
          error: false,
        },
        { event: "tool.started", tool: "clarify", preview: "" },
        { event: SCRIPT_PAUSE_EVENT },
        {
          event: "tool.completed",
          tool: "clarify",
          duration: 0.2,
          error: false,
        },
        { event: SCRIPT_PAUSE_EVENT },
      ]);
      try {
        await send(page, input);
        // REQ5: 알약 앞 캐릭터가 도구 사용, 브라우저 조작, 사람을 기다림, 생각 중으로 바뀐다.
        const pill = page.locator('[data-testid="activity-block"][data-pill]');
        await expect(pill.getByTestId("live-avatar")).toHaveAttribute(
          "data-mood",
          "tool",
        );
        for (const mood of ["browser", "waiting", "thinking"]) {
          await hermes.releaseLongActivity();
          await expect(avatar(page)).toHaveAttribute("data-mood", mood);
          // 답 자리가 보이는 채로 큰 얼굴과 답 자리 캐릭터가 함께 같은 모습이다(assistant-presence 스펙 REQ4).
          await expectLook(face(page, testInfo), mood, "loop");
          if (mood === "browser") await shoot(page, testInfo, "pill");
        }
      } finally {
        await finishScript(hermes, page.getByTestId("assistant-message"), 1);
      }
      // 답이 끝나면 알약과 캐릭터가 사라지고 접힌 줄만 남는다. 얼굴은 확인할 일이 없어 멈춘다.
      await expect(avatar(page)).toHaveCount(0);
      await expect(
        page.locator('[data-testid="activity-block"][data-mode="saved"]'),
      ).toHaveCount(1);
      await expectLook(face(page, testInfo), "idle", "still");
    });
  });

  test("아직 그릴 수 없는 선택 카드의 첫 조각을 받을 때도 기다림을 보인다 @both", async ({
    page,
    hermes,
  }, testInfo) => {
    await openRoomAsNewPerson(page, testInfo);
    const input = `선택 카드 첫 표시 검사 ${testInfo.project.name}`;
    const first = '<ask>\n<question header="식당">어디로 갈까요?</question>\n';
    const rest = "<option>행복담</option>\n</ask>";
    await script(input, first + rest, [
      { event: "message.delta", delta: first },
      { event: SCRIPT_PAUSE_EVENT },
      { event: "message.delta", delta: rest },
      { event: SCRIPT_PAUSE_EVENT },
    ]);
    let paused = 2;
    try {
      await send(page, input);
      const row = page.getByTestId("assistant-message");
      // 첫 조각이 도착해 답 줄로 바뀌었지만, 닫히지 않은 카드의 글은 아직 그리지 않는다.
      await expect(row).toHaveAttribute("data-live-answer", "");
      const waiting = row.getByTestId("waiting-indicator");
      await expect(waiting).toBeVisible();
      await expectLook(waiting.getByTestId("live-avatar"), "thinking", "loop");
      await expect(page.getByTestId("waiting-indicator")).toHaveCount(1);
      await expect(row.getByText("어디로 갈까요?")).toHaveCount(0);
      await hermes.releaseLongActivity();
      paused -= 1;
      await expect(row.getByText("어디로 갈까요?")).toBeVisible();
      await expect(page.getByTestId("waiting-indicator")).toHaveCount(0);
    } finally {
      for (; paused > 0; paused -= 1) await hermes.releaseLongActivity();
    }
    await expect(page.getByTestId("assistant-message")).not.toHaveAttribute(
      "data-live-answer",
      "",
    );
    await expect(page.getByTestId("waiting-indicator")).toHaveCount(0);
  });

  test("비서의 큰 얼굴은 글이 흐르거나 사람을 기다리는 동안에도 상태에 맞게 움직인다 @both", async ({
    page,
    hermes,
  }, testInfo) => {
    await test.step("글만 흐르는 답을 보는 동안에도, 위로 스크롤한 뒤에도 큰 얼굴은 생각 중 모습으로 움직인다", async () => {
      await openRoomAsNewPerson(page, testInfo);
      const long = `긴 답 ${testInfo.project.name}`;
      await script(
        long,
        Array.from(
          { length: 60 },
          (_, index) => `${index + 1}번째 문단이에요.`,
        ).join("\n\n"),
        [],
      );
      await send(page, long);
      await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
        timeout: 30_000,
      });

      const input = `글만 흐르는 답 ${testInfo.project.name}`;
      await script(input, "끝까지 썼어요.", [
        { event: "message.delta", delta: "쓰고 있어요" },
        { event: SCRIPT_PAUSE_EVENT },
      ]);
      try {
        await send(page, input);
        await expect(page.getByText("쓰고 있어요")).toBeVisible();
        await expect(avatar(page)).toHaveCount(0);
        await expectLook(face(page, testInfo), "thinking", "loop");
        await page
          .getByTestId("message-scroll")
          .evaluate((box) => box.scrollTo({ top: 0 }));
        await expectLook(face(page, testInfo), "thinking", "loop");
        expect(await animationOf(face(page, testInfo), ".jelly-jig")).toBe(
          "jelly-jig",
        );
        await shoot(page, testInfo, "scrolled");
      } finally {
        await finishScript(hermes, page.getByTestId("assistant-message"), 2);
      }
      await expectLook(face(page, testInfo), "idle", "still");
    });

    await test.step("답이 끝난 뒤 확인할 일이 남으면 얼굴이 사람을 기다리는 모습으로 움직인다", async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await openRoomAsNewPerson(page, testInfo);
      const input = `묻는 카드 ${testInfo.project.name}`;
      const ask = [
        "골라 주세요.",
        "<ask>",
        '<question header="식당">어디로 갈까?</question>',
        "<option>행복담</option>",
        "<option>소담</option>",
        "</ask>",
      ].join("\n");
      await script(input, ask, []);
      await send(page, input);
      await expect(page.getByTestId("assistant-message")).toHaveCount(1, {
        timeout: 30_000,
      });
      await expectLook(face(page, testInfo), "waiting", "loop");
    });
  });
});

test("움직임 줄이기에서는 캐릭터가 멈춘 그림이고 기다림 글이 함께 보이며 읽기 프로그램에 숨는다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await openRoomAsNewPerson(page, testInfo);
  const stopped = async (jelly: Locator) => {
    await expect(jelly).toHaveAttribute("aria-hidden", "true");
    const animations = await jelly.evaluate((svg) =>
      [svg, ...svg.querySelectorAll("*")].map(
        (node) => getComputedStyle(node).animationName,
      ),
    );
    expect(new Set(animations)).toEqual(new Set(["none"]));
  };
  const input = `젤리 멈춤 검사 ${testInfo.project.name}`;
  await script(input, "다 했어요.", [{ event: SCRIPT_PAUSE_EVENT }]);
  try {
    await send(page, input);
    const waiting = page.getByTestId("waiting-indicator");
    await expect(waiting.getByTestId("live-avatar")).toBeVisible();
    await expect(
      waiting.getByText("비서가 답을 준비하고 있어요.", { exact: true }),
    ).toBeVisible();
    await stopped(avatar(page));
    await stopped(face(page, testInfo));
  } finally {
    await finishScript(hermes, page.getByTestId("assistant-message"), 1);
  }

  // 멈춰도 상태마다의 소품이 남는다.
  const browsing = `젤리 멈춤 브라우저 ${testInfo.project.name}`;
  await script(browsing, "다 봤어요.", [
    { event: "tool.started", tool: "browser_page_read", preview: "" },
    { event: SCRIPT_PAUSE_EVENT },
  ]);
  try {
    await send(page, browsing);
    await expect(avatar(page)).toHaveAttribute("data-mood", "browser");
    await expect(avatar(page).locator(".jelly-prop-browser")).toBeVisible();
    await stopped(avatar(page));
  } finally {
    await finishScript(hermes, page.getByTestId("assistant-message"), 2);
  }
});

// 셋째 줄은 전문 에이전트 캐릭터(PR3)다. `AgentAvatar` 와 같은 상자, 색 class, 배지로 감싸 결과 줄의 가장 작은 크기인 20px 로 찍는다.
test("여섯 상태는 흑백의 28px 와 20px, 전문 에이전트 20px 에서 모양과 소품으로 서로 다르게 보인다 @both", async ({
  page,
}, testInfo) => {
  test.skip(
    testInfo.project.name !== "mobile",
    "스펙이 정한 360px 에서 찍는다",
  );
  await openRoomAsNewPerson(page, testInfo);
  // 인사 위 캐릭터는 에이전트 목록을 읽은 뒤 그려진다.
  await expect(
    page.getByTestId("start-assistant").locator("svg"),
  ).toBeVisible();
  for (const theme of ["light", "dark"] as const) {
    await page.evaluate(
      ({ dark, moods }) => {
        document.documentElement.classList.toggle("dark", dark);
        document.getElementById("jelly-sheet")?.remove();
        // 새 대화 화면이라 위 막대 얼굴 대신 인사 위의 비서 캐릭터를 본뜬다. 같은 젤리 그림이다.
        const source = document.querySelector(
          '[data-testid="start-assistant"] svg',
        )!;
        const sheet = document.createElement("div");
        sheet.id = "jelly-sheet";
        sheet.style.cssText =
          "position:fixed;inset:0;z-index:9999;display:grid;align-content:start;justify-content:start;gap:16px;padding:16px;background:var(--background);filter:grayscale(1)";
        moods.forEach((mood, index) => {
          for (const size of [28, 20, -20]) {
            const clone = source.cloneNode(true) as SVGSVGElement;
            // 복제한 그림마다 그라데이션과 자르기 id 를 바꿔 앞 그림의 정의를 가리키지 않게 한다.
            const suffix = `-sheet-${index}-${size < 0 ? "agent" : size}`;
            clone
              .querySelectorAll("[id]")
              .forEach((node) => (node.id += suffix));
            clone
              .querySelectorAll("[fill^='url('], [clip-path^='url(']")
              .forEach((node) => {
                for (const attribute of ["fill", "clip-path"]) {
                  const value = node.getAttribute(attribute);
                  if (value?.startsWith("url("))
                    node.setAttribute(
                      attribute,
                      value.replace(")", `${suffix})`),
                    );
                }
              });
            clone.setAttribute("data-mood", mood);
            clone.setAttribute("data-motion", "still");
            clone.setAttribute("class", "avatar-figure");
            const row = size === 28 ? 1 : size === 20 ? 2 : 3;
            const px = Math.abs(size);
            if (row === 3) {
              const box = document.createElement("span");
              box.className = "agent-avatar avatar-tint-rose";
              box.style.cssText = `width:${px}px;height:${px}px;grid-row:3;grid-column:${index + 1}`;
              clone.style.cssText = "width:100%;height:100%";
              const badge = document.createElement("span");
              badge.className = "agent-avatar-badge";
              badge.textContent = "쇼";
              box.append(clone, badge);
              sheet.append(box);
              continue;
            }
            clone.style.cssText = `width:${px}px;height:${px}px;grid-row:${row};grid-column:${index + 1}`;
            sheet.append(clone);
          }
        });
        document.body.append(sheet);
      },
      { dark: theme === "dark", moods: [...MOODS] },
    );
    const sheet = page.locator("#jelly-sheet");
    await expect(sheet.locator("svg")).toHaveCount(MOODS.length * 3);
    // 상태마다 보이는 소품이 다르다. idle 은 소품이 없다.
    for (const mood of MOODS.filter((name) => name !== "idle")) {
      await expect(
        sheet.locator(`svg[data-mood="${mood}"] .jelly-prop-${mood}`).first(),
      ).toBeVisible();
    }
    const path = testInfo.outputPath(`warm-agent-avatar-gray-${theme}.png`);
    await page.screenshot({
      path,
      clip: { x: 0, y: 0, width: 360, height: 150 },
    });
    await testInfo.attach(`gray-${theme}`, { path, contentType: "image/png" });
  }
});
