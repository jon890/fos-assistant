"use client";

import { useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from "@/components/ui/sheet";
import {
  resumeDescription,
  type ResumeCard,
  type SuggestionCard,
} from "@/lib/task-catalog";
import { StepList } from "./step-list";
import type { HideTarget } from "./use-task-catalog";
import { ResumeIcon, SuggestionIcon } from "./use-case-look";

/** 맞춤 카드의 상세 창이 부르는 동작이다. 목록 화면이 갖는다 */
export type CatalogActions = {
  /** 「이어 하기」 다. 대화로 옮겼으면 null, 그 자리에서 알릴 문구가 있으면 그 문구다 */
  resume(
    card: ResumeCard,
  ): Promise<{ notice: string; settled: boolean } | null>;
  /** 「시작하기」 다. 그날 카드에 없는 제안이면 `gone`, 시작 기록을 적지 못했으면 `failed` 다 */
  start(card: SuggestionCard): Promise<"started" | "gone" | "failed">;
  hide(target: HideTarget): void;
};

const START_NOTICES = {
  failed: "시작하지 못했어요. 다시 눌러 주세요",
  gone: "지금은 없는 제안이에요. 탭을 다시 열면 새 제안을 볼 수 있어요",
} as const;

function Head({
  icon,
  title,
  description,
}: {
  icon: React.ReactNode;
  title: string;
  description: string;
}) {
  return (
    <SheetHeader className="flex-row items-start gap-3 pr-12">
      {icon}
      <div className="min-w-0 flex-1">
        <SheetTitle className="break-words">{title}</SheetTitle>
        <SheetDescription className="mt-1 break-words">
          {description || `${title} 상세`}
        </SheetDescription>
      </div>
    </SheetHeader>
  );
}

function Notice({ text }: { text: string | null }) {
  return text === null ? null : (
    <p
      role="status"
      data-testid="task-catalog-notice"
      className="px-4 text-sm text-foreground-soft"
    >
      {text}
    </p>
  );
}

/**
 * 「이어서 하기」 카드의 상세 창이다(task-catalog spec REQ8). 같은 일 이름과 멈춘 자리, 「이어 하기」 와 「숨기기」 를 보인다. 로그인과 승인은
 * 여기서 받지 않고 대화의 그 카드로 간다. 이미 풀린 일이면 그 문구를 보이고 단추를 끈다.
 */
export function ResumeDetail({
  card,
  actions,
}: {
  card: ResumeCard;
  actions: CatalogActions;
}) {
  const [now] = useState(() => Date.now());
  const pressing = useRef(false);
  const [busy, setBusy] = useState(false);
  const [settled, setSettled] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  async function press() {
    if (pressing.current) return;
    pressing.current = true;
    setBusy(true);
    setNotice(null);
    try {
      const result = await actions.resume(card);
      if (result !== null) {
        setNotice(result.notice);
        setSettled(result.settled);
      }
    } finally {
      pressing.current = false;
      setBusy(false);
    }
  }

  return (
    <>
      <Head
        icon={<ResumeIcon />}
        title={card.title}
        description={resumeDescription(card, now)}
      />
      <Notice text={notice} />
      <SheetFooter className="flex-row gap-2">
        <Button
          variant="outline"
          className="flex-1"
          disabled={busy || settled}
          onClick={() => actions.hide({ kind: "resume", card })}
        >
          숨기기
        </Button>
        <Button
          className="flex-1"
          disabled={busy || settled}
          onClick={() => void press()}
        >
          이어 하기
        </Button>
      </SheetFooter>
    </>
  );
}

/**
 * 비서의 제안 카드의 상세 창이다(task-catalog spec REQ13). 설명, 「이렇게 할게요」 단계, 「시작하기」, 「숨기기」 를 보인다. 시작하면 서버가
 * 돌려준 목표 글과 단계를 템플릿과 같은 `startText` 로 보낸다.
 */
export function SuggestionDetail({
  card,
  actions,
}: {
  card: SuggestionCard;
  actions: CatalogActions;
}) {
  const pressing = useRef(false);
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState<"gone" | "failed" | null>(null);

  async function press() {
    if (pressing.current) return;
    pressing.current = true;
    setBusy(true);
    setFailed(null);
    try {
      const result = await actions.start(card);
      if (result !== "started") setFailed(result);
    } finally {
      pressing.current = false;
      setBusy(false);
    }
  }

  return (
    <>
      <Head
        icon={<SuggestionIcon category={card.category} />}
        title={card.title}
        description={card.description}
      />
      <div className="flex flex-col gap-4 px-4">
        <StepList steps={card.steps} />
      </div>
      <Notice text={failed === null ? null : START_NOTICES[failed]} />
      <SheetFooter className="flex-row gap-2">
        <Button
          variant="outline"
          className="flex-1"
          disabled={busy || failed === "gone"}
          onClick={() => actions.hide({ kind: "suggestion", card })}
        >
          숨기기
        </Button>
        <Button
          className="flex-1"
          disabled={busy || failed === "gone"}
          onClick={() => void press()}
        >
          시작하기
        </Button>
      </SheetFooter>
    </>
  );
}
