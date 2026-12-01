import { redirect } from "next/navigation";

/**
 * 전의 새 대화 화면 주소다. 대화는 기본 대화 하나라 `/` 로 넘긴다(docs/features/chat/single-chat-ui/spec.md 의 REQ1, DECISION18).
 * 북마크와 홈 화면 앱의 주소가 막다른 길이 되지 않게 둔다. 로그인 확인은 `/` 가 한다.
 */
export default function NewConversationPage() {
  redirect("/");
}
