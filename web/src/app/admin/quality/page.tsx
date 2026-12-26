import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { QualityOverview } from "@fos/admin/components/admin/quality/quality-overview.tsx";

export const metadata: Metadata = { title: "품질 · 막힌 곳" };

export default async function QualityAdminPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  return <QualityOverview />;
}
