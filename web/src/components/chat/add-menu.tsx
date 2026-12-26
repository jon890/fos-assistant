"use client";

import {
  useRef,
  useState,
  type ChangeEvent,
  type ComponentProps,
  type RefObject,
} from "react";
import {
  Camera,
  ChevronRight,
  Cpu,
  FileText,
  Image as ImageIcon,
  Plus,
} from "lucide-react";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
  focusWithoutTooltip,
  TooltipButton,
} from "@/components/ui/tooltip-button";
import { useMediaQuery } from "@/components/ui/use-media-query";
import { ACCEPTED_TYPES, DOCUMENT_ACCEPT } from "./composer-attachment-utils";
import { ModelTierPopover, useModelTierChoice } from "./model-picker";

/**
 * 입력창의 더하기 메뉴다. 「사진」 은 사진을 고르는 창을, 「카메라」 는 사진을 찍는 화면을, 「모델」 은 모델 범주와 단계 목록을 연다
 * (docs/features/platform/ui-redesign/spec.md 의 REQ12, DECISION11). 「모델」 줄에는 지금 고른 값이 보인다.
 *
 * <p>답을 만드는 동안에도 메뉴는 열리고 사진과 파일만 막힌다. 사진을 받지 않는 에이전트에는 「모델」 만 보이고, 고를 모델도 없으면
 * 단추를 그리지 않는다. 모델 선택을 저장하는 상태는 이 부품이 갖는다. 단추를 그리지 않는 동안에도 부품은 남아 있어 저장이 끊기지 않는다.
 *
 * <p>「카메라」 는 굵은 포인터(`pointer: coarse`)에서만 그린다. PC 브라우저는 `capture` 를 무시하고 파일 고르기와 같은 창을
 * 열어 같은 항목이 둘이 된다(docs/features/chat/single-chat-ui/spec.md 의 DECISION26). 찍은 사진은 고른 사진과 같은
 * `onFiles` 로 붙는다.
 *
 * <p>「파일」 은 `DOCUMENT_EXTENSIONS` 의 문서를 고르는 창을 연다. 셸이나 파일 도구가 없는 에이전트는 파일을 읽지 못하므로 고르기 전에
 * 막고 까닭을 보인다(docs/features/chat/attachment/spec.md, docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」).
 * 같은 `onFiles` 로 붙는다.
 */
export function AddMenu({
  fileInputRef,
  disabled,
  acceptsAttachments,
  attachmentsBlocked,
  onFiles,
  documentsBlocked = false,
  model,
}: {
  fileInputRef: RefObject<HTMLInputElement | null>;
  /** 입력창을 쓸 수 없다. 메뉴도 열지 않는다 */
  disabled: boolean;
  /** 이 에이전트의 대화에 사진을 붙일 수 있다. 거짓이면 사진과 파일을 그리지 않는다 */
  acceptsAttachments: boolean;
  /** 답을 만들거나 메시지를 보내는 중이라 사진과 파일을 막는다 */
  attachmentsBlocked: boolean;
  onFiles: (event: ChangeEvent<HTMLInputElement>) => void;
  /** 이 에이전트가 문서를 읽지 못한다고 확인됐다. 참이면 「파일」 을 막고 안내를 보인다 */
  documentsBlocked?: boolean;
  model: Parameters<typeof useModelTierChoice>[0] & { onOpen(): void };
}) {
  const cameraInputRef = useRef<HTMLInputElement>(null);
  const documentInputRef = useRef<HTMLInputElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const interactedOutside = useRef(false);
  /** 메뉴가 닫힌 뒤 모델 목록을 연다. 두 창이 함께 떠 초점을 다투지 않게 한다 */
  const modelPicked = useRef(false);
  const [modelOpen, setModelOpen] = useState(false);
  const choice = useModelTierChoice(model);
  // 서버 그림과 hydration 동안은 포인터를 모르므로(null) 카메라를 그리지 않는다.
  const coarse = useMediaQuery("(pointer: coarse)") === true;
  if (!acceptsAttachments && !choice.offered) return null;
  const filesDisabled = disabled || attachmentsBlocked;
  return (
    <>
      {acceptsAttachments ? (
        <>
          <PickerInput
            ref={fileInputRef}
            accept={ACCEPTED_TYPES.join(",")}
            multiple
            disabled={filesDisabled}
            data-testid="attachment-input"
            onChange={onFiles}
          />
          <PickerInput
            ref={documentInputRef}
            accept={DOCUMENT_ACCEPT}
            multiple
            disabled={filesDisabled || documentsBlocked}
            data-testid="document-input"
            onChange={onFiles}
          />
        </>
      ) : null}
      {acceptsAttachments && coarse ? (
        <PickerInput
          ref={cameraInputRef}
          accept="image/*"
          capture="environment"
          disabled={filesDisabled}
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
            label="더하기"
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
          className="w-auto max-w-[60vw] sm:max-w-xs"
          onInteractOutside={() => {
            interactedOutside.current = true;
          }}
          onCloseAutoFocus={(event) => {
            // Radix 의 기본 되돌리기는 Tooltip 을 열어 다음 Esc 를 풀이가 가져간다. 직접 되돌리되,
            // 바깥(글 칸 등)을 눌러 닫았으면 그쪽 초점을 둔다. 휴대폰 키보드가 닫히지 않게 한다.
            event.preventDefault();
            const keepFocus = interactedOutside.current;
            interactedOutside.current = false;
            if (modelPicked.current) {
              modelPicked.current = false;
              setModelOpen(true);
              model.onOpen();
            } else if (!keepFocus) focusWithoutTooltip(triggerRef.current);
          }}
        >
          {acceptsAttachments ? (
            <AttachmentItems
              disabled={filesDisabled}
              camera={coarse}
              documentsBlocked={documentsBlocked}
              onPhoto={() => fileInputRef.current?.click()}
              onCamera={() => cameraInputRef.current?.click()}
              onDocument={() => documentInputRef.current?.click()}
            />
          ) : null}
          {acceptsAttachments && choice.offered ? (
            <DropdownMenuSeparator />
          ) : null}
          {choice.offered ? (
            <DropdownMenuItem
              disabled={choice.disabled}
              data-testid="model-tier-picker"
              onSelect={() => {
                modelPicked.current = true;
              }}
            >
              <Cpu aria-hidden="true" />
              {/* 좁은 화면에서도 범주 뒤의 단계 이름까지 보이게 값을 둘째 줄에 두고, 길면 줄을 바꾼다. */}
              <span className="flex min-w-0 flex-col">
                모델
                <span
                  data-testid="model-tier-current"
                  className="text-xs wrap-anywhere text-muted-foreground"
                >
                  {choice.label}
                </span>
              </span>
              <ChevronRight aria-hidden="true" className="ml-auto" />
            </DropdownMenuItem>
          ) : null}
        </DropdownMenuContent>
      </DropdownMenu>
      <ModelTierPopover
        choice={choice}
        open={modelOpen}
        onOpenChange={setModelOpen}
        anchorRef={triggerRef}
      />
    </>
  );
}

/** 사진과 카메라, 파일 줄이다. 답을 만드는 동안에는 보이지만 고를 수 없다 */
function AttachmentItems({
  disabled,
  camera,
  documentsBlocked,
  onPhoto,
  onCamera,
  onDocument,
}: {
  disabled: boolean;
  camera: boolean;
  documentsBlocked: boolean;
  onPhoto(): void;
  onCamera(): void;
  onDocument(): void;
}) {
  return (
    <>
      <DropdownMenuItem disabled={disabled} onSelect={onPhoto}>
        <ImageIcon aria-hidden="true" />
        사진
      </DropdownMenuItem>
      {camera ? (
        <DropdownMenuItem disabled={disabled} onSelect={onCamera}>
          <Camera aria-hidden="true" />
          카메라
        </DropdownMenuItem>
      ) : null}
      <DropdownMenuItem
        disabled={disabled || documentsBlocked}
        data-testid="attach-document"
        onSelect={onDocument}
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
    </>
  );
}

/** 메뉴의 줄이 대신 누르는 숨은 파일 고르기다 */
function PickerInput(props: ComponentProps<"input">) {
  return <input type="file" hidden {...props} />;
}
