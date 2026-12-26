import { ID } from "./constants.ts";
import { GmailError } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";

/** 검색식으로 한 번에 바꾸는 메일 수의 상한이다. */
export const QUERY_MAX_MESSAGES = 500;

/** 검색식과 미리 센 수의 모양을 Gmail 을 부르기 전에 본다. 센 수를 숫자로 돌려준다. */
export function expectedCount(input: {
  query: string;
  expected_count: string;
}) {
  if (
    !input.query.trim() ||
    !/^(?:0|[1-9][0-9]{0,2})$/.test(input.expected_count)
  )
    throw new GmailError("GMAIL_INVALID_INPUT");
  const expected = Number(input.expected_count);
  if (expected > QUERY_MAX_MESSAGES)
    throw new GmailError("GMAIL_INVALID_INPUT");
  return expected;
}

/**
 * 검색식에 맞는 메일 번호를 모든 쪽에서 모은다. `labelId` 를 주면 그 라벨이 붙은 메일만 모은다.
 * 상한(`limit`)을 넘으면 거기서 멈춘다. 이때 뒤쪽이 더 있으면 `more` 가 참이고 `ids` 는 전체가 아니다.
 */
export async function collectMessageIds(
  gmail: Gmail,
  query: string,
  accessToken: string,
  labelId?: string,
  limit = QUERY_MAX_MESSAGES,
) {
  const ids: string[] = [];
  const seenIds = new Set<string>();
  const seenPageTokens = new Set<string>();
  let pageToken = "";
  let pages = 0;
  do {
    if (pages++ >= 501 || (pageToken && seenPageTokens.has(pageToken))) {
      throw new GmailError("GMAIL_UNAVAILABLE");
    }
    if (pageToken) seenPageTokens.add(pageToken);
    const params = new URLSearchParams({ q: query, maxResults: "500" });
    if (labelId) params.set("labelIds", labelId);
    if (pageToken) params.set("pageToken", pageToken);
    const listed = await gmail.api(
      "/messages",
      "GET",
      params,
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
    if (ids.length > limit) break;
  } while (pageToken);
  return { ids, more: Boolean(pageToken) };
}

/** `collectMessageIds` 와 같되 상한을 넘으면 거절한다. */
export async function listMessageIds(
  ...args: Parameters<typeof collectMessageIds>
) {
  const { ids } = await collectMessageIds(...args);
  if (ids.length > QUERY_MAX_MESSAGES)
    throw new GmailError("GMAIL_INVALID_INPUT");
  return ids;
}

/** 검색식에 맞는 메일을 모으고 미리 센 수와 대조한다. 다르면 지금 수를 알리고 거절한다. */
export async function countedTargets(
  gmail: Gmail,
  query: string,
  expected: number,
  accessToken: string,
) {
  const ids = await listMessageIds(gmail, query, accessToken);
  if (ids.length !== expected)
    throw new GmailError("GMAIL_TARGET_COUNT_CHANGED", {
      actual_count: ids.length,
    });
  return ids;
}
