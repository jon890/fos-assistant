import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { ModelAdminPanel } from "@fos/admin/components/admin/model-admin-panel.tsx";

export default async function ModelAdminPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");

  return <ModelAdminPanel />;
}
