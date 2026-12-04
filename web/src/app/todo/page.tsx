import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { TodoScreen } from "@/components/todo/todo-screen";

export const metadata: Metadata = { title: "할 일" };

/** 「할 일」 탭이다. 챙기는 할 일과 최근 7일의 완료한 일은 화면이 열린 뒤 브라우저가 읽는다(todo-screen 스펙 REQ2, REQ3). */
export default async function TodoPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <TodoScreen />;
}
