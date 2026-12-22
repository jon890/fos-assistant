import { SignJWT } from "jose";

const SIGN_IN_TOKEN_LIFETIME_SECONDS = 120;
const REQUEST_TIMEOUT_MS = 5_000;

function secret(): Uint8Array {
  const value = process.env.ASSISTANT_JWT_SECRET;
  if (!value) throw new Error("ASSISTANT_JWT_SECRET is not set");
  return new TextEncoder().encode(value);
}

function baseUrl(): string {
  const value = process.env.CONTROL_PLANE_BASE_URL;
  if (!value) throw new Error("CONTROL_PLANE_BASE_URL is not set");
  return value.replace(/\/$/, "");
}

/** 웹 세션 쿠키를 준비한 뒤 로그인 완료 시각을 Control Plane 에 기록한다. */
export async function recordSignIn(email: string): Promise<void> {
  // 시계를 한 번만 읽는다. 발급과 만료를 따로 읽으면 초 경계에서 유효 시간이 1초 늘어난다.
  const issuedAt = Math.floor(Date.now() / 1000);
  const token = await new SignJWT({ purpose: "signin" })
    .setProtectedHeader({ alg: "HS256" })
    .setIssuedAt(issuedAt)
    .setExpirationTime(issuedAt + SIGN_IN_TOKEN_LIFETIME_SECONDS)
    .sign(secret());
  const response = await fetch(`${baseUrl()}/api/v1/signin/completed`, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ email }),
    cache: "no-store",
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  });
  if (!response.ok) {
    throw new Error(`sign-in activity request failed: ${response.status}`);
  }
}
