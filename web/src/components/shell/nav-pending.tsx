"use client";

import { useLinkStatus } from "next/link";
import { useEffect, useState } from "react";
import { LoaderCircle } from "lucide-react";

/** `NavStatus` 의 `role="status"` 영역에 옮기는 중임을 알리는 사건 이름이다. */
export const NAV_PENDING_EVENT = "nav-pending";

/**
 * `<Link>` 의 자식으로 두면 그 링크의 이동이 끝나지 않은 동안 작은 회전 표시를 보인다.
 *
 * <p>낭독기 안내는 이 컴포넌트가 직접 그리지 않는다. 링크마다 붙는 `NavPending` 이
 * 저마다 `role="status"` 를 두면 낭독기가 같은 말을 여러 번 읽는다. 대신 `window` 로 옮기는 중
 * 여부를 알리고, 화면 틀의 `NavStatus` 하나가 받아 하나뿐인 안내 영역을 채운다.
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

  if (!pending) return null;
  return (
    <LoaderCircle
      aria-hidden="true"
      data-testid="nav-pending"
      className="ml-2 inline-block size-3 animate-spin motion-reduce:animate-none"
    />
  );
}

/**
 * 이동하는 중인 링크가 있으면 「이동하는 중」 을 알리는 화면 틀의 안내 영역이다.
 *
 * <p>켜짐과 꺼짐은 짝을 이뤄 오지만, 켜짐을 받기 전에 올라온 링크가 꺼짐만 보내는 경우에도 음수로 남지 않게 0 에서 멈춘다.
 */
export function NavStatus() {
  const [pendingCount, setPendingCount] = useState(0);
  useEffect(() => {
    const update = (event: Event) => {
      const pending = (event as CustomEvent<boolean>).detail;
      setPendingCount((count) => Math.max(0, count + (pending ? 1 : -1)));
    };
    window.addEventListener(NAV_PENDING_EVENT, update);
    return () => window.removeEventListener(NAV_PENDING_EVENT, update);
  }, []);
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
