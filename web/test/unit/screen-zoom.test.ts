import assert from "node:assert/strict";
import test from "node:test";
import {
  clampZoom,
  NO_ZOOM,
  panZoom,
  pinchOf,
  pinchZoom,
  zoomTransform,
} from "../../src/components/browser/screen-zoom.ts";

const AREA = { width: 300, height: 400 };

test("배율은 1~4배로 자르고, 배율이 1 이면 이동도 0 이며, 커진 그림이 영역을 덮도록 이동을 자른다", () => {
  assert.deepEqual(clampZoom({ scale: 0.5, x: -20, y: -20 }, AREA), NO_ZOOM);
  assert.equal(clampZoom({ scale: 9, x: 0, y: 0 }, AREA).scale, 4);
  // 두 배면 그림은 600x800 이라 이동은 [-300, 0], [-400, 0] 안이다.
  assert.deepEqual(clampZoom({ scale: 2, x: 50, y: -999 }, AREA), {
    scale: 2,
    x: 0,
    y: -400,
  });
});

test("두 손가락 사이를 두 배로 벌리면 배율이 2 이고 시작할 때 가운데 있던 그림의 점이 가운데에 남는다", () => {
  const from = { distance: 100, midX: 150, midY: 200 };
  const zoom = pinchZoom(NO_ZOOM, from, { ...from, distance: 200 }, AREA);
  assert.equal(zoom.scale, 2);
  // 그림의 (150, 200) 이 화면의 (150, 200) 에 그대로 있다.
  assert.equal(150 * zoom.scale + zoom.x, 150);
  assert.equal(200 * zoom.scale + zoom.y, 200);
});

test("벌린 채 가운데를 옮기면 그 점을 따라가고, 거리가 0 이면 시작 그대로다", () => {
  const start = { scale: 2, x: -100, y: -100 };
  const from = { distance: 100, midX: 100, midY: 100 };
  const zoom = pinchZoom(
    start,
    from,
    { distance: 100, midX: 80, midY: 90 },
    AREA,
  );
  // 시작 때 가운데 있던 그림의 점 (100, 100) 이 새 가운데 (80, 90) 로 온다.
  assert.equal(100 * zoom.scale + zoom.x, 80);
  assert.equal(100 * zoom.scale + zoom.y, 90);
  assert.deepEqual(
    pinchZoom(start, { ...from, distance: 0 }, from, AREA),
    start,
  );
});

test("커진 화면을 끌면 그만큼 옮기고 가장자리에서 멈춘다", () => {
  const zoom = { scale: 2, x: -100, y: -100 };
  assert.deepEqual(panZoom(zoom, -50, 30, AREA), { scale: 2, x: -150, y: -70 });
  assert.deepEqual(panZoom(zoom, 500, -999, AREA), { scale: 2, x: 0, y: -400 });
  assert.deepEqual(panZoom(NO_ZOOM, 40, 40, AREA), NO_ZOOM);
});

test("두 손가락의 거리와 가운데 점은 영역 안 좌표이고 변환 글은 이동 뒤 배율이다", () => {
  assert.deepEqual(
    pinchOf(
      { clientX: 10, clientY: 20 },
      { clientX: 40, clientY: 60 },
      { left: 5, top: 10 },
    ),
    { distance: 50, midX: 20, midY: 30 },
  );
  assert.equal(
    zoomTransform({ scale: 2, x: -10, y: 5 }),
    "translate(-10px, 5px) scale(2)",
  );
});
