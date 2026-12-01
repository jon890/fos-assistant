import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { HistoryList } from "@/components/shell/history-list";
import { PageFrame } from "@/components/ui/page-frame";
import { PAGE_HEADS } from "@/lib/page-head";

export const metadata: Metadata = { title: "지난 대화" };

/** 설정의 「지난 대화」 보관함이다(docs/features/chat/single-chat-ui/spec.md 의 REQ2). 목록은 브라우저가 읽는다. */
export default async function HistoryPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return (
    <PageFrame {...PAGE_HEADS.history}>
      <HistoryList />
    </PageFrame>
  );
}
