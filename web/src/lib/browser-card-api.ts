import type { components } from "@/lib/contracts/generated/control-plane";
import { callConnectorApi } from "@/lib/connector-action";

/** 답 안 브라우저 카드가 보일 탭이다. 항목이 없으면 탭과 사이트가 비고 `live` 가 거짓이다. */
export type BrowserCardTab = components["schemas"]["BrowserCardResponse"];

const TAB_PATTERN = /^[A-Za-z0-9_-]{1,128}$/;

/** Control Plane 의 응답에서 모양이 맞는 칸만 남긴다. */
export function safeBrowserCard(row: unknown): BrowserCardTab {
  const value = (row ?? {}) as Record<string, unknown>;
  const tabId =
    typeof value.tabId === "string" && TAB_PATTERN.test(value.tabId)
      ? value.tabId
      : null;
  const site =
    typeof value.site === "string" && value.site.length <= 300
      ? value.site
      : null;
  return { tabId, site, live: value.live === true && tabId !== null };
}

function base(conversationId: string, executionId: number): string {
  return `/api/chat/conversations/${conversationId}/executions/${executionId}`;
}

/** 그 답의 브라우저 카드 탭을 읽는다. */
export const readBrowserCard = (conversationId: string, executionId: number) =>
  callConnectorApi<BrowserCardTab>(
    `${base(conversationId, executionId)}/browser-card`,
  );

/** 그 답의 브라우저 카드 그림을 받는다. 그림이 없거나 받지 못하면 null 이다. 저장하지 않는다. */
export async function readBrowserFrame(
  conversationId: string,
  executionId: number,
): Promise<Blob | null> {
  try {
    const response = await fetch(
      `${base(conversationId, executionId)}/browser-frame`,
      { cache: "no-store" },
    );
    if (response.status !== 200) return null;
    return await response.blob();
  } catch {
    return null;
  }
}
