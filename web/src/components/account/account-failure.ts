import { describeFailure } from "@/components/error-message";
import { ACCOUNT_MESSAGES } from "@/lib/saved-accounts";

export type AccountFailure = {
  message: string;
  /** 암호화 key 는 쓸 수 있는데 저장한 번호를 풀지 못했다. 모두 지워야 벗어난다 */
  unreadable: boolean;
  /** 같은 별명이 이미 있다 */
  nicknameTaken: boolean;
};

/** 서버가 준 까닭 없이 화면이 알리는 실패다. */
export function plainFailure(message: string): AccountFailure {
  return { message, unreadable: false, nicknameTaken: false };
}

/** 저장, 지우기, 번호 보기가 거절된 응답을 읽는다. */
export async function readAccountFailure(
  response: Response,
): Promise<AccountFailure> {
  const answer = (await response
    .clone()
    .json()
    .catch(() => null)) as { code?: unknown } | null;
  return {
    message: await describeFailure(response, ACCOUNT_MESSAGES),
    unreadable: answer?.code === "SAVED_ACCOUNT_UNREADABLE",
    nicknameTaken: answer?.code === "SAVED_ACCOUNT_NICKNAME_TAKEN",
  };
}
