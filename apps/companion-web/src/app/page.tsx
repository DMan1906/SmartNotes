'use client';

import type { Locale } from '@smart-notes/shared-schema';
import { useState } from 'react';
import { MESSAGES } from '@/i18n/messages';

export default function HomePage() {
  const [locale, setLocale] = useState<Locale>('ro');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [authStatus, setAuthStatus] = useState<string | null>(null);
  const t = MESSAGES[locale];
  const apiBase = process.env.NEXT_PUBLIC_SYNC_API_URL ?? 'http://localhost:4000';

  async function handleQuickLogin(e: React.FormEvent) {
    e.preventDefault();
    setAuthStatus('Se autentifică...');
    try {
      const res = await fetch(`${apiBase}/api/v1/auth/login`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ email: email.trim(), password, device_name: 'Companion Web' }),
      });
      if (!res.ok) {
        setAuthStatus(`Autentificare eșuată (HTTP ${res.status})`);
        return;
      }
      const data = (await res.json()) as { access_token: string; user: { email: string } };
      localStorage.setItem('smartnotes_access_token', data.access_token);
      setAuthStatus(`Conectat ca ${data.user.email} ✓`);
    } catch {
      setAuthStatus('Server indisponibil — verifică NEXT_PUBLIC_SYNC_API_URL');
    }
  }

  return (
    <main className="mx-auto flex min-h-screen max-w-5xl flex-col justify-between px-6 py-10">
      <div>
        {/* Brand Navbar */}
        <header className="flex flex-wrap items-center justify-between gap-4 border-b border-white/10 pb-6">
          <div className="flex items-center gap-4">
            <img
              src="/icon.svg"
              alt="Smart Notes Logo"
              width={48}
              height={48}
              className="h-12 w-12 rounded-2xl border border-violet-500/30 shadow-lg shadow-violet-500/10"
            />
            <div>
              <span className="inline-flex items-center rounded-full border border-violet-500/40 bg-violet-500/15 px-3 py-0.5 text-[11px] font-medium text-violet-300">
                {t.phaseBadge}
              </span>
              <h1 className="mt-1.5 text-2xl font-semibold tracking-tight text-slate-50 sm:text-3xl">
                {t.appTitle}
              </h1>
              <p className="mt-1 max-w-2xl text-xs text-slate-400 sm:text-sm">{t.subtitle}</p>
            </div>
          </div>

          <div className="flex items-center gap-2 rounded-xl border border-white/10 bg-white/5 p-1">
            <span className="px-2 text-xs text-slate-400">{t.languageLabel}:</span>
            {(['ro', 'en'] as const).map((lang) => (
              <button
                key={lang}
                type="button"
                onClick={() => setLocale(lang)}
                className={`rounded-lg px-3 py-1 text-xs font-semibold uppercase transition ${
                  locale === lang
                    ? 'bg-violet-500 text-white shadow-sm'
                    : 'text-slate-300 hover:bg-white/10'
                }`}
              >
                {lang}
              </button>
            ))}
          </div>
        </header>

        {/* Feature Cards */}
        <section className="mt-10 grid gap-6 md:grid-cols-3">
          {[
            { title: t.companionDock, desc: t.companionDockDesc, href: '/companion' },
            { title: t.liveMirror, desc: t.liveMirrorDesc, href: '/mirror' },
            { title: t.cameraDrop, desc: t.cameraDropDesc, href: '/companion' },
          ].map((card) => (
            <a
              key={card.title}
              href={card.href}
              className="block rounded-2xl border border-white/10 bg-[#181A22]/80 p-6 backdrop-blur-md transition hover:border-violet-500/60"
            >
              <div className="mb-3 h-2 w-10 rounded-full bg-gradient-to-r from-violet-500 to-sky-400" />
              <h2 className="text-lg font-medium text-slate-100">{card.title}</h2>
              <p className="mt-2 text-sm leading-relaxed text-slate-400">{card.desc}</p>
            </a>
          ))}
        </section>

        {/* Unified Multi-Device Account Login Card */}
        <section className="mt-10 rounded-2xl border border-white/10 bg-[#151722]/90 p-6">
          <div className="flex items-center gap-3">
            <img src="/icon.svg" alt="Smart Notes" width={32} height={32} className="h-8 w-8 rounded-lg" />
            <div>
              <h2 className="text-base font-semibold text-white">Cont Unic Smart Notes (Telefon + Tabletă + Web)</h2>
              <p className="text-xs text-slate-400">
                Autentifică-te pentru sincronizare CRDT, Companion Dock și Live Mirror prin Dokploy.
              </p>
            </div>
          </div>
          <form onSubmit={handleQuickLogin} className="mt-4 grid gap-3 sm:grid-cols-3">
            <input
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="Email cont Smart Notes"
              required
              className="rounded-xl border border-white/10 bg-black/40 px-3 py-2 text-sm text-white placeholder:text-slate-500"
            />
            <input
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Parolă"
              required
              className="rounded-xl border border-white/10 bg-black/40 px-3 py-2 text-sm text-white placeholder:text-slate-500"
            />
            <button
              type="submit"
              className="rounded-xl bg-violet-600 px-4 py-2 text-sm font-semibold text-white transition hover:bg-violet-500"
            >
              Autentificare Web
            </button>
          </form>
          {authStatus && <p className="mt-2 text-xs text-sky-400">{authStatus}</p>}
        </section>
      </div>
    </main>
  );
}
