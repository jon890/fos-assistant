import { Button } from "@/components/ui/button";
import type { SteerInfo } from "@/lib/chat-event";
import { STEER_CHILD_NOTICE, steerStateText } from "./steer";

/** 멈춘 줄에 남은 steer 말풍선 글의 취소와 보내기다(mid-turn-message 설계 「화면(화면 PR)」 의 입력창 위 상자) */
export type HeldSteerControl = {
  pendingId: number;
  /** 취소나 보내기 요청이 도는 중이다. 같은 요청이 두 번 나가지 않게 막는다 */
  busy: boolean;
  /** 읽기 전용 대화는 넘기지 않아 취소를 그리지 않는다 */
  onCancel?(pendingId: number): void;
  /** 멈춘 줄을 보낸다. 「보내기」 는 한 곳에만 두므로 마지막 말풍선에만 넘긴다 */
  onRelease?(): void;
};

/**
 * steer 말풍선 아래의 상태 글과 자식 안내 줄이다(ADR-20261116 / run-steer, mid-turn-message 설계 「말풍선의 한 줄」).
 *
 * <p>안내 줄은 받은 순간 하위 에이전트나 맡긴 실행이 돌았을 때만 붙는다. 멈춘 줄에 남은 글이면 「보내기 취소」 와 「보내기」 를
 * 함께 둔다. 모르는 상태 값이면 상태 글을 그리지 않는다.
 */
export function SteerStatus({
  steer,
  held,
}: {
  steer: SteerInfo;
  held?: HeldSteerControl;
}) {
  const text = steerStateText(steer.state);
  return (
    <div className="mt-1 flex max-w-full flex-col items-end gap-0.5 text-xs text-muted-foreground">
      {text ? (
        <p data-testid="steer-state" data-state={steer.state}>
          {text}
        </p>
      ) : null}
      {steer.child ? (
        <p data-testid="steer-child-notice">
          {STEER_CHILD_NOTICE[steer.child]}
        </p>
      ) : null}
      {held && (held.onCancel || held.onRelease) ? (
        <div data-testid="held-steer" className="flex items-center gap-1">
          {held.onCancel ? (
            <Button
              size="xs"
              variant="ghost"
              disabled={held.busy}
              onClick={() => held.onCancel?.(held.pendingId)}
            >
              보내기 취소
            </Button>
          ) : null}
          {held.onRelease ? (
            <Button
              data-testid="pending-release"
              aria-label="멈춘 메시지 보내기"
              size="xs"
              disabled={held.busy}
              onClick={held.onRelease}
            >
              보내기
            </Button>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}
