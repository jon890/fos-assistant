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

for (const way of Object.keys(LARGE_TEXT_WAYS) as LargeTextWay[])
  for (const [name, urls] of Object.entries(SCREENS))
    test(`${way}: ${name} 화면의 메뉴 이름과 단추 글자가 360px 에서 잘리지 않고 가로로 넘치지 않는다`, async ({
      page,
    }) => {
      test.setTimeout(120_000);
      await page.setViewportSize({ width: 360, height: 800 });
      for (const url of urls) {
        await openScreen(page, url);
        expect.soft(await largeTextProblems(page, way), url).toEqual([]);
      }
    });
