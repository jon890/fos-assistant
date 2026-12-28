"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { formatWhen } from "@fos/shared/lib/format.ts";
import { Input } from "@fos/shared/components/ui/input.tsx";
import { Label } from "@fos/shared/components/ui/label.tsx";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import {
  fetchInstructions,
  INSTRUCTION_KINDS,
  readInstructionResult,
  type Instruction,
  type InstructionList,
} from "../../lib/instructions-api.ts";
import { savedByLabel } from "../../lib/shared-instructions-api.ts";
import { ServerReread } from "./server-reread.tsx";
import { SharedInstructionPreviewButton } from "./shared-instruction-preview.tsx";

export function SharedInstructionList() {
  const [result, setResult] = useState<Awaited<
    ReturnType<typeof readInstructionResult<InstructionList>>
  > | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    void readInstructionResult<InstructionList>(fetchInstructions()).then(
      (loaded) => {
        if (active) setResult(loaded);
      },
    );
    return () => {
      active = false;
    };
  }, [attempt]);

  return (
    <PageFrame
      title="지시문"
      description="저장한 지시문은 모든 그룹의 다음 실행부터 적용돼요."
      action={
        <ServerReread>
          <SharedInstructionPreviewButton />
        </ServerReread>
      }
    >
      {result === null ? (
        <ListSkeleton rows={5} />
      ) : result.ok ? (
        <InstructionGroups instructions={result.data.instructions} />
      ) : (
        <LoadFailure
          message={result.text}
          onRetry={() => {
            setResult(null);
            setAttempt((value) => value + 1);
          }}
        />
      )}
    </PageFrame>
  );
}

const KINDS = Object.keys(INSTRUCTION_KINDS) as Instruction["kind"][];

function InstructionGroups({
  instructions,
}: {
  instructions: readonly Instruction[];
}) {
  const [query, setQuery] = useState("");
  const [kind, setKind] = useState("");
  const search = query.trim().toLowerCase();
  const shown = instructions.filter(
    (instruction) =>
      (!kind || instruction.kind === kind) &&
      [instruction.title, instruction.body, instruction.key].some((value) =>
        value.toLowerCase().includes(search),
      ),
  );

  return (
    <div className="space-y-5">
      <div className="grid gap-3 sm:grid-cols-[12rem_1fr]">
        <div className="space-y-2">
          <Label htmlFor="instruction-kind">종류</Label>
          <select
            id="instruction-kind"
            value={kind}
            onChange={(event) => setKind(event.target.value)}
            className="h-11 w-full rounded-md border border-input bg-background px-3 text-sm"
          >
            <option value="">모든 종류</option>
            {KINDS.map((value) => (
              <option key={value} value={value}>
                {INSTRUCTION_KINDS[value]}
              </option>
            ))}
          </select>
        </div>
        <div className="space-y-2">
          <Label htmlFor="instruction-search">지시문 찾기</Label>
          <Input
            id="instruction-search"
            type="search"
            placeholder="이름, 본문, 코드의 이름"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
          />
        </div>
      </div>
      {shown.length === 0 ? (
        <p role="status" className="text-sm text-muted-foreground">
          지시문을 찾지 못했어요.
        </p>
      ) : (
        KINDS.map((value) => {
          const group = shown.filter((item) => item.kind === value);
          if (group.length === 0) return null;
          return (
            <section
              key={value}
              aria-label={INSTRUCTION_KINDS[value]}
              className="space-y-2"
            >
              <h2 className="font-semibold">{INSTRUCTION_KINDS[value]}</h2>
              <ul className="divide-y divide-border rounded-md border border-border">
                {group.map((item) => (
                  <InstructionRow key={item.key} item={item} />
                ))}
              </ul>
            </section>
          );
        })
      )}
    </div>
  );
}

function InstructionRow({ item }: { item: Instruction }) {
  return (
    <li className="space-y-1 px-3 py-2 text-sm">
      <Link
        prefetch={false}
        href={`/admin/instructions/${encodeURIComponent(item.key)}`}
        className="inline-flex min-h-11 min-w-11 items-center font-medium underline underline-offset-4"
      >
        {item.title}
      </Link>
      <dl className="flex flex-wrap gap-x-5 gap-y-1 text-muted-foreground">
        <div>
          <dt className="sr-only">쓰는 실행</dt>
          <dd>{item.usedBy}</dd>
        </div>
        <div>
          <dt className="sr-only">글자 수</dt>
          <dd>{item.chars.toLocaleString("ko-KR")}자</dd>
        </div>
        <div>
          <dt className="sr-only">마지막으로 고친 사람</dt>
          <dd>
            {savedByLabel(
              item.lastSavedByName,
              item.lastSavedAt,
              item.lastReason,
            )}
          </dd>
        </div>
        <div>
          <dt className="sr-only">마지막으로 고친 때</dt>
          <dd>{formatWhen(item.lastSavedAt)}</dd>
        </div>
        <div
          className={
            item.changedGuards > 0 ? "font-medium text-warning" : undefined
          }
        >
          <dt className="inline">바뀐 보호 문장</dt>{" "}
          <dd className="inline">{item.changedGuards}개</dd>
        </div>
      </dl>
    </li>
  );
}
