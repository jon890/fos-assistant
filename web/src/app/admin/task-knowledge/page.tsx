import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { TaskKnowledgeAdmin } from "@fos/admin/components/admin/task-knowledge-admin.tsx";

export const metadata: Metadata = { title: "작업 지식" };

export default async function TaskKnowledgeAdminPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  return (
    <div className="mx-auto max-w-6xl space-y-5">
      <h1 className="text-xl font-semibold">작업 지식</h1>
      <TaskKnowledgeAdmin />
    </div>
  );
}
