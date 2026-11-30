import type { Instrumentation } from "next";
import { describeError } from "@/lib/control-plane-log";

/**
 * 화면, 서버 라우트, 서버 동작이 처리하지 못하고 던진 오류를 한 줄로 남긴다.
 *
 * <p>Next.js 가 요청마다 부른다. 실제 주소 대신 라우트 파일 경로(`/api/chat/conversations/[conversationId]`)를
 * 남겨 번호와 질의 문자열이 로그에 들지 않는다. 예외 메시지 대신 종류와 원인의 종류, Next.js 가 화면에 보인
 * `digest` 를 남겨 사용자가 본 오류와 로그 줄을 잇는다.
 */
export const onRequestError: Instrumentation.onRequestError = (
  error,
  request,
  context,
) => {
  const digest =
    error && typeof error === "object" && "digest" in error
      ? (error as { digest?: unknown }).digest
      : undefined;
  const parts = [
    "[request-error]",
    `method=${request.method}`,
    `route=${context.routePath}`,
    `type=${context.routeType}`,
  ];
  if (context.renderSource) parts.push(`source=${context.renderSource}`);
  parts.push(describeError(error));
  if (typeof digest === "string") parts.push(`digest=${digest}`);
  console.error(parts.join(" "));
};
