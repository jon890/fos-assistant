import { notFound, redirect } from "next/navigation";
import { auth } from "@/auth";
import { OwnExecutionDetail } from "@/components/execution/own-execution-detail";

export default async function ExecutionPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const session = await auth();
  if (!session?.user?.email) {
    redirect("/signin");
  }

  const { id } = await params;
  if (!/^\d+$/.test(id)) {
    notFound();
  }

  return (
    <div className="mx-auto w-full max-w-5xl">
      <OwnExecutionDetail executionId={Number(id)} />
    </div>
  );
}
