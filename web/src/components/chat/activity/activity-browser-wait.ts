/**
 * 작업 과정의 브라우저 기다림 줄에 붙일 것을 고른다. Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { ActivityItem } from "./activity-state.ts";

/** 사람이 브라우저를 쥐어 기다리는 줄이 마지막 줄이면 그 줄이다. 그 줄에만 「돌려주기」 를 붙인다(browser-lock 스펙 REQ8). */
export function giveBackKey(items: ActivityItem[]): string | null {
  const last = items.at(-1);
  return last?.detailKind === "browser_human" ? last.key : null;
}

/**
 * 다른 작업이 확인을 기다리며 브라우저를 붙잡아 기다리는 줄이 마지막 줄이면 그 줄과 붙잡은 대화다. 그 줄에만 안내와 링크를 붙인다
 * (browser-single-screen 스펙 REQ6).
 */
export function heldWaitOf(
  items: ActivityItem[],
): { key: string; conversationId: string | null } | null {
  const last = items.at(-1);
  return last?.detailKind === "browser_held"
    ? { key: last.key, conversationId: last.detailConversationId ?? null }
    : null;
}
