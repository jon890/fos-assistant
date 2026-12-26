import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { PageFrame } from "@/components/ui/page-frame";
import { WorkLogList } from "@/components/work-log/work-log-list";

export const metadata: Metadata = { title: "작업 기록" };

export default async function WorkLogPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");

  return (
    <PageFrame title="작업 기록" back={{ href: "/todo", label: "할 일" }}>
      <WorkLogList />
    </PageFrame>
  );
}
