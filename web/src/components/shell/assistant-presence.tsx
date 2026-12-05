import type { ReactNode } from "react";
import { cn } from "cn";
import { AssistantFace } from "./assistant-face";
import type { FaceLook } from "@/lib/jelly-mood";

/** 떠 있는 판의 바탕이다. 대화가 아래로 지나가도 글이 읽히게 거의 불투명한 바탕과 흐림을 깐다 */
const PILL =
  "rounded-full bg-background/90 shadow-sm ring-1 ring-border/60 backdrop-blur-sm";

/**
 * 겹쳐 뜬 묶음이 막대 아래로 내려온 만큼 대화 첫 줄을 내리는 여백이다(assistant-presence 스펙 DECISION25). 대화 화면에 달면
 * 메시지 스크롤 상자가 위 안쪽 여백에 더한다. 한 줄 알약이 있을 때를 기준으로 고정해 한 줄이 생기고 사라져도 첫 줄이 튀지 않는다.
 * 휴대폰은 묶음 바닥(90px)에 8px 를 더한 98px, 넓은 화면은 묶음 바닥에 8px 를 더한 머리 줄 아래 32px 에 첫 줄이 오도록 맞췄다.
 */
export const PRESENCE_INSET =
  "[--presence-inset:10px] md:[--presence-inset:20px]";

/**
 * 위 막대와 넓은 화면 머리 줄 가운데의 비서 묶음이다(docs/features/chat/assistant-presence/spec.md 의 REQ1, REQ3, DECISION25).
 * 44px 얼굴, 얼굴 아래쪽에 4px 겹친 이름 알약, 그 아래 한 줄 알약을 세로로 쌓는다.
 *
 * <p>묶음은 레이아웃 흐름 밖에서 막대 위에 겹쳐 떠 대화 영역을 밀어내지 않는다. 묶음 자리 가운데 얼굴, 이름, 한 줄이 아닌 빈 곳은
 * 누르기를 아래 대화로 통과시킨다. 한 줄은 그릴 것이 있을 때만 알약이 보인다. 대화를 맨 위에서 내려 본 동안(`compact`)은
 * 이름 알약을 접고 얼굴을 32px 로 줄인다. 한 줄은 접지 않는다. 얼굴과 이름을 누르면 할 일 화면(`onOpen`)을 연다.
 * 얼굴은 읽기 프로그램에 숨기고 이름과 한 줄은 보이는 글이다. 한 줄이 바뀔 때 따로 알리지 않는다(DECISION15).
 */
export function AssistantPresence({
  look,
  title,
  line,
  lineRef,
  compact = false,
  onOpen = null,
  faceTestId,
  titleTestId,
  className,
  "data-testid": testId,
}: {
  look: FaceLook;
  /** 얼굴 아래 이름이다. null 이면 이름 알약을 그리지 않는다 */
  title: string | null;
  /** 이름 아래 한 줄로 그릴 노드다. 위 막대는 포털 자리(`lineRef`)를 대신 쓴다 */
  line?: ReactNode;
  /** 대화 화면이 `TopBarSlot` 으로 한 줄을 넣을 자리다 */
  lineRef?(node: HTMLElement | null): void;
  /** 대화를 맨 위에서 내려 본 동안이다. 이름을 접고 얼굴만 작게 남긴다 */
  compact?: boolean;
  /** 얼굴과 이름을 누르면 여는 할 일 화면이다. null 이면 누를 수 없다 */
  onOpen?: (() => void) | null;
  faceTestId: string;
  titleTestId: string;
  /** 겹쳐 띄울 자리(`absolute` 와 위치)다. 놓는 막대가 정한다 */
  className?: string;
  "data-testid"?: string;
}) {
  const body = (
    <>
      <AssistantFace
        look={look}
        className={cn(
          "transition-[width,height] duration-base ease-out",
          compact ? "size-8" : "size-11",
        )}
        data-testid={faceTestId}
      />
      {title === null ? null : (
        <span
          data-testid={titleTestId}
          data-compact={compact ? "true" : undefined}
          className={cn(
            PILL,
            "relative -mt-1 block h-[22px] max-w-full min-w-0 truncate px-2.5 text-[13px] leading-[22px] font-medium text-foreground",
            compact && "sr-only",
          )}
        >
          {title}
        </span>
      )}
    </>
  );
  return (
    <div
      data-testid={testId}
      className={cn(
        "pointer-events-none z-20 flex min-w-0 flex-col items-center text-center",
        className,
      )}
    >
      {onOpen ? (
        <button
          type="button"
          data-testid="presence-open"
          aria-label={`${title ?? "비서"}, 할 일 보기`}
          onClick={onOpen}
          className="pointer-events-auto flex max-w-full min-w-0 flex-col items-center rounded-2xl focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
        >
          {body}
        </button>
      ) : (
        <div className="pointer-events-auto flex max-w-full min-w-0 flex-col items-center">
          {body}
        </div>
      )}
      <div
        ref={lineRef}
        className={cn(
          PILL,
          "pointer-events-auto mt-0.5 flex h-5 max-w-full min-w-0 items-center justify-center px-2 text-xs leading-4 empty:hidden",
          "[&>*]:max-w-full",
        )}
      >
        {line}
      </div>
    </div>
  );
}

/**
 * 막대 바로 아래에 까는 그러데이션이다(assistant-presence 스펙 DECISION25). 대화가 묶음 아래로 지나갈 때 막대 쪽부터 바탕색으로
 * 덮다가 대화 첫 줄 자리에서 투명해진다. 높이는 막대 아래에서 대화 첫 줄까지라 놓는 막대가 정한다. 누르기는 통과시킨다.
 */
export function PresenceFade({ className }: { className: string }) {
  return (
    <div
      aria-hidden="true"
      className={cn(
        "pointer-events-none absolute inset-x-0 top-full z-10 bg-linear-to-b from-background from-50% to-transparent",
        className,
      )}
    />
  );
}
