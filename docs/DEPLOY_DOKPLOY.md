# Ghid Deploy Production în Dokploy (`docs/DEPLOY_DOKPLOY.md`)

Acest ghid configurează întregul ecosistem **Smart Notes** (`companion-web`, `sync-backend`, `ai-worker`, `postgres` cu `pgvector`, `redis` + stocare S3 externă) pe un VPS administrat cu **Dokploy** și **Traefik SSL/WSS automat**.

---

## 1. Creare Proiect Compose în Dokploy
1. Intră în panoul **Dokploy** → **Projects** → **Create Project** (ex. `SmartNotes`).
2. Adaugă un serviciu nou de tip **Compose** → conectează repository-ul GitHub `DMan1906/SmartNotes` (branch `main`).
3. La **Compose Path**, setează exact:
   ```text
   infra/docker-compose.dokploy.yml
   ```
4. Verifică că pe VPS există rețeaua standard Traefik/Dokploy `dokploy-network` (creată implicit de Dokploy; dacă lipsește: `docker network create dokploy-network`).

---

## 2. Configurare Environment Variables
Copiază conținutul din [`infra/.env.dokploy.example`](../infra/.env.dokploy.example) în tab-ul **Environment** din Dokploy și completează valorile tale reale:
- `POSTGRES_PASSWORD` & `DATABASE_URL` (cu aceeași parolă)
- `JWT_SECRET` (minim 32 caractere aleatorii, ex. `openssl rand -hex 32`)
- **Stocare S3 externă** (Alarik / Cloudflare R2 / MinIO extern / AWS S3):
  - `S3_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_REGION`, `S3_FORCE_PATH_STYLE=true`
  - *(Dacă vrei temporar un MinIO local în același stack, adaugă `COMPOSE_PROFILES=local-s3` și `S3_ENDPOINT=http://minio:9000`.)*
- **LLM & AI:** `LLM_API_BASE_URL`, `LLM_API_KEY`, `LLM_VISION_MODEL`, `LLM_TEXT_MODEL`
- **Domenii publice:** `PUBLIC_WEB_URL`, `PUBLIC_API_URL`, `PUBLIC_WS_URL`, `CORS_ORIGINS`

---

## 3. Mapare Domenii & SSL/WSS automat (Tab-ul „Domains” din Dokploy)
`docker-compose.dokploy.yml` **nu deschide porturi hardcodate pe host** — Traefik rutează traficul direct prin `dokploy-network` și emite certificate Let's Encrypt automat:

| Serviciu Compose | Domeniu sugerat | Container Port | HTTPS / Let's Encrypt | Note |
|---|---|---|---|---|
| `companion-web` | `notes.domeniul-tau.ro` | **`3000`** | Activ (Let's Encrypt) | Next.js standalone + Companion Dock + Live Mirror |
| `sync-backend` | `api.notes.domeniul-tau.ro` | **`4000`** | Activ (Let's Encrypt) | REST `/api/v1/*` + WebSocket `wss://` (`/ws/sync/*`, `/ws/pair/*`) |
| `ai-worker` | *(intern — recomandat fără domeniu public)* | **`8000`** | Opțional / protejat | Apelat intern de `sync-backend` prin `http://ai-worker:8000` |

> **WebSockets (`wss://`):** Traefik suportă upgrade-ul HTTP → WebSocket automat, iar `sync-backend` are `trustProxy: true` activat pentru header-ele `X-Forwarded-Proto` / `X-Forwarded-For`.

---

## 4. Deploy & Verificare Healthchecks
1. Apasă **Deploy** în Dokploy.
2. După pornirea containerelor (toate depind de `condition: service_healthy`), verifică endpoint-urile:
   ```bash
   curl -fsS https://notes.domeniul-tau.ro/api/health
   curl -fsS https://api.notes.domeniul-tau.ro/health
   ```
   Răspuns așteptat pentru `sync-backend`: `{"status":"ok", ...}` cu PostgreSQL, Redis și S3 conectate.

---

## 5. Conectarea Aplicației Android (Xiaomi Pad 8 Pro & Telefon)
1. Deschide **Smart Notes** → **Setări** (sau tab-ul **Cont / Setări** pe telefon).
2. În secțiunea **Cloud & Sync**, introdu URL-ul backend-ului din Dokploy:
   ```text
   https://api.notes.domeniul-tau.ro
   ```
3. Apasă **`Testează conexiunea`** pentru a verifica instant `/health` și statusul sesiunii autentificate.
4. Autentifică-te în același cont pe tabletă, telefon și Web pentru sincronizare CRDT + S3 automată.
