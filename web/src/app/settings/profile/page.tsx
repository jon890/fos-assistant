import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { MyIdentityCard } from "@/components/profile/my-identity-card";
import { SavedAccountsCard } from "@/components/profile/saved-accounts-card";
import { UserProfileSettings } from "@/components/profile/user-profile-settings";
import { isProfileField } from "@/lib/user-profile";

export const metadata: Metadata = { title: "내 프로필" };

/**
 * 설정의 「내 프로필」 화면이다(docs/features/memory/user-profile/design.md 의 「화면(PR3)」). 아래에 본인 정보와 저장한 계좌 카드를 둔다.
 * `?confirm=<칸 키>` 는 기억 화면 표시에서 온 주소이고 그 칸의 확인을 연다.
 */
export default async function UserProfilePage({
  searchParams,
}: {
  searchParams: Promise<{ confirm?: string | string[] }>;
}) {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  const { confirm } = await searchParams;
  return (
    <>
      <UserProfileSettings
        confirm={isProfileField(confirm) ? confirm : undefined}
      />
      <MyIdentityCard />
      <SavedAccountsCard />
    </>
  );
}
