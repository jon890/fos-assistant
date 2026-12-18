import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { TodoScreen } from "@/components/todo/todo-screen";
import { todoTabOf } from "@/lib/todo-tab";

export const metadata: Metadata = { title: "할 일" };

/**
 * 「할 일」 탭이다. 「진행 상황」 과 「추천」 두 탭이고 고른 탭은 주소의 `tab` 으로 받는다(task-catalog spec REQ30, DECISION59). 보드와 추천
 * 목록은 화면이 열린 뒤 브라우저가 읽는다(work-tree 스펙 REQ5).
 */
export default async function TodoPage({
  searchParams,
}: {
  searchParams: Promise<{ tab?: string | string[] }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  const { tab } = await searchParams;
  return <TodoScreen tab={todoTabOf(tab)} />;
}
