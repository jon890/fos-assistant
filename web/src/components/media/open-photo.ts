"use client";

import { useSyncExternalStore } from "react";

/**
 * 대화에서 연 큰 사진 보기의 상태다(스펙 workspace REQ27). 열린 사진과 뒤로 가기용 이력 칸을 컴포넌트 밖 한 곳에 둔다.
 *
 * <p>대화 목록은 말풍선을 turn 번호로 그린다. 답이 끝나 임시 메시지가 저장된 메시지로 바뀌면 사진을 그리는 컴포넌트가 새로 만들어지는데,
 * 상태가 그 안에 있으면 열린 보기가 닫히고 넣은 이력 칸만 남는다. 사진 묶음은 `scope`(대화와 첨부, 또는 대화와 그림 경로)로 찾는다.
 */
type Open = { scope: string; key: string };

let current: Open | null = null;
let pushed = false;
let listening = false;
const listeners = new Set<() => void>();

function emit() {
  for (const listener of listeners) listener();
}

/** 뒤로 가기로 넣은 칸이 빠지면 보기를 닫는다. 브라우저가 이미 칸을 뺐다. */
function handlePop() {
  if (!pushed) return;
  pushed = false;
  current = null;
  emit();
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  if (!listening) {
    window.addEventListener("popstate", handlePop);
    listening = true;
  }
  return () => listeners.delete(listener);
}

/** 그 묶음에서 열린 사진의 key 다. 다른 묶음이 열려 있거나 닫혔으면 null 이다. */
export function useOpenPhoto(scope: string): string | null {
  return useSyncExternalStore(
    subscribe,
    () => (current?.scope === scope ? current.key : null),
    () => null,
  );
}

/** 사진을 연다. 처음 열 때만 이력에 한 칸을 넣어 휴대폰의 뒤로 가기가 보기만 닫게 한다(스펙 workspace DECISION44). */
export function openPhoto(scope: string, key: string) {
  if (!pushed) {
    // Next.js 가 이력 칸에 둔 내부 값을 그대로 옮겨 앞 칸으로 돌아갈 때 라우터가 화면을 다시 읽지 않게 한다.
    window.history.pushState(
      { ...(window.history.state as Record<string, unknown> | null) },
      "",
    );
    pushed = true;
  }
  current = { scope, key };
  emit();
}

/** 닫기 단추와 Esc 다. 넣은 칸을 `history.back()` 으로 빼고, 그 뒤의 `popstate` 가 보기를 닫는다. */
export function closePhoto() {
  if (pushed) window.history.back();
  else {
    current = null;
    emit();
  }
}

/** 다른 화면으로 `replace` 로 옮겨 넣은 칸을 덮을 때 부른다. 칸을 빼지 않고 보기만 잊는다. */
export function forgetPhoto() {
  pushed = false;
  current = null;
  emit();
}
