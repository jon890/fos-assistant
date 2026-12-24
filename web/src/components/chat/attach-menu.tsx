"use client";

import { useRef, type ChangeEvent, type RefObject } from "react";
import { Camera, FileText, Image as ImageIcon, Plus } from "lucide-react";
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
import { ACCEPTED_TYPES, DOCUMENT_ACCEPT } from "./composer-attachment-utils";

/**
 * 입력창의 「＋」 메뉴다. 「사진」 은 사진을 고르는 창을, 「카메라」 는 사진을 찍는 화면을 연다.
 *
 * <p>「카메라」 는 굵은 포인터(`pointer: coarse`)에서만 그린다. PC 브라우저는 `capture` 를 무시하고 파일 고르기와 같은 창을
 * 열어 같은 항목이 둘이 된다(docs/features/chat/single-chat-ui/spec.md 의 DECISION26). 찍은 사진은 고른 사진과 같은
 * `onFiles` 로 붙는다.
 *
 * <p>「파일」 은 `DOCUMENT_EXTENSIONS` 의 문서를 고르는 창을 연다. 셸이나 파일 도구가 없는 에이전트는 파일을 읽지 못하므로 고르기 전에
 * 막고 까닭을 보인다(docs/features/chat/attachment/spec.md, docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」).
 * 같은 `onFiles` 로 붙는다.
 */
export function AttachMenu({
  fileInputRef,
  disabled,
  onFiles,
  documentsBlocked = false,
}: {
  fileInputRef: RefObject<HTMLInputElement | null>;
  disabled: boolean;
  onFiles: (event: ChangeEvent<HTMLInputElement>) => void;
  /** 이 에이전트가 문서를 읽지 못한다고 확인됐다. 참이면 「파일」 을 막고 안내를 보인다 */
  documentsBlocked?: boolean;
}) {
  const cameraInputRef = useRef<HTMLInputElement>(null);
  const documentInputRef = useRef<HTMLInputElement>(null);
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
      <input
        ref={documentInputRef}
        type="file"
        accept={DOCUMENT_ACCEPT}
        multiple
        hidden
        disabled={disabled || documentsBlocked}
        data-testid="document-input"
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
          // 메뉴는 글 칸 위에 겹쳐 뜬다. 휴대폰에서 막힌 까닭이 한 줄로 길어지면 글 칸을 모두 덮어, 글 칸을 눌러 닫을 수 없다.
          className="w-auto max-w-[40vw] sm:max-w-none"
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
          <DropdownMenuItem
            disabled={documentsBlocked}
            data-testid="attach-document"
            onSelect={() => documentInputRef.current?.click()}
          >
            <FileText aria-hidden="true" />
            <span className="flex min-w-0 flex-col">
              파일
              {documentsBlocked ? (
                <span
                  data-testid="document-blocked-notice"
                  className="text-xs text-muted-foreground"
                >
                  이 에이전트는 셸이나 파일 도구가 없어 파일을 읽을 수 없어요
                </span>
              ) : null}
            </span>
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
    </>
  );
}
