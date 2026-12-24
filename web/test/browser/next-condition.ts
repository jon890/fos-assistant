import type { Page } from "@playwright/test";
import { resetRoom } from "./helpers.ts";

/**
 * 한 테스트 안에서 다음 조건을 새 테스트처럼 빈 기본 대화로 시작하게 한다.
 *
 * <p>화면을 먼저 닫는다. 열어 둔 채 대화를 비우면 앞 화면이 지운 대화를 다시 읽거나 만들다가 다음 조건의 대역과 부딪힌다.
 * `page.goto` 는 앱 화면이 뜰 때까지 기다리므로 빈 문서로 옮길 때는 쓰지 않는다.
 */
export async function startNextCondition(page: Page): Promise<void> {
  // 이미 빈 문서면 옮김이 끝나기를 기다릴 수 없어, 늦은 옮김이 다음 `goto` 를 끊는다.
  if (page.url() !== "about:blank") {
    await page.evaluate(() => window.location.replace("about:blank"));
    await page.waitForURL("about:blank");
  }
  await page.unrouteAll({ behavior: "ignoreErrors" });
  await resetRoom();
}
