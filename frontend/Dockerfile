FROM node:26-alpine AS build
WORKDIR /build
COPY package.json package-lock.json ./
# TypeScript and Vite come with an optional package for each platform. npm says nothing if its download
# fails, so start both here. Otherwise Docker would keep the broken layer and every build would fail.
RUN npm ci && npx tsc --version && npx vite --version
COPY . .
RUN npm run build

# Caddy serves the files and passes /api to the backend, so production needs no other web server.
FROM caddy:2-alpine
# Caddy keeps the HTTPS certificates in /data.
RUN addgroup -S caddy && adduser -S -G caddy caddy && chown -R caddy:caddy /data /config
COPY Caddyfile /etc/caddy/Caddyfile
COPY --from=build /build/dist /srv
USER caddy
