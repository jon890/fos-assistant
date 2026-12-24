import { parseRgb } from "./color.ts";
import { CONVERSATION_URL, expect, test, setSession } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { clearPrimary, filledTierProvider, usePrimary } from "./helpers.ts";

test("mobile에서 메시지가 많아도 입력창이 아래 탭 바 바로 위에 남는다 @both", async ({
  page,
  context,
  isolatedMember,
}, testInfo) => {
  test.skip(testInfo.project.name !== "mobile");
  await setSession(context, isolatedMember);
  const created = await page.request.post("/api/agents", {
    data: { name: "대화 검사 비서" },
  });
  expect(created.status()).toBe(201);
  const agent = (await created.json()) as { code: string };
  // 기본 대화는 기본 비서로 열린다. 이 사용자는 허용 목록 없이 들어와 만든 에이전트를 기본 비서로 둔다.
  await usePrimary(isolatedMember.email, agent.code);
  try {
    for (let index = 1; index <= 6; index += 1) {
      const response = await page.request.post("/api/chat", {
        data: { text: `모바일 대화 ${index}`, agentCode: agent.code },
      });
      expect(response.ok()).toBeTruthy();
    }
    await page.goto("/");
    await expect(page).toHaveURL(CONVERSATION_URL);

    const composer = page.getByRole("textbox", { name: "메시지" });
    const tabs = page.getByRole("navigation", { name: "주요 화면" });
    await expect(composer).toBeVisible();
    const box = (await composer.boundingBox())!;
    const tabBox = (await tabs.boundingBox())!;
    expect(box.y + box.height).toBeLessThanOrEqual(tabBox.y);
    expect(tabBox.y + tabBox.height).toBeLessThanOrEqual(844);
  } finally {
    await clearPrimary(isolatedMember.email);
    const removed = await page.request.delete(`/api/agents/${agent.code}`);
    expect(removed.status()).toBe(204);
  }
});

test("에이전트 답의 표, 제목, 출처, Mermaid 그림을 그리고 답에 든 HTML 과 지시는 실행하지 않는다 @both", async ({
  page,
}) => {
  await test.step("에이전트 답의 표를 그리고 HTML은 실행하지 않는다", async () => {
    await page.goto("/");
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill("마크다운 보안 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    await expect(page.getByRole("table").last()).toBeVisible();
    await expect(
      page.getByText("<script>window.__unsafeAgentHtml = true</script>").last(),
    ).toBeVisible();
    expect(
      await page.evaluate(
        () =>
          (window as typeof window & { __unsafeAgentHtml?: boolean })
            .__unsafeAgentHtml,
      ),
    ).toBeUndefined();
  });

  await test.step("에이전트 답의 제목과 줄바꿈, 출처 절, Mermaid 그림을 읽기 쉽게 그린다", async () => {
    await startNextCondition(page);
    await page.goto("/");
    await page.getByRole("textbox", { name: "메시지" }).fill("답 모양 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    const answer = page.getByTestId("assistant-body").last();
    const heading = answer.getByRole("heading", {
      name: "집에서 할 수 있는 것",
    });
    await expect(heading).toHaveCSS("font-size", "18px");
    await expect(answer.getByRole("heading", { name: "출처" })).toBeVisible();
    // 본문은 15px 이고 줄바꿈 한 번이 줄바꿈으로 보인다(spec REQ17, REQ18).
    const lines = answer.locator("p", { hasText: "물을 자주 먹입니다." });
    await expect(lines).toHaveCSS("font-size", "15px");
    await expect(lines.locator("br")).toHaveCount(1);
    const sources = answer.locator("section.answer-sources");
    await expect(sources).toHaveCSS("font-size", "14px");
    await expect(
      sources.getByRole("link", { name: "NHS · 소아 발열 안내" }),
    ).toBeVisible();

    const diagram = answer.getByTestId("mermaid-diagram");
    await expect(diagram).toHaveCount(1);
    await expect(diagram.locator("svg")).toBeVisible();
    await expect(answer.getByText("그림을 그리지 못했어요")).toBeVisible();
    // 그림과 표는 화면보다 넓어도 본문 폭 안에서 가로로 민다.
    const viewport = page.viewportSize();
    const box = await diagram.boundingBox();
    expect((box?.x ?? 0) + (box?.width ?? 0)).toBeLessThanOrEqual(
      viewport?.width ?? Number.POSITIVE_INFINITY,
    );
  });

  await test.step("구분 줄 없는 에이전트 답을 표로 그린다", async () => {
    await startNextCondition(page);
    await page.goto("/");
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("구분 줄 없는 표 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    const table = page.getByRole("table").last();
    await expect(table).toBeVisible();
    await expect(table.getByRole("columnheader")).toHaveText([
      "번호",
      "구분",
      "금액",
    ]);
    await expect(table.getByRole("row")).toHaveCount(4);
    await expect(table.getByRole("cell")).toHaveText([
      "1",
      "식비",
      "100",
      "2",
      "교통",
      "200",
      "3",
      "기타",
      "300",
    ]);
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("에이전트 답의 Mermaid 블록에 든 HTML 라벨과 click 지시와 보안 설정 변경을 실행하지 않는다", async () => {
    await startNextCondition(page);
    await page.addInitScript(() => {
      (
        window as typeof window & { __mermaidClick?: () => void }
      ).__mermaidClick = () => {
        (
          window as typeof window & { __mermaidClicked?: boolean }
        ).__mermaidClicked = true;
      };
    });
    await page.goto("/");
    await page.getByRole("textbox", { name: "메시지" }).fill("그림 보안 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    const answer = page.getByTestId("assistant-body").last();
    // strict 설정이면 그림을 그리거나 원문으로 보인다. 어느 쪽이든 아래 표식이 생기지 않아야 한다.
    await expect(
      answer
        .getByTestId("mermaid-diagram")
        .or(answer.getByText("그림을 그리지 못했어요")),
    ).toBeVisible();
    const diagram = answer.getByTestId("mermaid-diagram");
    if ((await diagram.count()) > 0) {
      // 노드와 링크를 모두 눌러 본다. click 지시가 살아 있으면 표식이 생긴다.
      await diagram.evaluate((root) => {
        root.querySelectorAll("g, a").forEach((element) => {
          element.dispatchEvent(new MouseEvent("click", { bubbles: true }));
        });
      });
      await expect(diagram.locator("img[onerror], [onclick]")).toHaveCount(0);
    }
    const flags = await page.evaluate(() => {
      const target = window as typeof window & {
        __mermaidXss?: unknown;
        __mermaidClicked?: unknown;
        __mermaidHref?: unknown;
      };
      return [
        target.__mermaidXss,
        target.__mermaidClicked,
        target.__mermaidHref,
      ];
    });
    expect(flags).toEqual([undefined, undefined, undefined]);
  });
});

test("말풍선과 넓은 표는 본문 폭 안에 놓이고 위로 올려 읽던 자리를 지킨다 @both", async ({
  page,
}, testInfo) => {
  await test.step("내 말과 비서 답을 서로 다른 폭으로 배치하고 입력창을 알약 하나로 보인다", async () => {
    await page.goto("/");
    const composer = page.getByRole("textbox", { name: "메시지" });
    const send = page.getByRole("button", { name: "보내기" });
    await expect(send).toBeDisabled();

    await composer.fill("말풍선 배치 검사");
    await expect(send).toBeEnabled();
    await page.mouse.move(0, 0);
    const primary = await page
      .locator("html")
      .evaluate((html) =>
        getComputedStyle(html).getPropertyValue("--primary").trim(),
      );
    // 잠김이 풀리면 바탕이 muted 에서 primary 로 전환 효과를 거쳐 바뀐다. 전환이 끝날 때까지 기다린다.
    await expect
      .poll(
        async () =>
          parseRgb(
            await send.evaluate(
              (button) => getComputedStyle(button).backgroundColor,
            ),
          ),
        {
          message: `보내기 단추 바탕이 --primary(${primary}) 이어야 한다`,
        },
      )
      .toEqual(parseRgb(primary));
    await send.click();
    await expect(composer).toBeEnabled();

    const userMessage = page.getByTestId("user-message").last();
    const assistantMessage = page.getByTestId("assistant-message").last();
    await expect(userMessage).toBeVisible();
    await expect(assistantMessage).toBeVisible();
    const userTime = userMessage.locator("time");
    const assistantTime = assistantMessage.locator("time");
    // 저장된 이력을 다시 읽어 시각과 답의 동작 줄이 생긴 뒤에 잰다. 그 전에 재면 그 줄이 늘어난 것까지 섞인다.
    await expect(userTime).toHaveCount(1);
    await expect(assistantTime).toHaveCount(1);
    await expect(
      assistantMessage.getByRole("button", { name: "답 복사" }),
    ).toBeVisible();
    await expect(userTime).toBeHidden();
    await expect(assistantTime).toBeHidden();
    // 시각이 보였다 숨었다 해도 말풍선과 답의 크기가 그대로여야 한다. 아래 메시지가 밀리면 안 된다.
    const userBefore = await userMessage.boundingBox();
    const assistantBefore = await assistantMessage.boundingBox();
    await userMessage.hover();
    await expect(userTime).toBeVisible();
    expect(await userMessage.boundingBox()).toEqual(userBefore);
    await assistantMessage.focus();
    await expect(assistantTime).toBeVisible();
    expect(await assistantMessage.boundingBox()).toEqual(assistantBefore);

    const userBox = await userMessage.boundingBox();
    const assistantBox = await assistantMessage.boundingBox();
    expect(userBox).not.toBeNull();
    expect(assistantBox).not.toBeNull();
    expect(
      Math.abs(
        (userBox?.x ?? 0) +
          (userBox?.width ?? 0) -
          ((assistantBox?.x ?? 0) + (assistantBox?.width ?? 0)),
      ),
    ).toBeLessThanOrEqual(1);
    expect(userBox?.x ?? 0).toBeGreaterThan(assistantBox?.x ?? 0);
    expect(userBox?.width ?? Number.POSITIVE_INFINITY).toBeLessThanOrEqual(
      (assistantBox?.width ?? 0) * 0.7 + 1,
    );

    const composerShell = page.getByTestId("composer-shell");
    const shellBox = await composerShell.boundingBox();
    const sendBox = await send.boundingBox();
    expect(shellBox).not.toBeNull();
    expect(sendBox).not.toBeNull();
    expect(sendBox?.x ?? 0).toBeGreaterThanOrEqual(
      shellBox?.x ?? Number.POSITIVE_INFINITY,
    );
    expect((sendBox?.x ?? 0) + (sendBox?.width ?? 0)).toBeLessThanOrEqual(
      (shellBox?.x ?? 0) + (shellBox?.width ?? 0),
    );
    expect(sendBox?.y ?? 0).toBeGreaterThanOrEqual(
      shellBox?.y ?? Number.POSITIVE_INFINITY,
    );
    expect((sendBox?.y ?? 0) + (sendBox?.height ?? 0)).toBeLessThanOrEqual(
      (shellBox?.y ?? 0) + (shellBox?.height ?? 0),
    );
  });

  await test.step("에이전트 답의 표는 칸 글을 본문 폭 안에서 줄바꿈하고 열이 많을 때만 가로로 민다", async () => {
    await startNextCondition(page);
    await page.goto("/");
    await page.getByRole("textbox", { name: "메시지" }).fill("긴 칸 표 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    // 흐르는 동안에는 표가 다시 그려진다. 답이 끝나 복사 단추가 보인 뒤에 잰다.
    await expect(
      page
        .getByTestId("assistant-message")
        .last()
        .getByRole("button", { name: "답 복사", exact: true }),
    ).toBeVisible();
    const answer = page.getByTestId("assistant-body").last();
    const tables = answer.getByRole("table");
    await expect(tables).toHaveCount(2);
    const measure = (index: number) =>
      tables.nth(index).evaluate((table) => {
        const wrapper = table.parentElement!;
        return {
          overflow: wrapper.scrollWidth - wrapper.clientWidth,
          // 머리 줄은 짧은 글 한 줄이라 한 줄 높이의 기준이다. 같은 줄의 칸은 높이가 같아 칸끼리 비교하지 않는다.
          line: table.querySelector("th")!.getBoundingClientRect().height,
          cells: Array.from(table.querySelectorAll("td")).map((cell) => {
            const box = cell.getBoundingClientRect();
            return {
              text: cell.textContent ?? "",
              width: box.width,
              height: box.height,
            };
          }),
        };
      });

    // 문장이 든 표는 감싸개 폭을 넘지 않고, 긴 칸이 여러 줄로 꺾인다.
    const sentences = await measure(0);
    expect(sentences.overflow, "문장 표가 감싸개보다 넓다").toBeLessThanOrEqual(
      0,
    );
    const long = sentences.cells.find((cell) =>
      cell.text.startsWith("외국인 순매수"),
    )!;
    // 칸 위아래 여백이 있어 두 줄이면 머리 줄 높이의 1.5배를 넘는다.
    expect(long.height, "긴 칸이 줄바꿈되지 않았다").toBeGreaterThan(
      sentences.line * 1.5,
    );

    // 짧은 값이 든 표는 칸마다 최소 폭이 있어 값이 한 줄에 남는다. 열 여덟 개의 최소 폭 합은 휴대폰 본문 폭보다 넓어 가로로 민다.
    const values = await measure(1);
    for (const cell of values.cells) {
      expect(cell.width, `「${cell.text}」 칸 폭`).toBeGreaterThanOrEqual(64);
      expect(cell.height, `「${cell.text}」 칸이 꺾였다`).toBeLessThan(
        values.line * 1.5,
      );
    }
    if (testInfo.project.name === "mobile") {
      expect(
        values.overflow,
        "열이 많은 표는 휴대폰에서 가로로 민다",
      ).toBeGreaterThan(0);
    }
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);

    // 감싸개는 카드 면 바탕과 카드의 둥근 모서리다(warm-companion 스펙 "정리된 결과의 고르는 기준"). 값을 박지 않고 토큰과 비교한다.
    const look = await tables.first().evaluate((table) => {
      const probe = document.createElement("div");
      probe.style.background = "var(--card)";
      probe.style.borderRadius = "var(--radius-lg)";
      document.body.append(probe);
      const expected = getComputedStyle(probe);
      const wrapper = getComputedStyle(table.parentElement!);
      const result = {
        background: wrapper.backgroundColor,
        radius: wrapper.borderTopLeftRadius,
        expectedBackground: expected.backgroundColor,
        expectedRadius: expected.borderTopLeftRadius,
      };
      probe.remove();
      return result;
    });
    expect(look.background).toBe(look.expectedBackground);
    expect(look.radius).toBe(look.expectedRadius);

    // 모양 증거다. CI 가 warm- 으로 시작하는 사진을 통과해도 올린다.
    await answer.screenshot({
      path: testInfo.outputPath(`warm-table-wrap-${testInfo.project.name}.png`),
      animations: "disabled",
    });
  });

  await test.step("위로 올려 읽는 동안 다음 답이 와도 읽던 자리를 지킨다", async () => {
    await startNextCondition(page);
    await page.goto("/");
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill("긴 답 스트림 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    const scroll = page.getByTestId("message-scroll");
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await composer.fill("읽는 중 다음 답 검사");
    // 앞 답이 끝난 뒤에 보낸다. 답이 오는 동안 보내면 대기 메시지로 쌓인다.
    await expect(
      page.getByTestId("composer-shell").getByRole("button", { name: "중지" }),
    ).toHaveCount(0);
    await expect(page.getByRole("button", { name: "보내기" })).toBeEnabled();
    await expect
      .poll(async () =>
        scroll.evaluate(
          (element) => element.scrollHeight - element.clientHeight,
        ),
      )
      .toBeGreaterThan(100);
    await scroll.evaluate((element) => {
      element.scrollTop = 0;
      element.dispatchEvent(new Event("scroll"));
    });
    const position = await scroll.evaluate((element) => element.scrollTop);
    await page.getByRole("button", { name: "보내기" }).click();
    await expect(page.getByTestId("assistant-message")).toHaveCount(2);
    await expect(page.getByRole("button", { name: "새 메시지" })).toBeVisible();
    expect(await scroll.evaluate((element) => element.scrollTop)).toBe(
      position,
    );
  });

  await test.step("코드 블록의 역할별 색을 밝음과 어두움에서 구분한다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.goto("/");
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill("코드 블록 검사");
    await page.getByRole("button", { name: "보내기" }).click();

    const classes = [
      "keyword",
      "string",
      "number",
      "function",
      "type",
      "comment",
    ];
    for (const name of classes) {
      await expect(page.locator(`.text-code-${name}`).first()).toBeVisible();
    }

    async function colors(dark: boolean) {
      const tokens = await page.locator("html").evaluate(
        (html, { enabled, names }) => {
          html.classList.toggle("dark", enabled);
          const styles = getComputedStyle(html);
          return Object.fromEntries(
            names.map((name) => [
              name,
              styles.getPropertyValue(`--code-${name}`).trim(),
            ]),
          );
        },
        { enabled: dark, names: classes },
      );
      // 줄인 움직임에도 색 전환은 남는다. 시작 색을 읽지 않고 해당 모드의 토큰까지 기다린다.
      for (const name of classes) {
        await expect(page.locator(`.text-code-${name}`).first()).toHaveCSS(
          "color",
          `rgb(${parseRgb(tokens[name]).join(", ")})`,
        );
      }
      return page.evaluate(
        (names) =>
          Object.fromEntries(
            names.map((name) => {
              const element = document.querySelector(`.text-code-${name}`);
              return [name, element ? getComputedStyle(element).color : null];
            }),
          ),
        classes,
      );
    }
    const light = await colors(false);
    const dark = await colors(true);
    expect(new Set(Object.values(light)).size).toBe(classes.length);
    expect(new Set(Object.values(dark)).size).toBe(classes.length);
    for (const name of classes) expect(dark[name]).not.toBe(light[name]);
    await expect(page.locator(".text-code-comment").first()).toHaveCSS(
      "font-style",
      "italic",
    );
  });
});

test("막힌 모델을 고른 대화는 넘기지 않고 실패한다 @both", async ({
  page,
  context,
  hermes,
  isolatedMember,
}) => {
  // 칸을 고르면 그 사용자의 기본 칸도 바뀐다. 관리자 세션의 기본 칸을 남기지 않도록 따로 만든 사용자로 고른다.
  const blockedProvider = await filledTierProvider(page, "HIGH");
  await setSession(context, isolatedMember);
  const agent = await page.request.post("/api/agents", {
    data: { name: "막힘 검사 비서" },
  });
  expect(agent.status()).toBe(201);
  const { code: agentCode } = (await agent.json()) as { code: string };
  // 새 대화는 기본 비서로만 열린다(스펙 assistant-hub REQ4). 이 사용자는 허용 목록 없이 들어와 만든 에이전트를 기본 비서로 둔다.
  await usePrimary(isolatedMember.email, agentCode);
  try {
    const created = await page.request.post("/api/chat/conversations", {
      data: { agentCode },
    });
    expect(
      created.ok(),
      `빈 대화를 만들지 못했다: ${created.status()}`,
    ).toBeTruthy();
    const { conversationId } = (await created.json()) as {
      conversationId: string;
    };
    const chosen = await page.request.put(
      `/api/chat/conversations/${conversationId}/model-tier`,
      { data: { mode: "TIER", tier: "HIGH" } },
    );
    expect(chosen.ok(), `칸을 고르지 못했다: ${chosen.status()}`).toBeTruthy();

    await hermes.blockProvider(blockedProvider);
    try {
      const response = await page.request.post("/api/chat", {
        data: { conversationId, text: "막힘 화면 검사" },
      });
      expect(response.ok()).toBeFalsy();
      expect(((await response.json()) as { code: string }).code).toBe(
        "PROVIDER_BLOCKED",
      );

      // 한도가 찬 모델은 까닭을 알리고, 다른 모델로 넘기지 않는다.
      await hermes.exhaustProvider(blockedProvider);
      await page.goto(`/chat/${conversationId}`);
      await page
        .getByRole("textbox", { name: "메시지" })
        .fill("한도 화면 검사");
      await page.getByRole("button", { name: "보내기" }).click();
      await expect(page.getByTestId("turn-error")).toContainText(
        "이 모델의 사용 한도가 찼어요. 다른 모델을 고르거나 한도가 풀린 뒤 다시 보내 주세요.",
        { timeout: 30_000 },
      );
      await expect(page.getByTestId("assistant-message")).toHaveCount(0);
    } finally {
      await hermes.clearBlockedProviders();
    }

    await page.goto(`/chat/${conversationId}`);
    await expect(page.getByTestId("user-message").last()).toContainText(
      "한도 화면 검사",
    );
    await expect(page.getByTestId("provider-switched")).toHaveCount(0);
  } finally {
    await clearPrimary(isolatedMember.email);
    const removed = await page.request.delete(`/api/agents/${agentCode}`);
    expect(removed.status()).toBe(204);
  }
});
