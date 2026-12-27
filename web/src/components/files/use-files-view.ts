"use client";

import { useEffect, useRef } from "react";
import type { ReadonlyURLSearchParams } from "next/navigation";

/**
 * 「내 파일」 의 주소가 가리키는 자리다(스펙 ui-redesign REQ13).
 *
 * <p>`/files` 는 사진과 파일의 한 화면, `?view=photos` 는 사진 전체다. 전에 저장한 `?view=files` 는 한 화면을 열고 두 목록을 읽은
 * 뒤(`ready`) 파일 묶음으로 한 번 내린다. `?item=` 은 열 파일의 번호다. 어느 자리인지는 주소만 갖고 기기에 저장하지 않는다.
 */
export function useFilesView(params: ReadonlyURLSearchParams, ready: boolean) {
  const linked = Number(params.get("item"));
  const view = params.get("view");
  const photosOnly = view === "photos";
  const toolbar = useRef<HTMLDivElement>(null);
  const fileSection = useRef<HTMLElement>(null);
  const toFiles = useRef(view === "files");
  const shown = useRef(photosOnly);

  // 길게 내린 사진 전체에서 돌아왔을 때 파일 목록 가운데에 놓이지 않게 한다. 이미 보이면 움직이지 않는다.
  useEffect(() => {
    if (shown.current === photosOnly) return;
    shown.current = photosOnly;
    toolbar.current?.scrollIntoView({ block: "nearest" });
  }, [photosOnly]);

  useEffect(() => {
    if (!ready || !toFiles.current) return;
    toFiles.current = false;
    fileSection.current?.scrollIntoView({ block: "start" });
  }, [ready]);

  return {
    photosOnly,
    linkedId: Number.isInteger(linked) && linked > 0 ? linked : 0,
    toolbar,
    fileSection,
  };
}
