"use client";

import type { ReactNode } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { Keyboard } from "lucide-react";
import { Button } from "@/components/ui/button";
import { useMediaQuery } from "@/components/ui/use-media-query";
import type { ScreenBarContext } from "./stage-view";
import { ScreenPaste } from "./screen-paste";

/** 얇은 줄의 글자 단추 하나다. */
export type BarButton = {
  label: string;
  onClick: () => void;
  disabled?: boolean;
  /** 누른 일을 처리하는 동안 보일 글이다. 있으면 단추를 막고 도는 표시와 이 글을 보이며 화면 낭독기에도 알린다. 글은 카드가 정한다 */
  busy?: string;
};

/** 사이트 주소를 정하지 못했을 때 그 자리에 보이는 글이다(handoff-screen 설계 DECISION10). */
const UNKNOWN_SITE = "주소를 확인할 수 없어요";

/**
 * 넘겨받은 화면의 그림 아래 얇은 줄이다. 무엇을 해 달라는지 한 줄(두 줄까지)을 단추 위에 따로 두고, 아래 줄에 글자 단추 둘을
 * 둔다(handoff-screen 스펙 REQ1, DECISION29). 휴대폰이면 단추 앞에 키보드와 붙여넣기 그림 단추를 작게 붙인다(DECISION32).
 * 사람 차례가 아니면 볼 수만 있다는 줄이 맨 위에 뜬다. 꼴은 `docs/features/browser/handoff-screen/design.md` 의
 * 「얇은 줄의 내용」 과 「웹의 비서 글(4번)」 이 갖는다.
 *
 * <p>비서 글(`guide`)이 있으면 한 줄 자리에 그 글을 두고 위에 「비서의 안내」 를 붙인다. 글은 Markdown 없이 글자로만 그린다(ADR-009).
 * 한 줄 아래에는 작게 넘기기 종류(비서 글이 있을 때만)와 지금 화면의 사이트 주소를 둔다(스펙 REQ7, DECISION19, DECISION21). 사이트 주소는
 * 진입점이 달라도 같은 자리, 같은 글로 보인다.
 */
export function ScreenBar({
  ctx,
  line,
  guide = null,
  kind = null,
  left,
  right,
  notice,
}: {
  ctx: ScreenBarContext;
  line: ReactNode;
  /** 비서가 쓴 한 줄이다. 있으면 `line` 대신 보인다 */
  guide?: string | null;
  /** 넘기기 종류다. 비서 글이 있을 때만 작게 보인다 */
  kind?: string | null;
  left: BarButton;
  right: BarButton;
  /** 진입점이 보일 오류다. 예: 로그인 카드의 완료 실패 */
  notice?: ReactNode;
}) {
  const pathname = usePathname();
  const phone = useMediaQuery("(min-width: 1024px)") === false;
  // 첫 화면 사건 전(undefined)에는 비워 두고, 서버가 정하지 못한 null 일 때만 대신하는 글을 보인다
  const address =
    ctx.currentSite === undefined ? null : (ctx.currentSite ?? UNKNOWN_SITE);
  // 쓰는 일이 이 카드의 대화면 갈 곳이 없어 링크를 두지 않는다
  const holder = ctx.holderConversation && `/chat/${ctx.holderConversation}`;
  const elsewhere = holder !== pathname ? holder : null;
  const shownKind = guide ? kind : null;
  return (
    <div
      data-testid="screen-bar"
      className="space-y-2 border-t border-border pt-2 text-sm"
    >
      {ctx.viewOnly ? (
        <p
          data-testid="screen-bar-view-only"
          role="status"
          className="rounded-md bg-muted px-3 py-2"
        >
          {ctx.viewOnly}
          {elsewhere ? (
            <>
              {" "}
              <Link href={elsewhere} className="underline underline-offset-4">
                그 대화 열기
              </Link>
            </>
          ) : null}
        </p>
      ) : null}
      {notice}
      <div>
        {guide ? (
          <p
            data-testid="screen-bar-guide-label"
            className="text-xs text-muted-foreground"
          >
            비서의 안내
          </p>
        ) : null}
        <p data-testid="screen-bar-line" className="line-clamp-2 break-words">
          {guide ?? line}
        </p>
        {shownKind || address ? (
          <p
            data-testid="screen-bar-meta"
            className="flex min-w-0 gap-2 text-xs text-muted-foreground"
          >
            {shownKind ? (
              <span data-testid="screen-bar-kind" className="shrink-0">
                {shownKind}
              </span>
            ) : null}
            {address ? (
              <span data-testid="screen-bar-site" className="truncate">
                {address}
              </span>
            ) : null}
          </p>
        ) : null}
      </div>
      <div
        data-testid="screen-bar-actions"
        className="flex flex-wrap items-center gap-3"
      >
        {phone ? (
          <>
            <Button
              variant="outline"
              size="icon"
              aria-label="키보드"
              disabled={ctx.inputOff}
              onClick={ctx.focusKeys}
            >
              <Keyboard aria-hidden />
            </Button>
            <ScreenPaste send={ctx.send} off={ctx.inputOff} />
          </>
        ) : null}
        <div className="ml-auto flex gap-2">
          <ActionButton button={left} />
          <ActionButton button={right} variant="outline" />
        </div>
      </div>
      {/* 글이 바뀔 때 화면 낭독기가 읽도록 빈 자리를 늘 둔다 */}
      <p className="sr-only" role="status">
        {left.busy ?? right.busy ?? ""}
      </p>
    </div>
  );
}

function ActionButton({
  button,
  variant,
}: {
  button: BarButton;
  variant?: "outline";
}) {
  return (
    <Button
      size="sm"
      variant={variant}
      disabled={button.disabled}
      loading={button.busy !== undefined}
      loadingText={button.busy}
      onClick={button.onClick}
    >
      {button.label}
    </Button>
  );
}
