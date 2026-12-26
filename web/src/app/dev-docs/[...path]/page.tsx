import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { DevDocMarkdown } from "@/components/dev-docs/markdown";
import { DevDocsShell } from "@/components/dev-docs/shell";
import { UnknownRoleNotice } from "@/components/shell/unknown-role-notice";
import { Notice } from "@/components/ui/notice";
import { PageFrame } from "@/components/ui/page-frame";
import { LoadFailure } from "@/components/ui/page-state";
import { PAGE_HEADS } from "@/lib/page-head";
import { devDocsAccess } from "@/lib/dev-docs/access";
import { getCatalog } from "@/lib/dev-docs/catalog";
import { normalizeRepoPath, readDoc } from "@/lib/dev-docs/read";
import { githubFileUrl, sourceCommit } from "@/lib/dev-docs/source";

export const metadata: Metadata = { title: "개발 문서" };

/** 문서 하나다. `ADMIN` 만 열고 목록에 든 경로만 연다(spec.md 의 REQ9). */
export default async function DevDocPage({
  params,
}: {
  params: Promise<{ path: string[] }>;
}) {
  const { path } = await params;
  // 문서 폴더를 읽기 전에 확인한다. 없는 문서인지도 관리자에게만 알린다.
  if ((await devDocsAccess()) === "unknown") return <UnknownRoleNotice />;

  const catalog = await getCatalog();
  if (!catalog) {
    return (
      <PageFrame title={PAGE_HEADS.devDocs.title}>
        <Notice variant="warning">개발 문서를 담지 않고 띄운 서버예요.</Notice>
      </PageFrame>
    );
  }
  const repoPath = normalizeRepoPath(path);
  if (!repoPath || !catalog.paths.has(repoPath)) notFound();
  const commit = sourceCommit();

  let doc: Awaited<ReturnType<typeof readDoc>>;
  try {
    doc = await readDoc(repoPath, catalog);
  } catch {
    return (
      <DevDocsShell catalog={catalog} commit={commit} currentPath={repoPath}>
        <LoadFailure message="문서를 불러오지 못했어요." />
      </DevDocsShell>
    );
  }
  if (!doc) notFound();

  return (
    <DevDocsShell catalog={catalog} commit={commit} currentPath={doc.path}>
      <p className="mb-3 flex flex-wrap justify-between gap-2 text-xs text-muted-foreground">
        <span className="font-mono">{doc.path}</span>
        <a
          href={githubFileUrl(doc.path, commit)}
          target="_blank"
          rel="noopener noreferrer"
          className="underline underline-offset-2"
        >
          GitHub 에서 보기
        </a>
      </p>
      <DevDocMarkdown
        markdown={doc.markdown}
        fromPath={doc.path}
        known={[...catalog.paths]}
        commit={commit}
      />
    </DevDocsShell>
  );
}
