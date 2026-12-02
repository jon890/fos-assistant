import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { AiSubscriptionSettings } from "@/components/settings/ai-subscription-settings";

export const metadata: Metadata = { title: "AI 구독" };

/** 설정의 「AI 구독」 화면이다(docs/features/admin/claude-subscription/spec.md 의 REQ2). */
export default async function AiSubscriptionSettingsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <AiSubscriptionSettings />;
}
