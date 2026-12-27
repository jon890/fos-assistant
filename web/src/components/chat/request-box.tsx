"use client";

import type { ReactNode } from "react";
import { cn } from "cn";
import { formatSentAt } from "@/lib/format";
import type { BoxPlace } from "./request-boxes";

/**
 * 부탁 상자의 한 토막이다. 줄 하나와 그 아래 카드를 담고, 위아래 토막과 틈 없이 붙어 상자 하나로 보인다. 자리는 `requestBoxes` 가 정한다.
 *
 * <p>상자가 나뉘거나 합쳐져도 토막은 같은 자리에 남아, 안의 카드와 넣던 값이 새로 만들어지지 않는다(rule-61). 안의 카드는 `globals.css` 의
 * `flow-card` 규칙이 테두리 대신 얇은 선으로 나눈다.
 */
export function RequestBoxPart({
  place,
  children,
}: {
  place: BoxPlace;
  children: ReactNode;
}) {
  const { box, start, sentAt, end } = place;
  return (
    <li
      data-request-box={box}
      data-box-start={start ? "" : undefined}
      data-box-end={end ? "" : undefined}
      className={cn(
        "min-w-0 bg-card/60 px-3 md:px-4",
        start && "rounded-t-xl pt-3 not-first:mt-4",
        // 마지막 말풍선 아래에 떠 있는 "읽음" 이 상자 안에 들어올 만큼 비운다
        end && "rounded-b-xl pb-5",
      )}
    >
      {start && sentAt !== undefined ? (
        <div
          data-testid="request-box-head"
          className="flex min-h-4 items-center gap-3 text-xs text-muted-foreground"
        >
          {sentAt ? (
            <time dateTime={sentAt} className="shrink-0">
              {formatSentAt(sentAt)}
            </time>
          ) : null}
          <span aria-hidden="true" className="h-px flex-1 bg-border" />
        </div>
      ) : null}
      {/* 그리지 않는 줄은 토막의 높이를 만들지 않는다 */}
      <ol
        className={cn(
          "flex flex-col gap-6",
          start ? "not-empty:pt-3" : "not-empty:pt-6",
        )}
      >
        {children}
      </ol>
    </li>
  );
}
