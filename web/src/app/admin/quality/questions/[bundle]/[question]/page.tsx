import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { QualityQuestionDetail } from "@fos/admin/components/admin/quality/quality-question-detail.tsx";
import { EVAL_ID, PUBLIC_ID } from "@fos/admin/lib/quality-api.ts";

export const metadata: Metadata = { title: "품질 · 평가 문항" };

/** 문항 하나다. 주소의 `run` 이 있으면 그 평가의 `attempt` 회차(없으면 첫 회차) 결과를, 없으면 마지막 결과를 펼친다. */
export default async function QualityQuestionPage({
  params,
  searchParams,
}: {
  params: Promise<{ bundle: string; question: string }>;
  searchParams: Promise<{
    run?: string | string[];
    attempt?: string | string[];
  }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();

  const { bundle, question } = await params;
  if (!EVAL_ID.test(bundle) || !EVAL_ID.test(question))
    redirect("/admin/quality/questions");
  const { run, attempt } = await searchParams;

  return (
    <QualityQuestionDetail
      key={`${bundle}/${question}`}
      bundleId={bundle}
      questionId={question}
      runPublicId={typeof run === "string" && PUBLIC_ID.test(run) ? run : null}
      attempt={
        typeof attempt === "string" && /^[1-9]\d{0,3}$/.test(attempt)
          ? Number(attempt)
          : 1
      }
    />
  );
}
