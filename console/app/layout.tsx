import type { Metadata } from "next";
import Link from "next/link";
import "./globals.css";

export const metadata: Metadata = { title: "PayRoute console", description: "Operations console for PayRoute" };

const NAV = [
  { href: "/", label: "Overview" },
  { href: "/gateways", label: "Gateway health" },
  { href: "/payments", label: "Payments" },
  { href: "/incidents", label: "Incidents" },
];

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <body className="min-h-screen font-sans antialiased">
        <header className="border-b border-line bg-surface-1">
          <nav className="mx-auto flex max-w-7xl items-center gap-6 px-6 py-3">
            <Link href="/" className="font-semibold text-ink">PayRoute</Link>
            {NAV.map((n) => (
              <Link key={n.href} href={n.href} className="text-sm text-ink-muted hover:text-ink">{n.label}</Link>
            ))}
            <span className="ml-auto text-xs text-ink-muted">Read-only views · changes only through approved actions</span>
          </nav>
        </header>
        <main className="mx-auto max-w-7xl px-6 py-6">{children}</main>
      </body>
    </html>
  );
}
