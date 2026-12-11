FROM node:24-slim AS builder
WORKDIR /build/web
COPY web/package.json web/pnpm-lock.yaml web/pnpm-workspace.yaml ./
# pnpm version pinned by package.json "packageManager".
RUN npm install -g "$(node -p "require('./package.json').packageManager")"
RUN --mount=type=cache,id=pnpm-store,target=/root/.local/share/pnpm/store pnpm install --frozen-lockfile
COPY web/ ./
ENV NEXT_TELEMETRY_DISABLED=1
RUN npm run build

FROM node:24-slim
WORKDIR /app
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    NODE_OPTIONS=--disable-warning=ExperimentalWarning \
    CHAPTERLY_SHARED_DIR=/app/shared \
    CHAPTERLY_DB=/data/chapterly.db \
    PORT=3000 HOSTNAME=0.0.0.0
COPY --from=builder /build/web/.next/standalone ./
COPY --from=builder /build/web/.next/static ./.next/static
COPY --from=builder /build/web/public ./public
# Shared DB module + migrations (the only SQL lives in shared/db.js)
COPY shared shared
# Named volumes copy this dir's ownership on first use, so the node user (1000) can write the DB.
RUN mkdir -p /data && chown node:node /data
# Shown on the Account tab; CI passes the commit (image.yml), local builds say "dev". Last, so it busts no cache.
ARG GIT_SHA=dev
ENV CHAPTERLY_VERSION=$GIT_SHA
USER node
EXPOSE 3000
CMD ["node", "server.js"]
