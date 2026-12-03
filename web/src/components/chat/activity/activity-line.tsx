/** 작업 과정 블록의 접힌 줄 한 칸에 들어가는 부품이다. 도는 동안의 줄과 끝난 줄의 상태 아이콘이다. */
import { CircleAlert, CircleCheck, Square } from "lucide-react";
import { cn } from "cn";
import { ActivityKindIcon } from "./activity-icon";
import type { ActivityItem } from "./activity-state";
import type { ActivityOutcome } from "./activity-summary";

const OUTCOME_ICON_CLASS = "size-4 shrink-0";

/** 끝난 블록의 접힌 줄 앞에 두는 상태 아이콘이다. */
export function OutcomeIcon({ outcome }: { outcome: ActivityOutcome }) {
  if (outcome === "stopped") {
    return (
      <Square
        aria-hidden="true"
        className={cn(OUTCOME_ICON_CLASS, "text-muted-foreground")}
      />
    );
  }
  if (outcome === "failed") {
    return (
      <CircleAlert
        aria-hidden="true"
        className={cn(OUTCOME_ICON_CLASS, "text-destructive")}
      />
    );
  }
  return (
    <CircleCheck
      aria-hidden="true"
      className={cn(OUTCOME_ICON_CLASS, "text-success")}
    />
  );
}

/**
 * 도는 동안의 한 줄이다. 가장 최근 항목의 종류 아이콘, 지금 문장, 읽어도 되는 대상, 걸린 시간이다.
 * 청록 알약 안에 그려지므로 글자는 모두 알약 위 글자색(`pill-foreground`)을 물려받는다(warm-companion 스펙 REQ10).
 */
export function RunningLine({
  latest,
  label,
  target,
  elapsed,
}: {
  latest: ActivityItem | null;
  label: string;
  target: string | null;
  elapsed: string;
}) {
  return (
    <>
      <span
        data-testid="activity-signal"
        aria-hidden="true"
        className="flex size-4 shrink-0 items-center justify-center text-signal"
      >
        {latest ? (
          <ActivityKindIcon item={latest} className="size-4" />
        ) : (
          <span className="size-2 rounded-full bg-signal ring-2 ring-pill" />
        )}
      </span>
      <span
        data-testid="activity-current"
        className="flex min-w-0 flex-1 items-baseline gap-2"
      >
        <span className="activity-shimmer-pill min-w-0 shrink truncate">
          {label}
        </span>
        {target ? (
          <span
            data-testid="activity-current-target"
            className="min-w-0 flex-1 truncate font-normal"
          >
            {target}
          </span>
        ) : null}
      </span>
      <span
        data-testid="activity-elapsed"
        className="shrink-0 font-normal tabular-nums"
      >
        {elapsed}
      </span>
    </>
  );
}
