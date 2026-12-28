"use client";

import { ArrowDown, ArrowUp, ChevronDown } from "lucide-react";
import { useId, useState } from "react";
import { LINK_CLASS } from "@/lib/link-class";
import {
  deltaDirection,
  RESULT_LIST_PREVIEW_ITEMS,
  resultLayout,
  type ResultBlock,
  type ResultItem,
} from "@/lib/result-block";
import { cn } from "@/lib/utils";
import { ResumeControls } from "./briefing-resume";
import { ResultItemPhoto, type PhotoMessage } from "./result-item-photo";

/**
 * 답 안의 정리된 결과 블록을 질문의 요점에 맞는 카드로 그린다(warm-companion 설계 "결과 블록(PR3)").
 *
 * 합계와 값은 에이전트가 쓴 글자 그대로다. 차이 알약은 늘고 줄음을 좋고 나쁨으로 칠하지 않고 중립색의 화살표와 글자로 보인다.
 * 카드는 마크다운 조각 밖에 대화 폭으로 놓인다.
 * 줄 목록의 항목에 `resume` 이 있고 저장된 답이면 [이어 하기] 단추를 그린다(resume-yesterday 설계 「화면(PR2)」).
 * 항목에 사진 칸이 있고 저장된 답이면 이모지 자리에 상품 사진을 그린다(result-photo 스펙).
 */
export function ResultCard({
  block,
  resumeMessageId,
  photoMessage,
}: {
  block: ResultBlock;
  /** 기본 대화의 저장된 답 번호다. 흐르는 답이나 다른 답이면 없다 */
  resumeMessageId?: number;
  /** 사진을 받을 저장된 답이다. 없으면 사진 칸이 있어도 이모지를 그린다 */
  photoMessage?: PhotoMessage;
}) {
  const layout = resultLayout(block);
  return (
    <section
      data-testid="result-card"
      data-layout={layout}
      aria-label={block.title}
      className="flow-card my-3 flex min-w-0 flex-col gap-3 rounded-lg border border-border bg-card p-4 shadow-card"
    >
      {layout === "lines" ? (
        <LinesBody
          block={block}
          resumeMessageId={resumeMessageId}
          photoMessage={photoMessage}
        />
      ) : layout === "receipt" ? (
        <ReceiptBody block={block} photoMessage={photoMessage} />
      ) : layout === "list" ? (
        <ListBody block={block} photoMessage={photoMessage} />
      ) : (
        <FoldedBody block={block} photoMessage={photoMessage} />
      )}
    </section>
  );
}

function ListBody({
  block,
  photoMessage,
}: {
  block: ResultBlock;
  photoMessage?: PhotoMessage;
}) {
  const count = block.items.length;
  const remaining = block.items.slice(RESULT_LIST_PREVIEW_ITEMS);
  return (
    <>
      <div className="flex items-center justify-between gap-2">
        <h3 className="min-w-0 break-words text-base font-semibold">
          {block.title}
        </h3>
        <span className="shrink-0 text-sm font-medium tabular-nums text-foreground-soft">
          {count}건
        </span>
      </div>
      <div>
        <ItemRows
          items={block.items.slice(0, RESULT_LIST_PREVIEW_ITEMS)}
          photoMessage={photoMessage}
        />
        {remaining.length > 0 ? (
          <FoldedItems
            items={remaining}
            photoMessage={photoMessage}
            remaining
          />
        ) : null}
      </div>
      {block.total !== null ? (
        <TotalLine label={`전체 ${count}건 합계`} total={block.total} />
      ) : null}
      {block.delta !== null ? (
        <DeltaPill delta={block.delta} since={block.since} />
      ) : null}
    </>
  );
}

/** 제목과, 합계가 있으면 큰 합계와 차이 알약이다 */
function Summary({ block }: { block: ResultBlock }) {
  return (
    <div className="flex min-w-0 flex-col gap-1">
      <h3 className="text-sm font-medium text-foreground-soft">
        {block.title}
      </h3>
      {block.total !== null ? (
        <div className="flex min-w-0 flex-wrap items-center gap-x-2.5 gap-y-1">
          <p
            data-testid="result-total"
            className="text-3xl font-bold tabular-nums text-foreground"
          >
            {block.total}
          </p>
          {block.delta !== null ? (
            <DeltaPill delta={block.delta} since={block.since} />
          ) : null}
        </div>
      ) : block.delta !== null ? (
        <DeltaPill delta={block.delta} since={block.since} />
      ) : null}
    </div>
  );
}

function DeltaPill({ delta, since }: { delta: string; since: string | null }) {
  const direction = deltaDirection(delta);
  const Arrow =
    direction === "up" ? ArrowUp : direction === "down" ? ArrowDown : null;
  return (
    <span
      data-testid="result-delta"
      className="inline-flex w-fit items-center gap-1 rounded-full bg-accent px-2.5 py-1 text-xs font-semibold tabular-nums text-foreground-soft"
    >
      {Arrow ? <Arrow aria-hidden className="size-3.5" /> : null}
      {delta}
      {since !== null ? <span>{since} 대비</span> : null}
    </span>
  );
}

function ReceiptBody({
  block,
  photoMessage,
}: {
  block: ResultBlock;
  photoMessage?: PhotoMessage;
}) {
  return (
    <>
      <Summary block={block} />
      <ItemRows items={block.items} photoMessage={photoMessage} />
      {block.total !== null ? (
        <TotalLine label="합계" total={block.total} />
      ) : null}
    </>
  );
}

function TotalLine({ label, total }: { label: string; total: string }) {
  return (
    <p className="flex items-baseline justify-between gap-3 border-t border-border pt-2.5 text-sm font-semibold">
      <span>{label}</span>
      <span className="tabular-nums">{total}</span>
    </p>
  );
}

function FoldedBody({
  block,
  photoMessage,
}: {
  block: ResultBlock;
  photoMessage?: PhotoMessage;
}) {
  return (
    <>
      <Summary block={block} />
      <FoldedItems items={block.items} photoMessage={photoMessage} />
    </>
  );
}

function FoldedItems({
  items,
  photoMessage,
  remaining = false,
}: {
  items: ResultItem[];
  photoMessage?: PhotoMessage;
  remaining?: boolean;
}) {
  const [expanded, setExpanded] = useState(false);
  const listId = useId();
  const toggle = (
    <button
      type="button"
      data-testid="result-toggle"
      aria-expanded={expanded}
      aria-controls={listId}
      onClick={() => setExpanded((open) => !open)}
      className={cn(
        "flex min-h-11 w-full items-center justify-between gap-2 rounded-md border border-border px-3 text-sm font-semibold transition-colors hover:bg-accent focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring",
        remaining && "mt-3",
      )}
    >
      {remaining
        ? expanded
          ? "접기"
          : `나머지 ${items.length}건 더 보기`
        : `내역 ${items.length}건`}
      <ChevronDown
        aria-hidden
        className={cn("size-4 transition-transform", expanded && "rotate-180")}
      />
    </button>
  );
  // 높이가 움직이도록 접힌 동안에도 그려 둔다. 접힌 내용에는 초점과 화면 읽기가 닿지 않게 한다.
  const rows = (
    <div className="collapsible" data-open={expanded}>
      <div id={listId} aria-hidden={!expanded} inert={!expanded}>
        <ItemRows
          items={items}
          photoMessage={photoMessage}
          continuation={remaining}
        />
      </div>
    </div>
  );
  return remaining ? (
    <>
      {rows}
      {toggle}
    </>
  ) : (
    <>
      {toggle}
      {rows}
    </>
  );
}

/** 점선 아래 항목 줄이다. 값이 없는 항목은 값 칸이 빈 줄이다 */
function ItemRows({
  items,
  photoMessage,
  continuation = false,
}: {
  items: ResultItem[];
  photoMessage?: PhotoMessage;
  continuation?: boolean;
}) {
  return (
    <ul
      className={cn(
        "flex flex-col gap-2.5",
        continuation ? "pt-2.5" : "border-t border-dashed border-border pt-3",
      )}
    >
      {items.map((item, index) => (
        <li
          key={index}
          data-testid="result-item"
          className="flex min-h-11 min-w-0 items-center gap-3"
        >
          <ItemMark item={item} photoMessage={photoMessage} small />
          <div className="flex min-w-0 flex-1 flex-col">
            <ItemName item={item} className="text-sm font-medium" />
            {item.note !== null ? (
              <span className="break-words text-xs text-foreground-soft">
                {item.note}
              </span>
            ) : null}
          </div>
          <span className="shrink-0 text-sm font-semibold tabular-nums">
            {item.value ?? ""}
          </span>
        </li>
      ))}
    </ul>
  );
}

function LinesBody({
  block,
  resumeMessageId,
  photoMessage,
}: {
  block: ResultBlock;
  resumeMessageId?: number;
  photoMessage?: PhotoMessage;
}) {
  return (
    <>
      <Summary block={block} />
      <ul className="flex flex-col gap-3">
        {block.items.map((item, index) => (
          <li
            key={index}
            data-testid="result-item"
            className="flex min-h-11 min-w-0 flex-wrap items-start gap-3"
          >
            <ItemMark item={item} photoMessage={photoMessage} />
            <div className="flex min-w-0 flex-1 flex-col gap-0.5">
              <ItemName item={item} className="text-sm font-semibold" />
              {item.note !== null ? (
                <span className="break-words text-sm text-foreground-soft">
                  {item.note}
                </span>
              ) : null}
            </div>
            <ResumeControls
              messageId={resumeMessageId}
              itemId={item.resume}
              indented={item.emoji !== null || item.image !== null}
            />
          </li>
        ))}
      </ul>
    </>
  );
}

/**
 * 항목 이름이다. 주소가 있으면 그 주소로 가는 링크다. 마크다운 본문의 바깥 링크와 같이 새 탭으로 연다(rule-55).
 * 이름 글은 마크다운으로 그리지 않는다. 주소는 파서가 이미 http 와 https 만 남긴다.
 */
function ItemName({
  item,
  className,
}: {
  item: ResultItem;
  className: string;
}) {
  const textClass = cn("break-words", className);
  if (item.href === null) {
    return <span className={textClass}>{item.label}</span>;
  }
  return (
    <a
      href={item.href}
      target="_blank"
      rel="noopener noreferrer"
      className={cn(LINK_CLASS, textClass, "touch-area w-fit")}
    >
      {item.label}
    </a>
  );
}

/**
 * 항목 앞의 표시다. 사진 칸이 있고 저장된 답이면 상품 사진, 받지 못하면 이모지 동그라미, 이모지도 없으면 그리지 않는다.
 */
function ItemMark({
  item,
  photoMessage,
  small = false,
}: {
  item: ResultItem;
  photoMessage?: PhotoMessage;
  small?: boolean;
}) {
  const emoji =
    item.emoji !== null ? <EmojiDot emoji={item.emoji} small={small} /> : null;
  if (item.image === null || photoMessage === undefined) return emoji;
  return (
    <ResultItemPhoto
      key={item.image}
      url={item.image}
      message={photoMessage}
      fallback={emoji}
      small={small}
    />
  );
}

/** 이모지 동그라미다. 줄 목록은 36px, 영수증과 접힌 내역의 항목 줄은 32px 이다 */
function EmojiDot({
  emoji,
  small = false,
}: {
  emoji: string;
  small?: boolean;
}) {
  return (
    <span
      aria-hidden
      className={cn(
        "flex shrink-0 items-center justify-center rounded-full bg-primary-soft",
        small ? "size-8 text-base" : "size-9 text-lg",
      )}
    >
      {emoji}
    </span>
  );
}
