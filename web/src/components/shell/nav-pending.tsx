"use client";

import { useLinkStatus } from "next/link";
import { useEffect, useState } from "react";
import { LoaderCircle } from "lucide-react";
import { cn } from "cn";

/** `NavStatus` 의 `role="status"` 영역에 옮기는 중임을 알리는 사건 이름이다. */
export const NAV_PENDING_EVENT = "nav-pending";

/**
 * `<Link>` 의 자식으로 두면 그 링크의 이동이 끝나지 않은 동안 옮기는 중임을 `window` 로 알린다.
 *
 * <p>링크 안에는 아무것도 그리지 않는다. 링크 옆에 표시를 끼우면 단추 폭이 바뀌어 탭 바가 움직인다.
 * 대기 표시는 본문 자리의 `NavPendingBody` 가, 낭독기 안내는 화면 틀의 `NavStatus` 하나가 맡는다.
 * 링크마다 `role="status"` 를 두면 낭독기가 같은 말을 여러 번 읽기 때문이다.
 */
export function NavPending() {
  const { pending } = useLinkStatus();

  useEffect(() => {
    if (!pending) return;
    window.dispatchEvent(
      new CustomEvent<boolean>(NAV_PENDING_EVENT, { detail: true }),
    );
    // 이동이 끝나 pending 이 거짓이 될 때와 컴포넌트가 사라질 때 모두 여기서 한 번만 끝났다고 알린다.
    // 켤 때 한 번, 끌 때 한 번씩만 보내야 `NavStatus` 가 세는 수가 어긋나지 않는다.
    return () => {
      window.dispatchEvent(
        new CustomEvent<boolean>(NAV_PENDING_EVENT, { detail: false }),
      );
    };
  }, [pending]);

  return null;
}

/**
 * 이동하는 중인 링크의 수다. 켜짐과 꺼짐은 짝을 이뤄 오지만, 켜짐을 받기 전에 올라온 링크가 꺼짐만 보내는 경우에도
 * 음수로 남지 않게 0 에서 멈춘다.
 */
function useNavPendingCount(): number {
  const [pendingCount, setPendingCount] = useState(0);
  useEffect(() => {
    const update = (event: Event) => {
      const pending = (event as CustomEvent<boolean>).detail;
      setPendingCount((count) => Math.max(0, count + (pending ? 1 : -1)));
    };
    window.addEventListener(NAV_PENDING_EVENT, update);
    return () => window.removeEventListener(NAV_PENDING_EVENT, update);
  }, []);
  return pendingCount;
}

/**
 * 본문(`main`)을 감싸, 이동하는 중인 링크가 있으면 본문 자리 위에 대기 표시를 덮는다.
 *
 * <p>덮개는 본문과 형제로 붙었다 떨어지므로 본문과 입력창을 다시 만들지 않고 배치도 밀지 않는다.
 * 빠르게 끝나는 이동에서 깜빡이지 않게 CSS 의 지연(`animate-nav-pending-in`) 뒤에야 보인다.
 * 낭독기 안내는 `NavStatus` 가 하므로 덮개는 `aria-hidden` 이다.
 */
export function NavPendingBody({
  children,
  className,
  overlayClassName,
}: {
  children: React.ReactNode;
  /** 감싼 칸에 더할 클래스다 */
  className?: string;
  /** 덮개에 더할 클래스다. 감싼 칸 안에 본문 말고 다른 것이 함께 있으면 그 자리를 비켜 준다 */
  overlayClassName?: string;
}) {
  const pending = useNavPendingCount() > 0;
  return (
    <div
      className={cn("relative flex min-h-0 min-w-0 flex-1 flex-col", className)}
    >
      {children}
      {pending ? (
        <div
          aria-hidden="true"
          data-testid="nav-pending-body"
          className={cn(
            "pointer-events-none absolute inset-0 z-10 flex animate-nav-pending-in items-center justify-center bg-background/60",
            overlayClassName,
          )}
        >
          <LoaderCircle className="size-6 animate-spin text-muted-foreground motion-reduce:animate-none" />
        </div>
      ) : null}
    </div>
  );
}

/** 이동하는 중인 링크가 있으면 「이동하는 중」 을 알리는 화면 틀의 안내 영역이다. */
export function NavStatus() {
  const pendingCount = useNavPendingCount();
  return (
    <span
      role="status"
      aria-live="polite"
      data-testid="nav-status"
      className="sr-only"
    >
      {pendingCount > 0 ? "이동하는 중" : ""}
    </span>
  );
}
