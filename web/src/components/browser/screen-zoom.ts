/**
 * 「내 브라우저」 화면의 두 손가락 확대 계산이다(single-chat-ui spec REQ10, DECISION31). 보이는 그림에만 변환을 건다. 원격 페이지 크기와
 * `mobile` 값은 바꾸지 않는다. Node 테스트가 읽는 런타임 모듈이라 다른 모듈을 import 하지 않는다.
 *
 * <p>변환은 `translate(x, y) scale(scale)` 이고 원점은 영역의 왼쪽 위(`0 0`)다. 좌표는 모두 영역 안의 CSS 픽셀이다.
 */

export type Zoom = { scale: number; x: number; y: number };

/** 두 손가락의 거리와 가운데 점이다. 영역 안 좌표다. */
export type Pinch = { distance: number; midX: number; midY: number };

type Area = { width: number; height: number };

export const MIN_ZOOM = 1;
export const MAX_ZOOM = 4;
export const NO_ZOOM: Zoom = { scale: 1, x: 0, y: 0 };

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

/** 배율을 1~4배로 자르고, 그림이 영역을 덮도록 이동을 자른다. 배율이 1 이면 이동도 0 이다. */
export function clampZoom(zoom: Zoom, area: Area): Zoom {
  const scale = clamp(zoom.scale, MIN_ZOOM, MAX_ZOOM);
  if (scale === MIN_ZOOM) return NO_ZOOM;
  return {
    scale,
    x: clamp(zoom.x, area.width * (1 - scale), 0),
    y: clamp(zoom.y, area.height * (1 - scale), 0),
  };
}

/**
 * 두 손가락을 벌리거나 좁힌 뒤의 확대다. 배율은 시작 배율에 거리의 비를 곱한 것이다. 시작할 때 두 손가락 가운데에 있던 그림의 점이 지금 가운데로
 * 오게 이동을 정한다.
 */
export function pinchZoom(
  start: Zoom,
  from: Pinch,
  to: Pinch,
  area: Area,
): Zoom {
  if (from.distance <= 0) return clampZoom(start, area);
  const scale = clamp(
    (start.scale * to.distance) / from.distance,
    MIN_ZOOM,
    MAX_ZOOM,
  );
  const imageX = (from.midX - start.x) / start.scale;
  const imageY = (from.midY - start.y) / start.scale;
  return clampZoom(
    { scale, x: to.midX - imageX * scale, y: to.midY - imageY * scale },
    area,
  );
}

/** 커진 화면을 한 손가락으로 끈 만큼 옮긴다. 가장자리에서 멈춘다. */
export function panZoom(zoom: Zoom, dx: number, dy: number, area: Area): Zoom {
  return clampZoom({ ...zoom, x: zoom.x + dx, y: zoom.y + dy }, area);
}

/** 그림에 거는 CSS 변환이다. */
export function zoomTransform(zoom: Zoom): string {
  return `translate(${zoom.x}px, ${zoom.y}px) scale(${zoom.scale})`;
}

/** 두 손가락의 거리와 가운데 점을 영역 안 좌표로 낸다. */
export function pinchOf(
  a: { clientX: number; clientY: number },
  b: { clientX: number; clientY: number },
  origin: { left: number; top: number },
): Pinch {
  return {
    distance: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY),
    midX: (a.clientX + b.clientX) / 2 - origin.left,
    midY: (a.clientY + b.clientY) / 2 - origin.top,
  };
}
