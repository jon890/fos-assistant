import type { ReactNode } from "react";
import { cn } from "cn";
import { AssistantFace } from "./assistant-face";
import { NotificationBell } from "@/components/notification/notification-bell";
import type { FaceLook } from "@/lib/avatar-look";

/**
 * 떠 있는 묶음 아래에서 대화 첫 줄이 시작하는 여백이다(assistant-presence 스펙 DECISION26). 대화 화면에 달면 메시지 스크롤 상자가
 * 위 안쪽 여백(12px)에 더한다. 위 막대가 없어 스크롤 상자는 화면 맨 위에서 시작한다. 묶음은 얼굴 위 끝 4px, 60px 얼굴,
 * 8px 겹친 26px 이름, 그 아래 24px 한 줄이라 바닥이 106px 이고, 넓은 화면은 4px 더 내려 110px 이다. 첫 줄은 119px 에 온다.
 * 오른쪽에 원격 화면을 붙인 동안은 묶음이 메뉴 아래로 내려가 그만큼 더한다(`--presence-drop`, `globals.css`).
 * 브라우저의 글자 크기를 키우면 묶음도 커지므로 rem 으로 적는다(px 값은 글자 크기 16px 일 때다).
 * 한 줄이 있을 때를 기준으로 고정해 한 줄이 생기고 사라져도 첫 줄이 튀지 않는다. 휴대폰과 넓은 화면이 같다.
 */
export const PRESENCE_INSET =
  "[--presence-inset:calc(6.6875rem+var(--presence-drop,0px))]";

/**
 * 위쪽에 떠 있는 비서 묶음이다(docs/features/chat/assistant-presence/spec.md 의 REQ1, REQ3, DECISION26).
 * 60px 얼굴 아래에 이름과 한 줄을 유리 하나로 묶어 얼굴과 8px 겹치고, 얼굴 뒤에만 바탕색 원을 옅게 깐다. 휴대폰은 얼굴과 글을
 * 가운데로 맞추고, 넓은 화면은 왼쪽 끝에 맞춰(`align="start"`) 한 줄이 생기고 사라져도 얼굴이 움직이지 않는다.
 *
 * <p>묶음은 레이아웃 흐름 밖에서 대화 위에 떠 대화 영역을 밀어내지 않는다. 묶음 자리 가운데 얼굴, 이름, 한 줄이 아닌 빈 곳은
 * 누르기를 아래 대화로 통과시킨다. 한 줄은 그릴 것이 있을 때만 유리가 그만큼 길어진다. 스크롤해도 접지 않고 늘 펼친다.
 * 얼굴과 이름을 누르면 할 일 화면(`onOpen`)을, 이름 옆 종 단추를 누르면 알림 화면을 연다. 얼굴은 읽기 프로그램에 숨기고 이름과
 * 한 줄은 보이는 글이다.
 * 한 줄이 바뀔 때 따로 알리지 않는다(DECISION15).
 */
export function AssistantPresence({
  look,
  name,
  title,
  line,
  lineRef,
  onOpen = null,
  align = "center",
  faceTestId,
  titleTestId,
  className,
  "data-testid": testId,
}: {
  look: FaceLook;
  /** 비서에게 지은 이름이다. 얼굴이 이 이름의 모습을 그린다. 짓기 전이면 null 이다 */
  name: string | null;
  /** 얼굴 아래 이름이다. null 이면 이름을 그리지 않는다 */
  title: string | null;
  /** 이름 아래 한 줄로 그릴 노드다. 위 막대는 포털 자리(`lineRef`)를 대신 쓴다 */
  line?: ReactNode;
  /** 대화 화면이 `TopBarSlot` 으로 한 줄을 넣을 자리다 */
  lineRef?(node: HTMLElement | null): void;
  /** 얼굴과 이름을 누르면 여는 할 일 화면이다. null 이면 누를 수 없다 */
  onOpen?: (() => void) | null;
  align?: "center" | "start";
  faceTestId: string;
  titleTestId: string;
  /** 띄울 자리(`absolute` 와 위치)다. 놓는 쪽이 정한다 */
  className?: string;
  "data-testid"?: string;
}) {
  const items = align === "start" ? "items-start" : "items-center";
  const pressClass = cn(
    "pointer-events-auto flex min-w-0 flex-col rounded-2xl",
    items,
  );
  const body = (
    <>
      <AssistantFace
        look={look}
        name={name}
        className="size-15"
        data-testid={faceTestId}
      />
      {title === null ? null : (
        <span
          data-testid={titleTestId}
          className="relative -mt-2 block h-[1.625rem] max-w-full min-w-0 truncate px-3 text-sm leading-[1.625rem] font-semibold text-foreground"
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
        "pointer-events-none z-20 flex min-w-0 flex-col",
        items,
        className,
      )}
    >
      {/* 얼굴 뒤에만 까는 바탕색 원이다. 얼굴과 이름이 뒤의 글에 묻히지 않는다 */}
      <span
        aria-hidden="true"
        className={cn(
          "presence-halo absolute -top-[18px] -z-10 size-28",
          align === "start" ? "-left-[26px]" : "left-1/2 -translate-x-1/2",
        )}
      />
      <div
        className={cn(
          "group/presence relative flex max-w-full min-w-0 flex-col",
          items,
        )}
      >
        {/* 이름과 한 줄 뒤의 유리 하나다. 얼굴보다 뒤에 그려져 얼굴 아래쪽을 덮고, 글은 그 위에 온다. 이름도 한 줄도 없으면 숨긴다. */}
        <span
          aria-hidden="true"
          data-testid="presence-surface"
          className={cn(
            "glass absolute inset-x-0 bottom-0 rounded-full",
            title === null
              ? "top-15 group-has-[[data-presence-line]:empty]/presence:hidden"
              : "top-13",
          )}
        />
        <div className="flex max-w-full min-w-0 items-end">
          {onOpen ? (
            <button
              type="button"
              data-testid="presence-open"
              aria-label={`${title ?? "비서"}, 할 일 보기`}
              onClick={onOpen}
              className={cn(
                pressClass,
                "focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
              )}
            >
              {body}
            </button>
          ) : (
            <div className={pressClass}>{body}</div>
          )}
          {/* 종 단추는 폭을 차지하지 않고 이름 오른쪽에 떠 얼굴과 이름의 가운데가 밀리지 않는다 */}
          <div className="relative w-0">
            <NotificationBell className="pointer-events-auto absolute bottom-0 left-0" />
          </div>
        </div>
        <div
          ref={lineRef}
          data-presence-line=""
          className="pointer-events-auto relative flex h-6 max-w-full min-w-0 items-center px-3 pb-1 text-xs leading-4 empty:hidden [&>*]:max-w-full"
        >
          {line}
        </div>
      </div>
    </div>
  );
}

/**
 * 위쪽 약 84px 만 덮는 바탕색 그러데이션이다(assistant-presence 스펙 DECISION26, `globals.css` 의 `.presence-veil`).
 * 대화는 화면 맨 위까지 올라가고, 이 자리에서만 옅어진다.
 * 누르기는 통과시킨다.
 */
export function PresenceVeil() {
  return (
    <div
      aria-hidden="true"
      className="presence-veil pointer-events-none absolute inset-x-0 top-0 h-[84px]"
    />
  );
}
