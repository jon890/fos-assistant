import type { components } from "@/lib/contracts/generated/control-plane";

type S = components["schemas"];

export type FileSendTarget = S["FileSendTargetView"];
export type FileSendResult = S["FileSendResultView"];

const FILE_SEND_ERROR_MESSAGES: Record<string, string> = {
  FILE_SEND_TOO_LARGE: "파일이 커서 메일로 보낼 수 없어요. 내려받아 주세요.",
  CONNECTOR_FORBIDDEN:
    "연결한 계정으로 보낼 수 없어 보내지 않았어요. 연결을 확인하고 다시 눌러 주세요.",
  CONNECTOR_CREDENTIAL_REJECTED:
    "연결이 끊겼어요. 외부 서비스 연결에서 다시 연결해 주세요.",
  CONNECTOR_UNAVAILABLE:
    "메일 서비스에 연결하지 못해 보내지 않았어요. 잠시 뒤 다시 눌러 주세요.",
  CONNECTOR_NOT_FOUND: "연결이 끊겨 보낼 수 없어요. 연결을 확인해 주세요.",
};

/** 브라우저와 서버 라우트가 같이 쓴다. Control Plane 의 오류 원문은 쓰지 않는다. */
export function fileSendErrorMessage(code: string): string {
  return Object.hasOwn(FILE_SEND_ERROR_MESSAGES, code)
    ? FILE_SEND_ERROR_MESSAGES[code]
    : "요청을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.";
}

/**
 * 서버가 보내지 않았다고 분명히 답했는가. 요청을 거절한 4xx 와, 보내기 전에 연결이 답하지 않은 것이다. 나머지는 보냈을 수 있어 다시 보내라고 하지 않는다.
 */
export function fileNotSent(status: number, code: string): boolean {
  return (status >= 400 && status < 500) || code === "CONNECTOR_UNAVAILABLE";
}

export const FILE_SEND_UNKNOWN =
  "보냈는지 확인하지 못했어요. 보낸 편지함을 먼저 확인해 주세요.";
