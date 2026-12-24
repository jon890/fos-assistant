import { expect, test } from "./fixtures.ts";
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

for (const way of Object.keys(LARGE_TEXT_WAYS) as LargeTextWay[])
  for (const [name, urls] of Object.entries(SCREENS))
    test(`${way}: ${name} 화면의 메뉴 이름과 단추 글자가 360px 에서 잘리지 않고 가로로 넘치지 않는다`, async ({
      page,
    }) => {
      test.setTimeout(120_000);
      await page.setViewportSize({ width: 360, height: 800 });
      await page.route("**/api/admin/overview/failures", (route) =>
        route.fulfill({ json: FAILURES }),
      );
      for (const url of urls) {
        await openScreen(page, url);
        expect.soft(await largeTextProblems(page, way), url).toEqual([]);
      }
    });
