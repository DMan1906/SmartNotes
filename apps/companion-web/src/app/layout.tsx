import type { Metadata } from 'next';
import './globals.css';

export const metadata: Metadata = {
  title: 'Smart Notes Companion & Live Mirror',
  description: 'Multi-device Companion Dock and Desktop Live Mirror for Xiaomi Pad 8 Pro',
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="ro" className="dark">
      <body className="min-h-screen antialiased">{children}</body>
    </html>
  );
}
