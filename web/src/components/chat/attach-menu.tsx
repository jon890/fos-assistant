"use client";

import { useRef, type ChangeEvent, type RefObject } from "react";
import { Camera, Image as ImageIcon, Plus } from "lucide-react";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
  focusWithoutTooltip,
  TooltipButton,
} from "@/components/ui/tooltip-button";
import { useMediaQuery } from "@/components/ui/use-media-query";
import { ACCEPTED_TYPES } from "./composer-attachment-utils";

/**
 * 입력창의 「＋」 메뉴다. 「사진」 은 사진을 고르는 창을, 「카메라」 는 사진을 찍는 화면을 연다.
 *
 * <p>「카메라」 는 굵은 포인터(`pointer: coarse`)에서만 그린다. PC 브라우저는 `capture` 를 무시하고 파일 고르기와 같은 창을
 * 열어 같은 항목이 둘이 된다(docs/features/chat/single-chat-ui/spec.md 의 DECISION26). 찍은 사진은 고른 사진과 같은
 * `onFiles` 로 붙는다.
 */
export function AttachMenu({
  fileInputRef,
  disabled,
  onFiles,
}: {
  fileInputRef: RefObject<HTMLInputElement | null>;
  disabled: boolean;
  onFiles: (event: ChangeEvent<HTMLInputElement>) => void;
}) {
  const cameraInputRef = useRef<HTMLInputElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const interactedOutside = useRef(false);
  // 서버 그림과 hydration 동안은 포인터를 모르므로(null) 카메라를 그리지 않는다.
  const coarse = useMediaQuery("(pointer: coarse)") === true;
  return (
    <>
      <input
        ref={fileInputRef}
        type="file"
        accept={ACCEPTED_TYPES.join(",")}
        multiple
        hidden
        disabled={disabled}
        data-testid="attachment-input"
        onChange={onFiles}
      />
      {coarse ? (
        <input
          ref={cameraInputRef}
          type="file"
          accept="image/*"
          capture="environment"
          hidden
          disabled={disabled}
          data-testid="camera-input"
          onChange={onFiles}
        />
      ) : null}
      {/* 모달로 두면 열린 동안 body 의 pointer-events 가 꺼져, 메뉴 바깥을 누른 첫 클릭이 그 자리에 닿지 않는다. */}
      <DropdownMenu modal={false}>
        {/* Radix 트리거는 자기 disabled 만 보고 pointerdown 에서 연다. 단추의 pointer-events-none 에만 기대지 않게 함께 넘긴다. */}
        <DropdownMenuTrigger asChild disabled={disabled}>
          <TooltipButton
            ref={triggerRef}
            label="사진 첨부"
            variant="outline"
            size="icon"
            disabled={disabled}
            className="size-9 shrink-0 rounded-full"
          >
            <Plus aria-hidden="true" className="size-5" />
          </TooltipButton>
        </DropdownMenuTrigger>
        <DropdownMenuContent
          side="top"
          align="start"
          className="w-auto"
          onInteractOutside={() => {
            interactedOutside.current = true;
          }}
          onCloseAutoFocus={(event) => {
            // Radix 의 기본 되돌리기는 Tooltip 을 열어 다음 Esc 를 풀이가 가져간다. 직접 되돌리되,
            // 바깥(글 칸 등)을 눌러 닫았으면 그쪽 초점을 둔다. 휴대폰 키보드가 닫히지 않게 한다.
            event.preventDefault();
            const keepFocus = interactedOutside.current;
            interactedOutside.current = false;
            if (!keepFocus) focusWithoutTooltip(triggerRef.current);
          }}
        >
          <DropdownMenuItem onSelect={() => fileInputRef.current?.click()}>
            <ImageIcon aria-hidden="true" />
            사진
          </DropdownMenuItem>
          {coarse ? (
            <DropdownMenuItem onSelect={() => cameraInputRef.current?.click()}>
              <Camera aria-hidden="true" />
              카메라
            </DropdownMenuItem>
          ) : null}
        </DropdownMenuContent>
      </DropdownMenu>
    </>
  );
}
