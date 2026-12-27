import { createRoot } from "react-dom/client";
import { useAccountCards } from "@/components/chat/use-account-cards";

/** account-card.spec.ts 가 서버 없이 띄우는 화면이다. 카드는 제품 코드 그대로이고 서버의 답은 spec 이 `fetch` 를 대신해 준다. */
const ANSWER = new Set([7]);

function Room() {
  const { list, docked } = useAccountCards("conversation", 0, ANSWER);
  return (
    <>
      {list.forAnswer(7)}
      {docked}
    </>
  );
}

createRoot(document.getElementById("root")!).render(<Room />);
