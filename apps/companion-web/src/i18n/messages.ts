import type { Locale } from '@smart-notes/shared-schema';

export interface UIMessages {
  appTitle: string;
  subtitle: string;
  companionDock: string;
  companionDockDesc: string;
  liveMirror: string;
  liveMirrorDesc: string;
  cameraDrop: string;
  cameraDropDesc: string;
  languageLabel: string;
  phaseBadge: string;
}

export const MESSAGES: Record<Locale, UIMessages> = {
  ro: {
    appTitle: 'Smart Notes — Companion & Live Mirror',
    subtitle: 'Ecosistem multi-device sincronizat în timp real cu Xiaomi Pad 8 Pro + Focus Pen Pro.',
    companionDock: 'Companion Dock (Mobil)',
    companionDockDesc: 'Paletă de culori, brush-uri, layere și Undo/Redo live pe telefon pentru a elibera ecranul tabletei.',
    liveMirror: 'Live Mirror & Laser Pointer (Desktop)',
    liveMirrorDesc: 'Proiecție în timp real a canvas-ului prin WebSocket CRDT și laser pointer cu fade-out la 2 secunde.',
    cameraDrop: 'Instant Camera Drop',
    cameraDropDesc: 'Fotografiază o pagină sau schiță de pe telefon cu perspective crop direct pe layer-ul activ.',
    languageLabel: 'Limbă',
    phaseBadge: 'Faza 1 — Fundație pregătită pentru Sync & Pairing (Faza 3)',
  },
  en: {
    appTitle: 'Smart Notes — Companion & Live Mirror',
    subtitle: 'Real-time multi-device ecosystem paired with Xiaomi Pad 8 Pro + Focus Pen Pro.',
    companionDock: 'Companion Dock (Mobile)',
    companionDockDesc: 'Live color wheel, brushes, layers, and Undo/Redo on your phone to maximize tablet canvas space.',
    liveMirror: 'Live Mirror & Laser Pointer (Desktop)',
    liveMirrorDesc: 'Real-time WebSocket CRDT canvas mirror with a 2-second fade-out presentation laser pointer.',
    cameraDrop: 'Instant Camera Drop',
    cameraDropDesc: 'Snap photos from your phone with perspective crop straight onto the tablet active layer.',
    languageLabel: 'Language',
    phaseBadge: 'Phase 1 — Foundation ready for CRDT Sync & Pairing (Phase 3)',
  },
};
