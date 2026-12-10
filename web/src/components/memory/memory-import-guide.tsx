"use client";

import { useEffect, useState } from "react";
import { Button } from "@/components/ui/button";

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

export function MemoryImportGuide() {
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    if (!notice) return;
    const timer = window.setTimeout(() => setNotice(null), 2_000);
    return () => window.clearTimeout(timer);
  }, [notice]);

  async function copyPrompt() {
    try {
      await navigator.clipboard.writeText(MEMORY_EXPORT_PROMPT);
      setNotice("복사했어요");
    } catch {
      setNotice("복사하지 못했어요. 아래 글을 직접 복사해 주세요.");
    }
  }

  return (
    <details className="mb-4 rounded-md border border-border">
      <summary className="cursor-pointer rounded-md px-3 py-2 text-sm font-semibold">
        다른 서비스에서 옮겨 오기
      </summary>
      <div className="space-y-3 px-3 pb-3 text-sm">
        <ol className="list-decimal space-y-1 pl-5">
          <li>아래 프롬프트를 복사해 ChatGPT 같은 서비스에 보내 주세요.</li>
          <li>
            나온 답을 이 비서와의 대화에 붙여 넣고, 끝에 “기억해 줘”를 덧붙여
            보내 주세요.
          </li>
          <li>
            비서가 주제별로 나눠 기억해요. 부를 이름, 사는 지역, 기념일, 직업
            같은 정보는 내 프로필에 넣어요.
          </li>
        </ol>
        <div className="flex flex-wrap items-center gap-2">
          <Button
            type="button"
            variant="outline"
            size="xs"
            onClick={copyPrompt}
          >
            복사
          </Button>
          <span className="text-muted-foreground" role="status">
            {notice}
          </span>
        </div>
        <p className="whitespace-pre-wrap break-words rounded-md bg-muted p-3">
          {MEMORY_EXPORT_PROMPT}
        </p>
      </div>
    </details>
  );
}
