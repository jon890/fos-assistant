"use client";

import { useAnswerAgent } from "@/components/agent/agent-badge";
import { Button } from "@/components/ui/button";
import { ResultArrivalLines, ResultAvatar } from "./delegation-lines";
import Link from "next/link";
import { AnswerBody } from "./answer-body";
import type { Turn } from "./message-types";
import { notificationHref } from "@/lib/notification";
import { ROOM_SUMMARY_TITLE, roomSummaryOf, roomTransferOf } from "@/lib/room";
import { systemLineLink } from "@/lib/system-line-link";

/**
 * 대화에 남는 알림 줄이다. 사람이 쓴 말도 에이전트의 답도 아니라 복사, 다시 생성, 판 넘기기를 두지 않는다.
 *
 * <p>위임 결과 알림 줄은 저장된 글 대신 결과마다 맡은 에이전트의 캐릭터 줄을 그린다. 결과 전달이 끝나지 않은 묶음의 마지막 알림
 * 줄에는 상태와 「결과 다시 전달」 을 둔다. 대화방의 요약 줄은 첫 줄만 보이고 요약은 펼쳐 본다.
 * 기본 대화의 옮긴 줄은 첫 줄과 「펼쳐 보기」 로 그리고 답 전문은 답과 같은 `AnswerBody` 로 그려 선택 카드와 결과 카드가 원문 태그로 보이지 않게 한다. 답할 수는 없다. 답장으로 집을 수 있다.
 * 알림 줄은 그 알림의 갈 곳으로 가는 링크를 붙인다(single-chat-ui 설계 「사람이 없을 때 생긴 결과의 자리」).
 * Hermes 내장 위임 결과 줄(`nativeResult`)은 대화 에이전트의 캐릭터를 앞에 붙이고 저장된 글을 그대로 쓴다(agent-avatar 스펙 DECISION25).
 */
export function SystemMessage({
  turn,
  onRetryDelivery,
  deliveryRetrying,
  onReply,
}: {
  turn: Turn;
  onRetryDelivery?(deliveryId: number): void;
  deliveryRetrying: boolean;
  /** 옮긴 줄을 답장으로 집는다. 이어 쓸 수 없는 대화에서는 주지 않는다 */
  onReply?(): void;
}) {
  const agent = useAnswerAgent();
  const summary = roomSummaryOf(turn.content);
  const transfer = roomTransferOf(turn.content);
  const lineLink = systemLineLink(turn.content);
  const noticeHref = lineLink
    ? lineLink.href
    : turn.notice
      ? notificationHref(turn.notice)
      : null;
  const delivery =
    turn.delivery?.status === "FAILED" || turn.delivery?.status === "STOPPED"
      ? turn.delivery
      : null;
  return (
    <li
      data-testid="system-message"
      data-message-id={turn.id}
      className="flex min-w-0 flex-col items-center gap-1.5 px-4"
    >
      {turn.deliveredResults && turn.deliveredResults.length > 0 ? (
        <ResultArrivalLines
          lines={turn.deliveredResults}
          arrivedLive={turn.arrivedLive === true}
        />
      ) : turn.nativeResult ? (
        <p
          data-testid="native-result-line"
          data-status={turn.nativeResult.status}
          className="flex min-w-0 max-w-full items-center gap-1.5 text-xs text-muted-foreground"
        >
          <ResultAvatar
            agent={agent}
            status={turn.nativeResult.status}
            arrivedLive={turn.arrivedLive === true}
          />
          <span className="min-w-0 break-words">{turn.content}</span>
        </p>
      ) : transfer !== null ? (
        <details
          data-testid="room-transfer"
          className="w-full min-w-0 max-w-full rounded-lg border border-border px-3 py-2 text-xs text-muted-foreground"
        >
          <summary className="cursor-pointer text-center">
            {transfer.title} · 펼쳐 보기
          </summary>
          <div className="mt-2 text-sm text-foreground">
            <AnswerBody
              content={transfer.body}
              streaming={false}
              density="compact"
            />
          </div>
          {onReply ? (
            <div className="mt-1 flex justify-end">
              <Button
                type="button"
                variant="ghost"
                size="xs"
                data-testid="room-transfer-reply"
                onClick={onReply}
              >
                답장하기
              </Button>
            </div>
          ) : null}
        </details>
      ) : summary !== null ? (
        <details
          data-testid="room-summary"
          className="min-w-0 max-w-full text-center text-xs text-muted-foreground"
        >
          <summary className="cursor-pointer">
            {ROOM_SUMMARY_TITLE} · 요약 보기
          </summary>
          <p className="mt-1.5 whitespace-pre-wrap break-words text-left">
            {summary}
          </p>
        </details>
      ) : (
        <p className="min-w-0 max-w-full whitespace-pre-wrap break-words text-center text-xs text-muted-foreground">
          {lineLink ? lineLink.text : turn.content}
          {noticeHref ? (
            <>
              {" "}
              <Link
                href={noticeHref}
                prefetch={false}
                data-testid="room-notice-link"
                className="underline underline-offset-2"
              >
                {lineLink ? lineLink.label : "열기"}
              </Link>
            </>
          ) : null}
        </p>
      )}
      {delivery ? (
        <div className="flex flex-wrap items-center justify-center gap-2 text-xs text-muted-foreground">
          <span data-testid="delivery-status">
            {delivery.status === "FAILED"
              ? "결과를 정리하지 못했어요"
              : "결과 정리를 중지했어요"}
          </span>
          {/* 읽기 전용 대화는 다시 전달을 넘기지 않는다. 상태만 보이고 단추를 그리지 않는다. */}
          {onRetryDelivery ? (
            <Button
              type="button"
              variant={delivery.status === "FAILED" ? "outline" : "ghost"}
              size="xs"
              data-testid="delivery-retry"
              disabled={deliveryRetrying}
              onClick={() => onRetryDelivery(delivery.id)}
            >
              결과 다시 전달
            </Button>
          ) : null}
        </div>
      ) : null}
    </li>
  );
}
