"use client";

import { PageFrame } from "@/components/ui/page-frame";
import { PAGE_HEADS } from "@/lib/page-head";
import { FinishedSection } from "./finished-section";
import { FollowUpSection } from "./follow-up-section";

/**
 * 메인 내비게이션 「할 일」 화면이다. 위쪽은 챙기는 할 일, 아래쪽은 최근 7일의 완료한 일이다(todo-screen 스펙 REQ2, REQ3,
 * 설계 「할 일 화면(PR1)」). 두 절은 따로 읽고 따로 실패한다. 할 일을 바꾼 사건이 오면 두 절이 함께 다시 읽어 끝낸 줄이 오늘 묶음으로 옮겨진다.
 */
export function TodoScreen() {
  return (
    <PageFrame
      title={PAGE_HEADS.todo.title}
      description={PAGE_HEADS.todo.description}
    >
      <div className="flex flex-col gap-8">
        <FollowUpSection />
        <FinishedSection />
      </div>
    </PageFrame>
  );
}
