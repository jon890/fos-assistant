import Link from "next/link";

/** 주소의 대화를 찾지 못했을 때 보이는 안내다. */
export function ConversationNotFound() {
  return (
    <section
      data-testid="conversation-not-found"
      className="mx-auto max-w-3xl py-12 text-center"
    >
      <h1 className="text-lg font-semibold">대화를 찾을 수 없어요</h1>
      <Link
        href="/"
        className="touch-area mt-4 inline-block rounded-md bg-muted px-3 py-2 text-sm"
      >
        대화로
      </Link>
    </section>
  );
}
