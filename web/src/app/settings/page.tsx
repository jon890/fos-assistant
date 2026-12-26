import { redirect } from "next/navigation";
import { auth } from "@/auth";

/** 「설정」 화면이다. 설정 틀이 두 폭 모두 묶음 목록만 그리므로 본문은 없다(docs/features/platform/ui-redesign/spec.md 의 REQ8). */
export default async function SettingsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return null;
}
