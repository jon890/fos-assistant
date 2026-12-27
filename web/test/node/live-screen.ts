import * as React from "react";
import type { ReactElement, ReactNode } from "react";
import { loadScreenModule } from "./avatar-sheet.ts";

/**
 * 화면 부품 하나를 브라우저 없이 살려 둔다. 상태를 바꾸면 다시 그리므로, 여러 hook 이 이어진 화면의 판단을 화면이 쓰는 그대로 부른다.
 * `useEffect` 는 돌리지 않는다. 자식 부품도 그리지 않고, 자식에게 넘긴 값만 읽는다. 실제로 그려진 모습과 폴링은 브라우저 테스트가 본다.
 */

type Cell = { value: unknown; deps?: readonly unknown[] };
type Mounted = { cells: Cell[]; cursor: number; queued: boolean; draw(): void };

/** 지금 그리는 화면이다. hook 은 그리는 동안에만 불린다. */
let drawing: Mounted | null = null;

function cell(create: () => unknown): { mounted: Mounted; own: Cell } {
  if (drawing === null) throw new Error("그리는 동안에만 hook 을 부른다");
  const mounted = drawing;
  const own = (mounted.cells[mounted.cursor++] ??= { value: create() });
  return { mounted, own };
}

const LIVE_REACT = {
  ...React,
  useState: (initial: unknown) => {
    const { mounted, own } = cell(() =>
      typeof initial === "function" ? initial() : initial,
    );
    const set = (next: unknown) => {
      own.value = typeof next === "function" ? next(own.value) : next;
      if (mounted.queued) return;
      mounted.queued = true;
      queueMicrotask(() => {
        mounted.queued = false;
        mounted.draw();
      });
    };
    return [own.value, set];
  },
  useRef: (initial: unknown) => cell(() => ({ current: initial })).own.value,
  useId: () => "live-id",
  useMemo: (create: () => unknown) => create(),
  useCallback: (callback: unknown) => callback,
  useEffect: () => {},
  useLayoutEffect: (effect: () => unknown, deps?: readonly unknown[]) => {
    const { own } = cell(() => undefined);
    const same =
      deps !== undefined &&
      own.deps?.length === deps.length &&
      deps.every((value, index) => Object.is(value, own.deps?.[index]));
    if (same) return;
    own.deps = deps;
    effect();
  },
};

/** 화면 파일 하나를 이 파일의 hook 으로 읽는다. `stubs` 는 이름으로 바꿔 넣을 모듈이다. */
export function loadLiveScreen<T>(
  file: string,
  stubs: Record<string, unknown> = {},
): T {
  return loadScreenModule<T>(file, { react: LIVE_REACT, ...stubs });
}

/** 부품을 한 번 그리고, 마지막으로 그린 것을 돌려주는 함수를 준다. 상태가 바뀌면 다음 차례에 다시 그린다. */
export function mountScreen<P>(
  Screen: (props: P) => ReactNode,
  props: P,
): () => ReactNode {
  let drawn: ReactNode = null;
  const mounted: Mounted = {
    cells: [],
    cursor: 0,
    queued: false,
    draw() {
      mounted.cursor = 0;
      drawing = mounted;
      try {
        drawn = Screen(props);
      } finally {
        drawing = null;
      }
    },
  };
  mounted.draw();
  return () => drawn;
}

/** 그린 것에서 조건에 맞는 요소를 위에서부터 모은다. `expand` 에 든 부품은 불러 그 안까지 본다. */
export function elementsOf(
  tree: ReactNode,
  matches: (element: ReactElement<Record<string, unknown>>) => boolean,
  expand: readonly unknown[] = [],
): ReactElement<Record<string, unknown>>[] {
  if (Array.isArray(tree))
    return tree.flatMap((child) => elementsOf(child, matches, expand));
  if (!React.isValidElement<Record<string, unknown>>(tree)) return [];
  const inside = expand.includes(tree.type)
    ? (tree.type as (props: unknown) => ReactNode)(tree.props)
    : (tree.props.children as ReactNode);
  return [
    ...(matches(tree) ? [tree] : []),
    ...elementsOf(inside, matches, expand),
  ];
}

/** 밀린 응답과 다시 그리기를 모두 돌린다. */
export async function settle(): Promise<void> {
  for (let turn = 0; turn < 20; turn += 1)
    await new Promise((done) => setImmediate(done));
}
