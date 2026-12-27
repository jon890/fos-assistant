import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { TodoScreen } from "@/components/todo/todo-screen";

export const metadata: Metadata = { title: "예약 작업" };

/** 예약 목록의 주소다. 할 일 화면을 예약 묶음이 보이는 자리에서 연다(docs/features/platform/ui-redesign/spec.md 의 REQ8). */
export default async function TasksPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <TodoScreen tab="progress" openTasks />;
}
