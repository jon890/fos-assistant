"use client";

import {
  useEffect,
  useRef,
  useState,
  type PointerEvent,
  type RefObject,
} from "react";
import {
  clampZoom,
  NO_ZOOM,
  panZoom,
  pinchOf,
  pinchZoom,
  type Pinch,
  type Zoom,
} from "./screen-zoom";

type Point = { clientX: number; clientY: number };

/**
 * 「내 브라우저」 화면의 두 손가락 확대 상태다(single-chat-ui spec REQ10, DECISION31). 계산은 `screen-zoom.ts` 가 갖는다.
 *
 * <p>터치 포인터를 번호별로 모은다. 둘째 손가락이 닿으면(그림 밖 여백이어도) 확대를 시작하고, 손가락을 모두 뗄 때까지 남은 손가락도 확대 중으로
 * 본다. 영역 크기가 바뀌면 커진 그림이 영역을 덮도록 이동을 다시 자른다.
 */
export function useScreenZoom(areaRef: RefObject<HTMLDivElement | null>) {
  /** 닿아 있는 터치 포인터의 마지막 자리다. */
  const touches = useRef(new Map<number, Point>());
  /** 두 손가락 확대의 시작이다. 두 손가락이 닿아 있는 동안만 있다. */
  const pinch = useRef<{ start: Zoom; from: Pinch } | null>(null);
  /** 두 손가락이 닿은 뒤 손가락을 모두 떼기 전이다. */
  const pinched = useRef(false);
  const [zoom, setZoom] = useState<Zoom>(NO_ZOOM);
  const zoomRef = useRef(zoom);
  const apply = (next: Zoom) => {
    zoomRef.current = next;
    setZoom(next);
  };

  useEffect(() => {
    const area = areaRef.current;
    if (!area || typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(() => {
      const next = clampZoom(zoomRef.current, areaSize(area));
      zoomRef.current = next;
      setZoom(next);
    });
    observer.observe(area);
    return () => observer.disconnect();
  }, [areaRef]);

  const pinchNow = () => {
    const [a, b] = [...touches.current.values()];
    return pinchOf(a!, b!, areaOrigin(areaRef.current));
  };

  return {
    zoom,
    /** 커져 있는가. 커진 동안 한 손가락 끌기는 이동이다 */
    zoomed: () => zoomRef.current.scale > 1,
    /** 터치가 닿았다. 확대를 시작했거나 확대 중이라 이 누름을 따르지 않으면 참이다 */
    down(event: PointerEvent<HTMLElement>): boolean {
      // 새 손짓의 첫 손가락이다. 앞 손짓의 뗌이 오지 않았어도(그림이 바뀌어 사건을 놓침) 남은 손가락을 비운다.
      if (event.isPrimary) {
        touches.current.clear();
        pinch.current = null;
        pinched.current = false;
      }
      touches.current.set(event.pointerId, point(event));
      if (touches.current.size === 2) {
        event.preventDefault();
        capture(event);
        pinched.current = true;
        pinch.current = { start: zoomRef.current, from: pinchNow() };
        return true;
      }
      return touches.current.size > 2 || pinched.current;
    },
    /** 터치가 움직였다. 확대 중이면 배율을 바꾸고 참이다 */
    move(event: PointerEvent<HTMLElement>): boolean {
      if (touches.current.has(event.pointerId))
        touches.current.set(event.pointerId, point(event));
      if (pinch.current && touches.current.size >= 2) {
        const { start, from } = pinch.current;
        apply(pinchZoom(start, from, pinchNow(), areaSize(areaRef.current)));
        return true;
      }
      return pinched.current;
    },
    /** 터치를 뗐거나 취소됐다. 확대 중이었으면 참이다 */
    up(event: PointerEvent<HTMLElement>): boolean {
      touches.current.delete(event.pointerId);
      if (touches.current.size < 2) pinch.current = null;
      const was = pinched.current;
      if (touches.current.size === 0) pinched.current = false;
      return was;
    },
    /** 커진 화면을 끈 만큼 옮긴다 */
    pan(dx: number, dy: number) {
      apply(panZoom(zoomRef.current, dx, dy, areaSize(areaRef.current)));
    },
  };
}

function point(event: Point): Point {
  return { clientX: event.clientX, clientY: event.clientY };
}

export function capture(event: PointerEvent<HTMLElement>) {
  try {
    event.currentTarget.setPointerCapture(event.pointerId);
  } catch {
    // 이미 끝난 포인터면 잡지 못한다. 잡지 않아도 그림 안의 움직임은 받는다.
  }
}

/** 영역 안쪽(테두리 안)의 왼쪽 위다. 확대 좌표의 원점이다. */
function areaOrigin(area: HTMLDivElement | null) {
  if (!area) return { left: 0, top: 0 };
  const rect = area.getBoundingClientRect();
  return { left: rect.left + area.clientLeft, top: rect.top + area.clientTop };
}

function areaSize(area: HTMLDivElement | null) {
  return { width: area?.clientWidth ?? 0, height: area?.clientHeight ?? 0 };
}
