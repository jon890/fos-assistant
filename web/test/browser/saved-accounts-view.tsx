import { createRoot } from "react-dom/client";
import { SavedAccountsCard } from "@/components/profile/saved-accounts-card";

/** saved-accounts-card.spec.ts 가 서버 없이 띄우는 화면이다. 카드는 제품 코드 그대로이고 서버의 답은 spec 이 `fetch` 를 대신해 준다. */
const root = createRoot(document.getElementById("root")!);
root.render(<SavedAccountsCard />);
Object.assign(window, { leaveScreen: () => root.unmount() });
