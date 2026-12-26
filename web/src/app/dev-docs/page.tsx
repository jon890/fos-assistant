import type { Metadata } from "next";
import { DevDocMarkdown } from "@/components/dev-docs/markdown";
import { DevDocsShell } from "@/components/dev-docs/shell";
import { UnknownRoleNotice } from "@/components/shell/unknown-role-notice";
import { Notice } from "@/components/ui/notice";
import { PageFrame } from "@/components/ui/page-frame";
import { PAGE_HEADS } from "@/lib/page-head";
import { devDocsAccess } from "@/lib/dev-docs/access";
import { getCatalog } from "@/lib/dev-docs/catalog";
import { readRoadmap } from "@/lib/dev-docs/read";
import { sourceCommit } from "@/lib/dev-docs/source";

export const metadata: Metadata = { title: "개발 문서" };

/** 「개발 문서」 의 첫 화면이다. `ADMIN` 만 연다. 처음에 로드맵을 보인다(spec.md 의 DECISION14). */
export default async function DevDocsPage() {
  // 문서 폴더를 읽기 전에 확인한다.
  if ((await devDocsAccess()) === "unknown") return <UnknownRoleNotice />;

  const catalog = await getCatalog();
  if (!catalog) {
    return (
      <PageFrame title={PAGE_HEADS.devDocs.title}>
        <Notice variant="warning">개발 문서를 담지 않고 띄운 서버예요.</Notice>
      </PageFrame>
    );
  }
  const commit = sourceCommit();
  const roadmap = await readRoadmap(catalog);
  return (
    <DevDocsShell catalog={catalog} commit={commit}>
      {roadmap ? (
        <DevDocMarkdown
          markdown={roadmap}
          fromPath="docs/prd.md"
          known={[...catalog.paths]}
          commit={commit}
        />
      ) : (
        <Notice variant="neutral">로드맵이 아직 없어요.</Notice>
      )}
    </DevDocsShell>
  );
}
