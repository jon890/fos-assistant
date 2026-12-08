"use client";

import { PageFrame } from "@/components/ui/page-frame";
import { PAGE_HEADS } from "@/lib/page-head";
import { WorkBoard } from "./work-board";

/**
 * 메인 내비게이션 「할 일」 화면이다. 대기, 진행 중, 완료 세 열의 작업 보드다(work-tree 스펙 REQ5, 설계 「보드 화면(PR2)」).
 */
export function TodoScreen() {
  return (
    <PageFrame
      title={PAGE_HEADS.todo.title}
      description={PAGE_HEADS.todo.description}
    >
      <WorkBoard />
    </PageFrame>
  );
}
