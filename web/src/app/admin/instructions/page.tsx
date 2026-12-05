import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { SharedInstructionList } from "@fos/admin/components/admin/shared-instruction-list.tsx";

export const metadata: Metadata = { title: "공통 지침" };

export default async function SharedInstructionsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  return <SharedInstructionList />;
}
