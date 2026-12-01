import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { UseCaseList } from "@/components/use-cases/use-case-list";

export const metadata: Metadata = { title: "사용 사례" };

/** 사용 사례 탭이다. 카드는 화면이 열린 뒤 브라우저가 읽는다. */
export default async function UseCasesPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <UseCaseList />;
}
