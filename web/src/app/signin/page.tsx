import { connection } from "next/server";
import Link from "next/link";
import { signIn } from "@/auth";
import { appName } from "@/lib/app-name";
import { safeNextPath } from "@/lib/push-open";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";

export default async function SignInPage({
  searchParams,
}: {
  searchParams: Promise<{ next?: string | string[] }>;
}) {
  // 앱 이름은 실행할 때의 환경에서 읽는다. 빌드할 때 굳지 않게 요청마다 그린다.
  await connection();
  const name = appName();
  // 로그인 뒤 돌아갈 곳이다. 푸시 열기 주소만 이 값을 붙여 보낸다(docs/features/proactive/attention/spec.md 의 DECISION23).
  const redirectTo = safeNextPath((await searchParams).next);
  return (
    <section className="grid min-h-full place-items-center">
      <Card className="w-full max-w-sm items-center gap-0 bg-card p-6 text-center shadow-sm sm:p-8">
        <span
          aria-hidden="true"
          // 한 번만 쓰는 머리글자 표시다. 흐린 바탕의 원 안에 글자를 가운데 두는 배치라 부품으로 모으지 않는다.
          className="flex h-12 w-12 items-center justify-center rounded-full bg-muted text-lg font-semibold text-foreground"
        >
          {Array.from(name)[0]?.toUpperCase()}
        </span>
        <h1 className="mt-4 text-2xl font-semibold">{name}</h1>
        <p className="mt-2 leading-6 text-muted-foreground">
          등록된 Google 계정으로 로그인해 주세요.
        </p>
        <form
          className="mt-6 w-full"
          action={async () => {
            "use server";
            await signIn("google", { redirectTo });
          }}
        >
          <Button type="submit" className="w-full">
            Google 계정으로 로그인
          </Button>
        </form>
        <Button asChild variant="link" className="mt-3 text-foreground">
          <Link href="/privacy" prefetch={false}>
            데이터 보관 안내
          </Link>
        </Button>
      </Card>
    </section>
  );
}
