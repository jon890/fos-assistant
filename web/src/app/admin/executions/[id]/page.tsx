import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { AdminExecutionDetail } from "@fos/admin/components/admin/admin-execution-detail.tsx";
import { redirectMemberHome } from "@/lib/me";

export default async function AdminExecutionPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const session = await auth();
  if (!session?.user?.email) {
    redirect("/signin");
  }
  await redirectMemberHome();

  const { id } = await params;
  if (!/^\d+$/.test(id)) {
    redirect("/admin/usage");
  }

  return (
    <div className="mx-auto w-full max-w-5xl">
      <AdminExecutionDetail executionId={Number(id)} />
    </div>
  );
}
