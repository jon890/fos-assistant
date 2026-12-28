"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@fos/shared/components/ui/table.tsx";
import { ServerReread } from "./server-reread.tsx";
import { readInstructionResult } from "./shared-instruction-editor.tsx";
import { SharedInstructionPreviewButton } from "./shared-instruction-preview.tsx";
import { formatWhen } from "@fos/shared/lib/format.ts";
import {
  fetchSharedInstructions,
  savedByLabel,
  scopeLabel,
  stateLabel,
  type SharedInstruction,
  type SharedInstructionState,
} from "../../lib/shared-instructions-api.ts";

const STATE_VARIANTS: Record<
  SharedInstructionState,
  "outline" | "info" | "warning"
> = {
  DEFAULT: "outline",
  MODIFIED: "info",
  DEFAULT_CHANGED: "warning",
};

/**
 * 관리자 「공통 지침」 의 절 목록이다(docs/features/admin/shared-instructions/design.md 의 「화면(PR2)」).
 *
 * <p>줄 하나만 읽지 못해도 Control Plane 이 목록 전체를 500 `SHARED_INSTRUCTION_UNREADABLE` 로 돌려주므로 그 안내를 실패 칸에 그린다.
 */
export function SharedInstructionList() {
  const [sections, setSections] = useState<SharedInstruction[] | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    void readInstructionResult<SharedInstruction[]>(
      fetchSharedInstructions(),
    ).then((result) => {
      if (!active) return;
      if (result.ok) setSections(result.data);
      else setFailure(result.text);
    });
    return () => {
      active = false;
    };
  }, [attempt]);

  return (
    <PageFrame
      title="공통 지침"
      description="모든 에이전트 실행에 들어가는 공통 지침이에요. 절을 열어 글을 고치고, 이력이나 기본값으로 되돌려요. 고친 글은 모두에게 적용돼요."
      action={
        <ServerReread>
          <SharedInstructionPreviewButton />
        </ServerReread>
      }
    >
      {failure !== null ? (
        <LoadFailure
          message={failure}
          onRetry={() => {
            setFailure(null);
            setSections(null);
            setAttempt((value) => value + 1);
          }}
        />
      ) : sections === null ? (
        <ListSkeleton rows={5} />
      ) : (
        <Table aria-label="공통 지침 절">
          <TableHeader>
            <TableRow>
              <TableHead>절</TableHead>
              <TableHead>넣는 실행</TableHead>
              <TableHead>상태</TableHead>
              <TableHead>마지막으로 고친 사람</TableHead>
              <TableHead>고친 때</TableHead>
              <TableHead className="text-right">글자 수</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {sections.map((section) => (
              <TableRow key={section.key} data-key={section.key}>
                <TableCell>
                  <Link
                    className="-my-2 inline-flex min-h-11 min-w-11 items-center font-medium underline underline-offset-4"
                    prefetch={false}
                    href={`/admin/instructions/${section.key}`}
                  >
                    {section.title}
                  </Link>
                </TableCell>
                <TableCell>{scopeLabel(section.scopes)}</TableCell>
                <TableCell>
                  <Badge variant={STATE_VARIANTS[section.state]}>
                    {stateLabel(section.state)}
                  </Badge>
                </TableCell>
                <TableCell>
                  {savedByLabel(
                    section.lastSavedByName,
                    section.lastSavedAt,
                    section.lastReason,
                  )}
                </TableCell>
                <TableCell>
                  {section.lastSavedAt ? formatWhen(section.lastSavedAt) : "-"}
                </TableCell>
                <TableCell className="text-right tabular-nums">
                  {`${section.body.length.toLocaleString("ko-KR")}자`}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </PageFrame>
  );
}
