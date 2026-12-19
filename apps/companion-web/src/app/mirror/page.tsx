'use client';

import { useEffect, useRef, useState } from 'react';

interface LaserDot {
  x: number;
  y: number;
  color: string;
  createdAt: number;
  ttlMs: number;
}

/**
 * Desktop Live Mirror & Second Screen Viewer:
 * Renders real-time strokes from Xiaomi Pad 8 Pro + temporary Laser Pointer with 2-second fade-out.
 */
export default function LiveMirrorPage() {
  const [pairingCode, setPairingCode] = useState('');
  const [token, setToken] = useState('');
  const [connected, setConnected] = useState(false);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const laserTrailRef = useRef<LaserDot[]>([]);
  const wsRef = useRef<WebSocket | null>(null);

  const apiBase = process.env.NEXT_PUBLIC_SYNC_API_URL ?? 'http://localhost:4000';
  const wsBase = process.env.NEXT_PUBLIC_SYNC_WS_URL ?? 'ws://localhost:4000';

  useEffect(() => {
    let rafId = 0;
    const renderLoop = () => {
      const canvas = canvasRef.current;
      if (canvas) {
        const ctx = canvas.getContext('2d');
        if (ctx) {
          ctx.fillStyle = '#0D0E12';
          ctx.fillRect(0, 0, canvas.width, canvas.height);

          const now = Date.now();
          laserTrailRef.current = laserTrailRef.current.filter(
            (pt) => now - pt.createdAt <= pt.ttlMs,
          );

          for (const pt of laserTrailRef.current) {
            const age = (now - pt.createdAt) / pt.ttlMs;
            const alpha = Math.max(0, 1 - age);
            ctx.beginPath();
            ctx.arc(pt.x, pt.y, 10 * (0.4 + 0.6 * alpha), 0, Math.PI * 2);
            ctx.fillStyle = `rgba(239, 68, 68, ${alpha.toFixed(3)})`;
            ctx.fill();
          }
        }
      }
      rafId = requestAnimationFrame(renderLoop);
    };
    rafId = requestAnimationFrame(renderLoop);
    return () => cancelAnimationFrame(rafId);
  }, []);

  async function connectMirror() {
    const res = await fetch(`${apiBase}/api/v1/sessions/pair/join`, {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        authorization: `Bearer ${token}`,
      },
      body: JSON.stringify({ pairing_code: pairingCode.trim() }),
    });
    if (!res.ok) return;
    const data = (await res.json()) as { ws_path: string };
    const ws = new WebSocket(`${wsBase}${data.ws_path}?token=${encodeURIComponent(token)}&role=mirror`);
    ws.onopen = () => setConnected(true);
    ws.onclose = () => setConnected(false);
    ws.onmessage = (ev) => {
      try {
        const msg = JSON.parse(String(ev.data)) as Record<string, unknown>;
        if (msg.type === 'laser_pointer' && typeof msg.x === 'number' && typeof msg.y === 'number') {
          laserTrailRef.current.push({
            x: msg.x,
            y: msg.y,
            color: typeof msg.color === 'string' ? msg.color : '#EF4444FF',
            createdAt: Date.now(),
            ttlMs: typeof msg.ttl_ms === 'number' ? msg.ttl_ms : 2000,
          });
        }
      } catch {
        // ignore malformed frames
      }
    };
    wsRef.current = ws;
  }

  return (
    <main className="flex min-h-screen flex-col bg-[#0D0E12] p-6">
      <header className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <a href="/" className="shrink-0">
            <img
              src="/icon.svg"
              alt="Smart Notes Logo"
              width={36}
              height={36}
              className="h-9 w-9 rounded-xl border border-violet-500/30"
            />
          </a>
          <div>
            <h1 className="text-xl font-semibold text-white">Live Mirror & Laser Pointer (Desktop)</h1>
            <p className="text-xs text-slate-400">
              {connected ? 'Live Stream Activ (Fade-out Laser: 2s)' : 'Introduceți codul de pairing de pe tabletă'}
            </p>
          </div>
        </div>
        {!connected && (
          <div className="flex items-center gap-2">
            <input
              value={pairingCode}
              onChange={(e) => setPairingCode(e.target.value)}
              placeholder="Cod 6 cifre"
              className="rounded-lg border border-white/10 bg-white/5 px-3 py-1.5 text-xs text-white"
            />
            <input
              value={token}
              onChange={(e) => setToken(e.target.value)}
              placeholder="JWT Token"
              className="rounded-lg border border-white/10 bg-white/5 px-3 py-1.5 text-xs text-white"
            />
            <button
              type="button"
              onClick={connectMirror}
              className="rounded-lg bg-violet-600 px-4 py-1.5 text-xs font-semibold text-white"
            >
              Start Mirror
            </button>
          </div>
        )}
      </header>

      <div className="relative flex-1 overflow-hidden rounded-2xl border border-white/10">
        <canvas
          ref={canvasRef}
          width={1440}
          height={900}
          className="h-full w-full object-contain"
        />
      </div>
    </main>
  );
}
