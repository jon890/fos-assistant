import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { QualityQuestions } from "@fos/admin/components/admin/quality/quality-questions.tsx";

export const metadata: Metadata = { title: "품질 · 문항" };

export default async function QualityQuestionsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  return <QualityQuestions />;
}
