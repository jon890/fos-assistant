import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { QualityEvalConversation } from "@fos/admin/components/admin/quality-eval-conversation.tsx";
import { redirectMemberHome } from "@/lib/me";
import { PUBLIC_ID } from "@fos/admin/lib/quality-api.ts";

export const metadata: Metadata = { title: "품질 · 평가 대화" };

/** 평가 기록에서 여는 평가 전용 사용자의 대화다. 실패 문항과 사람 비교 문항의 답을 읽는다. */
export default async function QualityConversationPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();

  const { id } = await params;
  if (!PUBLIC_ID.test(id)) redirect("/admin/quality/runs");

  return <QualityEvalConversation publicId={id} />;
}
