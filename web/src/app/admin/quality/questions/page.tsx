import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { QualityQuestions } from "@fos/admin/components/admin/quality/quality-questions.tsx";

export const metadata: Metadata = { title: "품질 · 문항" };

/** 주소의 `bundle` 은 문항 화면에서 돌아올 때 고를 묶음이다. 모르는 묶음이면 첫 묶음을 보인다. */
export default async function QualityQuestionsPage({
  searchParams,
}: {
  searchParams: Promise<{ bundle?: string | string[] }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  const { bundle } = await searchParams;
  return (
    <QualityQuestions
      initialBundle={typeof bundle === "string" ? bundle : null}
    />
  );
}
