/** 인형 모습 팩이 함께 쓰는 윤곽선이다. 모두 200×200 자리의 좌표로 SVG 경로를 만든다. */

type Point = [x: number, y: number];

function at([x, y]: Point): string {
  return `${Math.round(x * 10) / 10} ${Math.round(y * 10) / 10}`;
}

export function ellipse(cx: number, cy: number, rx: number, ry = rx): string {
  return `M${at([cx - rx, cy])}a${rx} ${ry} 0 1 0 ${rx * 2} 0a${rx} ${ry} 0 1 0 ${-rx * 2} 0Z`;
}

/** 모서리를 부드럽게 굴린 네모다. */
export function softRect(
  x: number,
  y: number,
  width: number,
  height: number,
  radius: number,
): string {
  const right = x + width;
  const bottom = y + height;
  return `M${at([x + radius, y])}H${right - radius}Q${at([right, y])} ${at([right, y + radius])}V${bottom - radius}Q${at([right, bottom])} ${at([right - radius, bottom])}H${x + radius}Q${at([x, bottom])} ${at([x, bottom - radius])}V${y + radius}Q${at([x, y])} ${at([x + radius, y])}Z`;
}

/**
 * 원과 네모 사이의 볼록한 덩어리다. `power` 가 2 면 타원이고 클수록 네모에 가깝다. `taper` 만큼 아래가 넓다.
 * 초타원을 사분면마다 곡선 하나로 옮긴다. 곡선의 가운데가 초타원과 만나게 손잡이 길이를 정한다.
 */
export function squircle(
  [cx, cy]: Point,
  [rx, ry]: Point,
  power: number,
  taper = 0,
): string {
  const handle = (8 * 2 ** (-1 / power) - 4) / 3;
  const point = (x: number, y: number): string =>
    at([cx + x * rx * (1 + taper * y), cy + y * ry]);
  const quarters = [
    [1, 0],
    [0, 1],
    [-1, 0],
    [0, -1],
  ].map(([x, y], index, corners) => {
    const [nextX, nextY] = corners[(index + 1) % corners.length];
    return `C${point(x + nextX * handle, y + nextY * handle)} ${point(nextX + x * handle, nextY + y * handle)} ${point(nextX, nextY)}`;
  });
  return `M${point(1, 0)}${quarters.join("")}Z`;
}

/** 봉우리 `lobes` 개가 둘러선 뭉게구름이다. 봉우리는 타원보다 `puff` 만큼 볼록하고 하나가 맨 위 가운데에 온다. */
export function cloud(
  [cx, cy]: Point,
  [rx, ry]: Point,
  lobes: number,
  puff: number,
): string {
  const step = (2 * Math.PI) / lobes;
  const lean = step * 0.08;
  const reach =
    (1 + puff - 0.25 * Math.cos(step / 2)) / (0.75 * Math.cos(step / 2 - lean));
  const point = (angle: number, far: number): string =>
    at([cx + Math.cos(angle) * rx * far, cy + Math.sin(angle) * ry * far]);
  const first = -Math.PI / 2 - step / 2;
  const puffs = Array.from({ length: lobes }, (_, index) => {
    const from = first + index * step;
    const to = from + step;
    return `C${point(from + lean, reach)} ${point(to - lean, reach)} ${point(to, 1)}`;
  });
  return `M${point(first, 1)}${puffs.join("")}Z`;
}
