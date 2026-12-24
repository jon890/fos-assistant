import Link from "next/link";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { MemoryImportGuide } from "@/components/memory/memory-import-guide";
import { MemoryIllustration } from "@/components/memory/memory-illustration";
import { MemoryList } from "@/components/memory/memory-list";
import { PageFrame } from "@/components/ui/page-frame";
import { LoadFailure } from "@/components/ui/page-state";
import { callContract } from "@/lib/control-plane";
import { warnControlPlane } from "@/lib/control-plane-log";
import { readMe } from "@/lib/me";
import { TaskKnowledgeList } from "@/components/memory/task-knowledge-list";
import { PAGE_HEADS } from "@/lib/page-head";

export default async function MemoryPage({
  searchParams,
}: {
  searchParams: Promise<{
    knowledge?: string | string[];
  }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  const { knowledge } = await searchParams;
  if (typeof knowledge === "string") {
    const tips = await callContract("get", "/api/v1/task-knowledge");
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
  const [result, collections, me, forgotten] = await Promise.all([
    callContract("get", "/api/v1/memories"),
    callContract("get", "/api/v1/memory-collections"),
    readMe(),
    callContract("get", "/api/v1/memories/forget-by-provenance"),
  ]);
  if (!result.ok)
    return (
      <PersonalMemoryFrame>
        <LoadFailure message={result.message} />
      </PersonalMemoryFrame>
    );
  const readAt = new Date().toISOString();
  // 영역 이름, 되돌릴 출처별 지우기를 읽지 못해도 한 목록은 그대로 그린다(docs/features/memory/memory/flow.md 의 「기억 화면」).
  // 화면에는 빠진 것만 보이므로 무엇을 읽지 못했는지 서버 로그에 남긴다.
  for (const [path, read] of [
    ["/api/v1/memory-collections", collections],
    ["/api/v1/memories/forget-by-provenance", forgotten],
  ] as const) {
    if (!read.ok)
      warnControlPlane({ stage: "status", path, status: read.status });
  }
  return (
    <PersonalMemoryFrame>
      <MemoryList
        initialMemories={result.data}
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
    </PersonalMemoryFrame>
  );
}

function PersonalMemoryFrame({ children }: { children: React.ReactNode }) {
  return (
    <div className="[&_[data-slot=page-head]]:items-center [&_[data-slot=page-head]>div:first-child]:basis-auto">
      <PageFrame
        title={
          <span className="flex items-center gap-2 text-2xl sm:gap-3 sm:text-3xl">
            <MemoryIllustration className="w-12 sm:w-20" />
            기억
          </span>
        }
        action={<MemoryImportGuide />}
      >
        <MemoryNavigation personal />
        {children}
      </PageFrame>
    </div>
  );
}

function MemoryNavigation({ personal }: { personal: boolean }) {
  return (
    <nav
      aria-label="기억 분류"
      className="mb-5 flex flex-wrap gap-x-6 border-b border-border"
    >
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
              ? "focus-visible:control-focus -mb-px flex min-h-11 items-center border-b-2 border-primary px-1 py-2 text-sm font-semibold text-primary"
              : "focus-visible:control-focus -mb-px flex min-h-11 items-center border-b-2 border-transparent px-1 py-2 text-sm text-muted-foreground hover:text-foreground"
          }
        >
          {label}
        </Link>
      ))}
    </nav>
  );
}
