import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { QualityChecks } from "@fos/admin/components/admin/quality-checks.tsx";

export const metadata: Metadata = { title: "품질 · 배포 뒤 확인" };

export default async function QualityDeployChecksPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  return <QualityChecks />;
}
