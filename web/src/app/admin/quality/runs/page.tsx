import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { QualityRuns } from "@fos/admin/components/admin/quality/quality-runs.tsx";

export const metadata: Metadata = { title: "품질 · 실행 기록" };

export default async function QualityRunsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  return <QualityRuns />;
}
