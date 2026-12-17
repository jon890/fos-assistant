"use client";

import { ChevronDown } from "lucide-react";
import { useId } from "react";
import { cn } from "cn";

/**
 * 기억과 문서 목록의 한 줄이다. 제목과 짧은 표시만 보이고, 누르면 그 자리에서 펼쳐 자세한 내용을 보인다.
 *
 * <p>휴대폰과 데스크톱에서 같은 동작을 하도록 옆 패널이나 주소 이동을 쓰지 않는다.
 */
export function ExpandableRow({
  title,
  meta,
  open,
  onToggle,
  leaving = false,
  entering = false,
  tone = "plain",
  anchorId,
  marks,
  preview,
  children,
}: {
  title: string;
  /** 제목 아래 한 줄에 보이는 짧은 표시들이다. */
  meta: React.ReactNode;
  open: boolean;
  onToggle(): void;
  leaving?: boolean;
  /** 화면을 연 뒤에 생긴 줄이다. 등장 움직임을 준다 */
  entering?: boolean;
  /** 검토할 줄은 바탕을 달리해 일반 줄과 구분한다. */
  tone?: "plain" | "review";
  /** 다른 화면에서 이 줄로 스크롤할 때 찾는 id 다. */
  anchorId?: string;
  /** 제목 줄 아래, 펼치기 단추 밖에 그리는 표시다. 단추 안에 둘 수 없는 링크가 여기 온다. */
  marks?: React.ReactNode;
  preview?: {
    icon: React.ReactNode;
    label: React.ReactNode;
    summary?: string;
    time?: React.ReactNode;
  };
  children: React.ReactNode;
}) {
  const id = useId();
  const panelId = `${id}-panel`;
  return (
    <li
      id={anchorId}
      data-leaving={leaving || undefined}
      data-open={open || undefined}
      className={cn(
        "list-none scroll-mt-4 overflow-hidden border-border",
        preview ? "border-b last:border-b-0" : "rounded-md border",
        entering && "animate-message-assistant",
      )}
    >
      <h3>
        <button
          type="button"
          aria-expanded={open}
          aria-controls={open ? panelId : undefined}
          // 줄 이름은 제목만이다. 짧은 표시는 설명으로 읽힌다.
          aria-labelledby={`${id}-title`}
          aria-describedby={`${id}-meta`}
          onClick={onToggle}
          // 살펴볼 줄은 머리 줄만 accent 로 칠한다. 펼친 내용의 보조 글자와 의미 색 글자가 accent 위에서 4.5:1 에 못 미친다.
          className={cn(
            "flex w-full items-start gap-3 px-4 py-3 text-left transition-colors duration-fast ease-out outline-none hover:bg-accent focus-visible:ring-3 focus-visible:ring-inset focus-visible:ring-ring/50",
            tone === "review" && "bg-accent",
            preview &&
              "items-center gap-2.5 px-3 py-3.5 @min-[761px]:gap-4 @min-[761px]:px-5 @min-[761px]:py-4",
            preview && open && "bg-accent/45",
          )}
        >
          {preview?.icon}
          <span className="min-w-0 flex-1">
            {preview?.label}
            <span
              id={`${id}-title`}
              className={cn(
                "break-words font-semibold",
                preview ? "block truncate" : "line-clamp-2",
              )}
            >
              {title}
            </span>
            <span
              id={`${id}-meta`}
              className={cn(
                "mt-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs",
                // 살펴볼 줄은 accent 바탕이라 보조 글자 대신 foreground-soft 로 쓴다.
                tone === "review"
                  ? "text-foreground-soft"
                  : "text-muted-foreground",
              )}
            >
              {preview?.summary ? (
                <span
                  className={cn(
                    "w-full text-sm",
                    open ? "break-words" : "truncate",
                  )}
                  data-testid="memory-summary"
                >
                  {preview.summary}
                </span>
              ) : null}
              {meta}
            </span>
          </span>
          {preview?.time}
          <ChevronDown
            aria-hidden
            className={cn(
              "size-4 shrink-0 text-muted-foreground transition-transform duration-fast ease-out",
              !preview && "mt-1",
              open && "rotate-180",
            )}
          />
        </button>
      </h3>
      {marks}
      {open ? (
        <div
          id={panelId}
          className={cn(
            "border-t border-border px-4 py-3",
            preview && "@min-[761px]:pr-8 @min-[761px]:pl-20",
          )}
        >
          {children}
        </div>
      ) : null}
    </li>
  );
}
