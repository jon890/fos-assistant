import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { auth } from "@/auth";
import { NotificationList } from "@/components/notification/notification-list";
import { markAllNotificationsRead } from "./actions";

export const metadata: Metadata = { title: "알림" };

/** 지난 알림을 보는 화면이다. 목록은 화면을 연 뒤 브라우저가 읽는다. */
export default async function NotificationsPage() {
  const session = await auth();
  if (!session?.user?.email) redirect("/signin");
  return <NotificationList markAllRead={markAllNotificationsRead} />;
}
