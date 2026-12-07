import Link from "next/link";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { MemoryList } from "@/components/memory/memory-list";
import { PageFrame } from "@/components/ui/page-frame";
import { LoadFailure } from "@/components/ui/page-state";
import { callContract, callControlPlane } from "@/lib/control-plane";
import { warnControlPlane } from "@/lib/control-plane-log";
import { readMe } from "@/lib/me";
import { TaskKnowledgeList } from "@/components/memory/task-knowledge-list";
import type { TaskKnowledgeGroup } from "@/lib/task-knowledge";
import { PAGE_HEADS } from "@/lib/page-head";

export default async function MemoryPage({
  searchParams,
}: {
  searchParams: Promise<{
    memory?: string | string[];
    knowledge?: string | string[];
  }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  const { memory, knowledge } = await searchParams;
  if (typeof knowledge === "string") {
    const tips = await callControlPlane<TaskKnowledgeGroup[]>(
      "/api/v1/task-knowledge",
    );
    return (
      <PageFrame {...PAGE_HEADS.memory}>
        <MemoryNavigation personal={false} />
        {tips.ok ? (
          <TaskKnowledgeList
            groups={tips.data}
            focusId={/^\d+$/.test(knowledge) ? Number(knowledge) : undefined}
            readAt={new Date().toISOString()}
          />
        ) : (
          <LoadFailure message={tips.message} />
        )}
      </PageFrame>
    );
  }
  const [result, collections, me, candidates, forgotten] = await Promise.all([
    callContract("get", "/api/v1/memories"),
    callContract("get", "/api/v1/memory-collections"),
    readMe(),
    callContract("get", "/api/v1/memory/maintenance-candidates"),
    callContract("get", "/api/v1/memories/forget-by-provenance"),
  ]);
  if (!result.ok)
    return (
      <PageFrame {...PAGE_HEADS.memory}>
        <MemoryNavigation personal />
        <LoadFailure message={result.message} />
      </PageFrame>
    );
  const readAt = new Date().toISOString();
  // 영역 이름, 정리 후보, 되돌릴 출처별 지우기를 읽지 못해도 한 목록은 그대로 그린다(docs/features/memory/memory/flow.md 의 「기억 화면」).
  // 화면에는 빠진 것만 보이므로 무엇을 읽지 못했는지 서버 로그에 남긴다.
  for (const [path, read] of [
    ["/api/v1/memory-collections", collections],
    ["/api/v1/memory/maintenance-candidates", candidates],
    ["/api/v1/memories/forget-by-provenance", forgotten],
  ] as const) {
    if (!read.ok)
      warnControlPlane({ stage: "status", path, status: read.status });
  }
  return (
    <PageFrame {...PAGE_HEADS.memory}>
      <MemoryNavigation personal />
      <MemoryList
        initialMemories={result.data}
        initialCandidates={candidates.ok ? candidates.data : []}
        focusMemoryId={
          typeof memory === "string" && /^\d+$/.test(memory)
            ? Number(memory)
            : undefined
        }
        isAdmin={me?.role === "ADMIN"}
        currentUserId={me?.id}
        readAt={readAt}
        collections={collections.ok ? collections.data : []}
        initialForgotten={
          forgotten.ok
            ? {
                ids: forgotten.data.ids ?? [],
                count: forgotten.data.count ?? 0,
              }
            : null
        }
      />
    </PageFrame>
  );
}

function MemoryNavigation({ personal }: { personal: boolean }) {
  return (
    <nav aria-label="기억 분류" className="mb-4 flex flex-wrap gap-2">
      {[
        { current: personal, href: "/memory", label: "나에 대한 것" },
        { current: !personal, href: "/memory?knowledge", label: "작업 지식" },
      ].map(({ current, href, label }) => (
        <Link
          key={href}
          href={href}
          prefetch={false}
          aria-current={current ? "page" : undefined}
          className={
            current
              ? "rounded-md bg-accent px-3 py-2 text-sm font-semibold text-foreground"
              : "rounded-md px-3 py-2 text-sm text-muted-foreground hover:bg-accent"
          }
        >
          {label}
        </Link>
      ))}
    </nav>
  );
}
