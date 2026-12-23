FROM node:26-alpine AS build
WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

# Caddy serves the files and passes /api to the backend, so production needs no other web server.
FROM caddy:2-alpine
# Caddy keeps the HTTPS certificates in /data.
RUN addgroup -S caddy && adduser -S -G caddy caddy && chown -R caddy:caddy /data /config
COPY Caddyfile /etc/caddy/Caddyfile
COPY --from=build /build/dist /srv
USER caddy
