import { NextResponse } from "next/server";

/** 브라우저가 쿠키를 남겨 두는 가장 긴 시간이다. */
const MAX_AGE_SECONDS = 400 * 24 * 60 * 60;

/**
 * 화면 모양의 쿠키를 응답 헤더로 쓴다. 화면의 스크립트가 쓴 쿠키는 Safari 가 7일 뒤에 지울 수 있다. 사용자의 정보가 아니라 이
 * 기기의 모양이라 로그아웃해도 남긴다.
 */
export function appearanceSaved(name: string, value: string): NextResponse {
  const response = new NextResponse(null, { status: 204 });
  response.cookies.set(name, value, {
    httpOnly: true,
    sameSite: "lax",
    path: "/",
    maxAge: MAX_AGE_SECONDS,
  });
  return response;
}
