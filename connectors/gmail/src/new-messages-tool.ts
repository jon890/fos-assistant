import { z } from "zod";
import type { RegisterTool } from "../../core/connector/define.ts";
import {
  ID,
  LIST_QUOTA_UNITS,
  NEW_MESSAGES_PAGE,
  SEARCH_CONCURRENCY,
} from "./constants.ts";
import { GmailError } from "./errors.ts";
import type { Gmail } from "./gmail-client.ts";
import { labels, receivedAt } from "./message.ts";

/** Gmail 에 달라고 하는 칸이다. 제목, 보낸 사람, 요약은 이 프로세스에도 받지 않는다. */
const FIELDS = "id,threadId,internalDate,labelIds";

/** 받은편지함에서 정한 시각에 받은 메일을 찾는 검색식이다. 검색은 초 단위라 넉넉히 찾고 정확한 시각은 받은 뒤 거른다. */
function newMessagesQuery(
  since: number,
  until: number | undefined,
  includeTabs: boolean,
) {
  return [
    "in:inbox",
    ...(includeTabs ? [] : ["-category:promotions", "-category:social"]),
    `after:${Math.max(0, Math.floor(since / 1000) - 1)}`,
    ...(until === undefined ? [] : [`before:${Math.ceil(until / 1000) + 1}`]),
  ].join(" ");
}

/** 새 메일의 번호와 시각만 주는 도구다. 시스템의 새 메일 감지만 부르고 대화에는 보이지 않는다. */
export function registerNewMessagesTool(register: RegisterTool<Gmail>) {
  register(
    "list_new_messages",
    {
      since: z.number().int(),
      until: z.number().int().optional(),
      include_tabs: z.boolean().default(false),
      page_token: z.string().default(""),
    },
    async ({ since, until, include_tabs, page_token }, gmail) => {
      if (since < 0 || (until !== undefined && until <= since))
        throw new GmailError("GMAIL_INVALID_INPUT");
      const query = new URLSearchParams({
        maxResults: String(NEW_MESSAGES_PAGE),
        q: newMessagesQuery(since, until, include_tabs),
      });
      if (page_token.trim()) query.set("pageToken", page_token.trim());
      const accessToken = await gmail.token();
      const list = await gmail.api(
        "/messages",
        "GET",
        query,
        undefined,
        accessToken,
      );
      const ids = (list.messages ?? [])
        .map((item) => item?.id)
        .filter(
          (value): value is string =>
            typeof value === "string" && ID.test(value),
        );
      const format = new URLSearchParams({ format: "minimal", fields: FIELDS });
      const messages = [];
      for (let start = 0; start < ids.length; start += SEARCH_CONCURRENCY) {
        const group = await Promise.all(
          ids
            .slice(start, start + SEARCH_CONCURRENCY)
            .map((messageId) =>
              gmail.api(
                `/messages/${messageId}`,
                "GET",
                format,
                undefined,
                accessToken,
              ),
            ),
        );
        for (const resource of group) {
          const received = receivedAt(resource);
          // 받은 시각을 모르는 메일은 검색이 고른 것이므로 빼지 않는다. 빼면 아무도 모르게 빠진다.
          if (
            received !== null &&
            (received < since || (until !== undefined && received >= until))
          )
            continue;
          messages.push({
            id: resource.id,
            thread_id: resource.threadId,
            internal_date: received,
            labels: labels(resource),
          });
        }
      }
      return {
        messages,
        next_page_token:
          typeof list.nextPageToken === "string" ? list.nextPageToken : null,
        quota_units: LIST_QUOTA_UNITS,
      };
    },
  );
}
