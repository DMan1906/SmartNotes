'use client';

import type { Locale } from '@smart-notes/shared-schema';
import { useState } from 'react';
import { MESSAGES } from '@/i18n/messages';

export default function HomePage() {
  const [locale, setLocale] = useState<Locale>('ro');
  const t = MESSAGES[locale];

  return (
    <main className="mx-auto flex min-h-screen max-w-5xl flex-col justify-between px-6 py-12">
      <div>
        <header className="flex flex-wrap items-center justify-between gap-4 border-b border-white/10 pb-6">
          <div>
            <span className="inline-flex items-center rounded-full border border-violet-500/40 bg-violet-500/15 px-3 py-1 text-xs font-medium text-violet-300">
              {t.phaseBadge}
            </span>
            <h1 className="mt-3 text-3xl font-semibold tracking-tight text-slate-50">
              {t.appTitle}
            </h1>
            <p className="mt-2 max-w-2xl text-sm text-slate-400">{t.subtitle}</p>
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
              <div className="mb-3 h-2 w-10 rounded-full bg-violet-500" />
              <h2 className="text-lg font-medium text-slate-100">{card.title}</h2>
              <p className="mt-2 text-sm leading-relaxed text-slate-400">{card.desc}</p>
            </a>
          ))}
        </section>
      </div>
    </main>
  );
}
