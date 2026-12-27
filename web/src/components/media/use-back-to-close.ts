"use client";

import { useCallback, useEffect, useRef } from "react";

/** 이 화면이 넣은 이력 칸에 적는 표시다. 같은 칸을 두 번 넣지 않게 한다. */
const LAYER_KEY = "__backToClose";

/**
 * 지금 이력 칸을 함께 쓰는 열린 층의 수다. 칸이 이미 있으면 새 층은 칸을 더 넣지 않고 같은 칸을 쓴다. 그래서 내려가는 층은 다른 층이
 * 아직 쓰는 칸을 빼지 않는다. 빼면 그 뒤로 가기를 남은 층이 받아 접힌다.
 */
let holders = 0;

/** 지금 이력 칸이 이 훅이 넣은 칸인가. */
function markedNow(): boolean {
  const state: unknown = window.history.state;
  return (
    typeof state === "object" &&
    state !== null &&
    LAYER_KEY in (state as Record<string, unknown>)
  );
}

/**
 * 열린 동안 이력에 한 칸을 넣어 휴대폰의 뒤로 가기가 이 층(큰 사진 보기, 고르기, 넘겨받은 화면)만 닫게 한다(스펙 workspace DECISION44).
 *
 * <p>뒤로 가기면 브라우저가 이미 칸을 뺐으므로 `onBack` 만 부른다. 닫기 단추와 Esc 는 돌려준 `close` 를 불러 `history.back()` 으로
 * 칸을 빼고, 그 뒤의 `popstate` 에서 `onBack` 이 불린다. 다른 화면으로 가는 단추는 `leaveLayer` 로 넣은 칸을 덮는다.
 *
 * <p>`release: "unmount"` 면 부모가 층을 바로 내리는 길(단추가 상태를 바꾸거나 서버가 넘기기를 닫음)도 받는다. 열림이 꺼지거나 부품이
 * 내려갈 때 자기가 넣은 칸이 아직 지금 칸이면 `history.back()` 으로 뺀다. 개발 서버의 가짜 해제와 재마운트에서 칸을 빼지 않게 정리는 한
 * 박자 미루고, 그사이 다시 열렸으면 빼지 않는다(`docs/features/browser/handoff-screen/design.md` 의 「Esc 와 뒤로 가기」).
 */
export function useBackToClose(
  open: boolean,
  onBack: () => void,
  options: { release?: "unmount" } = {},
) {
  const latest = useRef(onBack);
  const pushed = useRef(false);
  /** 해제 정리를 미루는 동안 다시 마운트됐는지 본다 */
  const alive = useRef(false);
  const releaseOnUnmount = options.release === "unmount";
  useEffect(() => {
    latest.current = onBack;
  });
  useEffect(() => {
    if (!open) return;
    if (!markedNow()) {
      const state: unknown = window.history.state;
      // Next.js 가 이력 칸에 둔 내부 값을 그대로 옮겨 앞 칸으로 돌아갈 때 라우터가 화면을 다시 읽지 않게 한다.
      window.history.pushState(
        { ...(state as Record<string, unknown> | null), [LAYER_KEY]: true },
        "",
      );
    }
    pushed.current = true;
    holders += 1;
    function handlePop() {
      if (!pushed.current) return;
      pushed.current = false;
      latest.current();
    }
    window.addEventListener("popstate", handlePop);
    return () => {
      holders -= 1;
      window.removeEventListener("popstate", handlePop);
    };
  }, [open]);
  // 칸을 넣는 effect 와 따로 둔다. 넣는 effect 의 정리는 재마운트에서도 돌기 때문이다.
  useEffect(() => {
    if (!releaseOnUnmount || !open) return;
    alive.current = true;
    return () => {
      alive.current = false;
      window.setTimeout(() => {
        // 가짜 해제 뒤 다시 마운트됐거나 칸이 이미 빠졌으면 그대로 둔다
        if (alive.current || !pushed.current || !markedNow() || holders > 0)
          return;
        pushed.current = false;
        window.history.back();
      }, 0);
    };
  }, [releaseOnUnmount, open]);
  /** 넣은 칸을 빼며 닫는다. 칸이 없으면 바로 닫는다. */
  return useCallback(() => {
    if (pushed.current) window.history.back();
    else latest.current();
  }, []);
}

/**
 * 층을 연 채 다른 화면으로 간다. 지금 칸이 층이 넣은 칸이면 표시를 지우고 그 칸을 새 화면으로 덮는다. 표시를 지우지 않으면 층이 내려갈 때
 * 정리가 `history.back()` 으로 새 화면을 도로 빼고, 칸을 덮지 않으면 뒤로 가기 한 번이 빈 칸에 머문다.
 */
export function leaveLayer(
  router: { push(href: string): void; replace(href: string): void },
  href: string,
): void {
  if (!markedNow()) return router.push(href);
  const rest = { ...(window.history.state as Record<string, unknown>) };
  delete rest[LAYER_KEY];
  window.history.replaceState(rest, "");
  router.replace(href);
}

/** `moveUnderLayer` 가 넣은 이력 칸에 적는 표시다. 그 칸 바로 앞이 옮기기 전 자리다. */
const MOVED_KEY = "__movedUnderLayer";

/** 열린 층이 지금 이력 칸을 쓰고 있는가. 닫은 층의 칸에 앞으로 가기로 돌아온 때는 표시만 있고 층이 없다. */
function layerOpen(): boolean {
  return holders > 0 && markedNow();
}

/**
 * 이 화면을 그대로 둔 채 주소만 새 이력 칸으로 옮긴다. 층(고르기)이 열려 있으면 층의 칸을 새 주소로 덮고 그 위에 층의 칸을 다시 넣는다.
 * 그래서 뒤로 가기는 먼저 층을 닫고, 한 번 더 누르면 옮기기 전 주소로 간다. Next.js 가 바뀐 주소를 `useSearchParams` 에 맞춘다.
 */
export function moveUnderLayer(href: string): void {
  const moved = { [MOVED_KEY]: true };
  if (!layerOpen()) {
    window.history.pushState(moved, "", href);
    return;
  }
  window.history.replaceState(moved, "", href);
  window.history.pushState({ ...moved, [LAYER_KEY]: true }, "", href);
}

/**
 * `moveUnderLayer` 로 온 자리에서 옮기기 전으로 돌아간다. 넣은 칸을 빼므로 오가도 이력이 쌓이지 않는다. 층이 열려 있으면 함께 닫는다.
 * 주소로 바로 들어와 뺄 칸이 없으면 지금 칸을 `href` 로 바꾼다.
 */
export function returnUnderLayer(href: string): void {
  // 층을 닫은 뒤 앞으로 가기로 돌아왔거나 새로 고친 칸도 아래에 같은 주소의 칸이 있다. 그래서 층이 아니라 칸의 표시로 센다.
  const layered = markedNow();
  const state = window.history.state as Record<string, unknown> | null;
  if (state && MOVED_KEY in state) {
    window.history.go(layered ? -2 : -1);
    return;
  }
  const replace = () => window.history.replaceState(null, "", href);
  if (!layered) {
    replace();
    return;
  }
  window.addEventListener("popstate", replace, { once: true });
  window.history.back();
}
