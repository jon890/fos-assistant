import type { Page } from "@playwright/test";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import { expect } from "./fixtures.ts";
import { CONTROL_PLANE_BASE_URL, JWT_SECRET, TEST_EMAIL } from "./settings.ts";

/**
 * 카드를 닫은 서버가 멈춘 일을 이어 가는 것을 흉내 낸다. 닫기 API 를 가로챈 spec 에서는 Control Plane 이 닫기를 모르므로, 서버가 넣을
 * 이어 가기 글을 Control Plane 에 바로 넣어 실제 실행을 만든다. 화면은 이 글을 보내지 않고 웹 서버에도 그 길이 없다.
 */
export async function resumeByServer(
  page: Page,
  conversationId: string,
  text: string,
  originExecutionId?: number,
) {
  const token = await new SignJWT({ name: "브라우저 테스트" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(TEST_EMAIL)
    .setIssuedAt()
    .setExpirationTime("2m")
    .sign(new TextEncoder().encode(JWT_SECRET));
  const response = await page.request.post(
    `${CONTROL_PLANE_BASE_URL}/api/v1/chat/conversations/${conversationId}/pending`,
    {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        text: `${text} 다른 일은 그대로 두세요.`,
        steer: false,
        card: true,
        ...(originExecutionId === undefined ? {} : { originExecutionId }),
      },
    },
  );
  expect(response.ok()).toBeTruthy();
}
