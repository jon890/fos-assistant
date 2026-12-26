import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { QualityExecutionDetail } from "@fos/admin/components/admin/quality-execution-detail.tsx";
import { redirectMemberHome } from "@/lib/me";

export const metadata: Metadata = { title: "품질 · 실행" };

/** 「실행 기록」 의 실패 줄과 평가 대화에서 여는 평가 전용 사용자의 실행 트리다. */
export default async function QualityExecutionPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();

  const { id } = await params;
  if (!/^\d+$/.test(id)) redirect("/admin/quality/runs");

  return <QualityExecutionDetail executionId={Number(id)} origin="runs" />;
}
