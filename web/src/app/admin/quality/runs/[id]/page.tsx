import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { QualityRunDetail } from "@fos/admin/components/admin/quality/quality-run-detail.tsx";
import { PUBLIC_ID } from "@fos/admin/lib/quality-api.ts";

export const metadata: Metadata = { title: "품질 · 평가 실행" };

/** 「실행 기록」 과 도는 중 칸, 문항 화면에서 여는 평가 하나다. */
export default async function QualityRunPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();

  const { id } = await params;
  if (!PUBLIC_ID.test(id)) redirect("/admin/quality/runs");

  return <QualityRunDetail key={id} publicId={id} />;
}
