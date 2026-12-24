import { expect, setSession, test } from "./fixtures.ts";
import { openAccountMenu } from "./helpers.ts";

// 설정 「계정」 묶음의 줄과 차례를 본다(docs/features/chat/single-chat-ui/spec.md 의 REQ4, DECISION21).
// 역할 읽기 실패는 레이아웃이 서버에서 읽는 값이라 이 테스트에서 만들 수 없다. 그 배치는 verify 가 코드로 본다.

test("ADMIN 의 「계정」 묶음은 이름, 관리자 화면, 로그아웃 차례다 @both", async ({
  page,
}) => {
  const group = await openAccountMenu(page);
  const order = [
    group.getByText("브라우저 테스트", { exact: true }),
    group.getByRole("link", { name: "관리자 화면" }),
    group.getByRole("button", { name: "로그아웃" }),
  ];
  const tops: number[] = [];
  for (const item of order) {
    await expect(item).toBeVisible();
    tops.push((await item.boundingBox())!.y);
  }
  expect(tops).toEqual([...tops].sort((a, b) => a - b));

  await group.getByRole("link", { name: "관리자 화면" }).click();
  await expect(page).toHaveURL(/\/admin$/);
});

test("MEMBER 역할의 「계정」 묶음에는 관리자 화면이 없다 @both", async ({
  context,
  isolatedMember,
  page,
}) => {
  // 공용 member 계정은 앞선 테스트가 이름 없이 먼저 만들 수 있어 이 테스트만의 사용자로 본다.
  await setSession(context, isolatedMember);
  const group = await openAccountMenu(page);
  await expect(
    group.getByText(isolatedMember.name, { exact: true }),
  ).toBeVisible();
  await expect(group.getByRole("link")).toHaveCount(0);
});
