import { GmailError } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";
import { ID } from "./constants.ts";

/** 검색식으로 한 번에 바꾸는 메일 수의 상한이다. */
export const QUERY_MAX_MESSAGES = 500;

/**
 * 조건에 맞는 메일 ID 를 모든 쪽에서 모은다. 상한을 넘은 것을 알면 멈추므로 결과가 상한보다 길 수 있고, 부르는 쪽이 거절한다.
 * 쪽이 되풀이되거나 ID 가 틀리거나 겹치면 수를 믿을 수 없어 실패로 끝낸다.
 */
export async function listMessageIds(
  gmail: Gmail,
  conditions: [string, string][],
  accessToken: string,
) {
  const ids: string[] = [];
  const seenIds = new Set<string>();
  const seenPageTokens = new Set<string>();
  let pageToken = "";
  let pages = 0;
  do {
    if (
      pages++ >= QUERY_MAX_MESSAGES + 1 ||
      (pageToken && seenPageTokens.has(pageToken))
    ) {
      throw new GmailError("GMAIL_UNAVAILABLE");
    }
    if (pageToken) seenPageTokens.add(pageToken);
    const query = new URLSearchParams([
      ...conditions,
      ["maxResults", String(QUERY_MAX_MESSAGES)],
    ]);
    if (pageToken) query.set("pageToken", pageToken);
    const listed = await gmail.api(
      "/messages",
      "GET",
      query,
      undefined,
      accessToken,
    );
    if (!Array.isArray(listed.messages) && listed.messages !== undefined) {
      throw new GmailError("GMAIL_UNAVAILABLE");
    }
    for (const item of listed.messages ?? []) {
      if (
        typeof item?.id !== "string" ||
        !ID.test(item.id) ||
        seenIds.has(item.id)
      ) {
        throw new GmailError("GMAIL_UNAVAILABLE");
      }
      seenIds.add(item.id);
      ids.push(item.id);
    }
    pageToken =
      typeof listed.nextPageToken === "string" ? listed.nextPageToken : "";
    if (ids.length > QUERY_MAX_MESSAGES) break;
  } while (pageToken);
  return ids;
}

/** 글자로 받은 `expected_count` 를 읽는다. 상한을 넘거나 숫자 모양이 아니면 거절한다. */
export function expectedCount(value: string) {
  if (!/^(?:0|[1-9][0-9]{0,2})$/.test(value))
    throw new GmailError("GMAIL_INVALID_INPUT");
  const expected = Number(value);
  if (expected > QUERY_MAX_MESSAGES)
    throw new GmailError("GMAIL_INVALID_INPUT");
  return expected;
}

/** 검색식의 대상을 모으고 미리 센 수와 대조한다. 수가 다르거나 상한을 넘으면 거절한다. */
export async function confirmedQueryIds(
  gmail: Gmail,
  query: string,
  expected: number,
  accessToken: string,
) {
  const ids = await listMessageIds(gmail, [["q", query]], accessToken);
  if (ids.length > QUERY_MAX_MESSAGES)
    throw new GmailError("GMAIL_INVALID_INPUT");
  if (ids.length !== expected)
    throw new GmailError("GMAIL_TARGET_COUNT_CHANGED", {
      actual_count: ids.length,
    });
  return ids;
}
