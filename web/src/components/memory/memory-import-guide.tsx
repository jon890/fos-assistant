"use client";

import { Download } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";

const MEMORY_EXPORT_PROMPT = `저에 대해 알고 있는 정보를 아래 항목별로 빠짐없이 정리해 주세요.

- 기본 정보(부를 이름, 사는 지역, 생일과 기념일 등)
- 가족과 생활
- 일과 기술(직업, 회사, 사용하는 기술 등)
- 진행 중인 프로젝트
- 목표
- 취향과 선호
- 피해야 할 것
- 대화할 때 선호하는 말투

제가 알려 준 사실만 적고 추측은 빼 주세요. 날짜를 아는 사실에는 해당 날짜를 붙여 주세요.
비밀번호, 카드 번호, 주민등록번호 같은 비밀 정보는 적지 말아 주세요.`;

/** 복사 결과를 보여 주는 시간(ms)이다. */
const COPY_NOTICE_MS = 2_000;

type CopyNotice = "copied" | "failed";

const COPY_NOTICE_TEXT: Record<CopyNotice, string> = {
  copied: "복사했어요",
  failed: "복사하지 못했어요. 아래 글을 직접 복사해 주세요.",
};

/**
 * 다른 서비스의 기억을 대화로 옮기는 순서와 프롬프트다.
 * 나에 대한 것 목록 위에만 둔다. 작업 지식은 한 사람의 기억이 아니다.
 */
export function MemoryImportGuide() {
  const [notice, setNotice] = useState<CopyNotice | null>(null);
  const noticeToken = useRef(0);

  useEffect(
    () => () => {
      noticeToken.current += 1;
    },
    [],
  );

  function showNotice(kind: CopyNotice) {
    const token = ++noticeToken.current;
    setNotice(kind);
    window.setTimeout(() => {
      if (noticeToken.current === token) setNotice(null);
    }, COPY_NOTICE_MS);
  }

  async function copyPrompt() {
    try {
      await navigator.clipboard.writeText(MEMORY_EXPORT_PROMPT);
      showNotice("copied");
    } catch {
      showNotice("failed");
    }
  }

  return (
    <Dialog>
      <DialogTrigger asChild>
        <Button
          variant="outline"
          size="sm"
          aria-label="다른 서비스에서 옮겨 오기"
        >
          <Download aria-hidden className="size-4" />
          옮겨 오기
        </Button>
      </DialogTrigger>
      <DialogContent
        className="max-h-[85dvh] overflow-y-auto sm:max-w-lg"
        aria-describedby={undefined}
      >
        <DialogHeader>
          <DialogTitle>다른 서비스에서 옮겨 오기</DialogTitle>
        </DialogHeader>
        <div className="space-y-3">
          <ol className="list-decimal space-y-1 pl-5">
            <li>아래 프롬프트를 복사해 ChatGPT 같은 서비스에 보내 주세요.</li>
            <li>
              {`나온 답을 이 비서와의 대화에 붙여 넣고, 끝에 "기억해 줘"라고 보내 주세요.`}
            </li>
            <li>
              비서가 주제별로 나눠 기억해요. 부를 이름, 사는 지역, 기념일, 직업
              같은 정보는 내 프로필에 넣어요.
            </li>
          </ol>
          <p className="whitespace-pre-wrap break-words rounded-md bg-muted p-3">
            {MEMORY_EXPORT_PROMPT}
          </p>
          <Button
            type="button"
            variant="outline"
            size="xs"
            onClick={() => void copyPrompt()}
          >
            복사
          </Button>
          {notice ? (
            <Notice
              variant={notice === "copied" ? "success" : "error"}
              role="status"
            >
              {COPY_NOTICE_TEXT[notice]}
            </Notice>
          ) : null}
        </div>
      </DialogContent>
    </Dialog>
  );
}
