"use client";

import { useRef } from "react";
import {
  fetchSavedLogins,
  savedLoginKey,
  type SavedLoginGuide,
  type SavedLoginList,
} from "@/lib/saved-logins";
import type { RowRef } from "./saved-login-parts";

/**
 * 줄을 펼칠 때마다 목록을 다시 받아 그 줄의 설명만 바꾼다. 관리자가 작업 지식을 고친 뒤 새로 고치지 않고 다시 펼쳐도 고친 글이 보인다
 * (connection-guide design 「화면」). 목록 전체를 바꾸지 않아 스위치나 끊기의 응답을 되돌리지 않는다. 받지 못하면 앞 글을 그대로 둔다.
 *
 * <p>스위치, 방식, 끊기를 보내기 전과 응답을 받은 뒤에 `invalidate` 를 부른다. 그 사이에 시작한 조회도 바뀌기 전 목록을 읽었을 수 있어
 * 반영하지 않는다(rule-68).
 * 다른 줄의 변경도 간편 로그인 계정 글을 바꾸므로 목록 하나에 한 번호를 둔다. 같은 줄을 빠르게 접었다 펼치면 그 줄의 마지막 펼침만 남긴다.
 */
export function useGuideRefresh(
  onGuide: (key: string, guide: SavedLoginGuide) => void,
) {
  const requests = useRef(new Map<string, number>());
  const generation = useRef(0);

  async function refresh(row: RowRef) {
    const key = savedLoginKey(row);
    const request = (requests.current.get(key) ?? 0) + 1;
    requests.current.set(key, request);
    const started = generation.current;
    try {
      const response = await fetchSavedLogins();
      if (!response.ok) return;
      const fresh = (await response.json()) as SavedLoginList;
      if (
        request !== requests.current.get(key) ||
        started !== generation.current
      )
        return;
      const found = fresh.items.find((entry) => savedLoginKey(entry) === key);
      // backend 배포 전의 응답에는 설명이 없다. 앞 글을 지우지 않는다
      if (found?.guide) onGuide(key, found.guide);
    } catch {
      // 설명은 보조 정보라 오류를 띄우지 않는다(connection-guide spec DECISION7)
    }
  }

  return {
    refresh,
    invalidate: () => {
      generation.current += 1;
    },
  };
}
