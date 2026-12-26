import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { ChatPanel } from "@/components/chat-panel";
import { OnboardingStay } from "@/components/profile/onboarding-provider";
import { callContract } from "@/lib/control-plane";
import { roomEntryQuery } from "@/lib/notification";

type PageProps = {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
};

/**
 * 기본 대화를 열어 그 대화 주소로 넘긴다(docs/features/chat/single-chat-ui/spec.md 의 REQ1, DECISION18).
 *
 * <p>처음 열면 Control Plane 이 빈 기본 대화를 만든다. 알림이 붙인 「내 브라우저」·「할 일」 탭 열기 값은 넘길 주소에 옮긴다.
 * 기본 비서가 없는 사용자는 다른 주소로 넘기지 않고 이 자리에서 「비서를 쓸 수 없어요」 안내와 잠긴 입력창을 그린다.
 * 그 밖의 실패는 throw 해서 Next 오류 화면으로 드러낸다.
 */
export default async function HomePage({ searchParams }: PageProps) {
  const session = await auth();
  if (!session?.user?.email) {
    redirect("/signin");
  }
  const result = await callContract("post", "/api/v1/chat/conversations/room");
  if (!result.ok) {
    if (result.code === "AGENT_NOT_FOUND")
      return (
        <>
          <OnboardingStay />
          <ChatPanel initialConversationId={null} />
        </>
      );
    throw new Error(
      `기본 대화를 열지 못했다: ${result.status} ${result.code} ${result.message}`,
    );
  }
  redirect(`/chat/${result.data.id}${roomEntryQuery(await searchParams)}`);
}
