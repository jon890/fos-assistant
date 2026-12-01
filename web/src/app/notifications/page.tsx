import { redirect } from "next/navigation";

/**
 * 전의 알림 화면 주소다. 알림 목록은 없어졌고 새 알림은 기본 대화의 알림 줄로 보이므로 `/` 로 넘긴다
 * (docs/features/chat/single-chat-ui/spec.md 의 REQ4, DECISION18). 로그인 확인은 `/` 가 한다.
 */
export default function NotificationsPage() {
  redirect("/");
}
