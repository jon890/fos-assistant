"use client";

import { useEffect, useState, useSyncExternalStore } from "react";
import type { ReadonlyURLSearchParams } from "next/navigation";
import {
  FILES_VIEW_STORAGE_KEY,
  parseFilesView,
  type FilesView,
} from "@/lib/my-files";

/** 이 기기에서 마지막으로 고른 탭이다. 저장소를 쓸 수 없으면 없는 것으로 본다. */
export function storedView(): FilesView | null {
  try {
    return parseFilesView(window.localStorage.getItem(FILES_VIEW_STORAGE_KEY));
  } catch {
    return null;
  }
}

/** 기기 저장소의 탭은 이 화면이 적을 때만 바뀌므로 바뀜을 듣지 않는다. */
function noSubscription(): () => void {
  return () => {};
}

/**
 * 주소를 그 탭으로 바꾼다. 이력 칸을 늘리지 않는다. Next.js 가 바뀐 주소를 `useSearchParams` 에 맞춘다.
 * 큰 보기를 열며 곧바로 이력 칸을 넣으므로 라우터의 비동기 이동 대신 바로 바꾼다.
 */
function replaceView(view: FilesView) {
  window.history.replaceState(null, "", `/files?view=${view}`);
}

/**
 * 「내 파일」 의 탭이다(스펙 workspace REQ22, DECISION39, DECISION42).
 *
 * <p>탭은 화면 상태가 갖고 주소의 `view` 는 따라간다. 고르는 중에 탭을 바꾼 뒤 뒤로 가기로 고르기 전의 이력 칸에 돌아가도 탭이 바뀌지 않는다.
 * 주소에 탭이 없으면 이 기기의 마지막 탭, 없으면 사진 탭이다. 기기 저장소는 브라우저에서만 읽으므로 서버 그림에서는 정하지 않고(`null`),
 * 정하기 전에는 목록을 읽지 않는다. 주소가 `item` 으로 파일을 가리키면 그 파일을 읽어 탭을 정할 때까지 `null` 이다.
 */
export function useFilesView(params: ReadonlyURLSearchParams) {
  const linkedId = Number(params.get("item"));
  const hasLink = Number.isInteger(linkedId) && linkedId > 0;
  const urlView = parseFilesView(params.get("view"));
  const [chosen, setChosen] = useState<FilesView | null>(urlView);
  const fallbackView = useSyncExternalStore(
    noSubscription,
    () => storedView() ?? "photos",
    () => null,
  );
  const view = chosen ?? (hasLink ? null : fallbackView);

  // 주소가 탭과 다르면 탭으로 다시 적는다.
  useEffect(() => {
    if (view !== null && !hasLink && urlView !== view) replaceView(view);
  }, [view, urlView, hasLink]);

  /** 탭을 보인다. 링크로 연 탭처럼 마지막 탭으로 적지 않는다. */
  function show(next: FilesView) {
    setChosen(next);
    replaceView(next);
  }

  /** 사용자가 고른 탭이다. 이 기기의 마지막 탭으로 적는다. */
  function choose(next: FilesView) {
    try {
      window.localStorage.setItem(FILES_VIEW_STORAGE_KEY, next);
    } catch {
      // 저장소를 쓸 수 없으면 다음에 사진 탭으로 연다.
    }
    show(next);
  }

  return { view, linkedId: hasLink ? linkedId : 0, show, choose };
}
