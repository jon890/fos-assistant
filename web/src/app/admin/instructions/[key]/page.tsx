import type { Metadata } from "next";
import { notFound, redirect } from "next/navigation";
import { auth } from "@/auth";
import { redirectMemberHome } from "@/lib/me";
import { SECTION_KEY } from "@fos/admin/lib/shared-instructions-api.ts";
import { SharedInstructionEditor } from "@fos/admin/components/admin/shared-instruction-editor.tsx";

export const metadata: Metadata = { title: "공통 지침" };

export default async function SharedInstructionPage({
  params,
}: {
  params: Promise<{ key: string }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  const { key } = await params;
  if (!SECTION_KEY.test(key)) notFound();
  return <SharedInstructionEditor sectionKey={key} />;
}
