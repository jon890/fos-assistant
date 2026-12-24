import { FAKE_STARTER_PROMPTS } from "../../../test/e2e/fake-hermes.ts";
import {
  CONVERSATION_URL,
  expect,
  PERSONA_AGENT_CODE,
  test,
} from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import { waitForStartComposer } from "./helpers.ts";

const STARTERS_PATTERN = "**/api/agents/*/starters";

/** 추천 질문 응답 한 건의 모양이다 */
function startersBody(
  status: "READY" | "GENERATING" | "NONE",
  prompts: string[],
) {
  return { prompts, status };
}

test("추천을 만드는 동안 입력창이 움직이지 않고 세 번까지만 다시 읽는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("추천이 나타나도 입력창이 움직이지 않는다", async () => {
    await page.clock.install();
    let browserRequests = 0;
    await page.route(STARTERS_PATTERN, async (route) => {
      if (route.request().url().includes(`/agents/${PERSONA_AGENT_CODE}/`)) {
        await route.fulfill({ json: startersBody("NONE", []) });
        return;
      }
      browserRequests += 1;
      await route.fulfill({
        json:
          browserRequests === 1
            ? startersBody("GENERATING", [])
            : startersBody("READY", FAKE_STARTER_PROMPTS),
      });
    });
    const composerTop = async () => {
      const box = await page
        .getByRole("textbox", { name: "메시지" })
        .boundingBox();
      expect(box, "입력창의 위치").not.toBeNull();
      return box!.y;
    };
    await page.goto("/");
    await waitForStartComposer(page);

    // 읽는 중일 때의 자리 표시가 보이는 동안의 위치를 기준으로 삼는다.
    await expect(
      page.getByRole("status").filter({ hasText: "추천 질문을 읽는 중" }),
    ).toBeVisible();
    await expect.poll(() => browserRequests).toBe(1);
    await expect(page.getByRole("list", { name: "추천 질문" })).toHaveCount(0);
    const loadingTop = await composerTop();
    await expect
      .poll(async () => {
        await page.clock.fastForward(2_000);
        return browserRequests;
      })
      .toBe(2);

    await expect(
      page.getByRole("button", { name: FAKE_STARTER_PROMPTS[0], exact: true }),
    ).toBeVisible({ timeout: 10_000 });
    expect(browserRequests, "채워질 때까지 나간 읽기").toBe(2);
    expect(await composerTop(), "칩이 나타난 뒤 입력창 위치").toBeCloseTo(
      loadingTop,
      0,
    );
  });

  await test.step("세 번 다시 읽어도 만드는 중이면 자리를 비워 두고 더 읽지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.clock.install();
    let requests = 0;
    await page.route(STARTERS_PATTERN, async (route) => {
      requests += 1;
      await route.fulfill({ json: startersBody("GENERATING", []) });
    });
    await page.goto("/");

    // 응답을 처리한 뒤에야 다음 타이머가 생긴다. 요청과 화면을 확인하며 가상 시간을 진행한다.
    await expect
      .poll(async () => {
        await page.clock.fastForward(2_000);
        return requests;
      })
      .toBe(4);
    await expect(
      page.getByRole("status").filter({ hasText: "추천 질문을 읽는 중" }),
    ).toHaveCount(0);
    await page.clock.fastForward(3_000);
    expect(requests, "다시 읽기를 마친 뒤 나간 읽기").toBe(4);
    await expect(page.getByRole("list", { name: "추천 질문" })).toHaveCount(0);
  });
});

test("추천 질문은 새 대화의 칩으로만 보이고 누르면 보내며 긴 주소도 단추 안에 놓인다 @both", async ({
  page,
}, testInfo) => {
  await test.step("가로채지 않고 열면 가짜 Hermes 가 만든 네 추천이 칩으로 보이고 누르면 그 글로 보낸다", async () => {
    await page.goto("/");

    // 추천을 처음 만드는 경우라도 다시 읽기가 끝나면 채워진다.
    for (const prompt of FAKE_STARTER_PROMPTS) {
      await expect(
        page.getByRole("button", { name: prompt, exact: true }),
      ).toBeVisible({ timeout: 15_000 });
    }

    await page
      .getByRole("button", { name: FAKE_STARTER_PROMPTS[0], exact: true })
      .click();

    await expect(page.getByTestId("user-message").last()).toContainText(
      FAKE_STARTER_PROMPTS[0],
    );
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(page.getByTestId("assistant-message").last()).toBeVisible({
      timeout: 30_000,
    });
  });

  await test.step("에이전트 상세에는 추천 질문 편집 절이 없다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await page.goto(`/agents/${PERSONA_AGENT_CODE}`);

    await expect(
      page.getByRole("textbox", { name: "성격 비서 성격" }),
    ).toBeVisible();
    await expect(page.getByText("추천 질문")).toHaveCount(0);
    await expect(
      page.getByRole("textbox", { name: "성격 비서 소개" }),
    ).toHaveCount(0);
  });

  await test.step("긴 주소가 든 추천도 360px 에서 단추 안에서 줄을 바꾸고 오른쪽이 잘리지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    const prompt =
      "https://smartstore.naver.com/example-store/products/1234567890?NaPm=ct%3Dabcdefgh%7Cci%3Dexample 이 상품 가격 알려줘";
    await page.setViewportSize({ width: 360, height: 780 });
    await page.route(STARTERS_PATTERN, (route) =>
      route.fulfill({ json: startersBody("READY", [prompt]) }),
    );
    await page.goto("/");

    const chip = page.getByRole("button", { name: prompt, exact: true });
    await expect(chip).toBeVisible();
    const list = await page
      .getByRole("list", { name: "추천 질문" })
      .boundingBox();
    const box = await chip.boundingBox();
    expect(box!.x + box!.width, "추천 단추의 오른쪽 끝").toBeLessThanOrEqual(
      list!.x + list!.width + 0.5,
    );
    // 단추의 글이 단추 밖으로 넘치지 않는다.
    expect(
      await chip.evaluate(
        (element) => element.scrollWidth <= element.clientWidth,
      ),
    ).toBe(true);
  });
});
