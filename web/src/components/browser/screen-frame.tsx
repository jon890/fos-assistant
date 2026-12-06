"use client";

import type { ReactNode, RefObject } from "react";
import { cn } from "cn";
import type { Frame } from "./use-screen-stream";
import type { useScreenPointer } from "./use-screen-pointer";
import { NO_ZOOM, zoomTransform } from "./screen-zoom";

/** 실제 화면 칸은 프레임 도착 여부와 관계없이 크기를 유지한다. */
export function ScreenFrame({
  areaRef,
  imgRef,
  fill,
  frame,
  closed,
  pointer,
  children,
}: {
  areaRef: RefObject<HTMLDivElement | null>;
  imgRef: RefObject<HTMLImageElement | null>;
  /** 정한 높이 대신 부모의 남는 높이를 채운다. 크게 보기와 넘기기 전체 화면이다 */
  fill: boolean;
  frame: Frame | null;
  closed: boolean;
  /** 누르기와 두 손가락 확대다. 확대는 보이는 그림에만 건다. 원격 페이지 크기는 그대로다 */
  pointer: Partial<ReturnType<typeof useScreenPointer>>;
  children: ReactNode;
}) {
  return (
    <div
      ref={areaRef}
      className={cn(
        "relative h-[65dvh] min-h-40 min-w-0 flex-1 touch-none overflow-hidden rounded-md border border-border bg-muted select-none",
        fill && "h-auto",
      )}
    >
      {children}
      {frame ? (
        // eslint-disable-next-line @next/next/no-img-element -- SSE 로 받은 data URL 이라 이미지 최적화를 거치지 않는다.
        <img
          ref={imgRef}
          src={`data:image/jpeg;base64,${frame.data}`}
          width={frame.width}
          height={frame.height}
          alt="내 브라우저 화면"
          draggable={false}
          // 줄인 움직임 설정의 전역 전환(globals.css)이 변환을 늦게 따라가면 누른 자리를 옛 변환으로 계산해 전환을 끈다.
          className="block h-full w-full origin-top-left object-contain object-center transition-none"
          // 두 손가락 확대의 배율과 이동은 이어지는 수라 클래스로 만들 수 없다.
          style={{ transform: zoomTransform(pointer.zoom ?? NO_ZOOM) }}
          {...pointer.handlers}
        />
      ) : closed ? null : (
        <p className="p-4 text-sm text-muted-foreground">
          화면을 여는 중이에요…
        </p>
      )}
    </div>
  );
}
