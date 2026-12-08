"use client";

import Link from "next/link";
import { useId, useState } from "react";
import { ChevronDown } from "lucide-react";
import { cn } from "cn";
import { Button, buttonVariants } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { acknowledgeConnectorAction } from "@/lib/connector-action-acknowledge";
import { chatHref, refusalText } from "@/lib/finished-work";
import { ATTENTION_CHANGED_EVENT } from "@/lib/follow-up-api";
import {
  failedApprovals,
  itemTitle,
  kindLabel,
  nowText,
  retryHref,
  stepDetail,
  stepText,
  type FailedApproval,
  type WorkTreeItem,
} from "@/lib/work-tree";

/**
 * 보드의 대기와 진행 중 작업 카드 한 장이다(work-tree 스펙 REQ5, REQ6, 설계 「보드 화면(PR2)」). 머리에 종류 이름, 제목, 지금 단계 한 줄을
 * 보이고 누르면 그 자리에서 펼쳐 단계 목록과 「대화에서 보기」 를 보인다. 승인, 답, 넘기기 단추는 두지 않는다(스펙 DECISION11). 예외는
 * 실행하지 못한 승인의 「다시 시도」 와 「닫기」 다(스펙 DECISION17). 제목과 단계 글은 모델이 쓴 글일 수 있어 평문으로만 그린다.
 */
export function WorkCard({ item }: { item: WorkTreeItem }) {
  const [open, setOpen] = useState(false);
  const panelId = useId();
  const failed = failedApprovals(item);
  return (
    <div
      data-testid="work-card"
      data-key={item.key}
      data-kind={item.kind}
      data-failed={failed.length > 0 ? "true" : undefined}
      className="rounded-lg border border-border bg-card text-sm"
    >
      <button
        type="button"
        aria-expanded={open}
        aria-controls={panelId}
        onClick={() => setOpen((value) => !value)}
        className="flex min-h-11 w-full items-start gap-2 rounded-lg px-3 py-2 text-left focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
      >
        <span className="min-w-0 flex-1">
          <span
            data-testid="work-kind"
            className="block text-xs text-muted-foreground"
          >
            {kindLabel(item)}
            {failed.length > 0 ? " · 실패" : null}
          </span>
          <span className="block font-medium break-words whitespace-pre-wrap">
            {itemTitle(item)}
          </span>
          <span
            data-testid="work-now"
            className="mt-0.5 block text-xs break-words whitespace-pre-wrap text-muted-foreground"
          >
            {nowText(item)}
          </span>
        </span>
        <ChevronDown
          aria-hidden="true"
          className={cn(
            "mt-0.5 size-4 shrink-0 text-muted-foreground transition-transform",
            open && "rotate-180",
          )}
        />
      </button>
      {failed.length > 0 ? (
        <div className="flex flex-col gap-2 border-t border-border px-3 py-2">
          {failed.map((row) => (
            <FailedRow key={row.actionId} row={row} />
          ))}
        </div>
      ) : null}
      {open ? (
        <div
          id={panelId}
          data-testid="work-detail"
          className="flex flex-col gap-2 border-t border-border px-3 py-2"
        >
          <Detail item={item} />
        </div>
      ) : null}
    </div>
  );
}

function Detail({ item }: { item: WorkTreeItem }) {
  return (
    <>
      {item.steps.length > 0 ? (
        <ol data-testid="work-steps" className="flex flex-col gap-1">
          {item.steps.map((step, index) => {
            const detail = stepDetail(step);
            return (
              <li key={index} className="break-words whitespace-pre-wrap">
                <span>{stepText(step, index)}</span>
                {detail ? (
                  <span className="block text-xs text-muted-foreground">
                    {detail}
                  </span>
                ) : null}
              </li>
            );
          })}
        </ol>
      ) : (
        <p className="text-muted-foreground">따로 볼 단계가 없어요</p>
      )}
      {item.chat ? (
        <Link
          href={chatHref(item.chat)}
          prefetch={false}
          className={cn(
            buttonVariants({ variant: "outline", size: "sm" }),
            "self-start",
          )}
        >
          대화에서 보기
        </Link>
      ) : item.elsewhere ? (
        <p data-testid="work-elsewhere" className="text-muted-foreground">
          대화 맨 아래 다른 대화 줄에서 열 수 있어요
        </p>
      ) : null}
    </>
  );
}

/**
 * 실행하지 못한 승인 한 줄이다. 까닭 글과 「다시 시도」, 「닫기」 가 있다. 정책이 막았거나 그 일이 아직 돌고 있으면 서버가 `retry` 를 거짓으로
 * 줘 「닫기」 만 있다. 「다시 시도」 는 기본 대화로 가서 대화 화면이 한 번 보내고, 「닫기」 는 확인 API 를 불러 완료 열의 실패로 옮긴다.
 */
function FailedRow({ row }: { row: FailedApproval }) {
  const [closing, setClosing] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function close() {
    if (closing) return;
    setClosing(true);
    setError(null);
    const result = await acknowledgeConnectorAction(row.actionId);
    setClosing(false);
    if (!result.ok) {
      setError(result.message);
      return;
    }
    window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
  }

  return (
    <div data-testid="work-failed" data-action-id={row.actionId}>
      <p className="break-words whitespace-pre-wrap">
        {row.label ? `${row.label}: ` : null}
        {refusalText(row.refusal)}
      </p>
      <div className="mt-1 flex flex-wrap gap-2">
        <Button
          variant="ghost"
          size="sm"
          loading={closing}
          onClick={() => void close()}
        >
          닫기
        </Button>
        {row.retry ? (
          <Link
            href={retryHref(row.actionId)}
            prefetch={false}
            className={buttonVariants({ variant: "outline", size: "sm" })}
          >
            다시 시도
          </Link>
        ) : null}
      </div>
      {error ? (
        <Notice variant="error" role="alert" className="mt-1">
          {error}
        </Notice>
      ) : null}
    </div>
  );
}
