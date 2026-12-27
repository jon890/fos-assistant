import type { Page } from "@playwright/test";
import { expect } from "./fixtures.ts";

/**
 * 카드를 닫은 서버가 멈춘 일을 이어 가는 것을 흉내 낸다. 닫기 API 를 가로챈 spec 에서는 Control Plane 이 닫기를 모르므로, 서버가 넣을
 * 이어 가기 글을 대신 넣어 실제 실행을 만든다. 화면은 이 글을 보내지 않는다.
 */
export async function resumeByServer(
  page: Page,
  conversationId: string,
  text: string,
  originExecutionId?: number,
) {
  const response = await page.request.post(
    `/api/chat/conversations/${conversationId}/pending`,
    {
      data: {
        text: `${text} 다른 일은 그대로 두세요.`,
        card: true,
        ...(originExecutionId === undefined ? {} : { originExecutionId }),
      },
    },
  );
  expect(response.ok()).toBeTruthy();
}
