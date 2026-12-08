import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { TodoScreen } from "@/components/todo/todo-screen";

export const metadata: Metadata = { title: "할 일" };

/** 「할 일」 탭이다. 보드의 세 열은 화면이 열린 뒤 브라우저가 읽는다(work-tree 스펙 REQ5). */
export default async function TodoPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <TodoScreen />;
}
