import type { Metadata } from "next";
import { notFound, redirect } from "next/navigation";
import { auth } from "@/auth";
import { readMe, redirectMemberHome } from "@/lib/me";
import { INSTRUCTION_KEY } from "@fos/admin/lib/instructions-api.ts";
import { SharedInstructionEditor } from "@fos/admin/components/admin/shared-instruction-editor.tsx";

export const metadata: Metadata = { title: "지시문" };

export default async function SharedInstructionPage({
  params,
}: {
  params: Promise<{ key: string }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  await redirectMemberHome();
  const { key } = await params;
  if (!INSTRUCTION_KEY.test(key)) notFound();
  const viewer = await readMe();
  return viewer?.role === "ADMIN" ? (
    <SharedInstructionEditor
      instructionKey={key}
      key={`${viewer.id}:${key}`}
      viewerId={viewer.id}
    />
  ) : null;
}
