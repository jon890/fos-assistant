import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { QualityOperations } from "@fos/admin/components/admin/quality/quality-operations.tsx";

export const metadata: Metadata = { title: "품질 · 운영 지표" };

export default async function QualityOperationsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  return <QualityOperations />;
}
