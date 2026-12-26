import { NextResponse } from "next/server";
import { knownAvatarPack } from "@/avatars/avatar-choice";
import { errorResponse } from "@/lib/api-response";
import { callContract } from "@/lib/control-plane";
import { readJsonBody } from "@/lib/json-body";

/** 고른 비서 아바타 팩을 계정에 저장한다. 로그인 전 화면은 늘 기본 팩이라 테마 팩과 달리 이 기기의 쿠키를 쓰지 않는다. */
export async function PUT(request: Request) {
  const parsed = await readJsonBody(request);
  if (!parsed.ok) return parsed.response;
  const avatarPack = knownAvatarPack(parsed.body.avatarPack);
  if (avatarPack === null)
    return errorResponse("VALIDATION_FAILED", "고를 수 없는 모습이에요.", 400);
  let saved;
  try {
    saved = await callContract("put", "/api/v1/me/avatar-pack", {
      body: { avatarPack },
    });
  } catch {
    // 답을 받지 못해 저장됐는지 모른다. 화면은 5xx 를 받으면 계정의 값을 다시 읽는다.
    return errorResponse("INTERNAL_ERROR", "저장하지 못했어요.", 502);
  }
  if (!saved.ok) return errorResponse(saved.code, saved.message, saved.status);
  return new NextResponse(null, { status: 204 });
}
