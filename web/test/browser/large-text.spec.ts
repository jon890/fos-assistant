import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test, waitForStreamedContentAfterLoad } from "./fixtures.ts";
import {
  LARGE_TEXT_WAYS,
  largeTextProblems,
  type LargeTextWay,
} from "./large-text.ts";
import { openScreen, SCREENS } from "./screens.ts";

/**
 * 글자를 키워도 360px 폭에서 메뉴 이름과 단추 글자가 잘리지 않고 화면이 가로로 넘치지 않는지 본다
 * (docs/features/platform/ui-redesign/spec.md 의 REQ2). 구매 카드와 할 일이 있는 화면은 그 카드의 spec 이 같은 도우미로 본다.
 */

/** 관리자 요약의 최근 실패다. 앞 테스트가 남긴 실행에 기대지 않고 긴 오류 코드가 있는 줄을 늘 잰다. */
const FAILURES = {
  total: 2,
  recent: [true, false].map((mine, index) => ({
    id: index + 1,
    userName: "브라우저 테스트",
    agentName: "브라우저 비서",
    startedAt: "2026-12-24T12:51:00Z",
    errorCode: "EXTERNAL_SERVICE_RESPONSE_TIMEOUT",
    mine,
  })),
};

// 재고 나면 화면을 되돌리므로, 화면은 한 번만 열고 글자를 키우는 두 가지 길을 이어서 잰다.
for (const [name, urls] of Object.entries(SCREENS))
  test(`글자를 200% 로 키우거나 큰 글자 팩을 써도 ${name} 화면의 메뉴 이름과 단추 글자가 360px 에서 잘리지 않고 가로로 넘치지 않는다`, async ({
    page,
    context,
  }) => {
    test.setTimeout(120_000);
    await context.route("**/api/admin/overview/failures", (route) =>
      route.fulfill({ json: FAILURES }),
    );
    // 읽기만 하는 화면이라 탭 셋이 목록을 나눠 연다. 재는 것은 탭마다 따로라 서로 섞이지 않는다.
    const left = [...urls];
    const measure = async (tab: Page) => {
      await tab.setViewportSize({ width: 360, height: 800 });
      for (let url = left.shift(); url; url = left.shift()) {
        await openScreen(tab, url);
        for (const way of Object.keys(LARGE_TEXT_WAYS) as LargeTextWay[])
          expect
            .soft(await largeTextProblems(tab, way), `${way}: ${url}`)
            .toEqual([]);
      }
    };
    await Promise.all([
      measure(page),
      ...[1, 2].map(async () => {
        const tab = await context.newPage();
        waitForStreamedContentAfterLoad(tab);
        await measure(tab);
      }),
    ]);
    expect(left, "재지 않은 화면").toEqual([]);
  });
