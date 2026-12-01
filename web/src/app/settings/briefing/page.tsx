import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { BriefingSettings } from "@/components/settings/briefing-settings";

export const metadata: Metadata = { title: "아침 브리핑" };

/** 설정의 「아침 브리핑」 화면이다(docs/features/chat/single-chat-ui/spec.md 의 REQ11). */
export default async function BriefingSettingsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <BriefingSettings />;
}
