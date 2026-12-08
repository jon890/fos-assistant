import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { UseCaseList } from "@/components/use-cases/use-case-list";

export const metadata: Metadata = { title: "맡길 일" };

/** 맡길 일 탭이다(task-catalog spec REQ1). 주소는 옛 `/use-cases` 그대로다(task-catalog design DECISION13). 카드는 화면이 열린 뒤 브라우저가 읽는다. */
export default async function UseCasesPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <UseCaseList />;
}
