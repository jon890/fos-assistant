import type { Metadata } from "next";
import Link from "next/link";
import { redirect } from "next/navigation";
import { Suspense } from "react";
import { auth } from "@/auth";
import { MyFiles } from "@/components/files/my-files";
import { PageFrame } from "@/components/ui/page-frame";
import { ListSkeleton } from "@/components/ui/page-state";
import { PAGE_HEADS } from "@/lib/page-head";

export const metadata: Metadata = { title: "파일 공간" };

/**
 * 「파일 공간」 이다. 「내 파일」 을 먼저 보이고, 「에이전트 작업 폴더」 는 링크로 들어간다(스펙 workspace REQ9).
 * 「내 파일」 은 최근 사진과 파일을 한 화면에 두고, 주소의 `view=photos` 는 사진 전체를 연다(스펙 ui-redesign REQ13).
 */
export default async function FilesPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  // 목록은 서버에서 읽지 않는다. 실패와 다시 읽기를 브라우저가 다룬다.
  return (
    <PageFrame
      {...PAGE_HEADS.files}
      action={
        <Link
          href="/files/workspace"
          prefetch={false}
          className="touch-area text-sm underline underline-offset-4"
        >
          에이전트 작업 폴더
        </Link>
      }
    >
      {/* 주소의 `view` 와 `item` 을 useSearchParams 로 읽으므로 Suspense 로 감싼다. */}
      <Suspense fallback={<ListSkeleton />}>
        <MyFiles />
      </Suspense>
    </PageFrame>
  );
}
