"use client";

import { useEffect, useRef, type PointerEvent, type RefObject } from "react";
import {
  containedBox,
  dragWheel,
  isTap,
  mouse,
  wheel,
  wheelDelta,
  type ScreenInput,
} from "@/components/browser/screen-input";
import { capture, useScreenZoom } from "./use-screen-zoom";

type Point = { clientX: number; clientY: number };
type Press = {
  id: number;
  touch: boolean;
  start: Point;
  last: Point;
  dragging: boolean;
};

/** 누른 채 움직임과 휠, 끌기를 보내는 최소 간격이다. 초당 20번까지다. */
const MOVE_MS = 50;

function point(event: Point): Point {
  return { clientX: event.clientX, clientY: event.clientY };
}

/** 디코딩된 그림의 비율로 여백을 뺀다. 크기 변경 전 프레임에도 같은 계산을 쓴다. */
function imageBox(img: HTMLImageElement) {
  return containedBox(
    img.getBoundingClientRect(),
    img.naturalWidth,
    img.naturalHeight,
  );
}

function inside(event: Point, box: ReturnType<typeof imageBox>) {
  return (
    event.clientX >= box.left &&
    event.clientX <= box.left + box.width &&
    event.clientY >= box.top &&
    event.clientY <= box.top + box.height
  );
}

/**
 * 그림 위의 포인터와 휠을 입력으로 바꾼다. 마우스는 누름, 뗌, 누른 채 움직임이고 터치는 누르기와 세로 끌기(휠)다.
 *
 * <p>두 손가락이 닿으면 보이는 그림만 키우고 줄인다(single-chat-ui spec REQ10, DECISION31). 그 사이 원격에는 아무것도 보내지 않고, 손가락을 모두
 * 뗄 때까지 남은 손가락도 따르지 않는다. 커진 동안 한 손가락 끌기는 보이는 부분을 옮기고 휠을 보내지 않는다. 누르기는 지금처럼 누른 자리를 누른다.
 * 그림에 건 변환은 `getBoundingClientRect` 에 그대로 들어가므로 비율 좌표가 변환을 푼 원격 좌표가 된다.
 *
 * <p>`viewOnlyPress` 가 있으면 에이전트가 쥔 보기 전용 화면이다. 원격에 아무것도 보내지 않고, 처음 닿을 때 그것을 부른 뒤 확대와 이동만 한다.
 */
export function useScreenPointer({
  areaRef,
  imgRef,
  keysRef,
  send,
  frameHeight,
  viewOnlyPress,
}: {
  areaRef: RefObject<HTMLDivElement | null>;
  imgRef: RefObject<HTMLImageElement | null>;
  keysRef: RefObject<HTMLInputElement | null>;
  send: (input: ScreenInput) => void;
  frameHeight: number;
  viewOnlyPress?: () => void;
}) {
  const press = useRef<Press | null>(null);
  const lastMove = useRef(0);
  const zoom = useScreenZoom(areaRef);

  // 휠은 화면의 스크롤을 막아야 하므로 passive 가 아닌 리스너로 받는다.
  useEffect(() => {
    const area = areaRef.current;
    if (!area) return;
    let pending = 0;
    let timer = 0;
    const onWheel = (event: WheelEvent) => {
      const img = imgRef.current;
      if (!img) return;
      event.preventDefault();
      const box = imageBox(img);
      if (!inside(event, box)) return;
      pending += wheelDelta(event.deltaY, event.deltaMode, box.height);
      if (timer) return;
      const at = point(event);
      timer = window.setTimeout(() => {
        timer = 0;
        send(wheel(at, imageBox(img), pending));
        pending = 0;
      }, MOVE_MS);
    };
    area.addEventListener("wheel", onWheel, { passive: false });
    return () => {
      window.clearTimeout(timer);
      area.removeEventListener("wheel", onWheel);
    };
  }, [areaRef, imgRef, send]);

  const box = () => imageBox(imgRef.current!);
  const scroll = (current: Press, to: Point) =>
    send(
      dragWheel(
        current.start,
        current.last.clientY,
        to.clientY,
        box(),
        frameHeight,
      ),
    );
  const pressOf = (event: PointerEvent) =>
    press.current?.id === event.pointerId ? press.current : null;
  const viewOnly = viewOnlyPress !== undefined;

  function onPointerDown(event: PointerEvent<HTMLImageElement>) {
    const touch = event.pointerType !== "mouse";
    if (touch && zoom.down(event)) {
      press.current = null;
      return;
    }
    if (press.current || !inside(event, box())) return;
    if (!touch && event.button !== 0) return;
    event.preventDefault();
    if (viewOnlyPress) {
      viewOnlyPress();
      // 보기 전용의 마우스는 묻기만 한다. 터치는 커진 화면을 옮길 수 있게 따른다.
      if (!touch) return;
    }
    if (!touch) keysRef.current?.focus({ preventScroll: true });
    capture(event);
    const start = point(event);
    press.current = {
      id: event.pointerId,
      touch,
      start,
      last: start,
      dragging: false,
    };
    if (!touch) send(mouse("down", start, box()));
  }

  function onPointerMove(event: PointerEvent<HTMLImageElement>) {
    if (event.pointerType !== "mouse" && zoom.move(event)) return;
    const current = pressOf(event);
    if (!current) return;
    if (current.touch && !current.dragging && isTap(current.start, event))
      return;
    const to = point(event);
    if (current.touch && zoom.zoomed()) {
      // 커진 화면을 옮긴다. 원격에 보내지 않으므로 간격을 두지 않는다.
      current.dragging = true;
      zoom.pan(
        to.clientX - current.last.clientX,
        to.clientY - current.last.clientY,
      );
      current.last = to;
      return;
    }
    if (viewOnly) return;
    const now = performance.now();
    if (now - lastMove.current < MOVE_MS) return;
    lastMove.current = now;
    if (current.touch) {
      current.dragging = true;
      scroll(current, to);
    } else send(mouse("move", to, box()));
    current.last = to;
  }

  function onPointerUp(event: PointerEvent<HTMLImageElement>) {
    if (event.pointerType !== "mouse" && zoom.up(event)) {
      press.current = null;
      return;
    }
    const current = pressOf(event);
    if (!current) return;
    press.current = null;
    if (viewOnly) return;
    const to = point(event);
    if (!current.touch) return send(mouse("up", to, box()));
    if (!current.dragging && isTap(current.start, to)) {
      send(mouse("down", current.start, box()));
      return send(mouse("up", current.start, box()));
    }
    if (zoom.zoomed()) return;
    if (to.clientY !== current.last.clientY) scroll(current, to);
  }

  // 마우스가 취소되면 원격 화면이 누른 채로 남지 않게 마지막 자리에서 뗀다.
  function onPointerCancel(event: PointerEvent<HTMLImageElement>) {
    if (event.pointerType !== "mouse") zoom.up(event);
    const current = pressOf(event);
    if (!current) return;
    press.current = null;
    if (!current.touch && !viewOnly) send(mouse("up", current.last, box()));
  }

  return {
    handlers: { onPointerDown, onPointerMove, onPointerUp, onPointerCancel },
    zoom: zoom.zoom,
  };
}
