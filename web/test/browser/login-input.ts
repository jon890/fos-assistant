import { expect, type Locator, type Page } from "@playwright/test";

/**
 * 로그인 카드의 칸에 값을 넣고 제출 단추를 누른다. 1024px 보다 좁은 화면은 카드 칸을 눌러 연 전체 화면 입력창(`login-sheet`)에 넣고 그
 * 입력창의 주 단추를 누른다(in-chat-login 스펙 REQ40). 넓은 화면은 카드 칸에 바로 넣는다.
 *
 * @param values 칸 이름표와 값의 차례다. 첫 칸을 눌러 입력창을 연다
 * @param button 제출 단추 이름이다
 * @param exact 참이면 이름이 정확히 같은 단추만, 거짓이면 이름이 든 단추를 찾는다
 */
export async function enterLogin(
  page: Page,
  card: Locator,
  values: [label: string, value: string][],
  button: string,
  exact = true,
): Promise<void> {
  const narrow = (page.viewportSize()?.width ?? 1280) < 1024;
  if (!narrow) {
    for (const [label, value] of values)
      await card.getByLabel(label, { exact: true }).fill(value);
    await card.getByRole("button", { name: button, exact }).click();
    return;
  }
  const sheet = await openSheet(page, card, values[0][0]);
  for (const [label, value] of values)
    await sheet.getByLabel(label, { exact: true }).fill(value);
  await sheet.getByRole("button", { name: button, exact }).click();
}

/** 좁은 화면에서 카드의 칸을 눌러 전체 화면 입력창을 열고 그 입력창을 돌려준다. */
export async function openSheet(
  page: Page,
  card: Locator,
  label: string,
): Promise<Locator> {
  await card.getByLabel(label, { exact: true }).click();
  const sheet = page.getByTestId("login-sheet");
  await expect(sheet).toBeVisible();
  return sheet;
}
