FROM node:22-alpine AS base
RUN corepack enable && corepack prepare pnpm@10.33.0 --activate
WORKDIR /workspace

FROM base AS build
ARG NEXT_PUBLIC_API_URL=https://api.smartnotes.example.com
ARG NEXT_PUBLIC_WS_URL=wss://api.smartnotes.example.com
ARG NEXT_PUBLIC_WEB_URL=https://smartnotes.example.com
ENV NEXT_PUBLIC_API_URL=$NEXT_PUBLIC_API_URL \
    NEXT_PUBLIC_WS_URL=$NEXT_PUBLIC_WS_URL \
    NEXT_PUBLIC_WEB_URL=$NEXT_PUBLIC_WEB_URL \
    NEXT_TELEMETRY_DISABLED=1

COPY package.json pnpm-workspace.yaml tsconfig.base.json ./
COPY packages/shared-schema/package.json packages/shared-schema/
COPY apps/companion-web/package.json apps/companion-web/
RUN pnpm install --filter @smart-notes/shared-schema --filter @smart-notes/companion-web

COPY packages/shared-schema packages/shared-schema
COPY apps/companion-web apps/companion-web
RUN pnpm --filter @smart-notes/shared-schema build && pnpm --filter @smart-notes/companion-web build

FROM node:22-alpine AS runtime
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    HOSTNAME=0.0.0.0 \
    PORT=3000

RUN addgroup -S nextjs && adduser -S nextjs -G nextjs
WORKDIR /app

COPY --from=build --chown=nextjs:nextjs /workspace/apps/companion-web/.next/standalone ./
COPY --from=build --chown=nextjs:nextjs /workspace/apps/companion-web/.next/static ./apps/companion-web/.next/static
COPY --from=build --chown=nextjs:nextjs /workspace/apps/companion-web/public ./apps/companion-web/public

USER nextjs
EXPOSE 3000

HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=5 \
  CMD wget -qO- http://127.0.0.1:3000/api/health || exit 1

CMD ["node", "apps/companion-web/server.js"]
