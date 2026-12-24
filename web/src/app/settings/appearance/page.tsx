import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { AppearanceSettings } from "@/components/settings/appearance-settings";

export const metadata: Metadata = { title: "화면 모양" };

/** 설정의 "화면 모양" 화면이다(docs/features/platform/ui-redesign/spec.md 의 REQ4). */
export default async function AppearanceSettingsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <AppearanceSettings />;
}
