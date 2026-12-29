import manifest from "../assistant.json";
import {
  ConnectorError,
  createConnectorReport,
} from "../../core/connector/errors.ts";

export type NaverMailErrorCode = keyof typeof manifest.errors;
export class NaverMailError extends ConnectorError<NaverMailErrorCode> {}

export const report = createConnectorReport<NaverMailErrorCode>(manifest, {
  codes: ["NAVER_MAIL_UNAUTHORIZED"],
  message:
    "네이버가 메일 접속을 거절했거나 연결 칸이 비었습니다. 결과가 없습니다. 네이버 메일의 IMAP 사용 설정, 애플리케이션 비밀번호, 네이버가 계정을 보호 조치했는지를 사용자가 확인해야 합니다. 사용자가 연결을 마칠 때까지 다시 부르지 마세요.",
});

export const invalidInput = () =>
  new NaverMailError("NAVER_MAIL_INVALID_INPUT");
export const unavailable = (stage: string, reason: string) =>
  new NaverMailError("NAVER_MAIL_UNAVAILABLE", { stage, reason });
/** 네이버가 막거나 경고했다. `reason` 은 정해 둔 낱말만 쓰고 네이버가 준 글은 옮기지 않는다. */
export const blocked = (
  stage: string,
  reason: "server_alert" | "server_refused" | "server_closed",
) =>
  new NaverMailError(
    "NAVER_MAIL_BLOCKED",
    { stage, reason },
    { detail: { reason } },
  );
/** 접속하지 않고 답한다. 언제 다시 되는지를 함께 준다. */
export const waiting = (
  code: "NAVER_MAIL_PAUSED" | "NAVER_MAIL_RATE_LIMITED",
  leftMs: number,
  detail: Record<string, unknown> = {},
) =>
  new NaverMailError(code, undefined, {
    detail: { ...detail, retry_after_seconds: Math.ceil(leftMs / 1000) },
  });
