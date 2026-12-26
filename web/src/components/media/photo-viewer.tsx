"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { ChevronLeft, ChevronRight, Download, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogTitle,
} from "@/components/ui/dialog";

/** 큰 사진 보기에 넣는 사진 한 장이다. */
export type ViewerPhoto = {
  /** 목록 안에서 사진을 가리키는 값이다. 사진이 바뀌면 그림 칸을 새로 만든다 */
  key: string;
  src: string;
  title: string;
  /** 제목 아래 한 줄이다. 나온 대화, 날짜, 크기 같은 것이다 */
  info?: ReactNode;
  downloadHref: string;
  /** 내려받을 때의 파일 이름이다. 비우면 서버가 정한 이름이다 */
  downloadName?: string;
};

/** 이만큼 넘게 가로로 밀면 넘긴다. */
const SWIPE_DISTANCE = 48;
/** 짧게 밀어도 이 속도(px/ms)를 넘으면 넘긴다. */
const SWIPE_SPEED = 0.4;

/** 두 손가락으로 키운 상태인지다. 키운 동안은 밀기로 넘기지 않고 사진 안을 움직인다. */
function useZoomed() {
  const [zoomed, setZoomed] = useState(false);
  useEffect(() => {
    const viewport = window.visualViewport;
    if (!viewport) return;
    const update = () => setZoomed(viewport.scale > 1.01);
    viewport.addEventListener("resize", update);
    return () => viewport.removeEventListener("resize", update);
  }, []);
  return zoomed;
}

/**
 * 화면을 채운 큰 사진 보기다(스펙 workspace REQ24, REQ27). 「내 파일」 과 대화가 함께 쓴다.
 *
 * <p>휴대폰은 좌우로 밀어서, PC 는 좌우 화살표 키와 앞뒤 단추로 넘긴다. 처음과 마지막에서는 단추를 숨긴다. 마지막에서 다음으로 가려 하면
 * `onReachEnd` 를 부르고, 부르는 쪽이 다음 쪽을 읽어 `photos` 를 늘린다. 확대는 그림 칸의 `touch-action: pinch-zoom` 이고 키운 동안은
 * `touch-action` 을 풀어 한 손가락 이동이 사진 안을 움직이게 한다. 뒤로 가기로 닫는 이력 칸은 부르는 쪽이 `useBackToClose` 로 다룬다.
 */
export function PhotoViewer({
  photos,
  index,
  onIndexChange,
  hasMore = false,
  onReachEnd,
  actions,
  details,
  onClose,
  testId = "photo-viewer",
  closeLabel = "닫기",
}: {
  photos: ViewerPhoto[];
  index: number;
  onIndexChange(index: number): void;
  /** 마지막 사진 뒤에 더 읽을 사진이 있다. 있으면 마지막에서도 다음 단추를 보인다 */
  hasMore?: boolean;
  onReachEnd?(): void;
  /** 지금 사진에 붙일 단추다 */
  actions?: ReactNode;
  /** 사진 아래에 펼치는 부가 영역이다 */
  details?: ReactNode;
  onClose(): void;
  testId?: string;
  closeLabel?: string;
}) {
  const photo = photos[index];
  const zoomed = useZoomed();
  const start = useRef<{ x: number; y: number; at: number } | null>(null);
  const stage = useRef<HTMLDivElement>(null);
  // 창의 스크롤 잠금(react-remove-scroll)은 문서에서 스크롤되지 않는 자리의 한 손가락 이동을 막는다. 키운 동안에는 사진 칸의
  // 터치 이동이 문서까지 올라가지 않게 해 브라우저가 키운 화면 안을 움직이게 한다. 두 손가락 확대는 잠금이 이미 통과시킨다.
  useEffect(() => {
    const element = stage.current;
    if (!element || !zoomed) return;
    const keep = (event: TouchEvent) => event.stopPropagation();
    element.addEventListener("touchmove", keep);
    return () => element.removeEventListener("touchmove", keep);
  }, [zoomed]);
  const [broken, setBroken] = useState<string | null>(null);
  const canPrevious = index > 0;
  const canNext = index < photos.length - 1 || (hasMore && onReachEnd);

  function previous() {
    if (canPrevious) onIndexChange(index - 1);
  }
  function next() {
    if (index < photos.length - 1) onIndexChange(index + 1);
    else if (hasMore) onReachEnd?.();
  }

  if (!photo) return null;
  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open) onClose();
      }}
    >
      {/* 어두운 바탕은 밝기 모드와 상관없이 같아야 하므로 이 창 안에서만 어두운 테마 토큰을 쓴다. */}
      <DialogContent
        data-testid={testId}
        showCloseButton={false}
        surface="none"
        onKeyDown={(event) => {
          if (event.key === "ArrowLeft") previous();
          else if (event.key === "ArrowRight") next();
          else return;
          event.preventDefault();
        }}
        className="dark inset-0 top-0 left-0 flex h-dvh w-full max-w-none translate-x-0 translate-y-0 flex-col gap-0 rounded-none bg-background p-0 text-foreground sm:max-w-none"
      >
        <header className="flex min-w-0 items-start gap-2 px-3 pt-[max(0.75rem,env(safe-area-inset-top))] pb-2">
          <div className="min-w-0 flex-1">
            <DialogTitle className="truncate text-sm leading-6 font-semibold">
              {photo.title}
            </DialogTitle>
            <DialogDescription asChild>
              <div
                data-testid="photo-viewer-info"
                className="flex min-w-0 flex-wrap items-center gap-x-2 text-xs"
              >
                {photo.info ?? null}
              </div>
            </DialogDescription>
          </div>
          <div className="flex shrink-0 flex-wrap items-center justify-end gap-4">
            <Button variant="ghost" size="icon-sm" asChild>
              <a
                href={photo.downloadHref}
                download={photo.downloadName ?? ""}
                aria-label="내려받기"
                title="내려받기"
                data-testid="photo-viewer-download"
              >
                <Download aria-hidden />
              </a>
            </Button>
            {actions}
            <Button
              variant="ghost"
              size="icon-sm"
              aria-label={closeLabel}
              title={closeLabel}
              onClick={onClose}
            >
              <X aria-hidden />
            </Button>
          </div>
        </header>
        <div
          ref={stage}
          data-testid="photo-viewer-stage"
          className={`relative flex min-h-0 flex-1 items-center justify-center overflow-auto ${zoomed ? "touch-auto" : "touch-pinch-zoom"}`}
          onPointerDown={(event) => {
            start.current = {
              x: event.clientX,
              y: event.clientY,
              at: event.timeStamp,
            };
          }}
          onPointerCancel={() => {
            start.current = null;
          }}
          onPointerUp={(event) => {
            const from = start.current;
            start.current = null;
            if (from === null || zoomed) return;
            const dx = event.clientX - from.x;
            const dy = event.clientY - from.y;
            const speed = Math.abs(dx) / Math.max(event.timeStamp - from.at, 1);
            if (Math.abs(dx) <= Math.abs(dy)) return;
            if (Math.abs(dx) < SWIPE_DISTANCE && speed < SWIPE_SPEED) return;
            if (Math.abs(dx) < 8) return;
            if (dx < 0) next();
            else previous();
          }}
        >
          {broken === photo.key ? (
            <p className="px-4 text-sm text-muted-foreground">
              사진을 불러오지 못했어요. 이미 지웠거나 볼 수 없는 사진이에요.
            </p>
          ) : (
            // eslint-disable-next-line @next/next/no-img-element -- 보관본과 대화 파일 주소는 로그인 쿠키로 받는 내부 주소라 next/image 최적화를 거치지 않는다
            <img
              key={photo.key}
              src={photo.src}
              alt={photo.title}
              draggable={false}
              data-testid="photo-viewer-image"
              onError={() => setBroken(photo.key)}
              className="h-full w-full object-contain select-none"
            />
          )}
          {canPrevious ? (
            <Button
              variant="secondary"
              size="icon"
              aria-label="앞 사진"
              onClick={previous}
              className="absolute top-1/2 left-2 -translate-y-1/2 opacity-80"
            >
              <ChevronLeft aria-hidden />
            </Button>
          ) : null}
          {canNext ? (
            <Button
              variant="secondary"
              size="icon"
              aria-label="다음 사진"
              onClick={next}
              className="absolute top-1/2 right-2 -translate-y-1/2 opacity-80"
            >
              <ChevronRight aria-hidden />
            </Button>
          ) : null}
        </div>
        {details ? (
          <div className="max-h-[40dvh] shrink-0 overflow-auto px-3 pt-3 pb-[max(0.75rem,env(safe-area-inset-bottom))]">
            {details}
          </div>
        ) : null}
      </DialogContent>
    </Dialog>
  );
}
