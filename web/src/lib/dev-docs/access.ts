import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { readMe } from "@/lib/me";

/**
 * 「개발 문서」 의 문이다. 문서 폴더를 읽기 전에 page 마다 부른다. `ADMIN` 만 통과한다(docs/features/platform/ui-redesign/spec.md 의 REQ11).
 *
 * <p>layout 에 두지 않는다. 레이아웃과 page 는 나란히 그려져, 레이아웃이 막아도 page 가 읽은 문서가 응답에 실릴 수 있다.
 * 로그인하지 않았으면 로그인 화면, 관리자가 아니면 대화로 넘긴다. 역할을 읽지 못했으면 넘기지 않고 `unknown` 을 돌려주며,
 * 부른 page 는 문서 대신 안내를 그린다.
 */
export async function devDocsAccess(): Promise<"admin" | "unknown"> {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");

  const me = await readMe();
  if (me === null) return "unknown";
  if (me.role !== "ADMIN") redirect("/");
  return "admin";
}
