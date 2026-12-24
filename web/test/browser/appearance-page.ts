import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { expect } from "./fixtures.ts";

/** 설정의 "화면 모양" 을 여닫는 검사들이 함께 쓰는 도우미다. 여는 일은 `helpers.ts` 의 `openAppearance` 가 한다. */

export const SAVE_PACK = "**/api/appearance/theme-pack";
export const ALIGN_PACK = "**/api/appearance/theme-pack/align";
export const PACK_SAVE_FAILED = "저장하지 못해 앞의 모양으로 되돌렸어요.";

export function packRadio(main: Locator, name: string) {
  return main
    .getByRole("group", { name: "화면 모양" })
    .getByRole("radio", { name });
}

/** 앞에서 고른 팩의 늦은 응답과 섞이지 않게, 이 팩을 저장한 응답만 기다린다. */
export function waitForPackSaved(page: Page, name: string) {
  return page.waitForResponse(
    (response) =>
      response.url().endsWith("/api/appearance/theme-pack") &&
      response.request().postDataJSON().themePack === name,
  );
}

/** 라디오는 숨어 있고 사람은 미리보기 상자를 누른다. */
export function choosePack(main: Locator, label: string) {
  return main
    .getByRole("group", { name: "화면 모양" })
    .locator("label", { hasText: label })
    .click();
}

export function expectPack(page: Page, name: string) {
  return expect(page.locator("html")).toHaveAttribute("data-theme-pack", name);
}

/** 스크립트가 돌기 전 서버가 보낸 `<html>` 태그다. */
export async function firstHtml(page: Page, url = "/") {
  const html = await (await page.request.get(url)).text();
  return html.match(/<html[^>]*>/)?.[0] ?? "";
}
