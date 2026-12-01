import { redirect } from "next/navigation";

/**
 * 전의 「지금 볼 것」 주소다. 그 화면은 기본 대화에 합쳤으므로 `/` 로 넘긴다(docs/features/chat/single-chat-ui/spec.md 의 REQ4,
 * DECISION7, DECISION18). 로그인 확인은 `/` 가 한다.
 */
export default function NowPage() {
  redirect("/");
}
