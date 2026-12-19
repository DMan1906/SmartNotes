FROM node:22-alpine AS base
RUN corepack enable && corepack prepare pnpm@10.33.0 --activate
WORKDIR /workspace

FROM base AS build
COPY package.json pnpm-workspace.yaml tsconfig.base.json ./
COPY packages/shared-schema/package.json packages/shared-schema/
COPY services/sync-backend/package.json services/sync-backend/
RUN pnpm install --filter @smart-notes/shared-schema --filter @smart-notes/sync-backend

COPY packages/shared-schema packages/shared-schema
COPY services/sync-backend services/sync-backend
RUN pnpm --filter @smart-notes/shared-schema build && pnpm --filter @smart-notes/sync-backend build

FROM node:22-alpine AS runtime
ENV NODE_ENV=production
RUN addgroup -S smartnotes && adduser -S smartnotes -G smartnotes
WORKDIR /workspace

COPY --from=build --chown=smartnotes:smartnotes /workspace/node_modules ./node_modules
COPY --from=build --chown=smartnotes:smartnotes /workspace/packages/shared-schema/package.json ./packages/shared-schema/
COPY --from=build --chown=smartnotes:smartnotes /workspace/packages/shared-schema/dist ./packages/shared-schema/dist
COPY --from=build --chown=smartnotes:smartnotes /workspace/services/sync-backend/package.json ./services/sync-backend/
COPY --from=build --chown=smartnotes:smartnotes /workspace/services/sync-backend/node_modules ./services/sync-backend/node_modules
COPY --from=build --chown=smartnotes:smartnotes /workspace/services/sync-backend/dist ./services/sync-backend/dist

WORKDIR /workspace/services/sync-backend
USER smartnotes
EXPOSE 4000

HEALTHCHECK --interval=10s --timeout=5s --start-period=15s --retries=5 \
  CMD wget -qO- http://127.0.0.1:4000/health || exit 1

CMD ["node", "dist/server.js"]
