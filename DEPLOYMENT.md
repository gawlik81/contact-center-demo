# Procedura wdrożenia produkcyjnego – Contact Center SaaS

**Wersja:** 2.0  
**Data:** 2026-04-21  
**Stack:** Spring Boot 4.0 (Java 25) · Angular 21 · PostgreSQL 16 · Redis 7 · RabbitMQ 3.13 · MinIO · ClickHouse · Twilio

---

## Spis treści

### Część A — Wdrożenie demo na Hostinger VPS (zalecane na start)
1. [Co kupić i dlaczego](#1-co-kupić-i-dlaczego)
2. [Architektura single-server](#2-architektura-single-server)
3. [Krok 1 — Zakup VPS i domeny w Hostinger](#3-krok-1--zakup-vps-i-domeny-w-hostinger)
4. [Krok 2 — Konfiguracja DNS](#4-krok-2--konfiguracja-dns)
5. [Krok 3 — Przygotowanie serwera (SSH, Docker, firewall)](#5-krok-3--przygotowanie-serwera-ssh-docker-firewall)
6. [Krok 4 — Klonowanie repozytorium i struktura plików](#6-krok-4--klonowanie-repozytorium-i-struktura-plików)
7. [Krok 5 — Pliki do stworzenia (Dockerfiles, Nginx, Compose)](#7-krok-5--pliki-do-stworzenia-dockerfiles-nginx-compose)
8. [Krok 6 — Zmienne środowiskowe (.env.prod)](#8-krok-6--zmienne-środowiskowe-envprod)
9. [Krok 7 — Certyfikat SSL (Let's Encrypt / Certbot)](#9-krok-7--certyfikat-ssl-lets-encrypt--certbot)
10. [Krok 8 — Budowanie obrazów Docker](#10-krok-8--budowanie-obrazów-docker)
11. [Krok 9 — Uruchomienie systemu](#11-krok-9--uruchomienie-systemu)
12. [Krok 10 — Weryfikacja i smoke tests](#12-krok-10--weryfikacja-i-smoke-tests)
13. [Krok 11 — Inicjalizacja danych (seed)](#13-krok-11--inicjalizacja-danych-seed)
14. [Procedura aktualizacji (re-deploy)](#14-procedura-aktualizacji-re-deploy)
15. [Monitorowanie i logi](#15-monitorowanie-i-logi)
16. [Rozwiązywanie problemów (Troubleshooting)](#16-rozwiązywanie-problemów-troubleshooting)

### Część B — Wdrożenie enterprise (HA, skala produkcyjna)
17. [Wymagania infrastrukturalne HA](#17-wymagania-infrastrukturalne-ha)
18. [Baza danych PostgreSQL (Primary + Replica)](#18-baza-danych-postgresql-primary--replica)
19. [Redis Sentinel](#19-redis-sentinel)
20. [RabbitMQ Cluster](#20-rabbitmq-cluster)
21. [MinIO Distributed](#21-minio-distributed)
22. [Twilio — konfiguracja webhooków](#22-twilio--konfiguracja-webhooków)
23. [Procedura rollback](#23-procedura-rollback)
24. [Checklista bezpieczeństwa produkcyjnego](#24-checklista-bezpieczeństwa-produkcyjnego)

### Część C — Demo lokalne z publicznym adresem (Ubuntu + Docker + ngrok)

25. [Wymagania wstępne](#25-wymagania-wstępne)
26. [Krok 1 — Instalacja ngrok](#26-krok-1--instalacja-ngrok)
27. [Krok 2 — Uwierzytelnienie ngrok](#27-krok-2--uwierzytelnienie-ngrok)
28. [Krok 3 — (Opcjonalne) Statyczna domena ngrok](#28-krok-3--opcjonalne-statyczna-domena-ngrok)
29. [Krok 4 — (Opcjonalne) Plik konfiguracyjny ngrok](#29-krok-4--opcjonalne-plik-konfiguracyjny-ngrok)
30. [Krok 5 — Dostosowanie docker-compose dla lokalnego demo](#30-krok-5--dostosowanie-docker-compose-dla-lokalnego-demo)
31. [Krok 6 — Uruchomienie systemu](#31-krok-6--uruchomienie-systemu)
32. [Krok 7 — Uruchomienie tunelu ngrok](#32-krok-7--uruchomienie-tunelu-ngrok)
33. [Krok 8 — Inicjalizacja danych demo](#33-krok-8--inicjalizacja-danych-demo)
34. [Skróty i codzienne użytkowanie](#34-skróty-i-codzienne-użytkowanie)
35. [Weryfikacja końcowa](#35-weryfikacja-końcowa)
36. [Rozwiązywanie problemów (demo lokalne)](#36-rozwiązywanie-problemów-demo-lokalne)
37. [Porównanie trybów wdrożenia](#37-porównanie-trybów-wdrożenia)

---

# CZĘŚĆ A — Wdrożenie demo na Hostinger VPS

---

## 1. Co kupić i dlaczego

### 1.1 Plan VPS

| Plan | vCPU | RAM | NVMe | Cena/mies. | Ocena |
|------|------|-----|------|-----------|-------|
| KVM 1 | 1 | 4 GB | 50 GB | ~$5 | **Za mały** — ClickHouse sam wymaga ~2 GB |
| **KVM 2** | **2** | **8 GB** | **100 GB** | **~$8** | **Minimum — wystarczy do demo** |
| KVM 4 | 4 | 16 GB | 200 GB | ~$16 | Komfortowy margines, płynne działanie |

**Rekomendacja:** KVM 2 na start; jeśli system będzie prezentowany intensywnie, KVM 4.

> Hostinger → hPanel → VPS → zamów → wybierz **Ubuntu 22.04 LTS** jako system operacyjny.

### 1.2 Domena

Domena zapewnia stały, zapamiętywalny adres (np. `cc-demo.twojafirma.pl`).

- Kup domenę w Hostinger (zakładka **Domeny**) lub użyj własnej z innego rejestratora.
- Cena: ~$10–15/rok za `.pl` lub `.com`.
- Alternatywnie: Hostinger oferuje bezpłatną domenę przy rocznym planie VPS.

---

## 2. Architektura single-server

Wszystkie serwisy działają na jednym hoście Docker. Tylko porty **80** i **443** są dostępne z internetu.

```
Internet
    │
    │  HTTPS :443 / HTTP :80 (redirect)
    ▼
┌─────────────────────────────────────────────────────┐
│  Nginx (reverse proxy + SSL termination)            │
│                                                     │
│  /          → Angular (pliki statyczne z /dist)     │
│  /api/*     → Spring Boot :8080                     │
│  /ws/*      → Spring Boot WebSocket :8080           │
│  /actuator  → blokowane z zewnątrz                  │
└─────────────────────────────────────────────────────┘
    │ (sieć wewnętrzna Docker: cc-network)
    ▼
┌──────────────────────────────────────────────────────────────────┐
│  Spring Boot :8080  ←→  PostgreSQL :5432                        │
│                     ←→  Redis :6379                             │
│                     ←→  RabbitMQ :5672                          │
│                     ←→  MinIO :9000                             │
│                     ←→  ClickHouse :8123                        │
└──────────────────────────────────────────────────────────────────┘
```

**Serwisy NIE mają publicznych portów** — komunikują się wyłącznie przez sieć `cc-network`.  
Frontend serwowany jest jako statyczne pliki przez Nginx (zbudowane `npm run build`).

---

## 3. Krok 1 — Zakup VPS i domeny w Hostinger

1. Zaloguj się na [hostinger.pl](https://hostinger.pl) lub [hostinger.com](https://hostinger.com).
2. **Zamów VPS** → wybierz plan KVM 2 → system operacyjny: **Ubuntu 22.04 LTS**.
3. Ustaw hasło root lub wgraj klucz SSH publiczny (zalecane).
4. **Zamów domenę** (np. `contact-center.twojafirma.pl`) lub dodaj własną.
5. Zapisz **IP serwera VPS** (widoczne w hPanel → VPS → szczegóły).

> Po zamówieniu VPS jest gotowy w ciągu ~5 minut. Zapis DNS potrzebuje do 24h na propagację.

---

## 4. Krok 2 — Konfiguracja DNS

W hPanel Hostinger → **DNS / Strefy DNS** dla wybranej domeny dodaj rekord:

| Typ | Nazwa (Host) | Wartość | TTL |
|-----|-------------|---------|-----|
| A | `@` lub `cc-demo` | `<IP_VPS>` | 300 |

Jeśli chcesz subdomeny (np. `app.twojafirma.pl`):

| Typ | Nazwa | Wartość | TTL |
|-----|-------|---------|-----|
| A | `app` | `<IP_VPS>` | 300 |

Sprawdź propagację DNS:
```bash
# Z dowolnego terminala (lokalnie lub online: dnschecker.org)
nslookup twojadomena.pl
# lub
dig +short twojadomena.pl A
```

Poczekaj aż zwróci IP Twojego VPS zanim przejdziesz do SSL.

---

## 5. Krok 3 — Przygotowanie serwera (SSH, Docker, firewall)

### 5.1 Połączenie SSH

```bash
ssh root@<IP_VPS>
# lub z kluczem:
ssh -i ~/.ssh/id_rsa root@<IP_VPS>
```

### 5.2 Aktualizacja systemu

```bash
apt update && apt upgrade -y
apt install -y curl git unzip htop nano ufw
```

### 5.3 Instalacja Docker i Docker Compose

```bash
# Instalacja Docker Engine
curl -fsSL https://get.docker.com | bash

# Weryfikacja
docker --version       # Docker version 26.x.x
docker compose version # Docker Compose version v2.x.x

# Uruchom Docker przy starcie systemu
systemctl enable docker
systemctl start docker
```

### 5.4 Konfiguracja firewall (UFW)

```bash
# Domyślna polityka
ufw default deny incoming
ufw default allow outgoing

# Zezwól na SSH (KRYTYCZNE – nie zamknij sobie dostępu!)
ufw allow 22/tcp

# Zezwól na HTTP i HTTPS (Nginx)
ufw allow 80/tcp
ufw allow 443/tcp

# Włącz firewall
ufw enable

# Sprawdź status
ufw status verbose
```

> **WAŻNE:** Porty baz danych (5432, 6379, 5672, 9000, 8123) nie są otwierane — są dostępne tylko wewnątrz Dockera.

### 5.5 Tworzenie użytkownika deploy (opcjonalne, zalecane)

```bash
useradd -m -s /bin/bash deploy
usermod -aG docker deploy
# Opcjonalnie: dodaj klucz SSH do ~/.ssh/authorized_keys tego użytkownika
```

---

## 6. Krok 4 — Klonowanie repozytorium i struktura plików

```bash
# Na serwerze VPS
cd /opt
git clone <URL_REPOZYTORIUM> contact-center
cd contact-center

# Struktura po klonowaniu
ls -la
# backend/     frontend/     docker-compose.yml     dw/     voicebot/
```

---

## 7. Krok 5 — Pliki do stworzenia (Dockerfiles, Nginx, Compose)

- **Są już w repozytorium** (nic nie tworzysz): `backend/Dockerfile.backend` (7.1), `frontend/Dockerfile.frontend` (7.2)
  i `frontend/nginx-spa.conf` (7.3). Poniżej ich treść z komentarzami; przy różnicach obowiązuje plik z repozytorium.
- **Musisz stworzyć przed deployem**: `nginx/nginx.conf` (7.4) i `docker-compose.prod.yml` (7.5).

---

### 7.1 `Dockerfile.backend` — multi-stage build (w katalogu `backend/`)

```dockerfile
# Etap 1: Budowanie artefaktu Maven
FROM maven:3.9.11-eclipse-temurin-25-alpine AS builder

WORKDIR /build
COPY pom.xml .
COPY app/pom.xml app/
COPY plugin-sdk/pom.xml plugin-sdk/

# Pobierz zależności (cached layer)
RUN mvn dependency:go-offline -pl app -am -q

COPY app/src app/src
COPY plugin-sdk/src plugin-sdk/src
# Migracje Flyway są w backend/src/main/resources (poza modułem app/)
COPY src src

# Buduj JAR bez testów (-am: razem z modułem plugin-sdk, od którego zależy app)
RUN mvn clean package -pl app -am -DskipTests -q

# Etap 2: Minimalny obraz runtime
FROM eclipse-temurin:25-jre-alpine AS runtime

# Niepriwilegowany użytkownik
RUN addgroup -S ccapp && adduser -S ccapp -G ccapp

WORKDIR /app

COPY --from=builder /build/app/target/contact-center-app-*.jar app.jar

# Katalog na logi
RUN mkdir -p /var/log/contact-center && chown ccapp:ccapp /var/log/contact-center

USER ccapp

# --enable-native-access: Netty/lz4 call System.loadLibrary; JDK 24+ warns unless native access is granted
ENTRYPOINT ["java", \
  "--enable-native-access=ALL-UNNAMED", \
  "-XX:MaxRAMPercentage=75.0", \
  "-XX:+UseG1GC", \
  "-XX:+HeapDumpOnOutOfMemoryError", \
  "-XX:HeapDumpPath=/tmp/heapdump.hprof", \
  "-Dspring.profiles.active=prod", \
  "-jar", "app.jar"]

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=10s --start-period=120s --retries=5 \
  CMD wget -q -O- http://localhost:8080/actuator/health | grep -q '"status":"UP"' || exit 1
```

---

### 7.2 `Dockerfile.frontend` — multi-stage build (w katalogu `frontend/`)

```dockerfile
# Etap 1: Budowanie aplikacji Angular
FROM node:20-alpine AS builder

WORKDIR /app

# Instalacja zależności (cached layer)
COPY package.json package-lock.json ./
RUN npm ci --prefer-offline

COPY . .

# W kontekście builda nie ma .git: wersja widoczna w menu aplikacji pochodzi z build args
ARG APP_VERSION=unknown
ARG APP_BRANCH=unknown
ENV APP_VERSION=$APP_VERSION APP_BRANCH=$APP_BRANCH

# Build produkcyjny
RUN npm run build -- --configuration production

# Etap 2: Nginx serwujący statyczne pliki
FROM nginx:1.26-alpine AS runtime

# Usuń domyślną konfigurację Nginx
RUN rm /etc/nginx/conf.d/default.conf

# Kopiuj zbudowaną aplikację
COPY --from=builder /app/dist/contact-center-frontend/browser /usr/share/nginx/html

# Kopiuj konfigurację Nginx dla SPA (Angular Router)
COPY nginx-spa.conf /etc/nginx/conf.d/default.conf

EXPOSE 80

HEALTHCHECK --interval=30s --timeout=5s \
  CMD wget -q -O /dev/null http://localhost:80/ || exit 1
```

---

### 7.3 `frontend/nginx-spa.conf` — konfiguracja Nginx dla Angular SPA

```nginx
server {
    listen 80;
    root /usr/share/nginx/html;
    index index.html;

    gzip on;
    gzip_types text/plain text/css application/json application/javascript
               text/xml application/xml text/javascript image/svg+xml;
    gzip_min_length 1024;

    # Translation files are NOT content-hashed: a redeploy must reach open clients, so they are
    # revalidated on every load (ETag/Last-Modified -> cheap 304 when unchanged), never cached
    # blindly. `^~` keeps this prefix location ahead of any regex location. Same add_header trap
    # as /index.html below: server-level headers added later must be repeated here too.
    location ^~ /i18n/ {
        add_header Cache-Control "no-cache";
        try_files $uri =404;
    }

    location ~* \.(js|css|woff2?|png|svg|ico|webp)$ {
        expires 1y;
        add_header Cache-Control "public, immutable";
        try_files $uri =404;
    }

    # The entry document references hashed bundles: it must always be revalidated, otherwise a
    # cached index.html points at chunks removed by the next deployment (FE-179).
    # NOTE: add_header in a location REPLACES headers inherited from the server block. If
    # server-level security headers are added later, repeat them here and in the asset location.
    location = /index.html {
        add_header Cache-Control "no-cache";
    }

    location / {
        try_files $uri $uri/ /index.html;
    }
}
```

---

### 7.4 `nginx/nginx.conf` — główny reverse proxy z SSL

Utwórz katalog `nginx/` w głównym katalogu projektu:

```bash
mkdir -p nginx
```

Plik `nginx/nginx.conf`:

```nginx
# ============================================================
# Nginx — reverse proxy dla Contact Center SaaS
# Obsługuje: frontend (SPA), backend (REST + WebSocket), SSL
# ============================================================

worker_processes auto;
error_log /var/log/nginx/error.log warn;
pid       /var/run/nginx.pid;

events {
    worker_connections 1024;
    use epoll;
}

http {
    include       /etc/nginx/mime.types;
    default_type  application/octet-stream;

    # Logowanie
    log_format main '$remote_addr - $remote_user [$time_local] "$request" '
                    '$status $body_bytes_sent "$http_referer" '
                    '"$http_user_agent"';
    access_log /var/log/nginx/access.log main;

    sendfile        on;
    tcp_nopush      on;
    tcp_nodelay     on;
    keepalive_timeout 65;
    # BE-202: domyślny limit body dla CAŁEGO API (JSON itp.) jest mały - ogranicza powierzchnię DoS.
    # Pełny limit uploadu (56m) obowiązuje tylko w location uploadowym poniżej.
    # Źródło prawdy i opis: DEPLOYMENT.md, sekcja „Limity uploadu”.
    client_max_body_size 5m;

    # Rate limiting: 100 żądań/s per IP
    limit_req_zone $binary_remote_addr zone=api_limit:10m rate=100r/s;
    limit_req_zone $binary_remote_addr zone=auth_limit:10m rate=5r/s;
    # BE-414: wlasny limit dla publicznego tenants-by-email (jak auth_limit)
    limit_req_zone $binary_remote_addr zone=tenant_lookup_limit:10m rate=5r/s;

    # ── Upstream: Spring Boot backend ──────────────────────────
    upstream backend {
        server backend:8080;
        keepalive 32;
    }

    # ── HTTP → HTTPS redirect ──────────────────────────────────
    server {
        listen 80;
        server_name TWOJA_DOMENA;

        # Let's Encrypt ACME challenge (potrzebne przy wydawaniu certyfikatu)
        location /.well-known/acme-challenge/ {
            root /var/www/certbot;
        }

        location / {
            return 301 https://$host$request_uri;
        }
    }

    # ── Główny serwer HTTPS ────────────────────────────────────
    server {
        listen 443 ssl http2;
        server_name TWOJA_DOMENA;

        # SSL — certyfikaty Let's Encrypt (certbot uzupełni te ścieżki)
        ssl_certificate     /etc/letsencrypt/live/TWOJA_DOMENA/fullchain.pem;
        ssl_certificate_key /etc/letsencrypt/live/TWOJA_DOMENA/privkey.pem;
        ssl_protocols       TLSv1.2 TLSv1.3;
        ssl_ciphers         ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256:ECDHE-ECDSA-AES256-GCM-SHA384:ECDHE-RSA-AES256-GCM-SHA384;
        ssl_prefer_server_ciphers off;
        ssl_session_cache   shared:SSL:10m;
        ssl_session_timeout 1d;

        # HSTS (opcjonalne — wymuś HTTPS na zawsze)
        add_header Strict-Transport-Security "max-age=31536000" always;

        # BE-202: 413 generowane przez nginx (body > client_max_body_size) w tym samym kontrakcie
        # application/problem+json co Spring (type/title/status/detail/message jak GlobalExceptionHandler, BE-163).
        # Odpowiedzi 413 z backendu przechodzą bez zmian (brak proxy_intercept_errors).
        # timestamp: $time_iso8601 jest w czasie lokalnym serwera (nginx nie ma zmiennej UTC); obraz nginx:alpine bez TZ działa w UTC (offset +00:00, nie Z).
        error_page 413 @payload_too_large;
        location @payload_too_large {
            default_type application/problem+json;
            charset utf-8;
            charset_types application/problem+json;
            return 413 '{"type":"https://contactcenter.io/errors/payload-too-large","title":"Zbyt duży plik","status":413,"detail":"Przesłany plik lub żądanie przekracza dopuszczalny rozmiar.","message":"Przesłany plik lub żądanie przekracza dopuszczalny rozmiar.","timestamp":"$time_iso8601"}';
        }

        # BE-202: endpointy uploadu (multipart) - limit 56m = Spring max-request-size (55MB) + 1 MiB zapasu,
        # więc dla większości zbyt dużych żądań 413 problem+json zwraca Spring (GlobalExceptionHandler, BE-163);
        # żądania > 56m odcina nginx i zwraca ten sam kontrakt przez @payload_too_large.
        # Zmieniając limit zmień też: application.yml (spring.servlet.multipart) i DEPLOYMENT.md.
        # Dopasowanie wyłącznie po ŚCIEŻCE (nginx location nie rozróżnia metody HTTP; metodę egzekwuje Spring).
        # Regex ma pierwszeństwo przed prefiksem /api/. Bez opcjonalnego ukośnika końcowego (Spring 6 zwraca 404).
        location ~ ^/api/(supervisor/plugins|customers/import(/json)?|campaigns/[^/]+/contacts/import(/json)?|email/attachments/upload)$ {
            client_max_body_size 56m;
            limit_req zone=api_limit burst=200 nodelay;
            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_set_header   X-Forwarded-Proto $scheme;
            proxy_connect_timeout 10s;
            proxy_read_timeout    120s;
            proxy_send_timeout    120s;
        }

        # ── REST API ─────────────────────────────────────────────
        location /api/ {
            limit_req zone=api_limit burst=200 nodelay;

            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_set_header   X-Forwarded-Proto $scheme;
            proxy_connect_timeout 10s;
            proxy_read_timeout    60s;
            proxy_send_timeout    60s;
        }

        # BE-414: publiczny tenants-by-email - wlasny limit (zapobiega masowemu sprawdzaniu e-maili);
        # dokladne dopasowanie, reszta /api/public/ zostaje pod api_limit. Ustawienia proxy jak w /api/.
        location = /api/public/tenants-by-email {
            limit_req zone=tenant_lookup_limit burst=10 nodelay;
            # nginx domyslnie odpowiada 503; API dokumentuje 429 (tylko ta lokacja, auth_limit/api_limit bez zmian)
            limit_req_status 429;
            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_set_header   X-Forwarded-Proto $scheme;
            proxy_connect_timeout 10s;
            proxy_read_timeout    60s;
            proxy_send_timeout    60s;
        }

        # Rate limiting zaostrzone dla auth (ochrona przed brute-force)
        location /api/auth/ {
            limit_req zone=auth_limit burst=10 nodelay;

            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_set_header   X-Forwarded-Proto $scheme;
        }

        # ── WebSocket (STOMP over SockJS) ────────────────────────
        location /ws {
            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Upgrade    $http_upgrade;
            proxy_set_header   Connection "upgrade";
            proxy_set_header   Host       $host;
            proxy_set_header   X-Real-IP  $remote_addr;
            proxy_read_timeout  3600s;
            proxy_send_timeout  3600s;
        }

        # ── Actuator — dostępny tylko lokalnie ──────────────────
        location /actuator {
            allow 127.0.0.1;
            allow 172.16.0.0/12;   # sieć Docker
            deny all;
            proxy_pass http://backend;
        }

        # ── Webhooks Twilio ──────────────────────────────────────
        location /api/telephony/webhook/ {
            limit_req zone=api_limit burst=50 nodelay;
            proxy_pass         http://backend;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-Proto $scheme;
        }

        # ── Frontend Angular SPA ─────────────────────────────────
        location / {
            proxy_pass         http://frontend:80;
            proxy_http_version 1.1;
            proxy_set_header   Host $host;
        }
    }
}
```

> **WAŻNE:** Zastąp wszystkie wystąpienia `TWOJA_DOMENA` właściwą nazwą domeny (np. `cc-demo.twojafirma.pl`).

### Limity uploadu (BE-202) — jedno źródło prawdy

| Warstwa | Ustawienie | Wartość | Zakres |
|---|---|---|---|
| Spring | `spring.servlet.multipart.max-file-size` (`application.yml`) | 50MB | pojedynczy plik |
| Spring | `spring.servlet.multipart.max-request-size` (`application.yml`) | 55MB | całe żądanie multipart (pliki + narzut) |
| Kontrolery | `MAX_FILE_SIZE_BYTES` / `MAX_JAR_SIZE_BYTES` | 50 MB (pluginy, importy CSV/JSON), 25 MB (załączniki e-mail) | limity biznesowe — bez zmian |
| nginx | `client_max_body_size` w location uploadowym | **56m** | tylko endpointy uploadu (poniżej) |
| nginx | `client_max_body_size` domyślny (http) | 5m | pozostałe API, WebSocket, SPA |

Reguła: **limit nginx dla uploadu ≥ `max-request-size` Springa** (tu 56m = 55MB + 1 MiB zapasu; nginx i Spring liczą w MiB).
Dzięki temu dla żądań zbyt dużych, ale mieszczących się w limicie nginx, odpowiedź 413 `application/problem+json`
(`type` `https://contactcenter.io/errors/payload-too-large`, `GlobalExceptionHandler`, BE-163) generuje Spring.
Żądania > 56m odcina nginx i zwraca **ten sam kontrakt** (`error_page 413 @payload_too_large`), więc frontend zawsze
dostaje `problem+json`, nigdy HTML.

Ścieżki uploadu (location regex w nginx, dopasowanie wyłącznie po ścieżce — nginx nie rozróżnia metody HTTP, metodę
egzekwuje Spring; w praktyce to endpointy `POST`): `/api/supervisor/plugins`, `/api/customers/import[/json]`,
`/api/campaigns/{id}/contacts/import[/json]`, `/api/email/attachments/upload`. Dodając nowy endpoint
multipart dopisz go do regexu w `nginx/nginx-local-demo.conf` i w konfiguracji produkcyjnej (sekcje 7.4 i 25+).
Zmieniając limit zmień **wszystkie** miejsca z tabeli. Test `UploadLimitsConsistencyTest` pilnuje, że nginx ≥ Spring.
Uwaga (klient): gdy body przekracza limit nginx, nginx odpowiada 413 i zamyka połączenie, zanim klient skończy
wysyłać — przeglądarka może wtedy zgłosić błąd sieci (status 0) zamiast 413. Frontend powinien traktować to jako
„plik za duży / błąd sieci”, a nie zakładać zawsze obecności `problem+json`.

Uwaga: zmiana nginx wymaga przeładowania (`docker compose ... restart nginx`); zmiana Springa — przebudowy backendu.

---

### 7.5 `docker-compose.prod.yml` — kompletna konfiguracja produkcyjna

```yaml
# ============================================================
# docker-compose.prod.yml — Produkcja / Demo na Hostinger VPS
#
# Uruchomienie:
#   docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d
#
# Budowanie:
#   docker compose -f docker-compose.yml -f docker-compose.prod.yml build
# ============================================================

services:

  # ── Backend: Spring Boot ──────────────────────────────────
  backend:
    build:
      context: ./backend
      dockerfile: Dockerfile.backend
    container_name: cc-backend
    env_file: .env.prod
    environment:
      SPRING_PROFILES_ACTIVE: prod
    depends_on:
      postgres:
        condition: service_healthy
      redis:
        condition: service_healthy
      rabbitmq:
        condition: service_healthy
    restart: unless-stopped
    networks:
      - cc-network
    # Port NIE jest eksponowany publicznie — Nginx komunikuje się wewnętrznie
    expose:
      - "8080"
    volumes:
      - backend_logs:/var/log/contact-center
      # BE-385: własna para kluczy JWT (sekcja 8, "Klucze podpisu JWT"); tylko do odczytu
      - /opt/contact-center/secrets/jwt:/run/secrets/jwt:ro
    healthcheck:
      test: ["CMD-SHELL", "wget -q -O- http://localhost:8080/actuator/health | grep -q '\"status\":\"UP\"'"]
      interval: 30s
      timeout: 10s
      start_period: 120s
      retries: 5
    logging:
      driver: "json-file"
      options:
        max-size: "100m"
        max-file: "5"

  # ── Frontend: Angular SPA (budowany i serwowany przez Nginx) ──
  frontend:
    build:
      context: ./frontend
      dockerfile: Dockerfile.frontend
    container_name: cc-frontend
    restart: unless-stopped
    networks:
      - cc-network
    expose:
      - "80"
    healthcheck:
      test: ["CMD-SHELL", "wget -q -O- http://localhost:80/ > /dev/null || exit 1"]
      interval: 30s
      timeout: 5s
      retries: 3
    logging:
      driver: "json-file"
      options:
        max-size: "50m"
        max-file: "3"

  # ── Nginx: reverse proxy + SSL ────────────────────────────
  nginx:
    image: nginx:1.26-alpine
    container_name: cc-nginx
    depends_on:
      backend:
        condition: service_healthy
      frontend:
        condition: service_healthy
    ports:
      - "80:80"
      - "443:443"
    volumes:
      - ./nginx/nginx.conf:/etc/nginx/nginx.conf:ro
      - /etc/letsencrypt:/etc/letsencrypt:ro
      - /var/www/certbot:/var/www/certbot:ro
      - nginx_logs:/var/log/nginx
    restart: unless-stopped
    networks:
      - cc-network
    healthcheck:
      test: ["CMD-SHELL", "wget -q -O- http://localhost:80/api/auth/health > /dev/null || exit 0"]
      interval: 30s
      timeout: 5s
      retries: 3
    logging:
      driver: "json-file"
      options:
        max-size: "100m"
        max-file: "5"

  # ── Nadpisania serwisów infrastruktury (bez publicznych portów) ──

  postgres:
    # Produkcja: nie eksponuj portu publicznie
    ports: !reset []
    expose:
      - "5432"
    environment:
      POSTGRES_DB: contact_center
      POSTGRES_USER: ${DB_USERNAME}
      POSTGRES_PASSWORD: ${DB_PASSWORD}

  redis:
    ports: !reset []
    expose:
      - "6379"
    command: >
      redis-server
      --requirepass ${REDIS_PASSWORD}
      --appendonly yes
      --maxmemory 512mb
      --maxmemory-policy allkeys-lru

  rabbitmq:
    ports: !reset []
    expose:
      - "5672"
    environment:
      RABBITMQ_DEFAULT_USER: ${RABBITMQ_USERNAME}
      RABBITMQ_DEFAULT_PASS: ${RABBITMQ_PASSWORD}
      RABBITMQ_DEFAULT_VHOST: /

  minio:
    ports: !reset []
    expose:
      - "9000"
    environment:
      MINIO_ROOT_USER: ${MINIO_ACCESS_KEY}
      MINIO_ROOT_PASSWORD: ${MINIO_SECRET_KEY}

  clickhouse:
    ports: !reset []
    expose:
      - "8123"
      - "9000"

# ── Dodatkowe volumes ─────────────────────────────────────
volumes:
  backend_logs:
  nginx_logs:
```

---

## 8. Krok 6 — Zmienne środowiskowe (.env.prod)

Utwórz plik `.env.prod` na serwerze VPS (NIE wgrywaj go do repozytorium!):

```bash
# Na serwerze VPS:
nano /opt/contact-center/.env.prod
```

Wypełnij poniższy template:

```bash
# ── Baza danych ──────────────────────────────────────────────
DB_URL=jdbc:postgresql://postgres:5432/contact_center
DB_USERNAME=ccapp
DB_PASSWORD=<min-20-znakow-losowe-haslo>
DB_POOL_MAX_SIZE=20
DB_POOL_MIN_IDLE=5

# ── Redis ────────────────────────────────────────────────────
REDIS_HOST=redis
REDIS_PORT=6379
REDIS_PASSWORD=<min-20-znakow-losowe-haslo>
REDIS_DATABASE=0
REDIS_SSL_ENABLED=false
# Fan-out WebSocket (BE-175): przy WSPÓLNYM Redis różne środowiska MUSZĄ mieć różne wartości (domyślnie: pierwszy profil)
WEBSOCKET_FANOUT_ENV=prod
# Zamykanie sesji WS po logout/dezaktywacji/zmianie roli na wszystkich instancjach (BE-233): jw., różne wartości dla środowisk na wspólnym Redis.
# Od BE-249 (N5) na profilu prod zmienna jest WYMAGANA (brak wartości domyślnej): bez niej backend nie wystartuje.
WEBSOCKET_SESSION_ENV=prod
# Twardy limit życia sesji WS (ISO-8601; 0 = brak, zostaje wygaśnięcie tokenu) i rozproszenie reconnectów
WEBSOCKET_SESSION_MAX_LIFETIME=PT12H
WEBSOCKET_SESSION_CLOSE_JITTER=PT30S
# Sekret HMAC kopert na kanałach Redis cc:ws:* (BE-242/BE-249) — WYMAGANY na profilu prod, min. 32 bajty; brak lub
# za krótki = backend NIE wystartuje. Generowanie i rotacja: sekcja "Kanały Redis cc:ws:* — HMAC, rotacja, ACL" niżej.
WEBSOCKET_HMAC_SECRET=<wynik: openssl rand -base64 48>
# Tylko podczas rotacji sekretu (poza nią zostaw puste):
WEBSOCKET_HMAC_PREVIOUS_SECRET=
# Tylko podczas wdrożenia z wersji bez podpisu (rolling deploy); domyślnie false:
WEBSOCKET_HMAC_ACCEPT_UNSIGNED=false
REDIS_POOL_MAX_ACTIVE=16
REDIS_POOL_MAX_IDLE=16
REDIS_POOL_MIN_IDLE=4

# ── RabbitMQ ─────────────────────────────────────────────────
RABBITMQ_HOST=rabbitmq
RABBITMQ_PORT=5672
RABBITMQ_USERNAME=ccapp
RABBITMQ_PASSWORD=<min-20-znakow-losowe-haslo>
RABBITMQ_VHOST=/
RABBITMQ_SSL_ENABLED=false

# ── Klucze podpisu JWT (BE-385) ──────────────────────────────
# WYMAGANA własna para RSA (RS256), ta sama na wszystkich instancjach. Para z repozytorium = backend NIE wystartuje.
# Generowanie i montowanie: sekcja "Klucze podpisu JWT" niżej. Ścieżki widziane z wnętrza kontenera backendu.
JWT_PRIVATE_KEY_LOCATION=file:/run/secrets/jwt/private.pem
JWT_PUBLIC_KEY_LOCATION=file:/run/secrets/jwt/public.pem
# Czas życia tokenów (opcjonalnie; domyślnie 900 s i 604800 s)
JWT_ACCESS_TOKEN_TTL=900
JWT_REFRESH_TOKEN_TTL=604800
# Sesja aplikacji mobilnej (BE-354): przesuwny TTL bezczynności rodziny refresh powiązanej z aktywnym urządzeniem
# (ISO-8601, domyślnie P30D); web zostaje przy JWT_REFRESH_TOKEN_TTL
AUTH_MOBILE_SESSION_REFRESH_TTL=P30D
# Origin handshake WebSocket (/ws i /ws-native) i CORS (BE-358): lista origin-ów rozdzielona przecinkami. Aplikacja
# mobilna łączy się z /ws-native i wysyła Origin zbudowany z adresu API (wss://api.example.com -> https://api.example.com),
# więc ORIGIN SAMEGO API MUSI BYĆ NA LIŚCIE w staging i prod (obok origin-u panelu webowego, jeśli jest na innym hoście).
# Handshake bez Origin i z origin-em z listy = 101, z obcym = 403. Origin chroni tylko przed CSRF z przeglądarki;
# uwierzytelnienie to JWT w ramce STOMP CONNECT. Bez ustawienia obowiązuje domyślne http://localhost:4200,http://localhost:3000
# (na staging/prod to zablokuje i panel, i aplikację).
CORS_ALLOWED_ORIGINS=https://panel.example.com
WEBSOCKET_ALLOWED_ORIGINS=https://panel.example.com,https://api.example.com
# Okno tolerancji rotacji refresh tokenu (BE-406): po rotacji ten sam, właśnie obrócony token zwraca przez tak długo TEGO
# SAMEGO następcę (odpowiedź zgubiona w sieci), zamiast 401. ISO-8601 (PT60S) albo liczba sekund (60); domyślnie 60 s;
# 0 = wyłączone; maksimum 10 minut (wartość ujemna, większa lub niepoprawna przerywa start). Nie dotyczy tokenów unieważnionych wylogowaniem, resetem, dezaktywacją ani limitem sesji. Dłuższe okno =
# dłużej żyje przechwycony, już użyty token; nie ustawiaj powyżej kilku minut. Metryka: auth.refresh.grace.hit (zalecany
# alert na nagły wzrost: powtórne użycie już obróconych tokenów w dużej liczbie może oznaczać wyciek).
AUTH_REFRESH_ROTATION_GRACE=PT60S
# Limit prób logowania w jednym oknie (BE-354): per (IP, konto) / per konto (niezależnie od IP) / per IP (sufit dla całego
# adresu, np. NAT operatora lub biura; udane logowanie odejmuje próbę od licznika IP, więc sufit liczy porażki)
AUTH_LOGIN_MAX_ATTEMPTS_PER_ACCOUNT_AND_IP=5
AUTH_LOGIN_MAX_ATTEMPTS_PER_ACCOUNT=100
AUTH_LOGIN_MAX_ATTEMPTS_PER_IP=50
AUTH_LOGIN_RATE_WINDOW_SECONDS=900
# Limit żądań publicznego POST /api/public/tenants-by-email (BE-414), jedno okno: per IP klienta i per znormalizowany e-mail
# (w kluczach Redis tylko skrót SHA-256). Liczy każde żądanie, także dla nieistniejącego konta; po przekroczeniu 429
# (ProblemDetail + Retry-After). IP po SERVER_TRUSTED_PROXIES (jak limit logowania). Normalnie jedno żądanie na logowanie;
# wielu agentów za jednym NAT loguje się na początku zmiany, stąd 200 na IP. IPv6 po prefiksie /64. Redis niedostępny = błąd
# (fail-closed, jak limit logowania). Szczegóły: sekcja „Limit żądań tenants-by-email (BE-414)”.
TENANT_LOOKUP_MAX_REQUESTS_PER_IP=200
TENANT_LOOKUP_MAX_REQUESTS_PER_EMAIL=10
TENANT_LOOKUP_RATE_WINDOW_SECONDS=900
# Prawdziwy adres klienta za reverse proxy (BE-354): regex adresów proxy, od których backend honoruje X-Forwarded-For.
# Domyślnie loopback + sieci prywatne (m.in. sieć docker z nginx). Na produkcji zawęź do podsieci proxy, np.:
# SERVER_TRUSTED_PROXIES=172\.20\.0\.\d+

# ── Szyfrowanie sekretów w bazie (BE-375) ────────────────────
# WYMAGANY na profilu prod: Base64 z 32 losowych bajtów, ten sam na wszystkich instancjach, z kopią poza serwerem.
# Brak lub domyślny = backend NIE wystartuje. Utrata klucza = utrata zaszyfrowanych sekretów.
APP_ENCRYPTION_SECRET=<wynik: openssl rand -base64 32>

# ── Szyfrowanie haseł e-mail i tokenów social (BE-382) ───────
# WYMAGANE na profilu prod, także gdy e-mail i social nie są używane: po 64 znaki hex, dwa różne klucze.
# Instalacja, która działała bez nich: NAJPIERW sekcja "EMAIL_ENCRYPTION_KEY i SOCIAL_TOKEN_ENCRYPTION_KEY" niżej.
EMAIL_ENCRYPTION_KEY=<wynik: openssl rand -hex 32>
SOCIAL_TOKEN_ENCRYPTION_KEY=<wynik: openssl rand -hex 32>

# ── MinIO (nagrania rozmów) ──────────────────────────────────
# Aplikacja czyta S3_* (BE-386); zmiennych MINIO_ENDPOINT / MINIO_BUCKET nie czyta wcale. Bez S3_ACCESS_KEY i
# S3_SECRET_KEY używa domyślnego minioadmin/minioadmin i nie zapisze nagrań do MinIO z innymi kluczami.
S3_ENDPOINT=http://minio:9000
S3_ACCESS_KEY=<min-16-znakow>
S3_SECRET_KEY=<min-32-znakow>
S3_BUCKET=contact-center-recordings
S3_REGION=us-east-1
S3_PATH_STYLE_ACCESS=true
# Adres, który widzi PRZEGLĄDARKA: presigned URL nagrań są generowane z tym hostem (np. https://nagrania.example.com,
# proxy do minio:9000 z zachowanym nagłówkiem Host). Bez niego spada na S3_ENDPOINT (http://minio:9000, host
# niedostępny z zewnątrz), więc odtwarzanie nagrań w przeglądarce nie zadziała.
S3_PUBLIC_ENDPOINT=https://<publiczny-host-nagran>
# Kontener MinIO (i minio-init, który tworzy bucket) czyta MINIO_*: te same wartości co S3_ACCESS_KEY / S3_SECRET_KEY.
MINIO_ACCESS_KEY=<ta sama wartość co S3_ACCESS_KEY>
MINIO_SECRET_KEY=<ta sama wartość co S3_SECRET_KEY>

# ── Webhook telefonii (BE-386) ───────────────────────────────
# WYMAGANY na profilu prod: min. 32 znaki, brak/domyślny/za krótki = backend NIE wystartuje.
# Sekcja "TELEPHONY_WEBHOOK_SECRET" niżej: ustaw TĘ SAMĄ wartość po stronie dostawcy telefonii.
TELEPHONY_WEBHOOK_SECRET=<wynik: openssl rand -hex 32>

# ── ClickHouse (Data Warehouse) ──────────────────────────────
CLICKHOUSE_URL=jdbc:clickhouse://clickhouse:8123/contact_center_dw
CLICKHOUSE_USER=default
CLICKHOUSE_PASSWORD=

# ── Twilio (jeśli używasz VoIP) ──────────────────────────────
TWILIO_ACCOUNT_SID=ACxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
TWILIO_AUTH_TOKEN=<auth-token-z-twilio-console>
TWILIO_PHONE_NUMBER=+48XXXXXXXXX
TWILIO_API_KEY_SID=SKxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
TWILIO_API_KEY_SECRET=<api-key-secret>
TWILIO_TWIML_APP_SID=APxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx
TWILIO_RECORDING_ENABLED=true

# ── Aplikacja ────────────────────────────────────────────────
APP_BASE_URL=https://TWOJA_DOMENA
SPRING_PROFILES_ACTIVE=prod
SERVER_PORT=8080
LOG_FILE=/var/log/contact-center/app.log
PROMETHEUS_ENABLED=true
# Port tylko z metrykami dla Prometheusa (bez uwierzytelniania, NIE publikuj go); puste = wyłączony. Sekcja 31.3.
# Adres 0.0.0.0 jest TYLKO dla Dockera (port niepublikowany); poza Dockerem wystawi metryki na wszystkich
# interfejsach, więc zostaw 127.0.0.1 albo adres sieci wewnętrznej.
METRICS_SCRAPE_PORT=
METRICS_SCRAPE_ADDRESS=0.0.0.0
```

### Generowanie silnych haseł

```bash
# Hasło do bazy danych
openssl rand -base64 32

# Klucze podpisu JWT: to NIE jest sekret tekstowy, tylko para RSA (sekcja "Klucze podpisu JWT" niżej)

# Klucz szyfrowania sekretów w bazie (APP_ENCRYPTION_SECRET, dokładnie 32 bajty w Base64)
openssl rand -base64 32

# Klucze haseł e-mail i tokenów social (EMAIL_ENCRYPTION_KEY, SOCIAL_TOKEN_ENCRYPTION_KEY: po 64 znaki hex)
openssl rand -hex 32
openssl rand -hex 32

# Sekret HMAC kanałów Redis cc:ws:* (WEBSOCKET_HMAC_SECRET, min. 32 bajty; to polecenie daje 64 znaki)
openssl rand -base64 48

# Sekret webhooka telefonii (TELEPHONY_WEBHOOK_SECRET, min. 32 znaki; to polecenie daje 64) i klucze MinIO
openssl rand -hex 32

# Weryfikacja przed startem — sprawdź czy zmienne są wypełnione
# Brak jakiegokolwiek komunikatu = wszystkie zmienne są ustawione. Wartości nie są wypisywane.
for v in APP_ENCRYPTION_SECRET EMAIL_ENCRYPTION_KEY SOCIAL_TOKEN_ENCRYPTION_KEY TELEPHONY_WEBHOOK_SECRET DB_PASSWORD \
         REDIS_PASSWORD RABBITMQ_PASSWORD JWT_PRIVATE_KEY_LOCATION JWT_PUBLIC_KEY_LOCATION S3_ACCESS_KEY S3_SECRET_KEY \
         MINIO_ACCESS_KEY MINIO_SECRET_KEY; do
  val=$(grep "^$v=" .env.prod | tail -n 1 | cut -d= -f2-)
  if [ -z "$val" ]; then
    echo "UWAGA: $v - brak zmiennej lub pusta!"
  elif [ "${val#<}" != "$val" ] || [ "${#val}" -lt 10 ]; then
    echo "UWAGA: $v - niewypełniony szablon lub za krótka wartość!"
  fi
done; unset val
```

```bash
# Zabezpiecz plik — dostępny tylko dla root
chmod 600 .env.prod
```

### APP_ENCRYPTION_SECRET — klucz szyfrowania sekretów w bazie (BE-375)

Klucz AES-256-GCM, którym aplikacja szyfruje przed zapisem: ziarna TOTP (`app_user.mfa_secret`) oraz konfiguracje
Twilio, AI, voicebota i wtyczek tenantów. Nie trafia do bazy.

* Na profilu `prod` backend **nie wystartuje**, gdy zmiennej brakuje, jest pusta, za krótka lub równa publicznej wartości
  domyślnej (32 bajty zerowe). Odmowa następuje przed migracjami i przed jakimkolwiek zapisem.
* Przy pierwszym starcie zapisywany jest kanarek klucza (tabela `app_encryption_key_canary`). Każdy następny start z innym
  kluczem kończy się błędem. Wiersz kanarka usuwaj tylko przy świadomej zmianie klucza (procedury niżej).
* Aplikacja nie ma narzędzia do rotacji ani przeszyfrowania.
* `APP_ENCRYPTION_ALLOW_DEFAULT_KEY=true` przepuszcza klucze domyślne (także e-mail i social). Ustawia to tylko
  `docker-compose.local-demo.yml`.
  Nigdy nie ustawiaj tego na produkcji.

#### Instalacja, która działała na kluczu domyślnym

Sekrety zapisane kluczem domyślnym są faktycznie jawne dla każdego, kto ma bazę lub jej kopię, a nowym kluczem nie da się
ich odczytać. Trzeba je wpisać ponownie (i najlepiej wymienić u dostawcy). Wykonaj przy wdrożeniu nowej wersji:

> **Kolejność względem migracji.** Zapytania i SQL poniżej odwołują się do `tenant_voicebot_config` (tabela z V157).
> Na schemacie starszym (np. V154, skok opisany w `MIGRACJA-PROD-JAVA25.md`) te instrukcje kończą się błędem
> `relation "tenant_voicebot_config" does not exist` (a transakcja z kroku 3 się wycofuje). Na takim schemacie:
> w kroku 1 pomiń zapytanie o `tenant_voicebot_config` (voicebota jeszcze nie ma), a **krok 3 wykonaj dopiero po migracji**
> (job `migrate`), przy zatrzymanym backendzie, po backupie i **przed** startem nowej wersji. Konfiguracje Twilio, AI i
> wtyczek (tabele sprzed V154) można spisać wcześniej.

1. Przed wdrożeniem spisz, których tenantów to dotyczy, i przygotuj wartości z konsol Twilio, ElevenLabs, dostawcy AI
   i z konfiguracji wtyczek (z aplikacji ich nie odczytasz — API je maskuje). Zapisz też wynik poniższych zapytań:
   zawierają pola niesekretne, które krok 3 usuwa (numer telefonu, TwiML App SID, model AI itd.), oraz listę włączonych
   wtyczek:
   ```sql
   SET row_security = off;
   SELECT tenant_id, phone_number, twiml_app_sid, status_callback_url, is_active FROM tenant_twilio_config;
   SELECT tenant_id, provider, model_name, azure_endpoint, azure_deployment_name, summary_prompt_template, is_active
     FROM tenant_ai_config;
   SELECT tenant_id, id, plugin_version_id, enabled FROM tenant_plugin_installation
    WHERE installation_config IS NOT NULL;
   SELECT tenant_id, 'twilio' AS src FROM tenant_twilio_config
   UNION ALL SELECT tenant_id, 'ai' FROM tenant_ai_config
   UNION ALL SELECT tenant_id, 'voicebot' FROM tenant_voicebot_config
              WHERE api_key_encrypted IS NOT NULL OR webhook_secret_encrypted IS NOT NULL
   UNION ALL SELECT tenant_id, 'plugin' FROM tenant_plugin_installation WHERE installation_config IS NOT NULL;
   ```
2. Zatrzymaj backend (wszystkie instancje) i zrób backup bazy.
3. Usuń wartości zapisane starym kluczem (rolą superuser lub `BYPASSRLS`). Tabele mają FORCE RLS: bez
   `SET row_security = off` rola bez tych uprawnień po cichu zmieniłaby 0 wierszy, z nim dostaje błąd. Voicebot zostaje
   wyłączony, ale zachowuje `agent_id` i sekret narzędzi; wtyczki z usuniętą konfiguracją są wyłączane:
   ```sql
   SET row_security = off;
   BEGIN;
   DELETE FROM tenant_twilio_config;
   DELETE FROM tenant_ai_config;
   UPDATE tenant_voicebot_config SET enabled = false, api_key_encrypted = NULL, webhook_secret_encrypted = NULL;
   UPDATE tenant_plugin_installation SET installation_config = NULL, enabled = false
    WHERE installation_config IS NOT NULL;
   COMMIT;
   ```
4. Ustaw nowy `APP_ENCRYPTION_SECRET`, wdróż nową wersję (procedura stop-all/start, sekcja 14).
5. Wpisz ponownie w panelu konfiguracje Twilio, AI, voicebota (i włącz go) oraz wtyczek (skonfiguruj, potem włącz te,
   które były włączone; zbędne zostaw wyłączone). Sprawdź testem połączenia
   tam, gdzie panel go ma. Do tego czasu funkcje tych integracji dla tenanta nie działają.

Sekrety e-mail (`EMAIL_ENCRYPTION_KEY`) i social (`SOCIAL_TOKEN_ENCRYPTION_KEY`) mają osobne klucze: następna sekcja
po tej o `APP_ENCRYPTION_SECRET`.

#### Pierwszy start z błędnym (ale nie domyślnym) kluczem

Gdy w bazie nie ma jeszcze kanarka ani zaszyfrowanych ziaren, aplikacja nie ma z czym porównać klucza: zapisze kanarek
i zaszyfruje ziarna MFA kluczem, który dostała, także jeśli konfiguracje Twilio, AI, voicebota lub wtyczek są
zaszyfrowane innym. Po przywróceniu właściwego klucza start zakończy się błędem kanarka. Do wyboru:

* **zostaw ten klucz** (jest własny i zapisany): konfiguracje zaszyfrowane poprzednim kluczem trzeba wpisać ponownie,
  jak w procedurze wyżej;
* **wróć do właściwego klucza**: zatrzymaj backend, usuń kanarek i wyzeruj MFA (ziarna zaszyfrowane błędnym kluczem;
  użytkownicy konfigurują MFA od nowa), potem uruchom z właściwym kluczem. Alternatywnie przywróć backup sprzed
  wdrożenia, wtedy MFA zostaje.
  ```sql
  SET row_security = off;
  BEGIN;
  DELETE FROM app_encryption_key_canary;
  UPDATE app_user SET mfa_enabled = false, mfa_secret = NULL WHERE mfa_secret IS NOT NULL;
  COMMIT;
  ```

#### Odtworzenie kopii na środowisko z innym kluczem

Kopia zrobiona po wdrożeniu BE-375 zawiera kanarek i sekrety zaszyfrowane kluczem źródła, więc backend z innym kluczem nie
wystartuje. Ustaw klucz źródła albo, jeśli sekrety źródła nie mają trafić do tego środowiska, przed pierwszym startem
wykonaj blok SQL z kroku 3 procedury wyżej oraz blok z usunięciem kanarka i wyzerowaniem MFA.

### TELEPHONY_WEBHOOK_SECRET — sekret webhooka telefonii (BE-386)

Sekret jest jedynym uwierzytelnieniem endpointu `POST /api/telephony/webhook` (nagłówek `X-Webhook-Secret`). Endpoint jest
publiczny (bez JWT) i publikuje zdarzenia połączeń (`CALL_INCOMING`, `CALL_ANSWERED`, ...) na szynę zdarzeń dla podanego
`tenantId`. Identyfikatory tenantów nie są tajne, więc kto zna sekret, może wstrzykiwać fałszywe zdarzenia połączeń
dowolnemu tenantowi. Do wydania BE-386 fallbackiem był publiczny `dev-secret`. Webhooki Twilio
(`/api/telephony/webhook/twilio/**`) tego sekretu nie używają: chroni je podpis `X-Twilio-Signature`.

* Generowanie: `openssl rand -hex 32` (64 znaki). Minimum: **32 znaki**.
* Na profilu `prod` backend **nie wystartuje**, gdy zmiennej brakuje, jest pusta, równa `dev-secret` lub krótsza niż
  32 znaki. Odmowa następuje przed migracjami; wartość nie trafia do logu ani do komunikatu błędu.
* Tę samą wartość ustaw **po stronie dostawcy telefonii / systemu, który wysyła zdarzenia** do
  `https://TWOJA_DOMENA/api/telephony/webhook`, jako nagłówek `X-Webhook-Secret`. Jeśli nic nie wysyła zdarzeń na ten
  endpoint (typowa instalacja z samym Twilio), wystarczy ustawić własną wartość po stronie aplikacji.
* Rotacja: nowa wartość w `.env.prod` i u nadawcy w tym samym oknie; w czasie zmiany nadawca dostanie 401 (zdarzenia są
  odrzucane, nie kolejkowane).
* `TELEPHONY_WEBHOOK_ALLOW_DEFAULT_SECRET=true` przepuszcza domyślny secret z ostrzeżeniem w logu. Ustawia to tylko
  `docker-compose.local-demo.yml`. Nigdy nie ustawiaj tego na produkcji.

### MinIO: S3_* (aplikacja) i MINIO_* (kontener) (BE-386)

* Aplikacja czyta wyłącznie `S3_ENDPOINT`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_BUCKET` (domyślnie: `minioadmin` /
  `minioadmin`). Wcześniejszy szablon ustawiał `MINIO_*`, których aplikacja nie czyta, więc po zmianie kluczy MinIO
  aplikacja nadal łączyła się jako `minioadmin` i dostawała odmowę dostępu przy zapisie nagrań.
* BE-388: na profilu `prod` backend **nie wystartuje**, gdy `S3_ACCESS_KEY` lub `S3_SECRET_KEY` brakuje, jest puste
  albo równe `minioadmin` (bez względu na wielkość liter i spacje). Komunikat wskazuje, która zmienna jest zła, nigdy
  jej wartość. Nie ma minimalnej długości ani wymogu `S3_ENDPOINT`: działa też S3 zarządzany przez dostawcę (np. AWS,
  własne klucze IAM).
* `S3_ALLOW_DEFAULT_CREDENTIALS=true` przepuszcza domyślne klucze z ostrzeżeniem w logu. Ustawia to tylko
  `docker-compose.local-demo.yml`. Nigdy nie ustawiaj tego na produkcji; jako środek doraźny przy aktualizacji
  instalacji na kluczach domyślnych patrz "Wydanie wymagające własnych kluczy S3" niżej.
* `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY` czyta compose: kontener `minio` (`MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD`) i
  `minio-init` (tworzy bucket). Ustaw je na te same wartości co `S3_ACCESS_KEY` / `S3_SECRET_KEY`. Bez nich oba
  kontenery używają `minioadmin`.
* Zmiana kluczy na istniejącym wolumenie MinIO: konto root MinIO pochodzi ze zmiennych `MINIO_ROOT_USER` /
  `MINIO_ROOT_PASSWORD` odczytywanych przy każdym starcie, nie z wolumenu. Wystarczy zmienić `MINIO_*` i `S3_*` i
  zrestartować `minio`, a stare dane (buckety, obiekty, użytkownicy IAM) zostają. Sprawdzone na obrazie
  `minio/minio:latest` (RELEASE.2025-09-07T16-13-09Z) na jednorazowym wolumenie: po zmianie root działa nowe hasło,
  stare jest odrzucane, bucket i dodany użytkownik IAM zostały, także bez `*_OLD`. Jeśli MinIO zgłosi błąd odczytu
  konfiguracji/IAM po rotacji (instalacje z szyfrowaniem konfiguracji kluczem root, czego tamten test nie obejmował),
  uruchom raz z `MINIO_ROOT_USER_OLD` / `MINIO_ROOT_PASSWORD_OLD` ustawionymi na poprzednie wartości. Przed rotacją
  zrób kopię danych.

### Limity czasu SMTP (BE-401)

Wysyłka e-maila (`POST /api/email/messages/outbound`, odpowiedzi, szablony; web i mobile) ma limity czasu, żeby zawieszony
serwer SMTP nie blokował wątku żądania bez końca. Wartości w formacie ISO-8601:

| Zmienna | Właściwość | Domyślnie | Co limituje |
|---|---|---|---|
| `EMAIL_SMTP_CONNECT_TIMEOUT` | `email.smtp.connect-timeout` | `PT10S` | nawiązanie połączenia TCP |
| `EMAIL_SMTP_READ_TIMEOUT` | `email.smtp.read-timeout` | `PT15S` | oczekiwanie na JEDNĄ odpowiedź serwera |
| `EMAIL_SMTP_WRITE_TIMEOUT` | `email.smtp.write-timeout` | `PT30S` | jedno zablokowane zapisanie do gniazda |

* **Inwariant:** `idempotency.stale-after` (`IDEMPOTENCY_STALE_AFTER`, domyślnie `PT5M`) musi być **większe** niż
  budżet `connect + 12 × read + write` (domyślnie 10 + 12 × 15 + 30 = 220 s; 12 = liczba odpowiedzi serwera w pełnej
  transakcji TLS/AUTH/MAIL/RCPT/DATA/koniec danych/QUIT). W przeciwnym razie backend **nie wystartuje** (komunikat nazywa
  obie właściwości). Podnosząc limity, podnieś też `IDEMPOTENCY_STALE_AFTER`. Limity działają na każdą odpowiedź i na
  każde zablokowane zapisanie, więc budżet jest zapasem, nie twardą granicą; `stale-after` liczy się od rezerwacji klucza,
  czyli obejmuje też pobranie załączników i pracę bazy. Przekroczenie budżetu nigdy nie powoduje duplikatu: ponowienie
  dostaje najwyżej fałszywe 409 `OUTCOME_UNKNOWN`. Zamknięcie sesji nie czeka na odpowiedź na QUIT (`quitwait=false`).
* **Klasyfikacja dla `Idempotency-Key`:** liczy się faza, nie typ wyjątku. Każdy błąd przygotowania wiadomości (np. niepoprawny adres) i w `connect()` (TCP, powitanie, EHLO,
  STARTTLS, logowanie), także timeout odczytu powitania, oznacza „na pewno nie wysłano": klucz jest zwalniany, ponowienie
  wysyła. Timeout po rozpoczęciu `sendMessage()` (MAIL/RCPT/DATA, także oczekiwanie na odpowiedź po DATA) to
  „wynik nieznany": ponowienie dostaje 409 `OUTCOME_UNKNOWN` i nie wysyła (świadomie ostrożnie także dla timeoutu przed
  samym DATA).
* Limity dotyczą tylko wysyłki SMTP. Odbiór poczty (IMAP: polling i test połączenia `POST /api/email/config/test`) ma
  osobną sesję i własne, stałe limity 10 s; nie podlegają tym właściwościom.

### EMAIL_ENCRYPTION_KEY i SOCIAL_TOKEN_ENCRYPTION_KEY — hasła e-mail i sekrety social (BE-382)

| Zmienna | Co szyfruje (AES-256-GCM) |
|---|---|
| `EMAIL_ENCRYPTION_KEY` | hasło IMAP/SMTP tenanta: `tenant.config->>'email_password'` |
| `SOCIAL_TOKEN_ENCRYPTION_KEY` | `social_integration`: `access_token_encrypted`, `app_secret_encrypted`, `verify_token_encrypted` |

* Format: 64 znaki hex (32 bajty), `openssl rand -hex 32`. Ten sam na wszystkich instancjach, z kopią poza serwerem.
* Na profilu `prod` backend **nie wystartuje**, gdy któryś klucz jest pusty, domyślny (same zera; dla social także
  publiczne hasło domyślne i jego SHA-256) lub nie ma 64 znaków hex. Dotyczy to też instalacji bez e-maila i social:
  nie ma przełącznika wyłączającego te funkcje dla całej instalacji, a administrator tenanta może je skonfigurować w
  dowolnej chwili. `EMAIL_ENABLED=false` wyłącza tylko pobieranie poczty.
* Nie ma kanarka ani narzędzia do rotacji: po zmianie klucza stare wartości przestają się odczytywać (błędy
  deszyfrowania w logu), a aplikacja startuje normalnie.

#### Social: własny klucz, który nie jest 64 znakami hex

Aplikacja używała wtedy SHA-256 z tej wartości. Ustaw ten skrót jako nowy `SOCIAL_TOKEN_ENCRYPTION_KEY`: klucz AES jest
identyczny, nic nie trzeba wpisywać ponownie. Policz go z **działającego starego kontenera** (przed jego zatrzymaniem i
przed zmianą `.env.prod`), a nie z wartości przepisanej z pliku: cudzysłowy, `$` czy komentarz w linii mogą sprawić, że
backend dostawał inną wartość, a błędny skrót wyjdzie dopiero jako błędy deszyfrowania.

```bash
docker exec cc-backend printenv SOCIAL_TOKEN_ENCRYPTION_KEY >/dev/null \
  && docker exec cc-backend printenv SOCIAL_TOKEN_ENCRYPTION_KEY | head -c -1 | sha256sum | cut -d' ' -f1
```

Dotychczasowa wartość nie pojawia się na ekranie ani w historii powłoki. Wypisany skrót **jest nowym kluczem**: traktuj go
jak sekret. Brak wyniku oznacza, że kontener nie ma tej zmiennej (klucz domyślny). To nie dotyczy hasła domyślnego ani słabych,
zgadywalnych wartości: te traktuj jak klucz domyślny.

#### Instalacja, która działała na kluczu domyślnym

Dotyczy każdej instalacji zrobionej według wcześniejszej wersji tej instrukcji (szablon `.env.prod` nie zawierał tych
zmiennych). Wartości zapisane kluczem domyślnym są faktycznie jawne dla każdego, kto ma bazę lub jej kopię: wpisz je
ponownie, a hasła, tokeny i app secret **wymień u dostawcy**. Aplikacja nie ma narzędzia do przeszyfrowania. Wykonaj
przy wdrożeniu nowej wersji, tylko dla tego klucza (tych kluczy), który zmieniasz z domyślnego:

> **Kolejność względem migracji.** Kolumny `social_integration.app_secret_encrypted` i `verify_token_encrypted` powstają w V155.
> Na schemacie starszym (np. V154) zapytanie z kroku 1 (kolumny `has_app_secret`, `has_verify_token`) i `UPDATE` z kroku 3
> dla social kończą się błędem `column ... does not exist`. Na takim schemacie: w kroku 1 pomiń te dwie kolumny, a **krok 3
> wykonaj po migracji** (job `migrate`), przy zatrzymanym backendzie, po backupie i **przed** startem nowej wersji
> (`MIGRACJA-PROD-JAVA25.md`, krok okna "Czyszczenie sekretów").

1. Przed wdrożeniem zapisz, kogo to dotyczy (role superuser lub `BYPASSRLS`), i przygotuj nowe hasła i tokeny:
   ```sql
   SET row_security = off;
   SELECT tenant_id, name, config->>'email_username' AS email_username, config->>'email_imap_host' AS imap_host,
          config->>'email_enabled' AS email_enabled
     FROM tenant WHERE config ? 'email_password';
   SELECT tenant_id, integration_id, platform, page_id, display_name, webhook_status,
          access_token_encrypted IS NOT NULL AS has_token,
          app_secret_encrypted IS NOT NULL AS has_app_secret,
          verify_token_encrypted IS NOT NULL AS has_verify_token
     FROM social_integration ORDER BY tenant_id, platform;
   ```
2. Zatrzymaj backend (wszystkie instancje) i zrób backup bazy.
3. Usuń wartości zapisane starym kluczem (rolą superuser lub `BYPASSRLS`; `social_integration` ma FORCE RLS, bez
   `SET row_security = off` rola bez tych uprawnień po cichu zmieniłaby 0 wierszy). Pozostała konfiguracja skrzynek
   zostaje, polling tych skrzynek jest wyłączany. Wierszy `social_integration` nie usuwaj: trzymają powiązanie z
   wiadomościami.

   Tylko gdy zmieniasz `EMAIL_ENCRYPTION_KEY`:
   ```sql
   SET row_security = off;
   UPDATE tenant SET config = (config - 'email_password') || '{"email_enabled": false}'::jsonb
    WHERE config ? 'email_password';
   ```
   Tylko gdy zmieniasz `SOCIAL_TOKEN_ENCRYPTION_KEY`:
   ```sql
   SET row_security = off;
   UPDATE social_integration
      SET access_token_encrypted = NULL, app_secret_encrypted = NULL, verify_token_encrypted = NULL,
          token_expires_at = NULL, webhook_status = 'INACTIVE';
   ```
4. Ustaw nowe klucze i wdróż nową wersję (stop-all/start).
5. Wpisz ponownie w panelu:
   * e-mail: konfiguracja IMAP/SMTP z **nowym hasłem** (puste pole hasła nic nie przywróci) i włączoną obsługą e-mail;
   * WhatsApp: połącz ponownie z tym samym Phone Number ID i nowym tokenem (aktualizuje istniejący wiersz);
   * app secret i verify token webhooka: w edycji sekretów integracji (verify token taki sam jak w konsoli Meta);
   * token Facebook/Instagram: wymiana kodu OAuth jest w tej wersji zaślepką, więc ponowne łączenie z panelu nie
     odtworzy istniejącej integracji. App secret i verify token można ustawić jak wyżej; wysyłka z tych integracji nie
     zadziała do czasu nowego tokenu.

   Do tego czasu wysyłka i odbiór e-maili oraz wysyłka i webhooki social dla tych tenantów nie działają (webhooki mogą
   przechodzić, jeśli ustawiony jest platformowy `*_APP_SECRET`).

Backupy sprzed zmiany nadal zawierają te wartości możliwe do odszyfrowania: dlatego wymiana u dostawcy.

#### Odtworzenie kopii na środowisko z innym kluczem

Ustaw klucze źródła albo, jeśli sekrety źródła nie mają trafić do tego środowiska, przed pierwszym startem wykonaj oba
bloki SQL z kroku 3.

### Limit żądań `tenants-by-email` (BE-414)

Publiczny `POST /api/public/tenants-by-email` ma dwie warstwy limitu:

1. **nginx** (pierwsza bramka): strefa `tenant_lookup_limit` (5 r/s per adres, `burst=10 nodelay`) na
   `location = /api/public/tenants-by-email`, z `limit_req_status 429` (domyślnie nginx odpowiada 503, a API dokumentuje 429;
   nadpisanie tylko w tej lokacji, `auth_limit` i `api_limit` bez zmian). Dla wielu agentów za jednym NAT to realnie
   ok. 300 żądań/min utrzymanych z jednego adresu. Strefa liczy po pełnym adresie klienta (`$binary_remote_addr`), także
   dla IPv6: rotacja adresów w obrębie /64 omija ją (znane ograniczenie; backend łapie to niżej).
2. **backend** (druga bramka): `TenantLookupRateLimiter`, Redis, jedno okno (domyślnie 15 min): 200 żądań per IP i 10 per
   znormalizowany e-mail. Adres IPv6 jest liczony po prefiksie /64 (IPv4 bez zmian, IPv4-mapped jak IPv4). W kluczach
   Redis e-mail występuje wyłącznie jako skrót SHA-256. Liczone jest każde żądanie przed wyszukaniem konta, więc 429 zależy
   od ruchu, nie od istnienia konta. Po przekroczeniu: 429 ProblemDetail z `Retry-After`.

Decyzje i kompromisy:

- **Redis niedostępny = błąd żądania (fail-closed)**, tak samo jak w limicie logowania (`LoginRateLimiter`): bez Redis nie
  ma logowania, więc dodatkowy tryb „przepuść" tylko osłabiłby ochronę. Wyjątek: `null` z wykonania skryptu (nigdy na
  działającym połączeniu) przepuszcza żądanie i zwiększa metrykę `security.tenant-lookup.script-null` (zalecany alert
  na wartość > 0).
- **Blokada e-maila ofiary:** kto zna e-mail, może 10 żądaniami w oknie sprawić, że `tenants-by-email` dla tego e-maila
  zwraca 429 (najwyżej jedno okno, 15 min, i tylko dla wyszukiwania organizacji). Samo logowanie (hasło) nie jest
  blokowane tym licznikiem. Odmowa licznika IP nie zużywa budżetu e-maila, więc jeden adres nie zrobi tego ponad własny
  limit per IP.
- Wartości: `TENANT_LOOKUP_MAX_REQUESTS_PER_IP`, `TENANT_LOOKUP_MAX_REQUESTS_PER_EMAIL`,
  `TENANT_LOOKUP_RATE_WINDOW_SECONDS` (walidowane przy starcie, muszą być dodatnie).
- Konfiguracja nginx na staging/prod nie jest osobnym plikiem w repo: kopie to bloki w sekcji 7.4 i local-demo tego
  dokumentu oraz `nginx/nginx-local-demo.conf`; zmieniając jedną, zmień wszystkie (pilnuje tego `NginxTenantLookupLimitTest`).

### Adres klienta za reverse proxy i limit logowań (BE-354)

Backend ustawia `server.forward-headers-strategy=native`: `request.getRemoteAddr()` (z niego `AuthController` bierze adres do
limitu prób logowania) jest adresem klienta z nagłówka `X-Forwarded-For` **tylko wtedy, gdy połączenie przychodzi z zaufanego
proxy** (`SERVER_TRUSTED_PROXIES`, regex; domyślnie loopback i sieci prywatne). Z każdego innego źródła nagłówek jest ignorowany.
Nginx z repozytorium dopisuje adres, który widział (`$proxy_add_x_forwarded_for`), a backend liczy od prawej pierwszy adres
spoza zaufanych proxy, więc wpis podstawiony przez klienta po lewej stronie nie ma znaczenia.

Warunki bezpieczeństwa:
- **Port backendu (8080) nie może być osiągalny z zewnątrz** (docker: `expose`, nie `ports`; firewall/security group). Inaczej każdy
  z sieci prywatnej, wskazanej w `SERVER_TRUSTED_PROXIES`, mógłby podać dowolny `X-Forwarded-For` i obejść limit logowań.
- Na produkcji zawęź `SERVER_TRUSTED_PROXIES` do podsieci, w której stoi nginx/load balancer (np. `172\.20\.0\.\d+`); domyślna
  wartość obejmuje wszystkie sieci prywatne.
- Przy łańcuchu (CDN/ngrok przed nginx) adresem klienta jest pierwszy adres spoza zaufanych proxy; jeśli ten element też ma być
  zaufany, dodaj jego sieć do `SERVER_TRUSTED_PROXIES`.
- Zmiana dotyczy każdego kodu czytającego `getRemoteAddr()`: dziś tylko limiter logowań (`AuthController`) oraz szczegóły
  uwierzytelnienia Springa (`WebAuthenticationDetails.remoteAddress`, nieużywane w decyzjach). Audyt (`audit_log.ip_address`) nie zapisuje IP.
- `X-Forwarded-Host`/`X-Forwarded-Port` nie są honorowane (nazwa serwera zostaje z nagłówka `Host`).
- Na profilu `prod` bez `SERVER_TRUSTED_PROXIES` backend loguje przy starcie WARN (`[ClientIp] SERVER_TRUSTED_PROXIES is not set`);
  start nie jest blokowany, bo demo lokalne działa na profilu `prod` z domyślnym zakresem, a istniejące wdrożenia nie mogą przestać
  się uruchamiać po aktualizacji. Produkcyjne wdrożenie powinno ustawić zmienną jawnie.
- **HSTS ustawia nginx, nie backend.** Backend honoruje `X-Forwarded-Proto`, więc każde jego żądanie wygląda na https; domyślny
  nagłówek Spring Security (`Strict-Transport-Security: max-age=31536000; includeSubDomains`) przypiąłby host i wszystkie jego
  subdomeny na rok na podstawie nagłówka, którego nikt świadomie nie ustawił (nginx demo wpisuje na sztywno `X-Forwarded-Proto https`
  także dla http na localhost). Dlatego Spring Security ma HSTS wyłączone, a na prawdziwym hoście https nginx musi ustawić np.
  `add_header Strict-Transport-Security "max-age=31536000" always;` (`includeSubDomains` tylko świadomie).

Runbook limitera logowań:
- Udane logowanie odejmuje jedną próbę od licznika IP, więc napastnik z JEDNYM ważnym kontem, który na przemian zgaduje i loguje
  się poprawnie, nie podnosi licznika IP (offset 1:1). Zgadywanie jest wtedy ograniczone tylko limitami per (IP, konto) i per
  konto, czyli per ofiara; jedna próba na wiele kont z jednego adresu nie trafi w sufit IP. Mitygacja: monitoruj logi `[RateLimit]`
  i nieudane logowania (`[Auth] Nieudana próba logowania`) w podziale na IP, alarmuj na wiele różnych kont z jednego adresu.
- Gdy licznik IP spadnie do 0, klucz zostaje z dotychczasowym TTL; kolejne `INCR` zwraca 1 i `EXPIRE` rozpoczyna pełne okno od
  nowa (okno może się więc przedłużyć najwyżej o jedno okno, 15 min). Nie jest to błąd.

Limity logowania (Redis, okno 15 min): 5 prób na (IP, konto), 100 na konto niezależnie od IP, 50 na IP. Konto w kluczach Redis i
logach występuje tylko jako skrót SHA-256 (e-mail w logach jest maskowany). Skutek uboczny limitu per konto: ktoś, kto zna e-mail,
może zablokować logowanie tego konta na okno (blokada, nie obejście; liczy ją log `[RateLimit]`).

### Klucze podpisu JWT — własna para RSA, montowanie, zmiana klucza (BE-385)

Tokeny dostępu są podpisywane algorytmem RS256 parą kluczy RSA (nie ma tu sekretu tekstowego: zmienne `JWT_SECRET`,
`JWT_EXPIRATION_MS` i `JWT_REFRESH_EXPIRATION_MS` nie istnieją, aplikacja ich nie czyta; czasy życia ustawiają
`JWT_ACCESS_TOKEN_TTL` i `JWT_REFRESH_TOKEN_TTL` w sekundach).

W repozytorium (`backend/app/src/main/resources/keys/*.pem`, w historii Git od pierwszego commita) i w każdym zbudowanym
obrazie jest para kluczy **do testów i trybu dev**. Każdy, kto ma repozytorium lub obraz, może nią wystawić token z
dowolną rolą i tenantem, więc uznaj ją za skompromitowaną na stałe.

* Na profilu `prod` backend **nie wystartuje**, gdy klucz prywatny lub publiczny to klucz z repozytorium (rozpoznawany po
  zawartości, nie po ścieżce: kopia pliku w innym miejscu lub w `JWT_*_KEY_VALUE` też jest odrzucana), gdy klucza nie da
  się wczytać, ma mniej niż 2048 bitów albo klucze nie tworzą pary. Odmowa następuje przed migracjami i przed wydaniem
  jakiegokolwiek tokenu; komunikat nie zawiera treści klucza.
* Wyjątek tylko dla demo lokalnego: `APP_JWT_ALLOW_REPOSITORY_KEY=true` (ustawia go wyłącznie
  `docker-compose.local-demo.yml`; start z ostrzeżeniem w logu). To osobna flaga od `APP_ENCRYPTION_ALLOW_DEFAULT_KEY`.
  **Nigdy nie ustawiaj jej na produkcji ani na demo dostępnym z internetu** (ngrok): generuj własną parę.
* Ta sama para musi być na **wszystkich** instancjach (token wystawiony przez jedną musi przejść na drugiej).

#### Generowanie własnej pary

Na zaufanej maszynie (nie w katalogu repozytorium), np. `/opt/contact-center/secrets/jwt/`:

```bash
umask 077
mkdir -p /opt/contact-center/secrets/jwt && cd /opt/contact-center/secrets/jwt
# klucz prywatny RSA 3072 bit w formacie PKCS#8 (wymagany: "-----BEGIN PRIVATE KEY-----"), bez hasła
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out private.pem
# odpowiadający mu klucz publiczny (X.509 SubjectPublicKeyInfo: "-----BEGIN PUBLIC KEY-----")
openssl pkey -in private.pem -pubout -out public.pem
chmod 755 .                 # katalog musi być przechodni dla użytkownika kontenera (umask 077 dał 700)
chmod 600 private.pem
chmod 644 public.pem        # klucz publiczny nie jest tajny
# UID użytkownika kontenera: patrz uwaga o właścicielu pliku niżej; potem: chown <uid> private.pem
```

Uwagi:

* `openssl genrsa` zapisuje format PKCS#1 (`BEGIN RSA PRIVATE KEY`), którego aplikacja nie czyta. Użyj `genpkey`
  albo przekonwertuj: `openssl pkcs8 -topk8 -nocrypt -in stary.pem -out private.pem`.
* Obraz backendu działa jako użytkownik `ccapp` (nie-root; `Dockerfile.backend`: `adduser -S`, UID nadany przez
  Alpine, nie stały). Musi on wejść do katalogu (`chmod 755` katalogu, jak wyżej) i odczytać oba pliki: `public.pem`
  (`644`) i `private.pem`. Klucz prywatny zostaje `600`, a jego właścicielem ma być ten UID. Sprawdź UID w swoim
  obrazie (nadpisz `ENTRYPOINT`, inaczej `id -u` trafi jako argument aplikacji i uruchomi backend):
  `docker compose --env-file .env.prod -f docker-compose.yml -f docker-compose.prod.yml run --rm --no-deps --entrypoint id backend -u`
  (dopasuj pliki `-f` do swojej instalacji), potem `chown <uid> private.pem`. Bez tego start kończy się błędem
  "cannot be read". Nie rób `chmod 644` na kluczu prywatnym.
* Do `JWT_*_KEY_LOCATION` wpisuj wyłącznie ścieżkę. Treść PEM wklejona w `*_LOCATION` jest rozpoznawana i nigdy nie
  trafia do komunikatu błędu, ale nadal nie zadziała: treść idzie do `JWT_*_KEY_VALUE`.
* Kontrola kluczy działa tylko na profilu `prod` (obraz uruchamia go domyślnie). Uruchomienie produkcyjne bez profilu
  `prod` jest nieobsługiwane: na innym profilu para z repozytorium nie jest odrzucana.
* Zrób kopię pary poza serwerem (menedżer sekretów, zaszyfrowany backup). Utrata klucza prywatnego = konieczność
  wygenerowania nowej pary i wylogowania wszystkich.
* Nie umieszczaj pary w repozytorium, w obrazie (`COPY`) ani w `.env.prod`.

#### Montowanie do kontenera

Montuj katalog tylko do odczytu i wskaż pliki zmiennymi (w `docker-compose.prod.yml` z sekcji 7.5, w usłudze `backend`):

```yaml
    volumes:
      - backend_logs:/var/log/contact-center
      - /opt/contact-center/secrets/jwt:/run/secrets/jwt:ro
```

oraz w `.env.prod`: `JWT_PRIVATE_KEY_LOCATION=file:/run/secrets/jwt/private.pem` i
`JWT_PUBLIC_KEY_LOCATION=file:/run/secrets/jwt/public.pem`. Zamiast plików można podać treść PEM w
`JWT_PRIVATE_KEY_VALUE` / `JWT_PUBLIC_KEY_VALUE` (ma pierwszeństwo przed `*_LOCATION`), co jest wygodne w K8s Secret
lub menedżerze sekretów, ale wielolinijkowa wartość w pliku `.env` łatwo się psuje; w Dockerze Swarm/K8s montuj plik.
Sprawdź po starcie, że log nie zawiera ostrzeżenia `The signing key is the PUBLIC key pair from the repository`.

Kontrola pary przed startem (oba polecenia muszą wypisać ten sam skrót; nie wypisują klucza prywatnego):

```bash
openssl pkey -in private.pem -pubout -outform DER | sha256sum
openssl pkey -pubin -in public.pem -outform DER | sha256sum
```

#### Zmiana (rotacja) klucza: wszyscy muszą zalogować się ponownie

Nowa para unieważnia wszystkie tokeny dostępu (podpis przestaje się zgadzać). Refresh tokeny są wartościami w tabeli
`refresh_token`, niezależnymi od klucza, więc same przeżyłyby zmianę i klient odnowiłby sesję po cichu. Dlatego aplikacja
zapisuje w bazie skrót klucza publicznego (tabela `jwt_signing_key_state`, V166, sam skrót, bez treści klucza) i **przy
starcie z innym kluczem unieważnia wszystkie refresh tokeny** wszystkich tenantów i SUPER_ADMIN, w jednej transakcji
z zapisem nowego skrótu. Nie trzeba nic robić w SQL.

1. Wygeneruj nową parę (jak wyżej) obok starej i zrób kopię.
2. **Bez rolling deploy:** zatrzymaj wszystkie instancje backendu, podmień pliki (lub zmienne `*_VALUE`), uruchom
   wszystkie. Instancja ze starym kluczem, która działa dalej, wystawia tokeny odrzucane przez nowe; instancja
   uruchomiona ponownie ze starym kluczem unieważni sesje jeszcze raz.
3. W logu pierwszej instancji: `[JWT] The signing key has changed: N refresh tokens revoked`.
4. Użytkownicy są wylogowani (frontend przekieruje na logowanie przy pierwszym żądaniu). Agentom w trakcie rozmowy
   sesja głosowa nie jest przerywana po stronie telefonii, ale panel wymaga ponownego logowania: wybierz godzinę poza
   szczytem.
5. Instalacja, która działała na kluczu z repozytorium: wykonaj tę procedurę jak najszybciej; do czasu zmiany każdy z
   dostępem do repozytorium może podszyć się pod dowolnego użytkownika, także SUPER_ADMIN.

Pierwszy start z tą wersją (tabela `jwt_signing_key_state` jest jeszcze pusta): poprzedni klucz nie jest znany, więc przy
własnym kluczu aplikacja unieważnia wszystkie sesje (jednorazowo), a przy kluczu z repozytorium (demo, dev) ich nie rusza.
Wiersz tej tabeli usuwaj tylko po to, by świadomie wymusić ponowne logowanie wszystkich przy następnym starcie.

**Powrót do starego obrazu (rollback):** starszy obraz nie zna tabeli `jwt_signing_key_state` i ją ignoruje. Jeśli na
starym obrazie zmieniono w międzyczasie klucz, a potem wrócisz na nową wersję z kluczem równym zapisanemu skrótowi,
aplikacja nic nie unieważni, a refresh tokeny z okresu pośredniego przeżyją. W takim przypadku usuń wiersz przed
startem nowego obrazu: `DELETE FROM jwt_signing_key_state;` (wymusi jednorazowe wylogowanie wszystkich).

### Kanały Redis cc:ws:* — HMAC, rotacja, ACL (BE-242, BE-249)

Instancje backendu wymieniają się przez Redis pub/sub dwoma rodzajami kopert: zdarzeniami WebSocket (`cc:ws:fanout:<env>`,
BE-175) i poleceniami zamknięcia sesji po logout/dezaktywacji/zmianie roli (`cc:ws:session-control:<env>`, BE-233).
Napastnik z dostępem do `PUBLISH` w Redis mógłby sfałszować kopertę z poprawnym tenantem, więc **każda koperta jest
podpisana HMAC-SHA256**: jeden wspólny sekret dla wszystkich kanałów `cc:ws:*`, nazwa kanału jest częścią podpisanych
danych (koperty nie da się przenieść z jednego kanału na drugi), porównanie w stałym czasie, podpis obejmuje też czas
publikacji. **Powtórki (replay).** Okno świeżości (`WEBSOCKET_HMAC_MAX_AGE`, domyślnie 5 min, twarda górna granica 15 min)
jedynie ODCINA bardzo stare koperty; przed powtórką w oknie chroni co innego: (1) odbiorca pamięta podpisy ostatnich
kopert i drugą kopię tego samego podpisu odrzuca (`reason=replay`, `ws_session_control_dropped_total`,
`ws_fanout_dropped_total`), (2) zamknięcie z koperty obejmuje wyłącznie sesje zarejestrowane do czasu publikacji koperty
(+ `websocket.session.control.replay-tolerance`, domyślnie 5 s), więc powtórzona koperta nie zamknie sesji powstałych po
ponownym logowaniu ani po reaktywacji tenanta. Napastnik z dostępem do Redis i sekretem nadal może podpisać NOWĄ kopertę —
dlatego sekret i `REDIS_PASSWORD` są jedyną barierą (ACL: BE-241).

| Zmienna | Znaczenie |
|---|---|
| `WEBSOCKET_HMAC_SECRET` | bieżący sekret; **wymagany na prod**, min. 32 bajty (UTF-8). Backend podpisuje nim zawsze |
| `WEBSOCKET_HMAC_PREVIOUS_SECRET` | drugi sekret akceptowany przy weryfikacji (tylko na czas rotacji) |
| `WEBSOCKET_HMAC_ACCEPT_UNSIGNED` | `true` = tryb przejściowy: koperty BEZ podpisu są akceptowane (do rolling deploy z wersji bez podpisu); koperty ze ZŁYM podpisem są odrzucane zawsze |
| `WEBSOCKET_HMAC_MIN_SECRET_BYTES` | minimalna długość; nie da się jej obniżyć poniżej 32 (twarda podłoga w kodzie) |

**Kanał synchronizacji wtyczek (BE-245).** Ten sam sekret i ta sama zasada obejmują trzeci kanał, `cc:plugin:sync:<env>`
(zdarzenia `INSTALLATION_CHANGED`, `VERSION_REVOKED`, `CIRCUIT_OPENED/CLOSED`; BE-178): NIE ma osobnej zmiennej —
`WEBSOCKET_HMAC_SECRET`, `WEBSOCKET_HMAC_PREVIOUS_SECRET` (rotacja) i `WEBSOCKET_HMAC_ACCEPT_UNSIGNED` (tryb przejściowy)
działają identycznie, a brak sekretu na prod blokuje start także dla tego kanału (jeden bean podpisujący). Bez podpisu
każdy z dostępem do `PUBLISH` mógłby wymuszać przeładowania wtyczek wybranych tenantów. Odrzucone koperty są liczone
metryką `ws_channel_signature_rejected_total{channel="plugin-sync",reason}` (ta sama co dla kanałów WS) oraz
`plugin_sync_ignored_total{reason}` (`missing_signature` | `bad_signature` | `stale_signature` | `replay`); każdy przyrost
`bad_signature` na `plugin-sync` traktuj jak próbę fałszerstwa. Zdarzenie jest tylko podpowiedzią — odrzucona (także
omyłkowo, np. w oknie rotacji sekretu albo rolling deployu z instancją bez podpisu) koperta jest nadrabiana okresową
rekoncyliacją z DB w <= 30 s. Kolejność wdrożenia i rotacji jest wspólna z kanałami `cc:ws:*` (poniżej); procedura rolling deployu dla kanału wtyczek
jest w podsekcji „Rolling deploy a synchronizacja wtyczek (BE-246)” poniżej.

**Generowanie** (na serwerze, wartość wklej do `.env.prod`; nie commituj jej i nie wypisuj w logach):

```bash
openssl rand -base64 48
```

**Start na prod.** Profil `prod` ustawia `websocket.hmac.required=true`: brak `WEBSOCKET_HMAC_SECRET` albo sekret krótszy niż
32 bajty kończy start aplikacji błędem z nazwą zmiennej. Profile `dev`/`test` nie wymagają sekretu (podpisywanie jest wtedy
wyłączone). To samo dotyczy `WEBSOCKET_SESSION_ENV` (jawna nazwa środowiska kanału sterowania sesjami, bez wartości domyślnej na prod).

**Zegary (NTP).** Znacznik unieważnienia porównuje `iat` tokenu (zegar instancji wystawiającej) z czasem zdarzenia (zegar
instancji obsługującej zmianę), a podpis koperty niesie czas publikacji. Wszystkie hosty backendu MUSZĄ mieć zsynchronizowany
czas (NTP/chrony, dryf < 1 s): przy większym dryfie świeżo zalogowany użytkownik może być chwilowo odrzucany po
`logoutAll`/zmianie roli, a koperty z hosta z dryfem > okno świeżości dostają `stale_signature`.

**Metryki** (`/actuator/prometheus`): `ws_channel_signature_rejected_total{channel,reason}` z `reason` =
`bad_signature` | `missing_signature` | `stale_signature` (alert: każdy przyrost `bad_signature` to próba fałszerstwa albo
niespójna konfiguracja sekretu), `ws_channel_signature_unsigned_accepted_total{channel}` (tryb przejściowy; po wdrożeniu
powinien być 0), gauge `ws_channel_accept_unsigned` (**1 = tryb przejściowy włączony** — alert, gdy równe 1 poza oknem
wdrożenia: zapomniane `WEBSOCKET_HMAC_ACCEPT_UNSIGNED=true` na stałe wyłącza ochronę przed fałszerstwem),
`ws_sessions_close_abandoned_total` (alarm: zamknięcie sesji nie dochodzi do klienta mimo wielu prób; sesja NIE jest
porzucana, ponawianie trwa co 60 s) oraz dla kanału fan-out także `ws_fanout_dropped_total{direction="receive",reason}`.

**Wdrożenie z wersji bez podpisu (rolling deploy).** Stara wersja nie podpisuje, więc nowa musi chwilowo akceptować koperty
bez podpisu: (1) ustaw `WEBSOCKET_HMAC_SECRET` oraz `WEBSOCKET_HMAC_ACCEPT_UNSIGNED=true` i wdróż kolejne instancje;
(2) gdy wszystkie są nowe i `ws_channel_signature_unsigned_accepted_total` przestaje rosnąć, ustaw
`WEBSOCKET_HMAC_ACCEPT_UNSIGNED=false` i wdróż ponownie. Uwaga: nowa wersja wysyła nowe typy kopert sterujących
(`CLOSE_SESSION`, `CLOSE_USER_EXCEPT_SESSION`) i powód `PASSWORD_CHANGED`; stara instancja policzy je jako `malformed`
(sesje na niej wygasną najpóźniej z tokenem) — dotyczy tylko okna rolling deploy.

**Rolling deploy kanału synchronizacji wtyczek a podpis (BE-245).** Ten krok dotyczy WYŁĄCZNIE podpisu kopert
`cc:plugin:sync:<env>` i jest niezależny od BE-246:

- **Instancja z BE-178, ale bez podpisu BE-245** publikuje koperty bez `sig`. Nowe instancje odrzucają je jako
  `missing_signature`, dopóki `WEBSOCKET_HMAC_ACCEPT_UNSIGNED=false`; odrzucone zdarzenie nadrabia okresowa rekoncyliacja z DB
  w <= 30 s (`plugins.sync.reconcile-interval-ms`), więc nic nie zostaje nieaktualne na stałe.
- **Kolejność:** (1) wdrażaj nowe instancje z `WEBSOCKET_HMAC_SECRET=<sekret>` ORAZ `WEBSOCKET_HMAC_ACCEPT_UNSIGNED=true`
  (nowe przyjmują koperty starych bez podpisu, stare ignorują pole `sig`); (2) gdy żadna stara instancja nie została i
  `ws_channel_signature_unsigned_accepted_total{channel="plugin-sync"}` przestaje rosnąć, ustaw
  `WEBSOCKET_HMAC_ACCEPT_UNSIGNED=false` i wdróż ponownie (gauge `ws_channel_accept_unsigned` = 0). Zapomniane `true` na stałe
  wyłącza ochronę przed fałszerstwem kanału (alert na gauge).

**Rolling deploy a synchronizacja wtyczek (BE-246).** Koperta kanału `cc:plugin:sync:<env>` NIE jest wersjonowana pod
kątem rolling deployu; zamiast tego obowiązuje procedura (zdarzenie jest tylko podpowiedzią - źródłem prawdy jest DB):

- **Instancja sprzed BE-178** (bez nasłuchu kanału i bez rekoncyliacji) nie dostaje żadnych zdarzeń i nie nadrabia ich
  sama. Jej restart (w tej samej, starej wersji) daje wyłącznie stan z chwili startu (start ładuje wszystkie włączone
  instalacje z DB), a każda późniejsza zmiana wtyczek znów do niej nie dotrze - **restart starej wersji więc niczego trwale nie
  naprawia:** nadal nie ma nasłuchu ani rekoncyliacji. Na czas okna wdrożenia
  włączenie/wyłączenie/odwołanie wtyczki widać na takiej instancji z opóźnieniem; ogranicz zmiany wtyczek (zwłaszcza `REVOKED`,
  kill switch) do czasu zakończenia wdrożenia, a instancje starej wersji **zastępuj nowymi jako pierwsze albo wyłącz je z puli
  ruchu** (nie restartuj ich w tej samej wersji).
- **Instancja sprzed BE-246** (z BE-178/245) nie robi half-open: obwód otwarty (po 5 błędach albo zdarzeniem z innej
  instancji) zostaje otwarty **do restartu tej instancji** albo do zmiany instalacji przez administratora; nie przeładowuje też
  JAR-a po zmianie checksumu w katalogu i nie ładuje leniwie zasobów UI po id. Nowe instancje zamykają obwód udaną próbą
  i rozgłaszają `CIRCUIT_CLOSED`, ale instancja sprzed BE-246 nadal go zastosuje tylko jako zwykłe zdarzenie (zamknie obwód
  lokalnie, jeśli go ma) - obwód otwarty lokalnie przez nią samą nie ma samoleczenia. Dla wtyczek zawodzących w trakcie okna wdrożenia
  oczekuj, że instancje starej wersji będą pomijać wywołania do własnego restartu/wymiany.
- **Weryfikacja po wdrożeniu:** `plugin_sync_received_total{type}` rośnie na każdej instancji po włączeniu testowej wtyczki,
  `plugin_sync_ignored_total{reason="missing_signature"}` nie rośnie, a wtyczka wyłączona na jednej instancji znika z
  pozostałych w <= 30 s. Dodatkowo `plugin_sync_reload_refused_total` powinno być 0 (przyrost = nowy JAR nie przeszedł
  weryfikacji SHA-256, wtyczka dalej działa na starym uchwycie; WARN w logu ze szczegółami) oraz
  `plugin_sync_asset_lazy_total{result="waiters_shed"}` (przyrost = wiele żądań zasobów UI na to samo wolno ładowane id; 503 + `Retry-After`).
- **Nowe nadpisanie JAR tej samej wersji** (`overwrite=true`) jest przeładowywane przez rekoncyliację każdej instancji po
  zmianie checksumu w katalogu (BE-246): nowy JAR jest pobierany i weryfikowany (SHA-256) PRZED wyładowaniem starego; przy
  niezgodności stary uchwyt dalej obsługuje ruch, a kolejna próba następuje po `plugins.sync.failed-load-backoff-ms` (60 s).
  Instancja sprzed BE-246 zachowa stary JAR do restartu.
- **Konfiguracja:** `PLUGINS_CIRCUIT_BREAKER_OPEN_TTL` (domyślnie `60s`), `PLUGINS_CIRCUIT_BREAKER_OPEN_TTL_JITTER`
  (domyślnie `0.1` = +/-10%, rozprasza próby instancji), `PLUGINS_SYNC_ASSET_LAZY_MAX_WAITERS` (domyślnie 4 wątki HTTP na jedno
  wolne ładowanie).
- **Wykonawcy synchronizacji wtyczek i kwarantanna `onActivate` (BE-244).** Nowe zmienne (wszystkie opcjonalne, wartości
  domyślne wystarczają dla jednej-kilku replik; reszta budżetu zasobów: BE-180):

  | Zmienna | Domyślnie | Znaczenie |
  |---|---|---|
  | `PLUGINS_SYNC_LOAD_THREADS` / `PLUGINS_SYNC_LOAD_QUEUE` | 2 / 64 | priorytetowy wykonawca (prze)ładowań po zdarzeniu (enable, zmiana wersji/konfiguracji) - nie czeka za rekoncyliacją okresową |
  | `PLUGINS_SYNC_ASSET_LAZY_THREADS` / `PLUGINS_SYNC_ASSET_LAZY_QUEUE` | 2 / 16 | osobny wykonawca leniwego ładowania zasobów UI (publiczny endpoint), nigdy wspólny z rekoncyliacją |
  | `PLUGINS_SYNC_ASSET_LAZY_RATE_PER_SECOND` / `PLUGINS_SYNC_ASSET_LAZY_RATE_BURST` | 10 / 20 | globalny rate limit skanów tenantów dla nieznanych id (przed skanem); nadmiar = 503 + `Retry-After` |
  | `PLUGINS_LIFECYCLE_CALLBACK_TIMEOUT_MS` | 10000 | timeout `onActivate`/`onDeactivate`; po nim wątek wtyczki zostaje osierocony |
  | `PLUGINS_LIFECYCLE_MAX_ORPHANS_PER_PLUGIN` / `PLUGINS_LIFECYCLE_MAX_ORPHANS_TOTAL` | 2 / 8 | limit osieroconych watkow callbackow (po timeoucie) na (tenant, wtyczka) i laczny; po przekroczeniu `load` tej wtyczki jest odrzucany (409, kwarantanna) bez dotykania puli, az sieroty sie zakoncza. Klucz limitu nie zalezy od konfiguracji wtyczki. Laczny limit dotyczy tylko wtyczek, ktore juz maja sieroty |
  | `PLUGINS_LIFECYCLE_QUARANTINE_TTL_MS` / `PLUGINS_LIFECYCLE_QUARANTINE_MAX_TTL_MS` | 600000 / 3600000 | kwarantanna instalacji po timeoucie `onActivate` ORAZ `onDeactivate` (bez ponowień w pętli); kolejny timeout tego samego wejścia podwaja TTL do maksimum |

  Walidacja: `plugins.sync.*` (stawki, liczby watkow, pojemnosci kolejek, timeouty) musi byc dodatnie - zla wartosc blokuje start aplikacji (BE-244 N3). `asset_queue_full` i `shed` zwracaja 503 + `Retry-After` (jak `rate_limited`), nie 404; `plugin_sync_reconcile_total{result="load_queue_full|coalesced"}`.

  Nowe/zmienione metryki (Prometheus): `plugin_lifecycle_orphaned` (gauge: wiszące callbacki zajmujące wątki puli; alarm przy
  `>= PLUGINS_LIFECYCLE_MAX_THREADS / 2`), `plugin_lifecycle_timeout_total{callback}` (callback wystartował i nie skończył),
  `plugin_lifecycle_rejected_total{callback}` (przepełnienie puli - to NIE wina wtyczki), `plugin_lifecycle_quarantine_total{result="entered|rejected|orphan_limit"}`,
  `plugin_sync_dropped_total{reason}` z nowymi powodami `load_queue_full` i `asset_queue_full` (obok `sync_queue_full`,
  `revoke_queue_full`; każdy odrzut = WARN/ERROR w logu, a rekoncyliacja z DB nadrabia stan w <= 30 s) oraz
  `plugin_sync_asset_lazy_total{result}` z nowymi/istotnymi wartościami `rate_limited` (przekroczony rate limit),
  `shed` (limit RÓŻNYCH id naraz) i `negative_cache` (powtórne nieznane id). Ciągły wzrost `rate_limited`/`shed` przy
  braku wzrostu `loaded` oznacza skanowanie losowych id publicznego endpointu - rozważ limit na brzegu (WAF/ingress).
  Instalacja w kwarantannie zwraca przy próbie `enable`/przeładowania komunikat „w kwarantannie po timeoucie onActivate()"
  do wygaśnięcia TTL albo do zmiany wersji/konfiguracji; restart instancji czyści kwarantannę (stan w pamięci).

**Rotacja sekretu bez utraty zdarzeń** (3 kolejne rolling deploye; „poprzedni” oznacza tu „drugi akceptowany”):

1. akceptuj nowy sekret obok starego: `WEBSOCKET_HMAC_SECRET=<STARY>`, `WEBSOCKET_HMAC_PREVIOUS_SECRET=<NOWY>`;
2. przełącz podpisywanie: `WEBSOCKET_HMAC_SECRET=<NOWY>`, `WEBSOCKET_HMAC_PREVIOUS_SECRET=<STARY>` (instancje z kroku 1 i 2
   wymieniają zdarzenia w obie strony — sprawdzone testem integracyjnym);
3. po wdrożeniu wszystkich instancji usuń stary: `WEBSOCKET_HMAC_PREVIOUS_SECRET=` (puste).

Nie wolno od razu zamienić `SECRET` na nowy na wszystkich instancjach bez kroku 1: instancje jeszcze niezaktualizowane
odrzuciłyby koperty podpisane nowym sekretem (`bad_signature`), a zdarzenia WebSocket byłyby tracone.

**Redis ACL dla kanałów `cc:ws:*` (zalecenie, poza zakresem BE-242; realizuje BE-241).** HMAC chroni autentyczność kopert,
ale nie przed zalewaniem kanału ani czytaniem ruchu. Zalecana separacja ról w Redis 6+: osobny użytkownik aplikacji z
uprawnieniem `PUBLISH`/`SUBSCRIBE` wyłącznie na `cc:ws:*`, `cc:plugin:*` i potrzebne klucze (`~jwt:blacklist:*`,
`~ws:*`, `~session:*`, ...), bez `+@dangerous` i bez `PSUBSCRIBE *`, np.:

```
ACL SETUSER cc-app on >HASLO ~* &cc:ws:* &cc:plugin:* +@all -@dangerous -@admin
```

`REDIS_PASSWORD` pozostaje jedyną barierą wstępu — nie zapisuj go w repozytorium (patrz BE-241 po komplet reguł i limity buforów
klientów pub/sub).

**Demo lokalne (`docker-compose.local-demo.yml`)** działa na `SPRING_PROFILES_ACTIVE=prod`, więc też wymaga sekretu:
dopisz `WEBSOCKET_HMAC_SECRET=<openssl rand -base64 48>` do `.env.local-demo` (plik jest śledzony w git z wartościami
zastępczymi — lokalne sekrety trzymasz tylko w working tree i NIE dodajesz ich do commita). Compose przekazuje
zmienną do kontenera backendu (`WEBSOCKET_HMAC_SECRET: ${WEBSOCKET_HMAC_SECRET:-}`) i ustawia
`WEBSOCKET_SESSION_ENV` (domyślnie `local-demo`); uruchamiaj zawsze z `--env-file .env.local-demo`.

**Jednorazowy skutek wdrożenia (release notes, BE-249).** Access tokeny wystawione przed wdrożeniem nie mają claimu `sid`,
a rodziny refresh tokenów powstają dopiero przy kolejnym logowaniu/odświeżeniu (migracja V152 nadaje aktywnym tokenom
rodzinę = ich id). W oknie do TTL access tokenu (15 min): (1) wylogowanie lub samodzielna zmiana hasła takim tokenem zamyka
sesje WS wszystkich urządzeń użytkownika (nie tylko bieżącego) i użytkownik łączy się ponownie po odświeżeniu tokenu;
(2) znacznik per urządzenie nie obejmuje tokenów bez `sid` (wygasają z `exp`). Nie wymaga działań operatora.

**Znaczniki unieważnienia tokenów (Redis).** Logout, dezaktywacja, zmiana roli, reset i zmiana hasła zapisują w Redis
znacznik „unieważnione od” (`ws:revoked-since:{userId}` albo `ws:revoked-since:sid:{sid}`, TTL = czas życia access tokenu
+ 1 min); token wystawiony PRZED znacznikiem jest odrzucany zarówno przy CONNECT WebSocket, jak i w `JwtAuthFilter`. Przy
awarii Redis ścieżka HTTP zachowuje się jak przy blackliście JWT (żądanie bez uwierzytelnienia → 401), a CONNECT jest
odrzucany (`WS_INTERNAL`, fail-closed). Status tenanta (`INACTIVE`) blokuje login, refresh, CONNECT i HTTP przez lokalny
cache 30 s na instancję (`TENANT_STATUS_GATE_TTL`), więc reaktywacja na innej instancji jest widoczna po najwyżej 30 s.

---

## 9. Krok 7 — Certyfikat SSL (Let's Encrypt / Certbot)

SSL jest wymagany do działania aplikacji (Twilio webhooks, bezpieczeństwo sesji).

### 9.1 Instalacja Certbot

```bash
apt install -y certbot
```

### 9.2 Wydanie certyfikatu (przed startem Nginx)

```bash
# Zatrzymaj ewentualnie działający Nginx (lub inny serwer na :80)
# Certbot użyje trybu standalone (samodzielnie na chwilę zajmie port 80)

certbot certonly \
  --standalone \
  --non-interactive \
  --agree-tos \
  --email TWOJ_EMAIL@domena.pl \
  -d TWOJA_DOMENA

# Certyfikat znajdzie się w:
ls /etc/letsencrypt/live/TWOJA_DOMENA/
# fullchain.pem  privkey.pem  cert.pem  chain.pem
```

### 9.3 Automatyczne odnawianie

Let's Encrypt certyfikaty są ważne 90 dni. Skonfiguruj auto-renew:

```bash
# Certbot instaluje timer systemd automatycznie — sprawdź:
systemctl status certbot.timer

# Lub dodaj cron (jeśli timer nie działa):
echo "0 3 * * * root certbot renew --quiet && docker exec cc-nginx nginx -s reload" \
  >> /etc/crontab
```

---

## 10. Krok 8 — Budowanie obrazów Docker

```bash
cd /opt/contact-center

# Buduj oba obrazy (backend + frontend) — może potrwać 5-10 minut
docker compose \
  -f docker-compose.yml \
  -f docker-compose.prod.yml \
  build --no-cache

# Sprawdź zbudowane obrazy
docker images | grep contact-center
```

> Podczas pierwszego buildu Maven pobierze zależności (~500 MB) i Node.js zbuduje Angular. Kolejne buildy będą szybsze dzięki cache warstw Docker.

---

## 11. Krok 9 — Uruchomienie systemu

### 11.1 Pierwsze uruchomienie (krok po kroku)

```bash
cd /opt/contact-center

# 1. Uruchom tylko infrastrukturę (baza danych, Redis, kolejka)
docker compose \
  -f docker-compose.yml \
  -f docker-compose.prod.yml \
  up -d postgres redis rabbitmq minio clickhouse

# Poczekaj na gotowość serwisów (~30s)
sleep 30
docker compose -f docker-compose.yml ps

# 2. Uruchom init kontenery (tworzą bucket MinIO i schemat ClickHouse)
docker compose \
  -f docker-compose.yml \
  -f docker-compose.prod.yml \
  up minio-init clickhouse-init
# Te kontenery zakończą pracę po inicjalizacji — to normalne

# 3. Uruchom backend (Flyway automatycznie wykona migracje)
docker compose \
  -f docker-compose.yml \
  -f docker-compose.prod.yml \
  up -d backend

# Obserwuj logi — szukaj "Started ContactCenterApplication" i braku błędów Flyway
docker logs cc-backend -f --tail=100

# 4. Uruchom frontend i Nginx
docker compose \
  -f docker-compose.yml \
  -f docker-compose.prod.yml \
  up -d frontend nginx
```

### 11.2 Sprawdzenie stanu wszystkich kontenerów

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml ps
```

Oczekiwany wynik:

```
NAME                  STATUS              PORTS
cc-backend            running (healthy)
cc-clickhouse         running (healthy)
cc-frontend           running (healthy)
cc-minio              running (healthy)
cc-nginx              running (healthy)   0.0.0.0:80->80/tcp, 0.0.0.0:443->443/tcp
cc-postgres           running (healthy)
cc-rabbitmq           running (healthy)
cc-redis              running (healthy)
```

### 11.3 Alias dla wygody (opcjonalne)

```bash
# Dodaj do ~/.bashrc na serwerze
echo 'alias cc-compose="docker compose -f /opt/contact-center/docker-compose.yml -f /opt/contact-center/docker-compose.prod.yml"' >> ~/.bashrc
source ~/.bashrc

# Teraz możesz używać:
cc-compose ps
cc-compose logs -f backend
cc-compose restart backend
```

---

## 12. Krok 10 — Weryfikacja i smoke tests

```bash
DOMAIN=https://TWOJA_DOMENA

# 1. Frontend dostępny
curl -sf -o /dev/null -w "%{http_code}" $DOMAIN/
# Oczekiwane: 200

# 2. Backend health check
curl -sf $DOMAIN/api/actuator/health | python3 -m json.tool
# Oczekiwane: {"status":"UP", "components":{...}}

# 3. Test logowania (tenantId = UUID z kroku INSERT INTO tenant)
TENANT_ID=$(docker exec cc-postgres psql -U ccapp -d contact_center -tAc \
  "SELECT tenant_id FROM tenant WHERE LOWER(name)='demo company' LIMIT 1")
curl -sf -X POST $DOMAIN/api/auth/login \
  -H "Content-Type: application/json" \
  -d "{\"tenantId\":\"$TENANT_ID\",\"email\":\"admin@demo.com\",\"password\":\"Test@12345\"}" \
  | python3 -m json.tool
# Oczekiwane: {"accessToken":"eyJ...", "role":"ADMIN"}

# 4. Test WebSocket (SockJS info)
curl -sf $DOMAIN/ws/info | python3 -m json.tool
# Oczekiwane: {"entropy":...,"origins":["*:*"],...}

# 5. Sprawdź certyfikat SSL
curl -sv $DOMAIN 2>&1 | grep -E "SSL|certificate|expire"
```

---

## 13. Krok 11 — Inicjalizacja danych (seed)

Migracja `V999__dev_seed.sql` jest dostępna **tylko w profilu dev** — w produkcji baza jest pusta. Utwórz pierwszego administratora:

### 13.1 Konto platformy ADMIN (ręcznie przez SQL)

```bash
# Wejdź do kontenera PostgreSQL
docker exec -it cc-postgres psql -U ccapp -d contact_center
```

```sql
-- Utwórz tenanta demo (tenant_id generowany automatycznie)
INSERT INTO tenant (name, status)
VALUES ('Demo Company', 'ACTIVE')
RETURNING tenant_id;
```

```sql
-- Utwórz użytkownika ADMIN (hasło: Test@12345 — zmień po pierwszym logowaniu!)
INSERT INTO app_user (tenant_id, email, password_hash, role, status, first_name, last_name)
VALUES (
  (SELECT tenant_id FROM tenant WHERE LOWER(name) = 'demo company'),
  'admin@demo.com',
  '$2a$12$b7S/mPXPbip0cNDfN5oFB.UCLXFqGaAO97oXynzYjMFlBuA.zLjt6',
  'ADMIN',
  'ACTIVE',
  'Admin',
  'Demo'
);

\q
```

> Hash BCrypt odpowiada hasłu `Test@12345`. Zmień hasło po pierwszym logowaniu przez UI.

### 13.2 Pierwsze logowanie

Wejdź na `https://TWOJA_DOMENA` i zaloguj się:
- Email: `admin@demo.com`
- Hasło: `Test@12345`

---

## 14. Procedura aktualizacji (re-deploy)

> **Aktualizacja z wersji sprzed migracji na Javę 25 / Spring Boot 4 (PR #103, schemat do V154):** użyj osobnego runbooka
> [`MIGRACJA-PROD-JAVA25.md`](MIGRACJA-PROD-JAVA25.md) (BE-291). Rolling deploy dla tego skoku **nie jest możliwy**
> (BE-375: dane w innym formacie przy dwóch wersjach naraz; BE-385: zmiana klucza JWT i unieważnienie sesji; do tego
> `container_name: cc-backend` w `docker-compose.prod.yml` nie pozwala uruchomić drugiej instancji bez zmiany compose;
> BE-382 i BE-386 dokładają zmiany kluczy/sekretu u wszystkich instancji naraz) wymusza stop-all z oknem serwisowym;
> runbook zbiera wymagania z sekcji poniżej, backup, kroki z weryfikacją i rollback. BE-182 (osobny job migracji) jest
> mechanizmem, który rolling deploy umożliwia dla kolejnych wydań.

### Wydanie wymagające kluczy e-mail i social (BE-382): przed aktualizacją

Bez `EMAIL_ENCRYPTION_KEY` i `SOCIAL_TOKEN_ENCRYPTION_KEY` (64 znaki hex) nowa wersja **nie wystartuje**. Zanim zbudujesz
i wymienisz kontenery, wykonaj sekcję 8, "EMAIL_ENCRYPTION_KEY i SOCIAL_TOKEN_ENCRYPTION_KEY". Przy zmianie klucza: bez
rolling deploy (instancje z różnymi kluczami nie odczytają nawzajem swoich wartości).

### Wydanie z kontrolą kluczy podpisu JWT (BE-385, migracja V166): przed aktualizacją

Na profilu `prod` nowa wersja **nie wystartuje** z parą kluczy z repozytorium, a to jest domyślna para, jeśli instalacja
według wcześniejszej wersji tej instrukcji nie ustawiła `JWT_PRIVATE_KEY_LOCATION` i `JWT_PUBLIC_KEY_LOCATION` (stare
`JWT_SECRET` nic nie robiło). Zanim zbudujesz i wymienisz kontenery:

1. Wykonaj sekcję 8, "Klucze podpisu JWT": wygeneruj własną parę, zamontuj ją i ustaw obie zmienne w `.env.prod`.
2. **Bez rolling deploy:** zatrzymaj wszystkie instancje backendu, uruchom nowe. Pierwszy start z własnym kluczem
   unieważnia wszystkie refresh tokeny: **każdy użytkownik musi zalogować się ponownie** (to także skutek każdej późniejszej
   zmiany klucza). Wybierz godzinę poza szczytem i uprzedź zespół.
3. Usuń `JWT_SECRET`, `JWT_EXPIRATION_MS` i `JWT_REFRESH_EXPIRATION_MS` z `.env.prod` (nieużywane; czasy życia to
   `JWT_ACCESS_TOKEN_TTL` i `JWT_REFRESH_TOKEN_TTL`).
4. Stara para z repozytorium jest skompromitowana na stałe: nie używaj jej nigdzie indziej.

### Wydanie wymagające własnego TELEPHONY_WEBHOOK_SECRET (BE-386): przed aktualizacją

Bez `TELEPHONY_WEBHOOK_SECRET` (min. 32 znaki, nie `dev-secret`) nowa wersja **nie wystartuje**. Przed wymianą
kontenerów: wygeneruj wartość (`openssl rand -hex 32`), dopisz do `.env.prod` i ustaw tę samą po stronie nadawcy zdarzeń
(sekcja 8, "TELEPHONY_WEBHOOK_SECRET"). Instalacja, która działała na domyślnym sekrecie, była otwarta dla każdego, kto
zna `tenantId`: sprawdź w logu wpisy `[TelephonyWebhook] Odebrano zdarzenie` z nieznanych źródeł.

Przy okazji popraw w `.env.prod` zmienne MinIO: aplikacja czyta `S3_ENDPOINT`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`,
`S3_BUCKET` (sekcja 8, "MinIO: S3_* (aplikacja) i MINIO_* (kontener) (BE-386)"). Jeśli miałeś tylko `MINIO_*`, aplikacja działała na `minioadmin`; ustaw
`S3_*` na dane faktycznie przyjmowane przez MinIO.

### Wydanie wymagające własnych kluczy S3 (BE-388): przed aktualizacją

Instalacja, w której MinIO działa na `minioadmin` / `minioadmin` (compose bez `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY`),
ma nagrania dostępne dla każdego, kto zna tę publiczną wartość. Nowa wersja **nie wystartuje** na kluczach domyślnych.
Przed wymianą kontenerów:

1. Wygeneruj klucze (np. `openssl rand -hex 16` na access key, `openssl rand -hex 32` na secret key).
2. W `.env.prod` ustaw `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY` oraz **te same** wartości w `S3_ACCESS_KEY` /
   `S3_SECRET_KEY`.
3. Odtwórz kontener `minio` z nowym środowiskiem: `docker compose ... up -d minio` (compose odtwarza kontener przy
   zmianie zmiennych; `--force-recreate`, gdy chcesz mieć pewność). Samo `docker compose restart` NIE czyta ponownie
   `.env.prod`, więc zostałyby stare klucze. Konto root pochodzi ze zmiennych `MINIO_ROOT_*` czytanych przy starcie;
   bucket i obiekty zostają (zachowanie na istniejącym wolumenie sprawdził autor BE-386 na `minio/minio:latest`; przy
   BE-388 nie powtarzano tego testu; szczegóły i wyjątek `*_OLD` w sekcji 8, "MinIO: S3_* (aplikacja) i MINIO_* (kontener) (BE-386)").
   `minio-init` jest jednorazowy: uruchom ponownie (`up minio-init`) tylko, gdy bucket lub polityka wymaga odtworzenia.
   Następnie odtwórz backend (`up -d backend`), żeby dostał nowe `S3_*`.
4. Jeśli używasz S3 dostawcy (AWS): ustaw `S3_*` na klucze IAM aplikacji; zmiany po stronie MinIO nie dotyczą.

Środek tymczasowy: `S3_ALLOW_DEFAULT_CREDENTIALS=true` w `.env.prod` pozwala wystartować na kluczach domyślnych (WARN w
logu), ale nagrania pozostają publicznie dostępne. Flaga przepuszcza też puste klucze (start i tak zakończy się błędem w
`S3Config`). Usuń flagę w tym samym oknie serwisowym, w którym zmieniasz klucze.

### Osobny job migracji (BE-182)

Przy więcej niż jednej instancji backendu ustaw w `.env.prod` `DB_MIGRATE_ON_START=false`. Od tej chwili instancja
nie migruje sama i **nie wystartuje na starszym schemacie**, więc każda aktualizacja musi mieć krok `migrate` przed
wymianą instancji (krok 3 procedury poniżej). Przy jednej instancji domyślne `true` wystarcza.

`run` tworzy osobny, jednorazowy kontener i nie dotyka działającego backendu (`--no-deps`: PostgreSQL musi już działać);
kod wyjścia 0 = schemat aktualny, inny = NIE wdrażaj (stare instancje działają dalej). Job wymaga jawnego profilu;
`docker-compose.prod.yml` i obraz ustawiają `SPRING_PROFILES_ACTIVE=prod`. Z obrazem uruchamianym ręcznie:
`docker run --rm <env z SPRING_PROFILES_ACTIVE=prod> <obraz> migrate`, w K8s: `args: ["migrate"]` w Jobie (z
`backoffLimit` i alertem na niepowodzenie), z JAR-em: `SPRING_PROFILES_ACTIVE=prod java -jar app.jar migrate`.

**Osobna rola migracyjna (opcjonalnie).** Nie wpisuj `SPRING_FLYWAY_USER`/`SPRING_FLYWAY_PASSWORD` do `.env.prod`:
ten plik czyta też działająca aplikacja, a rola ma prawa DDL i `BYPASSRLS`. Zapisz je w osobnym pliku `.env.migrate`
(`chmod 600`, poza repozytorium; składnia powłoki, wartości w apostrofach):

```bash
SPRING_FLYWAY_URL='jdbc:postgresql://postgres:5432/contact_center'
SPRING_FLYWAY_USER='<rola-migracyjna>'
SPRING_FLYWAY_PASSWORD='<haslo>'
```

i zastąp w kroku 3 samo polecenie `run ... migrate` poniższym (zmienne trafiają tylko do kontenera joba):

```bash
( set -a; . ./.env.migrate; set +a
  docker compose -f docker-compose.yml -f docker-compose.prod.yml run --rm --no-deps \
    -e SPRING_FLYWAY_URL -e SPRING_FLYWAY_USER -e SPRING_FLYWAY_PASSWORD backend migrate )
```

Zasady zgodności migracji i wyjątki „stop-all”: `documentation/tech/06-database.md`, sekcja 1.5.

### Wydanie z bramką wyłączności na połączeniach ad hoc (BE-360): przed aktualizacją

Od tego wydania połączenie ad hoc (także z przeglądarki) przechodzi bramkę wyłączności agenta. Kontakt telefoniczny, który
utknął w statusie `QUEUED` / `ASSIGNED` / `ACTIVE` / `ON_HOLD` z przypisanym agentem (np. po utraconym callbacku), da temu
agentowi trwałe `409 AGENT_BUSY`. Automatyczne zwalnianie po 120 s dotyczy wyłącznie rezerwacji utworzonych przez nową
wersję (znacznik `channel_metadata.dial_reservation`), nie starych kontaktów.

1. Poza godzinami rozmów uruchom zapytanie kontrolne (rolą superuser lub `BYPASSRLS`; inna zwróciłaby pozorne 0 wierszy
   albo błąd):
   ```sql
   SET row_security = off;
   SELECT tenant_id, agent_id, contact_id, direction, status, started_at, updated_at
     FROM contact
    WHERE channel = 'PHONE'
      AND agent_id IS NOT NULL
      AND status IN ('QUEUED', 'ASSIGNED', 'ACTIVE', 'ON_HOLD')
      AND started_at < NOW() - INTERVAL '4 hours'
    ORDER BY tenant_id, agent_id, started_at;
   ```
   Próg 4 godzin to maksymalny czas połączenia u dostawcy; młodsze wiersze mogą być trwającymi rozmowami.
2. Dla każdego wiersza potwierdź u dostawcy telefonii (po `channel_metadata->>'sip_call_id'`, jeśli jest), że połączenie
   nie trwa.
3. Zamknij wyłącznie potwierdzone kontakty, po jednym, z zachowaniem warunków z zapytania:
   ```sql
   BEGIN;
   SET LOCAL row_security = off;
   UPDATE contact
      SET status = 'ERROR', ended_at = NOW(), updated_at = NOW()
    WHERE contact_id = '<contact_id>'
      AND tenant_id = '<tenant_id>'
      AND channel = 'PHONE'
      AND status IN ('QUEUED', 'ASSIGNED', 'ACTIVE', 'ON_HOLD')
      AND started_at < NOW() - INTERVAL '4 hours';
   -- oczekiwane: UPDATE 1; w innym przypadku ROLLBACK
   COMMIT;
   ```
4. Ręczne zamknięcie kontaktu **nie** zamyka jego otwartych etapów w historii (`contact_event`, np. `AGENT`, `ON_HOLD`):
   zostałyby z pustym czasem trwania i zaniżałyby raporty. Dla każdego zamkniętego kontaktu domknij je (czas trwania
   wyliczy trigger; wartość obejmie cały okres do chwili zamknięcia, więc w raportach czasu obsługi będzie zawyżona):
   ```sql
   BEGIN;
   SET LOCAL row_security = off;
   UPDATE contact_event
      SET ended_at = NOW()
    WHERE contact_id = '<contact_id>'
      AND tenant_id = '<tenant_id>'
      AND ended_at IS NULL;
   COMMIT;
   ```
5. Po wdrożeniu to samo zapytanie pozwala wyjaśnić zgłoszenie „agent stale zajęty”.

### Wydanie z `/reject` dzwoniącej rozmowy (FE-226): najpierw backend, potem frontend

Nowy frontend odrzuca rozmowę przez `POST /api/telephony/calls/{callId}/reject` i traktuje 404 jako „rozmowy już nie ma”.
Na starym backendzie endpointu nie ma, więc „Odrzuć” usunęłoby kartę, a rozmowa by trwała. Dlatego w kroku 3 poniższej
procedury najpierw wymień sam backend (`up -d --no-deps backend`), sprawdź jego zdrowie, a dopiero potem
`up -d --no-deps frontend nginx`. Przy cofaniu wydania kolejność jest odwrotna: najpierw frontend. Otwarte, niezaładowane
ponownie karty ze starym frontendem zachowują błąd do przeładowania strony.

### Wydanie z ring-first dialera i oddzwonień (BE-433): dialer wyłączony na czas aktualizacji

Dotyczy aktualizacji, w której instancje starej i nowej wersji działają obok siebie. Stara instancja, która obsłuży
callback nogi agenta utworzonej przez nową, rozłączy klienta zamiast przekazać rozmowę innemu agentowi. Bez migracji.

1. Wstrzymaj kampanie (albo wybierz porę bez kampanii i zaplanowanych oddzwonień) i poczekaj, aż aktywne połączenia
   wychodzące się skończą. `DIALER_ENABLED=false` wyłącza także obsługę wyników połączeń dialera, dlatego najpierw czekaj.
2. Ustaw `DIALER_ENABLED=false` na **wszystkich** instancjach (`.env.prod`, właściwość `dialer.enabled`) i uruchom je
   ponownie.
3. Zaktualizuj wszystkie instancje: najpierw backend, potem frontend.
4. Ustaw `DIALER_ENABLED=true` (lub usuń zmienną), uruchom instancje ponownie i wznów kampanie.

Otwarte karty ze starym frontendem ignorują `CALL_OFFER_WITHDRAWN` do przeładowania strony.

### Wydanie z szyfrowaniem sekretów MFA (BE-375, migracje V164 i V165): stop-all, potem start

**Bez rolling deploy.** Stara wersja traktuje zaszyfrowaną wartość jak ziarno TOTP: od startu pierwszej nowej instancji
kody MFA są na starych instancjach odrzucane (i zużywają limit 5 prób na 15 minut).

1. Sprawdź, że `APP_ENCRYPTION_SECRET` jest własnym kluczem (sekcja 8). Instalacja na kluczu domyślnym: najpierw
   procedura z sekcji 8.
2. Zbuduj obrazy, zatrzymaj **wszystkie** instancje backendu (`docker compose ... stop backend`) i zrób backup bazy.
3. Uruchom nowe instancje. Przy starcie aplikacja sama szyfruje istniejące ziarna.
4. Sprawdź (rolą superuser lub `BYPASSRLS`; inna dostanie błąd zamiast pozornego 0). Wynik musi być 0:
   ```sql
   SET row_security = off;
   SELECT count(*) FROM app_user WHERE length(mfa_secret) <= 32;
   ```

Starsze backupy i WAL nadal zawierają jawne ziarna: usuń je zgodnie z retencją, a przy podejrzeniu wycieku zresetuj MFA.

Gdy wgrasz zmiany do repozytorium, wykonaj na serwerze:

```bash
cd /opt/contact-center

# 1. Pobierz nowe zmiany, 2. zbuduj obrazy, 3. zmigruj bazę i zastąp kontenery.
#    Jeden łańcuch z &&: po błędzie pobrania, budowania lub migracji nic nie zostaje wymienione.
#    Linia "run ... migrate" jest potrzebna, gdy w .env.prod jest DB_MIGRATE_ON_START=false; przy domyślnym
#    true można ją pominąć (backend zmigruje schemat sam przy starcie).
git pull origin main \
  && docker compose -f docker-compose.yml -f docker-compose.prod.yml build \
  && docker compose -f docker-compose.yml -f docker-compose.prod.yml run --rm --no-deps backend migrate \
  && docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --no-deps backend frontend nginx

# 4. Sprawdź zdrowie po aktualizacji
sleep 60
docker compose -f docker-compose.yml -f docker-compose.prod.yml ps
curl -sf https://TWOJA_DOMENA/api/actuator/health | python3 -m json.tool

# 5. Wyczyść stare obrazy Docker (oszczędność dysku)
docker image prune -f
```

---

## 15. Monitorowanie i logi

### 15.1 Podgląd logów w czasie rzeczywistym

```bash
# Logi backendu
docker logs cc-backend -f --tail=100

# Logi Nginx (requesty HTTP)
docker exec cc-nginx tail -f /var/log/nginx/access.log

# Logi Nginx (błędy)
docker exec cc-nginx tail -f /var/log/nginx/error.log

# Logi wszystkich serwisów naraz
docker compose -f docker-compose.yml -f docker-compose.prod.yml logs -f
```

### 15.2 Metryki zasobów serwera

```bash
# Użycie zasobów przez kontenery Docker
docker stats --format "table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}\t{{.MemPerc}}"

# Użycie dysku
df -h /
docker system df
```

### 15.3 Health checks endpointów

```bash
# Szczegółowy health check backendu (wszystkie komponenty)
curl -sf https://TWOJA_DOMENA/api/actuator/health | python3 -m json.tool

# Oczekiwane komponenty: db, redis, rabbit, diskSpace
```

---

## 16. Rozwiązywanie problemów (Troubleshooting)

### Problem: backend nie startuje (port 8080 niedostępny)

```bash
docker logs cc-backend 2>&1 | grep -E "ERROR|WARN|Flyway|migration"
```

Najczęstsze przyczyny:
- Błąd migracji Flyway → sprawdź logi pod kątem `FlywayException`
- Brak połączenia z PostgreSQL → sprawdź czy `cc-postgres` jest `healthy`
- Błąd zmiennych środowiskowych → sprawdź `.env.prod`

### Problem: HTTPS nie działa (błąd certyfikatu)

```bash
# Sprawdź czy certyfikat istnieje
ls /etc/letsencrypt/live/TWOJA_DOMENA/

# Sprawdź ważność
openssl x509 -noout -dates -in /etc/letsencrypt/live/TWOJA_DOMENA/fullchain.pem

# Przeładuj Nginx po odnowieniu certyfikatu
docker exec cc-nginx nginx -s reload
```

### Problem: Angular pokazuje białą stronę lub 404

```bash
# Sprawdź czy build Angular zakończył się sukcesem
docker logs cc-frontend

# Sprawdź konfigurację nginx-spa.conf — musi być `try_files $uri /index.html`
```

### Problem: WebSocket nie łączy się

```bash
# Sprawdź konfigurację Nginx — musi być Upgrade + Connection: upgrade
# Sprawdź czy proxy_read_timeout jest ≥ 3600s dla /ws lokacji
docker exec cc-nginx nginx -T | grep -A 10 "location /ws"
```

### Problem: za mało pamięci RAM (OOM Killer)

```bash
# Sprawdź czy jakiś kontener został ubity przez OOM
dmesg | grep -i "oom\|kill"
docker inspect cc-backend | grep -i "OOMKilled"

# ClickHouse jest najbardziej żarłoczny — ogranicz pamięć jeśli potrzeba
# W docker-compose.prod.yml dodaj:
# clickhouse:
#   mem_limit: 1.5g
```

---

# CZĘŚĆ B — Wdrożenie enterprise (HA, skala produkcyjna)

> Ta sekcja dotyczy wdrożeń wieloserwerowych dla prawdziwej produkcji z wieloma tenantami.

---

## 17. Wymagania infrastrukturalne HA

| Serwis | CPU | RAM | Dysk | Ilość |
|--------|-----|-----|------|-------|
| Backend (Spring Boot) | 2 vCPU | 4 GB | 20 GB | 2+ |
| PostgreSQL Primary+Replica | 4 vCPU | 8 GB | 100 GB SSD | 2 |
| Redis Sentinel | 2 vCPU | 4 GB | 20 GB | 3 |
| RabbitMQ Cluster | 2 vCPU | 4 GB | 50 GB | 3 |
| MinIO Distributed | 2 vCPU | 4 GB | 500 GB | 4 |
| Nginx (Load Balancer) | 2 vCPU | 2 GB | 10 GB | 2 |

---

## 18. Baza danych PostgreSQL (Primary + Replica)

### 18.1 Tworzenie użytkownika aplikacyjnego

```sql
CREATE DATABASE contact_center
  WITH ENCODING 'UTF8'
       LC_COLLATE 'en_US.UTF-8'
       LC_CTYPE 'en_US.UTF-8'
       TEMPLATE template0;

-- BYPASSRLS jest WYMAGANE (patrz uwaga ponizej); nadaje je wylacznie superuser
CREATE USER cc_app WITH PASSWORD '<silne-haslo>' BYPASSRLS;
GRANT CONNECT ON DATABASE contact_center TO cc_app;
GRANT CREATE ON DATABASE contact_center TO cc_app;

\c contact_center
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS "pgcrypto";

GRANT USAGE ON SCHEMA public TO cc_app;
GRANT ALL PRIVILEGES ON ALL TABLES IN SCHEMA public TO cc_app;
GRANT ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public TO cc_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON TABLES TO cc_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON SEQUENCES TO cc_app;
```

> **Wymaganie (BE-387): rola aplikacyjna musi być superuserem albo mieć atrybut `BYPASSRLS`.**
> Dopóki nie zostaną dokończone następstwa BE-387 (ścieżki poza uwierzytelnianiem) i EPIC-31 (RLS dla roli
> ograniczonej), rola bez `BYPASSRLS` (czyli domyślny wynik `CREATE USER ...` bez tego atrybutu: `NOSUPERUSER
> NOBYPASSRLS`) **nie jest obsługiwana**. Tabele z `FORCE ROW LEVEL SECURITY` (m.in. `app_user`, `audit_log`) są wtedy
> filtrowane także dla aplikacji, a duża część kodu nie ustawia kontekstu tenanta (`app.current_tenant_id`):
> zawodzą operacje CRUD na użytkownikach (lista, tworzenie, edycja, usuwanie, preferencje), zapis do `audit_log`
> (wpisy są odrzucane lub tracone), zadania działające ponad tenantami (dialer, routing, `AgentPresenceSweeper`, ETL,
> metryki administratora) oraz wyszukiwanie organizacji po e-mailu na ekranie logowania.
> Uwierzytelnianie (logowanie, `refresh`, żądania z tokenem, MFA, zmiana hasła) działa od BE-387 także bez
> `BYPASSRLS`, ale to nie wystarcza do uruchomienia aplikacji na takiej roli. Wybór roli produkcyjnej nie jest jeszcze
> rozstrzygnięty; na zarządzanym PostgreSQL (gdzie `BYPASSRLS` bywa niedostępne) należy to sprawdzić przed
> wdrożeniem. Instalacje z compose używają superusera (`POSTGRES_USER`) i nie są dotknięte. Diagnoza i inwentarz:
> `documentation/tech/BE-387-diagnosis.md`.

### 18.2 Streaming Replica

```bash
pg_basebackup -h pg-primary -U replicator -D /var/lib/postgresql/16/main \
  --wal-method=stream --checkpoint=fast --progress
echo "primary_conninfo = 'host=pg-primary port=5432 user=replicator'" \
  >> /etc/postgresql/16/main/postgresql.auto.conf
touch /var/lib/postgresql/16/main/standby.signal
```

### 18.3 Backup

```bash
# Cron: codziennie o 2:00 UTC
pg_dump -h pg-primary -U cc_app -Fc contact_center \
  -f /backups/contact_center_$(date +%Y%m%d_%H%M).dump

# Retencja 30 dni
find /backups -name "*.dump" -mtime +30 -delete
```

---

## 19. Redis Sentinel

```conf
# sentinel.conf
sentinel monitor cc-redis redis-primary 6379 2
sentinel auth-pass cc-redis <haslo>
sentinel down-after-milliseconds cc-redis 5000
sentinel failover-timeout cc-redis 60000
sentinel parallel-syncs cc-redis 1
```

---

## 20. RabbitMQ Cluster

```bash
# Usuń domyślnego użytkownika guest (KRYTYCZNE!)
rabbitmqctl delete_user guest

# Utwórz vhost i użytkownika
rabbitmqctl add_vhost /contact-center
rabbitmqctl add_user cc_app <silne-haslo>
rabbitmqctl set_permissions -p /contact-center cc_app ".*" ".*" ".*"
rabbitmqctl set_user_tags cc_app management

# Polityka HA dla kolejek
rabbitmqctl set_policy --vhost /contact-center \
  ha-quorum ".*" '{"queue-type":"quorum"}' --apply-to queues
```

---

## 21. MinIO Distributed

```bash
# 4 węzły, każdy z 4 dyskami
minio server \
  https://minio{1...4}.internal/data{1...4} \
  --console-address ":9001"

# Tworzenie bucket i lifecycle
mc mb prod/contact-center-recordings
mc ilm add prod/contact-center-recordings --expiry-days 365
```

---

## 22. Twilio — konfiguracja webhooków

### 22.1 Wymagania

- URL musi być publicznie dostępny przez HTTPS z ważnym certyfikatem (nie self-signed)
- Twilio musi osiągnąć Twój serwer — sprawdź czy Twilio IP ranges nie są blokowane

### 22.2 Konfiguracja w Twilio Console

| Ustawienie | Wartość |
|-----------|---------|
| TwiML App → Request URL | `https://TWOJA_DOMENA/api/telephony/twiml/voice` |
| Status Callback | `https://TWOJA_DOMENA/api/telephony/webhook/twilio?tenantId=<UUID>` |
| Recording Callback | `https://TWOJA_DOMENA/api/telephony/webhook/twilio/recording` |

### 22.3 Weryfikacja

```bash
docker logs cc-backend 2>&1 | grep -i "twilio\|webhook\|signature"
```

---

## 23. Procedura rollback

> Rollback z wydania z Javą 25 / Boot 4 na wersję sprzed PR #103 (obraz Java 21): [`MIGRACJA-PROD-JAVA25.md`](MIGRACJA-PROD-JAVA25.md), sekcja 8
> (co jest odwracalne, wariant A: sam obraz, wariant B: restore bazy i MinIO).

> **Rollback poniżej wersji z szyfrowaniem MFA (BE-375):** migracje V164/V165 mogą zostać, ale stary kod nie odczyta
> zaszyfrowanych ziaren i **użytkownicy z MFA (także SUPER_ADMIN) się nie zalogują**. Kolejność preferencji:
> 1. napraw błąd i wdróż nowszą wersję (roll forward);
> 2. przywróć backup sprzed wdrożenia (tracisz dane zapisane po nim);
> 3. zostań na starym kodzie i wyłącz MFA w SQL (rolą superuser lub `BYPASSRLS`), po czym użytkownicy skonfigurują je
>    od nowa:
>    ```sql
>    SET row_security = off;
>    UPDATE app_user SET mfa_enabled = false, mfa_secret = NULL WHERE mfa_secret IS NOT NULL;
>    ```

### 23.1 Rollback kontenera

```bash
# Przywróć poprzedni obraz (musi być w cache lub registry)
docker tag contact-center/backend:previous contact-center/backend:latest
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --no-deps backend
```

### 23.2 Rollback migracji Flyway

```bash
# Sprawdź ostatnie migracje
docker exec cc-postgres psql -U ccapp -d contact_center \
  -c "SELECT version, description, installed_on, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 10;"

# Flyway Community nie wspiera auto-rollback — przy addytywnych zmianach
# zazwyczaj bezpieczne jest pozostawienie stanu bazy i cofnięcie kodu.
# Przy destruktywnych zmianach wymagany jest restore z backupu.
```

### 23.3 Restore bazy z backupu

> **UWAGA: restore zastępuje stan bazy kopią.** Tracisz wszystko zapisane po wykonaniu backupu. Nie odtwarzaj kopii
> "na wierzch" działającej bazy (`pg_restore --clean`): `--clean` usuwa tylko obiekty z dumpa, a `DROP TABLE` na tabelach,
> od których zależą nowsze tabele (FK), zawodzi. Bez `--exit-on-error` `pg_restore` idzie dalej i zostawia bazę w stanie
> mieszanym (obiekty "already exists", zdublowane wiersze, nowsze tabele przy cofniętej historii Flyway). Bezpieczny wzorzec:
> odtwórz do **nowej, pustej bazy**, sprawdź wynik i dopiero wtedy podmień nazwy.

**Wariant single-server** (compose z sekcji 7.5; kontener `cc-postgres`, rola z `DB_USERNAME`/`POSTGRES_USER`, plik dumpa leży na hoście
i jest podawany przez stdin). Backend, frontend i każdy inny klient bazy MUSI być zatrzymany. Rola musi być superuserem.

```bash
cd /opt/contact-center
DBU=$(grep '^DB_USERNAME=' .env.prod | tail -n 1 | cut -d= -f2-)   # nie wypisuj hasła
DUMP=/backups/contact_center_pre_deploy.dump                         # ścieżka NA HOŚCIE

# 1. Nowa, pusta baza (z template0) i restore z przerwaniem na pierwszym błędzie
docker exec cc-postgres createdb -U "$DBU" -T template0 contact_center_restore
docker exec -i cc-postgres pg_restore -U "$DBU" -d contact_center_restore \
  --exit-on-error --single-transaction < "$DUMP"
echo "pg_restore exit=$?"        # musi być 0; inaczej NIE podmieniaj bazy, usuń contact_center_restore i zbadaj błąd

# 2. Weryfikacja: wersja schematu musi odpowiadać chwili backupu (np. 154 dla kopii sprzed skoku na Javę 25)
docker exec cc-postgres psql -U "$DBU" -d contact_center_restore -Atc \
  "SELECT max(version::int), count(*) FILTER (WHERE NOT success) FROM flyway_schema_history WHERE version ~ '^[0-9]+\$';"

# 3. Podmiana: stara baza zostaje pod nazwą contact_center_old (do usunięcia po okresie obserwacji)
docker exec cc-postgres psql -U "$DBU" -d postgres -c "ALTER DATABASE contact_center RENAME TO contact_center_old;"
docker exec cc-postgres psql -U "$DBU" -d postgres -c "ALTER DATABASE contact_center_restore RENAME TO contact_center;"
```

**Wariant z osobnym serwerem bazy (`pg-primary`, sekcja 18)**: te same trzy kroki, ale narzędzia klienckie uruchamiane z hosta
(plik `/backups/...dump` jest lokalny, bez `docker exec`), rola `postgres`:

```bash
createdb -h pg-primary -U postgres -T template0 contact_center_restore
pg_restore -h pg-primary -U postgres -d contact_center_restore --exit-on-error --single-transaction /backups/contact_center_pre_deploy.dump
echo "pg_restore exit=$?"
psql -h pg-primary -U postgres -d contact_center_restore -Atc "SELECT max(version::int), count(*) FILTER (WHERE NOT success) FROM flyway_schema_history WHERE version ~ '^[0-9]+\$';"
psql -h pg-primary -U postgres -d postgres -c "ALTER DATABASE contact_center RENAME TO contact_center_old;"
psql -h pg-primary -U postgres -d postgres -c "ALTER DATABASE contact_center_restore RENAME TO contact_center;"
```

`ALTER DATABASE ... RENAME` kończy się błędem, jeśli ktoś jest połączony: to zamierzone zabezpieczenie. Ten sam wzorzec
(z dodatkiem przywrócenia MinIO i ClickHouse z tego samego momentu) opisuje `MIGRACJA-PROD-JAVA25.md`, sekcja 8.3.

---

## 24. Checklista bezpieczeństwa produkcyjnego

Przed udostępnieniem systemu na zewnątrz zweryfikuj:

- [ ] Swagger UI wyłączone (`springdoc.swagger-ui.enabled: false` w `application-prod.yml`)
- [ ] Actuator dostępny tylko z sieci wewnętrznej (Nginx `deny all` dla `/actuator`)
- [ ] Actuator poza `health` tylko dla `SUPER_ADMIN` (`SecurityConfig`; `AGENT`/`SUPERVISOR`/`ADMIN` dostają 403). `/actuator/health` zostaje publiczny dla healthchecków
- [ ] `guest` user usunięty z RabbitMQ
- [ ] Firewall blokuje porty 5432, 6379, 5672, 9000, 8123 z zewnątrz (`ufw status`)
- [ ] Klucze podpisu JWT to własna para RSA (`JWT_PRIVATE_KEY_LOCATION`, `JWT_PUBLIC_KEY_LOCATION`), spoza repozytorium i obrazu, plik prywatny `600`, kopia poza serwerem; w logu startu brak ostrzeżenia o kluczu z repozytorium
- [ ] `APP_ENCRYPTION_SECRET` to własny klucz (`openssl rand -base64 32`) z kopią poza serwerem
- [ ] `EMAIL_ENCRYPTION_KEY` i `SOCIAL_TOKEN_ENCRYPTION_KEY` to własne klucze (`openssl rand -hex 32`) z kopią poza serwerem
- [ ] `TELEPHONY_WEBHOOK_SECRET` to własny sekret (min. 32 znaki, `openssl rand -hex 32`), ten sam u nadawcy zdarzeń
- [ ] `S3_ACCESS_KEY` / `S3_SECRET_KEY` to własne klucze (nie `minioadmin`), zgodne z `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY`; `S3_ALLOW_DEFAULT_CREDENTIALS` nieustawione
- [ ] Wszystkie hasła w `.env.prod` są silne (min. 20 znaków, generowane losowo)
- [ ] Plik `.env.prod` ma uprawnienia `600` (`chmod 600 .env.prod`)
- [ ] Certyfikat SSL jest ważny i auto-odnawia się (`certbot renew --dry-run`)
- [ ] Backup PostgreSQL skonfigurowany i przetestowany (test restore!)
- [ ] HSTS header włączony w Nginx (`Strict-Transport-Security`)
- [ ] Rate limiting w Nginx aktywny (`limit_req_zone`)
- [ ] Rotacja sekretów zaplanowana (co 90 dni)
- [ ] Logi są archiwizowane (`max-file: "5"` w Docker logging)

---

# CZĘŚĆ C — Demo lokalne z publicznym adresem (Ubuntu + Docker + ngrok)

> Idealne do prezentacji dla klientów z własnego laptopa/stacji roboczej. **Nie wymaga VPS ani własnej domeny.** Działa na dynamicznym IP dzięki tunelowi ngrok.

> **Demo jest wystawione publicznie.** Jeśli trafiają do niego prawdziwe dane (klienci, konta Twilio, klucze API), ustaw
> własne `APP_ENCRYPTION_SECRET`, `EMAIL_ENCRYPTION_KEY` i `SOCIAL_TOKEN_ENCRYPTION_KEY` przed pierwszym startem. Klucze
> domyślne, na które pozwala demo, niczego nie chronią.

---

## Konwencja uprawnień w tej sekcji

W każdym bloku kodu oznaczono kto powinien wykonać polecenie:

- `# [zwykły user]` — wykonaj jako zalogowany użytkownik (nie root)
- `# [sudo / root]` — wykonaj z `sudo` lub jako root

Cały backend, frontend, baza danych i pozostałe serwisy działają **wyłącznie w kontenerach Docker** — nie instalujesz Javy, Node.js ani PostgreSQL na hoście. Na
hoście instalujesz jedynie: Docker Engine, Docker Compose i ngrok.

---

## 25. Wymagania wstępne

| Wymaganie         | Minimalne                                                 |
|-------------------|-----------------------------------------------------------|
| System operacyjny | Ubuntu 22.04 LTS (desktop lub server)                     |
| RAM               | 12 GB (ClickHouse + Spring Boot są pamięciożerne)         |
| CPU               | 4 rdzenie                                                 |
| Dysk              | 20 GB wolnego miejsca                                     |
| Docker Engine     | ≥ 26.x                                                    |
| Docker Compose    | v2.x                                                      |
| Konto ngrok       | Bezpłatne — rejestracja na [ngrok.com](https://ngrok.com) |
| Własna domena     | **Nie wymagana**                                          |

> **Dlaczego ngrok?**  
> Twój komputer ma dynamiczne IP — zmienia się przy każdym restarcie routera. ngrok tworzy zaszyfrowane połączenie wychodzące z Twojego hosta do serwerów ngrok.
> Dostajesz publiczny adres HTTPS (np. `https://abc123.ngrok-free.app`) bez konieczności posiadania domeny czy otwierania portów na routerze.
>
> **Ograniczenie darmowego planu:** URL zmienia się przy każdym restarcie ngrok. Jeśli chcesz stały URL, aktywuj bezpłatną statyczną domenę ngrok (
`Dashboard → Domains → Claim free domain`).

---

## 26. Krok 1 — Instalacja ngrok

```bash
# [sudo / root] Dodaj repozytorium ngrok i zainstaluj
curl -sSL https://ngrok-agent.s3.amazonaws.com/ngrok.asc \
  | sudo tee /etc/apt/trusted.gpg.d/ngrok.asc >/dev/null

echo "deb https://ngrok-agent.s3.amazonaws.com buster main" \
  | sudo tee /etc/apt/sources.list.d/ngrok.list

sudo apt update && sudo apt install -y ngrok

# [zwykły user] Sprawdź wersję
ngrok --version
```

---

## 27. Krok 2 — Uwierzytelnienie ngrok

```bash
# [zwykły user] Token zapisywany do ~/.config/ngrok/ngrok.yml bieżącego użytkownika
# NIE wykonuj jako root — authtoken musi należeć do użytkownika uruchamiającego ngrok
# Skopiuj authtoken z: https://dashboard.ngrok.com/get-started/your-authtoken
ngrok config add-authtoken <TWOJ_AUTHTOKEN>

# Sprawdź konfigurację
cat ~/.config/ngrok/ngrok.yml
# Oczekiwane: authtoken: <token>...
```

---

## 28. Krok 3 — (Opcjonalne) Statyczna domena ngrok

Na darmowym planie ngrok oferuje **jedną bezpłatną statyczną domenę** (np. `twoja-nazwa.ngrok-free.app`). Dzięki niej URL nie zmienia się przy restarcie.

```bash
# 1. Wejdź na: https://dashboard.ngrok.com/domains → "Claim free domain"
# 2. Zapisz przyznaną domenę, np.: twoja-nazwa.ngrok-free.app

# [zwykły user] Użycie statycznej domeny przy uruchamianiu tunelu:
ngrok http --domain=twoja-nazwa.ngrok-free.app 80
```

Bez statycznej domeny uruchamiasz ngrok bez flagi `--domain` — URL będzie losowy, ale działa tak samo.

---

## 29. Krok 4 — (Opcjonalne) Plik konfiguracyjny ngrok

Jeśli chcesz uruchamiać ngrok jedną komendą z zachowanymi ustawieniami:

```bash
# [zwykły user] Plik konfiguracyjny ngrok zapisywany w katalogu domowym bieżącego użytkownika
cat > ~/.config/ngrok/ngrok.yml << 'EOF'
version: "3"
agent:
  authtoken: <TWOJ_AUTHTOKEN>
tunnels:
  cc-demo:
    proto: http
    addr: 80
    # Odkomentuj jeśli masz statyczną domenę:
    # domain: twoja-nazwa.ngrok-free.app
EOF
```

Uruchomienie przez nazwę tunelu:

```bash
# [zwykły user]
ngrok start cc-demo
```

---

## 30. Krok 5 — Pliki konfiguracyjne Docker dla lokalnego demo

Ponieważ SSL jest obsługiwany przez ngrok (nie lokalnie), Nginx działa tylko w trybie HTTP — **bez certyfikatu Let's Encrypt**. Wszystkie serwisy (backend
Spring Boot, frontend Angular, PostgreSQL, Redis, RabbitMQ, MinIO, ClickHouse) działają jako kontenery Docker.

### 30.1 Utwórz `nginx/nginx-local-demo.conf`

```bash
# [zwykły user] Wykonaj z katalogu projektu
cd <KATALOG_PROJEKTU>   # np. ~/contact-center-demo lub /opt/contact-center-demo
mkdir -p nginx
```

```nginx
# nginx/nginx-local-demo.conf
# Konfiguracja dla lokalnego demo z ngrok
# SSL/TLS jest terminowany przez ngrok — tutaj tylko HTTP

worker_processes auto;
error_log /var/log/nginx/error.log warn;
pid       /var/run/nginx.pid;

events {
    worker_connections 1024;
}

http {
    include       /etc/nginx/mime.types;
    default_type  application/octet-stream;

    log_format main '$remote_addr - $remote_user [$time_local] "$request" '
                    '$status $body_bytes_sent "$http_referer"';
    access_log /var/log/nginx/access.log main;

    sendfile on;
    keepalive_timeout 65;
    # BE-202: domyślny limit body dla CAŁEGO API (JSON itp.) jest mały - ogranicza powierzchnię DoS.
    # Pełny limit uploadu (56m) obowiązuje tylko w location uploadowym poniżej.
    # Źródło prawdy i opis: DEPLOYMENT.md, sekcja „Limity uploadu”.
    client_max_body_size 5m;

    # Rate limiting
    limit_req_zone $binary_remote_addr zone=api_limit:10m rate=100r/s;
    limit_req_zone $binary_remote_addr zone=auth_limit:10m rate=5r/s;
    # BE-414: wlasny limit dla publicznego tenants-by-email (jak auth_limit)
    limit_req_zone $binary_remote_addr zone=tenant_lookup_limit:10m rate=5r/s;

    upstream backend {
        server backend:8080;
        keepalive 32;
    }

    server {
        listen 80;
        server_name _;  # akceptuj każdy hostname

        # BE-202: 413 generowane przez nginx (body > client_max_body_size) w tym samym kontrakcie
        # application/problem+json co Spring (type/title/status/detail/message jak GlobalExceptionHandler, BE-163).
        # Odpowiedzi 413 z backendu przechodzą bez zmian (brak proxy_intercept_errors).
        # timestamp: $time_iso8601 jest w czasie lokalnym serwera (nginx nie ma zmiennej UTC); obraz nginx:alpine bez TZ działa w UTC (offset +00:00, nie Z).
        error_page 413 @payload_too_large;
        location @payload_too_large {
            default_type application/problem+json;
            charset utf-8;
            charset_types application/problem+json;
            return 413 '{"type":"https://contactcenter.io/errors/payload-too-large","title":"Zbyt duży plik","status":413,"detail":"Przesłany plik lub żądanie przekracza dopuszczalny rozmiar.","message":"Przesłany plik lub żądanie przekracza dopuszczalny rozmiar.","timestamp":"$time_iso8601"}';
        }

        # BE-202: endpointy uploadu (multipart) - limit 56m = Spring max-request-size (55MB) + 1 MiB zapasu,
        # więc dla większości zbyt dużych żądań 413 problem+json zwraca Spring (GlobalExceptionHandler, BE-163);
        # żądania > 56m odcina nginx i zwraca ten sam kontrakt przez @payload_too_large.
        # Zmieniając limit zmień też: application.yml (spring.servlet.multipart) i DEPLOYMENT.md.
        # Dopasowanie wyłącznie po ŚCIEŻCE (nginx location nie rozróżnia metody HTTP; metodę egzekwuje Spring).
        # Regex ma pierwszeństwo przed prefiksem /api/. Bez opcjonalnego ukośnika końcowego (Spring 6 zwraca 404).
        location ~ ^/api/(supervisor/plugins|customers/import(/json)?|campaigns/[^/]+/contacts/import(/json)?|email/attachments/upload)$ {
            client_max_body_size 56m;
            limit_req zone=api_limit burst=200 nodelay;
            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_set_header   X-Forwarded-Proto https;
            proxy_connect_timeout 10s;
            proxy_read_timeout    120s;
            proxy_send_timeout    120s;
        }

        # REST API
        location /api/ {
            limit_req zone=api_limit burst=200 nodelay;
            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_set_header   X-Forwarded-Proto https;  # ngrok zawsze HTTPS
            proxy_connect_timeout 10s;
            proxy_read_timeout    60s;
        }

        # BE-414: publiczny tenants-by-email - wlasny limit (zapobiega masowemu sprawdzaniu e-maili);
        # dokladne dopasowanie, reszta /api/public/ zostaje pod api_limit. Ustawienia proxy jak w /api/.
        location = /api/public/tenants-by-email {
            limit_req zone=tenant_lookup_limit burst=10 nodelay;
            # nginx domyslnie odpowiada 503; API dokumentuje 429 (tylko ta lokacja, auth_limit/api_limit bez zmian)
            limit_req_status 429;
            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_set_header   X-Forwarded-Proto https;  # ngrok zawsze HTTPS
            proxy_connect_timeout 10s;
            proxy_read_timeout    60s;
        }

        # Rate limiting dla auth
        location /api/auth/ {
            limit_req zone=auth_limit burst=10 nodelay;
            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_set_header   X-Forwarded-Proto https;
        }

        # WebSocket (STOMP over SockJS)
        location /ws {
            proxy_pass         http://backend;
            proxy_http_version 1.1;
            proxy_set_header   Upgrade    $http_upgrade;
            proxy_set_header   Connection "upgrade";
            proxy_set_header   Host       $host;
            proxy_set_header   X-Real-IP  $remote_addr;
            proxy_read_timeout  3600s;
            proxy_send_timeout  3600s;
        }

        # Actuator — tylko lokalnie
        location /actuator {
            allow 127.0.0.1;
            allow 172.16.0.0/12;
            deny all;
            proxy_pass http://backend;
        }

        # MinIO presigned URL proxy — przekazuje oryginalne nagłówki (Host) dla walidacji podpisu AWS SigV4
        # S3Presigner generuje URL z hostem ngrok; MinIO waliduje podpis na podstawie nagłówka Host
        location /contact-center-recordings/ {
            proxy_pass         http://minio:9000;
            proxy_http_version 1.1;
            proxy_set_header   Host              $host;
            proxy_set_header   X-Real-IP         $remote_addr;
            proxy_set_header   X-Forwarded-For   $proxy_add_x_forwarded_for;
            proxy_buffering    off;
            proxy_read_timeout 300s;
        }

        # Frontend Angular SPA
        location / {
            proxy_pass         http://frontend:80;
            proxy_http_version 1.1;
            proxy_set_header   Host $host;
        }
    }
}
```

### 30.2 Utwórz `docker-compose.local-demo.yml`

```yaml
# docker-compose.local-demo.yml
# Nadpisania dla lokalnego demo z ngrok
# Uruchomienie:
#   docker compose --env-file .env.local-demo \
#     -f docker-compose.yml -f docker-compose.local-demo.yml up -d

services:

   backend:
      build:
         context: ./backend
         dockerfile: Dockerfile.backend
      image: cc-backend:local
      container_name: cc-backend
      env_file: .env.local-demo
      environment:
         SPRING_PROFILES_ACTIVE: prod
         # BE-375: tylko demo - pozwala na domyślny klucz szyfrowania na profilu prod (sekcja 8)
         APP_ENCRYPTION_ALLOW_DEFAULT_KEY: "true"
      depends_on:
         postgres:
            condition: service_healthy
         redis:
            condition: service_healthy
         rabbitmq:
            condition: service_healthy
      restart: unless-stopped
      networks:
         - cc-network
      expose:
         - "8080"
      volumes:
         - backend_logs:/var/log/contact-center
      healthcheck:
         test: [ "CMD-SHELL", "wget -q -O- http://localhost:8080/actuator/health | grep -q '\"status\":\"UP\"'" ]
         interval: 30s
         timeout: 10s
         start_period: 120s
         retries: 5
      logging:
         driver: "json-file"
         options:
            max-size: "100m"
            max-file: "5"

   frontend:
      build:
         context: ./frontend
         dockerfile: Dockerfile.frontend
      image: cc-frontend:local
      container_name: cc-frontend
      restart: unless-stopped
      networks:
         - cc-network
      expose:
         - "80"
      healthcheck:
         disable: true   # wget --spider nie istnieje w BusyBox Alpine; Nginx startuje w <2s
      logging:
         driver: "json-file"
         options:
            max-size: "50m"
            max-file: "3"

   nginx:
      image: nginx:1.26-alpine
      container_name: cc-nginx
      ports:
         - "80:80"      # tylko HTTP — SSL obsługuje ngrok
      volumes:
         - ./nginx/nginx-local-demo.conf:/etc/nginx/nginx.conf:ro
         - nginx_logs:/var/log/nginx
      restart: unless-stopped
      networks:
         - cc-network
      depends_on:
         backend:
            condition: service_healthy
         frontend:
            condition: service_started

   postgres:
      ports: !reset [ ]
      expose:
         - "5432"
      environment:
         POSTGRES_DB: contact_center
         POSTGRES_USER: ${DB_USERNAME}
         POSTGRES_PASSWORD: ${DB_PASSWORD}

   redis:
      ports: !reset [ ]
      expose:
         - "6379"
      command: >
         redis-server
         --requirepass ${REDIS_PASSWORD}
         --appendonly yes
         --maxmemory 512mb
         --maxmemory-policy allkeys-lru

   rabbitmq:
      ports: !reset [ ]
      expose:
         - "5672"
      environment:
         RABBITMQ_DEFAULT_USER: ${RABBITMQ_USERNAME}
         RABBITMQ_DEFAULT_PASS: ${RABBITMQ_PASSWORD}
         RABBITMQ_DEFAULT_VHOST: /

   minio:
      ports: !reset [ ]
      expose:
         - "9000"

   clickhouse:
      ports: !reset [ ]
      expose:
         - "8123"
         - "9000"

volumes:
   nginx_logs:
   backend_logs:
```

### 30.3 Utwórz `.env.local-demo`

```bash
# [zwykły user] Wykonaj z katalogu projektu
nano .env.local-demo
```

```bash
# ── Baza danych ──────────────────────────────────────────────
DB_URL=jdbc:postgresql://postgres:5432/contact_center
DB_USERNAME=ccapp
DB_PASSWORD=LocalDemo@2026!SecurePass
DB_POOL_MAX_SIZE=10
DB_POOL_MIN_IDLE=2

# ── Redis ────────────────────────────────────────────────────
REDIS_HOST=redis
REDIS_PORT=6379
REDIS_PASSWORD=LocalRedis@2026!SecurePass
REDIS_DATABASE=0
REDIS_SSL_ENABLED=false
REDIS_POOL_MAX_ACTIVE=8
REDIS_POOL_MAX_IDLE=8
REDIS_POOL_MIN_IDLE=2

# ── RabbitMQ ─────────────────────────────────────────────────
RABBITMQ_HOST=rabbitmq
RABBITMQ_PORT=5672
RABBITMQ_USERNAME=ccapp
RABBITMQ_PASSWORD=LocalRabbit@2026!SecurePass
RABBITMQ_VHOST=/
RABBITMQ_SSL_ENABLED=false

# ── Klucze podpisu JWT (BE-385) ──────────────────────────────
# Nie ustawiaj tu JWT_*_KEY_LOCATION, dopóki backend nie ma zamontowanego katalogu z kluczami (docker-compose.local-demo.yml
# go nie montuje): wskazanie nieistniejącego pliku kończy się odmową startu. Bez tych zmiennych demo działa na parze z
# repozytorium dzięki APP_JWT_ALLOW_REPOSITORY_KEY (tylko w sieci lokalnej). Demo wystawione do internetu (ngrok) ma mieć
# WŁASNĄ parę: sekcja 8, "Klucze podpisu JWT" (z własnym plikiem override compose, który montuje katalog, albo
# przez JWT_*_KEY_VALUE). Zmienne JWT_SECRET / JWT_EXPIRATION_MS / JWT_REFRESH_EXPIRATION_MS nie istnieją.

# ── Szyfrowanie sekretów w bazie (openssl rand -base64 32) ───
# Demo działa też bez tej zmiennej (docker-compose.local-demo.yml przepuszcza klucz domyślny), ale wtedy sekrety nie są
# chronione. Ustaw przed PIERWSZYM startem: późniejsza zmiana klucza blokuje start (sekcja 8, APP_ENCRYPTION_SECRET).
APP_ENCRYPTION_SECRET=<wynik: openssl rand -base64 32>

# ── Hasła e-mail i tokeny social (po 64 znaki hex: openssl rand -hex 32) ───
# Demo działa też bez nich (jak wyżej). Ustaw przed skonfigurowaniem prawdziwej skrzynki lub konta social; późniejsza
# zmiana wymaga ponownego wpisania haseł i tokenów (sekcja 8, EMAIL_ENCRYPTION_KEY). Nie wpisuj pustych ani przykładowych.
# EMAIL_ENCRYPTION_KEY=
# SOCIAL_TOKEN_ENCRYPTION_KEY=

# ── MinIO / S3 ───────────────────────────────────────────────
S3_ENDPOINT=http://minio:9000
S3_ACCESS_KEY=minioadmin
S3_SECRET_KEY=minioadmin
S3_BUCKET=contact-center-recordings
S3_REGION=us-east-1
S3_PATH_STYLE_ACCESS=true
# Publiczny endpoint dla presigned URL (musi być = APP_BASE_URL / ngrok URL).
# S3Presigner generuje linki z tym hostem; Nginx proxy /contact-center-recordings/ → minio:9000.
# MinIO waliduje podpis na podstawie nagłówka Host ($host) przesyłanego przez Nginx.
S3_PUBLIC_ENDPOINT=https://PLACEHOLDER_UZUPELNIJ_PO_STARCIE_NGROK

# ── ClickHouse ───────────────────────────────────────────────
CLICKHOUSE_URL=jdbc:clickhouse://clickhouse:8123/contact_center_dw
CLICKHOUSE_USER=default
CLICKHOUSE_PASSWORD=

# ── Twilio (opcjonalne — zostaw puste jeśli nie używasz VoIP) ─
TWILIO_ACCOUNT_SID=
TWILIO_AUTH_TOKEN=
TWILIO_PHONE_NUMBER=
TWILIO_API_KEY_SID=
TWILIO_API_KEY_SECRET=
TWILIO_TWIML_APP_SID=
TWILIO_RECORDING_ENABLED=false
# Weryfikacja podpisu Twilio wymaga dokładnej zgodności APP_BASE_URL z Twilio Console.
# W demo lokalnym z dynamicznym URL ngrok wyłącz weryfikację.
TWILIO_SIGNATURE_VALIDATION_ENABLED=false

# ── Aplikacja ────────────────────────────────────────────────
# WAŻNE: uzupełnij APP_BASE_URL po uruchomieniu ngrok (Krok 7)
APP_BASE_URL=https://PLACEHOLDER_UZUPELNIJ_PO_STARCIE_NGROK
# WAŻNE: ustaw na ten sam URL co APP_BASE_URL (ngrok domain)
CORS_ALLOWED_ORIGINS=https://PLACEHOLDER_UZUPELNIJ_PO_STARCIE_NGROK,http://localhost:4200,http://localhost:3000
WEBSOCKET_ALLOWED_ORIGINS=https://PLACEHOLDER_UZUPELNIJ_PO_STARCIE_NGROK,http://localhost:4200,http://localhost:3000
SPRING_PROFILES_ACTIVE=prod
# BE-388: demo na minioadmin przechodzi tylko dzięki S3_ALLOW_DEFAULT_CREDENTIALS=true (domyślne w docker-compose.local-demo.yml).
# Demo wystawione do internetu (S3_PUBLIC_ENDPOINT publikuje MinIO): ustaw własne MINIO_*/S3_* i S3_ALLOW_DEFAULT_CREDENTIALS=false.
# BE-242/BE-249: sekret HMAC kanałów Redis cc:ws:* — WYMAGANY na profilu prod (min. 32 bajty), inaczej backend nie wystartuje.
# Wygeneruj: openssl rand -base64 48   (szczegóły i rotacja: sekcja "Kanały Redis cc:ws:* — HMAC, rotacja, ACL")
WEBSOCKET_HMAC_SECRET=<wynik: openssl rand -base64 48>
SERVER_PORT=8080
LOG_PATH=/var/log/contact-center
LOG_FILE=/var/log/contact-center/app.log
PROMETHEUS_ENABLED=true
# Port tylko z metrykami dla Prometheusa (bez uwierzytelniania, NIE publikuj go); puste = wyłączony. Sekcja 31.3.
# Adres 0.0.0.0 jest TYLKO dla Dockera (port niepublikowany); poza Dockerem wystawi metryki na wszystkich
# interfejsach, więc zostaw 127.0.0.1 albo adres sieci wewnętrznej.
METRICS_SCRAPE_PORT=
METRICS_SCRAPE_ADDRESS=0.0.0.0
```

```bash
# Zabezpiecz plik — dostępny tylko dla właściciela
chmod 600 .env.local-demo
```

> `APP_BASE_URL`, `CORS_ALLOWED_ORIGINS`, `WEBSOCKET_ALLOWED_ORIGINS` i `S3_PUBLIC_ENDPOINT` uzupełnisz po pierwszym uruchomieniu ngrok — wtedy poznasz przydzielony URL (Krok 7). Jeśli masz statyczną domenę ngrok, możesz wpisać ją od razu — wtedy ustaw wszystkie cztery pola przed pierwszym startem. Demo działa na parze kluczy JWT z repozytorium (tylko lokalnie); przy wystawieniu do internetu zamontuj własną parę (sekcja 8, "Klucze podpisu JWT").
>
> **Ważne:** `S3_PUBLIC_ENDPOINT` i `APP_BASE_URL` muszą zawsze mieć identyczną wartość. Presigned URL nagrania będzie zawierał ten hostname; Nginx proxy `/contact-center-recordings/` przekazuje żądanie do MinIO zachowując nagłówek `Host`, co pozwala MinIO poprawnie zwalidować podpis AWS SigV4.

---

## 31. Krok 6 — Uruchomienie systemu

Wszystkie poniższe komendy wykonuj z katalogu projektu jako **zwykły user** (użytkownik musi należeć do grupy `docker`).

```aiignore
  sudo usermod -aG docker $USER
                                                                                                                                                                                                                            
  Następnie wyloguj się i zaloguj ponownie (samo newgrp docker wystarczy tylko dla bieżącej sesji):                                                                                                                         
                                                                                                                                                                                                                            
  newgrp docker                                                                                                                                                                                                             
                       
  Zweryfikuj:

  groups | grep docker

```

```bash
# [zwykły user] Przejdź do katalogu projektu
cd <KATALOG_PROJEKTU>

# Skrót — użyj we wszystkich poniższych komendach
DC="docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml"

# 1. Uruchom infrastrukturę (kontenery: postgres, redis, rabbitmq, minio, clickhouse)
$DC up -d postgres redis rabbitmq minio clickhouse

# Poczekaj na gotowość (~30 sekund)
sleep 30

# 2. Inicjalizacja bucket MinIO i schematu ClickHouse
$DC up minio-init clickhouse-init
# Kontenery zakończą pracę — to normalne

# 3. Uruchom backend (Flyway wykona migracje automatycznie)
$DC up -d backend

# Obserwuj logi — czekaj na "Started ContactCenterApplication"
docker logs cc-backend -f --tail=50

# 4. Uruchom frontend i Nginx
$DC up -d frontend nginx

# 5. Sprawdź stan wszystkich kontenerów
$DC ps
```

### 31.1 (Opcjonalnie) Voicebot ElevenLabs (EPIC-34/EPIC-35)

Bot działa wyłącznie na konfiguracji **tenanta z bazy** (`tenant_voicebot_config`). Zmienne `ELEVENLABS_*` z PoC są
przestarzałe: czyta je tylko jednorazowy import (BE-331) i stare trasy globalne w okresie przejściowym (do BE-333).
Dopóki są ustawione, backend loguje przy każdym starcie jedno ostrzeżenie WARN z ich nazwami (bez wartości).

#### Kolejność dla nowego tenanta (bez zmiennych środowiskowych)

1. `SUPER_ADMIN` nadaje tenantowi uprawnienie „agenci AI” (`ai_agents_enabled`).
2. `ADMIN` tenanta w Konfiguracja AI → Voicebot wpisuje: region, `agentId`, klucz API, limit rozmów równoległych, generuje
   sekret narzędzia (pokazywany raz) i włącza bota.
3. W ElevenLabs ustawia narzędzie `escalate` i post-call webhook na adresy **tego tenanta** (pokazuje je formularz; patrz
   „Adresy i sekrety per tenant”), a sekret webhooka z ElevenLabs wkleja do formularza.
4. Numer w Twilio kieruje na tego tenanta (tabela niżej).

Właściwości platformy (opcjonalne): `VOICEBOT_PLATFORM_ENABLED` (domyślnie true), `VOICEBOT_GLOBAL_MAX_CONCURRENT_CALLS`
(puste = brak sufitu), `VOICEBOT_PLATFORM_SLOT_TTL` (domyślnie `PT45M`).

„Testuj połączenie” w panelu wykonuje z backendu jeden odczyt `GET /v1/convai/agents/{agent_id}` na host regionu tenanta
(wyjściowy HTTPS do `api.elevenlabs.io` / `api.<eu|in|sg>.residency.elevenlabs.io`); nie rejestruje rozmowy. Limit na
firmę: `VOICEBOT_CONNECTION_TEST_LIMIT` (domyślnie 10) na `VOICEBOT_CONNECTION_TEST_LIMIT_WINDOW` (domyślnie `PT1M`).

#### Dane wysyłane do ElevenLabs przy rozpoczęciu rozmowy (BE-340)

Przy `register-call` backend wysyła do konta ElevenLabs tenanta: numery dzwoniącego i wybrany, token sesji oraz zmienne
dynamiczne `ivr_*` (tylko zmienne IVR wymienione w `bot_input_variables` węzła `VOICEBOT`, domyślnie żadne), `bot_reason`,
`bot_summary` i `bot_*` z wcześniejszej rozmowy z botem w tym samym połączeniu. Wartości trafiają do promptu agenta i są
przechowywane po stronie ElevenLabs zgodnie z retencją konta. RODO: za wybór zmiennych odpowiada tenant; nie należy
deklarować PIN-ów, haseł ani numerów kart. W prompcie agenta wartości trzeba opisać jako dane od klienta, nie polecenia.
Backend nie loguje treści żądania do ElevenLabs, a w logach silnika IVR i webhooków DTMF wartości zmiennych z
`bot_input_variables` (oraz zmiennych zasilających je przez `SET` i z nich wyliczonych) są ukryte.

**Wartości zostają w wewnętrznym komunikacie o kolejkowaniu (BE-344).** Gdy kontakt trafia do kolejki z węzła
`QUEUE_TRANSFER`, komunikat RabbitMQ `contact.queued` (`ContactQueuedMessage.ivrVariables`) niesie zmienne IVR, także te
z `bot_input_variables` (bez `bot_*` i wyliczonych z danych bota). Relay WebSocket przyjmuje taki komunikat (nie wysyła
z niego nic do przeglądarki), a `DeadLetterConsumer`, recoverer i obsługa błędów listenerów logują tylko metadane
(kolejka, routing key, typ, rozmiar, klasy wyjątków i ramki stosu), bez treści i bez komunikatów wyjątków.
`DeadLetterConsumer` dodaje identyfikatory z listy dozwolonych pól (m.in. `tenantId`, `contactId`), tylko w postaci
UUID. Opróżnia on DLQ, więc odrzuconej wiadomości nie da się tam później obejrzeć ani odtworzyć. Treść leży w RabbitMQ,
dopóki komunikat czeka w kolejce (interfejs zarządzania pozwala ją odczytać): dostęp do brokera trzeba traktować jak
dostęp do danych klientów. W profilu `dev` logger `org.springframework.amqp.rabbit.listener.adapter` musi zostać na
`INFO` (na `DEBUG` wypisuje treść). Logi sprzed wdrożenia BE-344 mogą zawierać treść i podlegają zwykłej retencji logów.

**Puste zmienne:** dokumentacja ElevenLabs (https://elevenlabs.io/docs/eleven-agents/customization/personalization/dynamic-variables,
sprawdzona 2026-12-12) nie opisuje zmiennej bez wartości, z pustym tekstem ani wysłanej, a nieużytej. Wszystkie nazwy są
wysyłane zawsze, bez danych jako pusty tekst. Na żywym agencie sprawdzony jest tylko pusty tekst przy agencie z
placeholderami (2026-12-12, rozmowa startuje). Przed uruchomieniem dla klienta wykonaj próbną rozmowę. Zmiana wartości
„brak danych” wymaga zmiany kodu (`BotDynamicVariables.NO_DATA_VALUE`). Konfiguracja i przykład promptu:
`documentation/elevenlabs/voicebot-admin.md`, punkt 3a. Nowych zmiennych środowiskowych ani migracji nie ma.

**Dane dla konsultanta są zapisywane w bazie (BE-345, migracja V158).** Gdy rozmowa trafia do kolejki, backend zapisuje
w tabeli `contact_handover_data` wartości zmiennych zadeklarowanych w węzłach `VOICEBOT` drzewa (`bot_input_variables`,
`bot_variables`) oraz `bot_reason` i `bot_summary`; innych zmiennych IVR nigdy. Odczyt: `GET
/api/contacts/{contactId}/handover-data` (agent przypisany do kontaktu, `SUPERVISOR`, `ADMIN`). Dane są jawnym tekstem w
bazie (dane osobowe, także w kopiach zapasowych). Podlegają retencji kategorii `TRANSCRIPTS` (domyślnie 3 miesiące, wg
czasu pierwszego zapisu; ręcznie i automatycznie, indeks z migracji V159) oraz znikają razem z kontaktem i przy
anonimizacji klienta. Eksport danych klienta (Art. 15) je zawiera (BE-346, migracja V160).

#### Jednorazowy import konfiguracji PoC z env (BE-331)

Tylko dla instalacji, które miały bota PoC. Zmienne trzymaj w osobnym pliku `.env.elevenlabs.local` w katalogu projektu
(jest w `.gitignore`; **nie dopisuj ich do `.env.local-demo`**, który jest śledzony przez git), `chmod 600`:

```bash
ELEVENLABS_POC_ENABLED=true            # stare trasy globalne w okresie przejściowym (patrz niżej)
ELEVENLABS_POC_TENANT_ID=<UUID tenanta PoC>
ELEVENLABS_AGENT_ID=<ID agenta>
ELEVENLABS_API_KEY=<klucz API>
# sekret narzędzia escalate, min. 32 znaki bez spacji, np. wynik: openssl rand -hex 32
ELEVENLABS_TOOL_SECRET=<sekret>
# sekret post-call webhooka (BE-307): generuje go ElevenLabs przy tworzeniu webhooka, patrz niżej
ELEVENLABS_WEBHOOK_SECRET=
```

#### Uruchomienie backendu

Plik przekazuje się jako **drugi** `--env-file` (przy każdym `up`, dopóki zmienne są potrzebne):

```bash
docker compose --env-file .env.local-demo --env-file .env.elevenlabs.local \
  -f docker-compose.yml -f docker-compose.local-demo.yml up -d --build backend
```

**Zawsze używaj pełnej komendy** (oba `--env-file` i oba `-f`). `up -d backend` bez nich odtworzy kontener z pustymi
hasłami. Sam restart po zmianie zmiennych (bez przebudowy obrazu):

```bash
docker compose --env-file .env.local-demo --env-file .env.elevenlabs.local \
  -f docker-compose.yml -f docker-compose.local-demo.yml up -d backend
```

#### Kroki importu

1. Dopisz do `.env.elevenlabs.local` na JEDEN start: `VOICEBOT_LEGACY_IMPORT_ENABLED=true`.
2. Uruchom backend (pełna komenda z `--build` wyżej).
3. W logu: `[VoicebotLegacyImport] Imported: tenant=..., region=US, maxConcurrentCalls=1, webhookSecretConfigured=...`.
4. Ustaw `VOICEBOT_LEGACY_IMPORT_ENABLED=false` (lub usuń linię) i uruchom backend ponownie:

   ```bash
   docker compose --env-file .env.local-demo --env-file .env.elevenlabs.local \
     -f docker-compose.yml -f docker-compose.local-demo.yml up -d backend
   ```

**Flaga pozostawiona na `true` jest niebezpieczna.** Jeśli administrator usunie konfigurację (np. aby usunąć sekrety),
następny start zaimportuje sekrety z env ponownie, włączy bota i **ponownie nada `ai_agents_enabled`, także cofnięte
świadomie przez `SUPER_ADMIN`**. Backend loguje WARN przy każdym starcie z włączoną flagą. Wartość inna niż `true`/`false`
(np. `1`, `yes`) niczego nie importuje i daje WARN. Tenant `INACTIVE` jest pomijany (WARN).

Co robi import (jedna transakcja): tworzy konfigurację tenanta `ELEVENLABS_POC_TENANT_ID` (region `US`, `agentId`, klucz API
i sekret webhooka zaszyfrowane, z sekretu narzędzia tylko SHA-256, limit **1** rozmowy równoległej, `enabled=true`) i
włącza tenantowi `ai_agents_enabled`. Wpisy w `audit_log`: `TENANT_AI_AGENTS_CHANGED` i `VOICEBOT_CONFIG_CREATED`
(`source=legacy-env-import`, bez wartości sekretów). Limit 1 jest nowy (PoC go nie miał): kolejna równoległa rozmowa idzie
do kolejki konsultantów; zmienisz go w formularzu.

- Istniejącej konfiguracji (także niepełnej, np. po samej rotacji sekretu w panelu) import **nie rusza** i nic innego nie
  zmienia (`Skipped: ... already has a configuration`). Aby zaimportować od nowa, usuń najpierw konfigurację w panelu.
- Brak lub błędna wartość (`ELEVENLABS_POC_TENANT_ID`, `ELEVENLABS_AGENT_ID`, `ELEVENLABS_API_KEY`,
  `ELEVENLABS_TOOL_SECRET` min. 32 znaki bez spacji; opcjonalny `ELEVENLABS_WEBHOOK_SECRET`): WARN z nazwami zmiennych, nic
  nie zapisane, aplikacja startuje.
- Kilka instancji startujących naraz tworzy jeden wiersz.

Kontrola w bazie (bez wypisywania sekretów):

```bash
docker exec cc-postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT c.tenant_id, t.ai_agents_enabled, c.enabled, c.region, c.agent_id, c.max_concurrent_calls, octet_length(c.tool_secret_sha256) AS tool_digest_bytes, c.api_key_encrypted IS NOT NULL AS api_key, c.webhook_secret_encrypted IS NOT NULL AS webhook_secret FROM tenant_voicebot_config c JOIN tenant t USING (tenant_id)"'
```

#### Między importem a przełączeniem adresów w ElevenLabs

Po imporcie nowe rozmowy idą do bota na konfiguracji z bazy, a agent w ElevenLabs nadal woła **stare** adresy
(`.../tools/escalate`, `.../post-call`). Przepływ działa w całości **tylko wtedy, gdy zostają** `ELEVENLABS_POC_ENABLED=true`,
`ELEVENLABS_TOOL_SECRET` i `ELEVENLABS_WEBHOOK_SECRET` (oraz `VOICEBOT_PLATFORM_ENABLED=true`): stare trasy sprawdzają
sekrety z env, a sesję rozpoznają po tokenie rozmowy niezależnie od źródła konfiguracji (test
`ElevenLabsPocFlowE2ETest`). Bez `ELEVENLABS_POC_ENABLED=true` stare adresy dają 404: eskalacja z bota się nie wykona,
transkrypt przepadnie, a po 10 kolejnych błędach ElevenLabs wyłączy webhook. Nie usuwaj więc zmiennych przed przełączeniem.

#### Przełączenie narzędzia i webhooka na adresy per tenant

1. **Narzędzie `escalate`:** w agencie zmień tylko URL na `<APP_BASE_URL>/api/webhooks/elevenlabs/tools/<tenantId>/escalate`.
   Nagłówek `X-CC-Tool-Secret` zostaje bez zmian (import zapisał skrót tej samej wartości).
2. **Post-call:** utwórz w ElevenLabs nowy webhook z adresem `<APP_BASE_URL>/api/webhooks/elevenlabs/post-call/<tenantId>`
   (dostaje nowy sekret), **najpierw** wklej ten sekret w formularzu Voicebot, **potem** przypisz webhook agentowi (tylko
   transkrypt, ponowienia włączone). Stary sekret z env nadal obsługuje stary adres.
3. Zadzwoń testowo: eskalacja do konsultanta działa, w logu `post-call processed: ..., transcriptSaved=true`.
4. Opcjonalnie zrotuj sekret narzędzia w panelu i podmień go w agencie (stary działa jeszcze 24 h), żeby wartość z env
   przestała być ważna.

#### Wycofanie zmiennych `ELEVENLABS_*`

Po udanej próbie na nowych adresach (i po dostarczeniu zaległych post-call ze starego webhooka): ustaw
`ELEVENLABS_POC_ENABLED=false`, usuń wszystkie `ELEVENLABS_*` i `VOICEBOT_LEGACY_IMPORT_ENABLED` z
`.env.elevenlabs.local` i uruchom backend ponownie (pełna komenda; gdy w pliku nie zostało nic innego, sam
`--env-file .env.elevenlabs.local` można pominąć, ale `--env-file .env.local-demo` i oba `-f` są nadal wymagane):

```bash
docker compose --env-file .env.local-demo --env-file .env.elevenlabs.local \
  -f docker-compose.yml -f docker-compose.local-demo.yml up -d backend
```

W logu nie ma już ostrzeżenia `DEPRECATED`, a stare adresy dają 404.

#### Wycofanie (powrót po imporcie lub po przełączeniu adresów)

- **Powrót na stare adresy:** w agencie przywróć URL narzędzia `.../api/webhooks/elevenlabs/tools/escalate` i stary webhook
  post-call (`.../post-call`; jeśli ElevenLabs go wyłączył po błędach, włącz go). Stare trasy istnieją tylko przy
  `ELEVENLABS_POC_ENABLED=true`, `ELEVENLABS_TOOL_SECRET` i `ELEVENLABS_WEBHOOK_SECRET` w env oraz
  `VOICEBOT_PLATFORM_ENABLED=true` (usunięte zmienne przywróć i uruchom backend pełną komendą). Nagłówek narzędzia musi być
  równy `ELEVENLABS_TOOL_SECRET`, także jeśli wcześniej zrotowano sekret w panelu.
- **Zatrzymanie bota:** wyłącz go w panelu tenanta (Konfiguracja AI → Voicebot); rozmowy w toku się kończą. Alternatywnie
  przełącznik awaryjny `VOICEBOT_PLATFORM_ENABLED=false` (wszyscy tenanci, wymaga restartu). **Przełącznik usuwa też stare
  trasy**, więc w okresie przejściowym rozmowy w toku tracą `escalate` i post-call; wyłączenie w panelu jest łagodniejsze.
- **Cofnięcie importu:** (1) `VOICEBOT_LEGACY_IMPORT_ENABLED=false` i restart backendu, (2) usuń konfigurację tenanta w
  panelu (sekrety są usuwane twardo; nowe adresy dają 401), (3) `SUPER_ADMIN` cofa uprawnienie
  (`PATCH /api/tenants/<tenantId>` z `{"aiAgentsEnabled": false}`). Węzeł `VOICEBOT` wraca na ścieżkę `<Record>`/Whisper.

**Adres ElevenLabs:** region US można nadpisać wyłącznie zmienną `VOICEBOT_PLATFORM_BASEURLS_US` (bez podkreślenia wewnątrz `BASEURLS`: tak wiąże ją relaxed binding Spring Boot; `VOICEBOT_PLATFORM_BASE_URLS_US` NIE zadziała). Nadpisuje adres dla WSZYSTKICH tenantów regionu US, więc służy wyłącznie do symulacji awarii na local-demo i NIE może być ustawiona na produkcji. Przełącznik awaryjny: `VOICEBOT_PLATFORM_ENABLED=false` (domyślnie true, wymaga restartu) wyłącza bota u wszystkich tenantów; to nie jest `VOICEBOT_ENABLED` (Python ASR/NLU).

**Uwaga:** `ELEVENLABS_POC_ENABLED` musi pozostać `false` poza lokalnym demem (włącza stare trasy na globalnych sekretach).

Bez aktywnej konfiguracji tenanta węzeł `VOICEBOT` idzie ścieżką `<Record>`/Whisper. Rozmowa już przekazana botowi kończy się normalnie, także po wyłączeniu konfiguracji lub restarcie z `VOICEBOT_PLATFORM_ENABLED=false` (trasa `voicebot-stream-end` i obsługa sesji nie podlegają przełącznikowi; przełącznik i wyłączenie konfiguracji dotyczą tylko nowych rozmów). Limity czasu: `VOICEBOT_PLATFORM_CONNECT_TIMEOUT`/`VOICEBOT_PLATFORM_READ_TIMEOUT`. Token sesji rozmowy trafia do agenta jako zmienna dynamiczna `cc_session_token`.

#### Wyjścia węzła `VOICEBOT` i komunikat (BE-336)

**Przed wdrożeniem przejrzyj i popraw drzewa IVR z węzłem `VOICEBOT`.** Wyjścia i komunikat węzła, dotąd ignorowane
przez bota ElevenLabs, zaczną działać. Drzewo z podpiętymi „na próbę” węzłami (jak w demie: wszystkie trzy do węzłów
audio) po udanej rozmowie zagra komunikat zamiast się rozłączyć, a eskalacja i awaria bota przestaną iść od razu do
kolejki. Zapytanie pomocnicze (drzewa do przejrzenia):

```bash
docker exec -i cc-postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<'SQL'
SELECT tenant_id, ivr_id, name, is_active FROM ivr_tree WHERE definition::text LIKE '%VOICEBOT%';
SQL
```

| Zdarzenie | Wyjście z węzłem docelowym | Wyjście puste |
|---|---|---|
| Bot zakończył rozmowę (`end_call`) | `next` | rozłączenie, kontakt `COMPLETED` (`COMPLETED_BY_BOT`) |
| `escalate` (także nieudany) | `escalate`, kolejkowanie dopiero w `QUEUE_TRANSFER` | kolejka węzła, w razie braku domyślna |
| Limit, pauza, błąd rejestracji lub konfiguracji, zerwany strumień, nieczytelna rozmowa | `fallback`, bez komunikatu o konsultancie | komunikat i kolejka |

- Komunikat węzła (gdy wpisany, z `${zmienna}`) jest czytany przed połączeniem z botem; na ścieżkach `fallback` nie.
- Do trzech sesji bota na połączenie (BE-339). Powrót do węzła `VOICEBOT` (np. z menu) uruchamia nową sesję z agentem
  ElevenLabs; każda próba połączenia liczy się do limitu, także nieudana. Pominięcie bota z powodu limitu równoległych
  rozmów (`CAPACITY`) lub pauzy (`PAUSED`) sesji nie zużywa. Czwarte wejście kieruje do kolejki węzła lub domyślnej, bez
  `register-call`. Wyjście `fallback` prowadzące do węzła `VOICEBOT` bez żadnego wejścia rozmówcy (DTMF w `MENU` lub
  `COLLECT_DTMF`) kończy w kolejce; po wyborze z menu powrót jest dozwolony w granicach limitu. Każda sesja ma własny
  etap `VOICEBOT` (`bot_session` w metadanych), własną transkrypcję (data = start sesji) i własne zmienne `bot_*`
  (zmienne są czyszczone przy starcie kolejnej sesji). Podsumowanie AI obejmuje transkrypcje wszystkich sesji.
- To samo dotyczy wejścia w `VOICEBOT` po wyjściu `escalate` lub `next` bez żadnego wyboru rozmówcy: idzie do kolejki
  (rozmówca, który poprosił o konsultanta, nie dostaje bota ponownie, a błędne drzewo nie spala sesji); znacznik
  eskalacji nie jest wtedy czyszczony. Po wyborze w `MENU` / cyfrach `COLLECT_DTMF` powrót jest dozwolony.
- Najnowsza sesja to ostatnia PRÓBA połączenia (numer zapisany w Redis przed `register-call`, klucz
  `elevenlabs:poc:attempt:<tenantId>:<CallSid>`): także nieudana próba unieważnia tokeny i żądania poprzedniej sesji.
  Spóźniony `stream-end` starszej sesji nigdy nie rozłącza żywej rozmowy: czeka do 3 s na odpowiedź tamtej sesji, a przy
  jej braku dostaje `Pause` + `Redirect` na `stream-end` najnowszej sesji. Powtórzenia nie odtwarzają `<Connect><Stream>`.
- Znaczniki przekazania (`handoff:*`), członek slotu (`<CallSid>#N`) i adres `voicebot-stream-end` (`&session=N`) są
  numerowane sesją. Spóźnione żądanie wcześniejszej sesji (koniec strumienia, `escalate`, `save_data`, post-call)
  nie zmienia stanu bieżącej: koniec strumienia odtwarza zapisaną odpowiedź tamtej sesji lub rozłącza, narzędzia
  odpowiadają `ignored`. Sesje trwające w chwili wdrożenia (bez numeru) kończą się starymi kluczami i liczą się jako
  pierwsza. Wycofanie wersji w trakcie rozmowy z numerowaną sesją: stary kod nie zna `&session=N` ani kluczy `#N`,
  więc takie rozmowy mogą zakończyć się kolejką po przekroczeniu czasu znaczników (TTL), bez utraty kontaktu.
- Po `escalate` ścieżka, która nie dochodzi do `QUEUE_TRANSFER` (brak następnego węzła, błąd), kończy się
  w kolejce węzła. Jawny węzeł `HANGUP` rozłącza i zapisuje `escalation_unfulfilled=true` na etapie `VOICEBOT` (WARN).
- Po bocie `PLAY_AUDIO` bez `next` odtwarza komunikat i kończy kontakt jako `COMPLETED`.
- Drzewo zmienione w trakcie rozmowy lub utracona sesja IVR: kolejka węzła lub domyślna. Brak jakiejkolwiek kolejki:
  komunikat „nie możemy teraz połączyć z konsultantem”.
- Sesja IVR na czas rozmowy z botem żyje co najmniej tyle co `VOICEBOT_PLATFORM_SLOT_TTL`.
- Rozmowy trwające w chwili wdrożenia kończą się po staremu (bez wyjść). Nie ma nowych tras publicznych ani migracji.

#### Dane bota jako zmienne IVR `bot_*` (BE-337)

Po `escalate` węzły `IF`, `SWITCH`, `SET` i komunikaty widzą `bot_reason`, `bot_summary` (do 500 znaków) oraz
`bot_<klucz>` dla kluczy `collected_data` wymienionych w polu `bot_variables` węzła `VOICEBOT`:

```json
{"node_id": "bot", "type": "VOICEBOT", "bot_variables": ["numer_zamowienia", "segment"], "options": []}
```

- Klucz: `a-z`, `0-9`, `_`, 1-40 znaków, najwyżej 20, bez powtórzeń; `reason` i `summary` są zarezerwowane. Błąd daje
  HTTP 400 przy zapisie drzewa. Dopasowanie do `collected_data` nie rozróżnia wielkości liter; obiekty i tablice są
  pomijane. Klucze niezadeklarowane nie tworzą zmiennych (konsultant nadal widzi całe `collected_data`).
- Brak danych to pusty tekst (`IS_EMPTY` działa). Po `next` i `fallback` dane są tylko te, które agent zdążył zapisać
  narzędziem `save_data` (BE-338, opis niżej); `bot_reason` i `bot_summary` są tam puste.
- Zmienna ustawiona wcześniej przez drzewo (`SET`, `COLLECT_DTMF`) o tej samej nazwie zachowuje wartość.
- `SWITCH` porównuje dokładnie (wielkość liter, polskie znaki). Dla klucza o skończonym zbiorze wartości **wymień je w
  opisie pola narzędzia w agencie** (np. `Segment klienta. Dokładnie jedna z wartości: vip, standard.`) i ustaw opcję
  `default`.
- Wartości pisze model na podstawie słów rozmówcy: nie są rozwijane jak `${...}`, nie mogą być wyrażeniem
  `MATCHES_REGEX`, nie trafiają do logów ani do wiadomości kolejki (także wartości wyliczone z nich przez `SET`).
- Dane narzędzi leżą w Redis (`elevenlabs:poc:handoff:{bot-data,collected}:<contactId>`) tylko tak długo, jak IVR może ich
  potrzebować. Usuwane po utrwaleniu wznowienia IVR, po zakolejkowaniu bez powrotu do IVR, przy rozłączeniu po
  `end_call`, po komunikacie o braku połączenia i po końcowym statusie Twilio (wymaga `?tenantId=` w StatusCallback).
  Dopóki kontakt jest w `IVR` (odrzucony lub niepotwierdzony redirect, ponowienie) zostają. TTL 48 h to
  zabezpieczenie (np. awaria Redis, brak StatusCallback po rozłączeniu przed `stream-end`). Zmienne leżą w sesji IVR,
  dane dla konsultanta na etapie `VOICEBOT`. Bez migracji.

#### Numer testowy w konsoli Twilio (wymagane)

| Pole numeru | Wartość |
|---|---|
| A call comes in (Voice URL, POST) | `<APP_BASE_URL>/api/telephony/webhook/twilio/voice?tenantId=<tenant PoC>` |
| **Call status changes** (Status Callback URL, POST) | `<APP_BASE_URL>/api/telephony/webhook/twilio?tenantId=<tenant PoC>` |

Bez Status Callback backend nie dowie się, że klient się rozłączył, gdy nie był jeszcze w konferencji (w trakcie komunikatu
„Łączymy z konsultantem” lub rozmowy z botem): kontakt może zostać w kolejce lub w statusie `IVR`.

#### Fallback przy awarii bota (BE-308)

- register-call nieudany (łączny limit `VOICEBOT_PLATFORM_READ_TIMEOUT`, domyślnie 4 s, max 4 s; jedno ponowienie przy timeoucie lub 5xx): klient słyszy komunikat
  i trafia do kolejki węzła (lub domyślnej).
- Strumień zamknięty po stronie ElevenLabs bez narzędzia `end_call` (powód zakończenia `end_call tool ...` lub wpis w
  transkrypcie; bez rozstrzygnięcia backend czyta rozmowę ponownie przez ok. 5 s): Twilio woła
  `<APP_BASE_URL>/api/telephony/webhook/twilio/voicebot-stream-end` (adres jest w TwiML, nic nie konfiguruje się w konsoli Twilio),
  a klient trafia do kolejki. Dotyczy to też zakończenia przez limit czasu rozmowy lub ciszy.
- Jeśli agent wywołał `escalate`, a przekazanie się nie udało, klient trafia do kolejki także po `end_call`.
- Każda decyzja po zamknięciu strumienia to jedna linia logu backendu:
  `Stream end: decision=..., status=..., endCall=..., terminationReason="...", attempt=..., retried=..., escalationRequested=..., handoffDone=...`.
  Po udanej eskalacji Twilio może jeszcze wykonać to przekierowanie (`handoffDone=true`) — klient zostaje w tej samej
  konferencji i nie jest kolejkowany drugi raz.
- Rozmowa zakończona przez bota (`decision=HANGUP_END_CALL`) ma status kontaktu `COMPLETED` i wynik etapu `VOICEBOT`
  `COMPLETED_BY_BOT` (BE-312); rozłączenie klienta w trakcie rozmowy z botem to nadal `ABANDONED`.
- Rozłączenie w IVR **po** rozmowie z botem (menu, komunikat; BE-341) rozstrzyga ostatnia sesja bota: po wyjściu `next`
  kontakt ma status `COMPLETED` (obsłużony przez bota, jak wyżej), po `escalate` i `fallback` `ABANDONED`. W trakcie
  kolejnej sesji bota oraz w kolejce (po `QUEUE_TRANSFER`, także na ścieżce `next`) to nadal `ABANDONED`. Informacja
  pochodzi z etapu `VOICEBOT` w bazie, więc spóźniony lub powtórzony Status Callback niczego nie zmienia. Bez migracji;
  kontakty zapisane wcześniej nie są przeliczane.
- Agent musi mieć włączone narzędzie systemowe **End call**, a klucz API prawo odczytu rozmów
  (`GET /v1/convai/conversations/{id}`). Bez tego każde zakończenie przez bota trafi do kolejki.

Symulacja (zmienna z powłoki ma pierwszeństwo przed `--env-file`; po próbie uruchom tę samą komendę bez niej):

```bash
VOICEBOT_PLATFORM_BASEURLS_US=http://127.0.0.1:1 docker compose --env-file .env.local-demo --env-file .env.elevenlabs.local \
  -f docker-compose.yml -f docker-compose.local-demo.yml up -d backend
```

Zamiast adresu można zapisać zły klucz API w formularzu Voicebot tenanta w panelu (HTTP 401, bez ponowienia; `ELEVENLABS_API_KEY` nie ma już efektu od BE-324). Próba z adresem wymaga wcześniej skonfigurowanego bota w panelu. Zerwanie w trakcie rozmowy: ustaw w agencie
krótki maksymalny czas rozmowy (np. 30 s).

#### Adresy i sekrety per tenant (BE-325, BE-326): docelowy sposób konfiguracji

Każdy tenant ma własne trasy z `tenantId` w adresie i własne sekrety; formularz Konfiguracja AI → Voicebot pokazuje oba adresy
(`toolEscalateUrl`, `toolSaveDataUrl`, `postCallUrl`) i nagłówek, a sekrety ustawia administrator tenanta (rotacja sekretu narzędzia, sekret
webhooka). Poniższe dwie tabele ("Narzędzie `escalate`" i "Post-call webhook") opisują stare trasy PoC na globalnych sekretach
(`ELEVENLABS_*`, działają tylko przy `ELEVENLABS_POC_ENABLED=true`, do usunięcia w BE-333); parametry body, prompt i tabela
odpowiedzi są takie same dla tras per tenant.

| Co wkleić w ElevenLabs | Narzędzie `escalate` (BE-325) | Post-call webhook (BE-326) |
|---|---|---|
| Adres | `<APP_BASE_URL>/api/webhooks/elevenlabs/tools/<tenantId>/escalate` | `<APP_BASE_URL>/api/webhooks/elevenlabs/post-call/<tenantId>` |
| Uwierzytelnienie | nagłówek `X-CC-Tool-Secret` (typ **Secret**) = sekret narzędzia z rotacji w panelu (pokazywany raz) | HMAC (`ElevenLabs-Signature: t=<sek>,v0=<hex>` = HMAC-SHA256 z `<t>.<surowe body>`), sekret webhooka z ElevenLabs wklejony do panelu (`PUT /api/supervisor/voicebot-config/webhook-secret`) |
| Limit body | 32 KB (413 powyżej) | 2 MB (413 powyżej) |

- Narzędzie `save_data` (BE-338): adres `<APP_BASE_URL>/api/webhooks/elevenlabs/tools/<tenantId>/save-data`, ten sam
  nagłówek, sekret i limit body co `escalate`.
- `<tenantId>` to UUID tenanta (formularz podaje gotowy adres); adres jednego tenanta z sekretem innego tenanta daje 401.
- Sekret narzędzia: po rotacji w panelu stary działa jeszcze do końca okna przejściowego (domyślnie 24 h,
  `VOICEBOT_TOOL_SECRET_GRACE`), więc narzędzie w agencie można podmienić bez przerwy.
- Post-call: webhook jest zasobem workspace z własnym sekretem i jest przypisywany agentowi, więc każdy tenant tworzy w SWOIM
  workspace webhook z adresem zawierającym jego `tenantId`, przypisuje go swojemu agentowi (tylko transkrypt, ponowienia
  włączone) i wkleja jego sekret do konfiguracji. Odpowiedź 200 jest wymagana (ElevenLabs wyłącza webhook po 10 kolejnych błędach).
- Odpowiedzi: nieznany tenant, tenant bez konfiguracji, zły/brakujący sekret lub podpis dają identyczne, puste `401`
  (dla wyłączonej konfiguracji: tylko przy złym sekrecie; poprawny sekret wyłączonej konfiguracji działa, bo wyłączenie
  zatrzymuje tylko nowe rozmowy; usunięta konfiguracja = 401). Wyjątek: post-call dla istniejącej konfiguracji BEZ
  ustawionego sekretu webhooka to `503` (po ustawieniu sekretu ElevenLabs ponowi dostawę). Sesja bota innego tenanta niż w
  adresie jest traktowana jak nieznana (`escalate` 404; post-call 200 z WARN w logu, bez zapisu). Deklarowany
  `Content-Length` ponad limit daje 413 od razu (post-call, przed jakimkolwiek odczytem).
- Trasy są POZA przełącznikiem `VOICEBOT_PLATFORM_ENABLED`: po restarcie z `false` rozmowy w toku nadal kończą się
  (eskalacja, transkrypt); przełącznik zatrzymuje tylko nowe rozmowy z botem. Tenant zdezaktywowany (INACTIVE) lub z
  cofniętym `ai_agents_enabled`, który nadal ma wiersz konfiguracji, nadal uwierzytelnia się poprawnym sekretem: to
  świadome (rozmowy w toku), a realnym zabezpieczeniem jest wymóg ważnego `session_token` rozmowy.
- Ochrona przed zalewem: adres z `tenantId`, który nie jest tenantem, jest odrzucany z pamięci (zestaw id tenantów
  ładowany leniwie, odświeżany co `VOICEBOT_WEBHOOK_KNOWN_TENANTS_TTL`, domyślnie 60 s, i uzupełniany natychmiast
  komunikatem o zmianie konfiguracji) bez zapytania do bazy i bez żadnego licznika porażek, więc zalew losowych UUID nie
  może zablokować prawdziwego tenanta. Zaraz po restarcie (zestaw jeszcze niezaładowany lub błąd bazy) działa zwykły
  odczyt z cache (fail do bazy, nie do odrzucenia). Odrzucenia są liczone w metryce `voicebot.webhook.auth.rejected`
  (tagi `route`, `reason`), a WARN jest logowany raz na minutę na trasę i przyczynę (dla istniejącego tenanta także per
  tenant, z jego UUID).
- **Lista kontrolna nginx/LB (webhooki ElevenLabs):** (1) osobna strefa `limit_req_zone` dla
  `/api/webhooks/elevenlabs/` (np. 10-20 r/s, burst 40) zamiast wspólnej `api_limit`; (2) za ngrok lub load balancerem
  skonfiguruj `real_ip` (`set_real_ip_from`, `real_ip_header X-Forwarded-For`), inaczej wszyscy mają jeden adres i limit
  uderzy w prawdziwego ElevenLabs albo nie zadziała; (3) `client_max_body_size 2m` i `client_body_timeout` (np. 10-15 s,
  wolne wysyłanie body trzyma wątek; `limit_req` tego nie widzi); (4) po stronie Tomcata ustaw limit czasu odczytu
  połączenia (`server.tomcat.connection-timeout`, domyślnie 20 s) i nie zwiększaj go bez potrzeby.
- Zmiana sekretu webhooka: najpierw zapisz nowy sekret w panelu, dopiero potem zmień go w ElevenLabs (sekret webhooka nie
  ma okna przejściowego; dostawy podpisane starym sekretem dostają 401 i liczą się do automatycznego wyłączenia webhooka
  po 10 kolejnych błędach).
- Usunięcie konfiguracji tenanta w trakcie rozmowy: po wygaśnięciu cache (do `voicebot.config-cache.ttl`) `escalate` i
  post-call dostają 401, więc transkrypt tej rozmowy przepada (świadomie).
- Zmiana konfiguracji tenanta (włączenie/wyłączenie, usunięcie sekretu) działa na innych instancjach do
  `voicebot.config-cache.ttl` (maks. 5 min).

#### Narzędzie webhook `escalate` w panelu ElevenLabs (BE-306)

W agencie dodaj narzędzie typu **Webhook**. Nazwy w nawiasach to pola API (dokumentacja:
[create tool](https://elevenlabs.io/docs/eleven-agents/api-reference/tools/create.md),
[server tools](https://elevenlabs.io/docs/eleven-agents/customization/tools/server-tools.md),
[dynamic variables](https://elevenlabs.io/docs/eleven-agents/customization/personalization/dynamic-variables.md)).
Etykiet w panelu nie weryfikowano na żywym koncie.

| Ustawienie | Wartość |
|---|---|
| Nazwa (`name`) | `escalate` |
| Opis (`description`) | `Przekazuje rozmowę do konsultanta (człowieka). Użyj, gdy klient o to prosi, jest zdenerwowany albo sprawy nie da się załatwić. Po sukcesie rozmowa z Tobą się kończy.` |
| Metoda (`method`) | `POST` |
| URL (`url`) | `<APP_BASE_URL>/api/webhooks/elevenlabs/tools/escalate` (pełny adres HTTPS tunelu) |
| Content type | `application/json` |
| Nagłówek (`request_headers`) | nazwa `X-CC-Tool-Secret`, typ **Secret**; nowy sekret o wartości **identycznej** z `ELEVENLABS_TOOL_SECRET` |
| Limit odpowiedzi (`response_timeout_secs`) | `20` (nie mniej) |
| Wykonanie (`execution_mode`) | `post_tool_speech` (narzędzie rusza dopiero, gdy agent skończy mówić) |
| Zapowiedź przed narzędziem (`pre_tool_speech`) | `force` |
| Przerywanie (`interruption_mode`) | `disable_during_tool_and_turn` |
| Obsługa błędów (`tool_error_handling_mode`) | `passthrough` |

Parametry body (typ wartości **LLM Prompt**, o ile nie zaznaczono inaczej):

| Nazwa | Typ | Wymagany | Opis / wartość |
|---|---|---|---|
| `session_token` | string | tak | typ wartości **Dynamic variable**, zmienna `cc_session_token` (nie LLM Prompt) |
| `reason` | string | tak | `Krótki powód przekazania do konsultanta, po polsku, maksymalnie jedno zdanie.` |
| `summary` | string | tak | `Streszczenie rozmowy dla konsultanta po polsku: czego chce klient, co już ustalono i co zostało do zrobienia. Maksymalnie 5 zdań.` |
| `collected_data` | object | nie | `Dane podane przez klienta w tej rozmowie. Wypełnij tylko te, które klient faktycznie podał.` |

Właściwości obiektu `collected_data` (wszystkie string, niewymagane; dopasuj do scenariusza testowego):

| Nazwa | Opis |
|---|---|
| `numer_zamowienia` | `Numer zamówienia podany przez klienta, same znaki numeru.` |
| `kwota` | `Kwota wymieniona w rozmowie, cyframi, z walutą, np. 1249,50 zł.` |
| `data` | `Data wymieniona w rozmowie w formacie RRRR-MM-DD.` |
| `telefon_kontaktowy` | `Numer telefonu do kontaktu, jeśli klient podał inny niż ten, z którego dzwoni.` |

Zmienna `cc_session_token` jest podawana przez backend przy `register-call`; przy rozmowie testowej z panelu ElevenLabs nie
istnieje (backend odpowie 404). Nie wstawiaj jej do promptu ani do pierwszej wiadomości.

Dopisek do promptu agenta:

```text
## Przekazanie do konsultanta
Przekaż rozmowę, gdy klient prosi o człowieka, jest zdenerwowany albo nie umiesz załatwić sprawy.
1. Najpierw powiedz jedno krótkie zdanie, np. "Łączę z konsultantem, proszę chwilę poczekać." Nie zadawaj już pytań.
2. Dopiero potem wywołaj narzędzie escalate z powodem, streszczeniem i zebranymi danymi.
3. Gdy narzędzie zwróci status "transferred", nic więcej nie mów i nie wywołuj go ponownie.
4. Gdy zwróci status "unconfirmed" lub "in_progress", poproś klienta jednym zdaniem o chwilę i wywołaj je ponownie
   (najwyżej dwa ponowienia).
5. Gdy zwróci status "failed" i retryAllowed=true, powiedz, że próbujesz jeszcze raz, i wywołaj je ponownie tylko raz.
6. Gdy znów się nie uda, retryAllowed=false albo narzędzie zwróci błąd: przeproś, powiedz, że nie możesz teraz połączyć
   z konsultantem, i poproś o telefon później. Nie obiecuj oddzwonienia.
```

Odpowiedzi endpointu: 200 `{"status":"transferred|unconfirmed|in_progress|failed","retryAllowed":bool,"message":"..."}`, 401 (brak lub zły
sekret), 404 (nieznana lub wygasła sesja), 400 (brak `session_token`), 413 (body ponad 32 KB). Dłuższe wartości są przycinane
(powód 500, streszczenie 2000 znaków, 20 kluczy po 200 znaków), nie odrzucane.

Czas odpowiedzi: żądania do Twilio z tego narzędzia nie są ponawiane przez SDK i mają limit 2 s na połączenie i 3 s na
odczyt (`twilio.live-call.connect-timeout-ms` / `read-timeout-ms`); w jednym wywołaniu są najwyżej dwa, czyli nominalnie
do ok. 10 s plus zapisy w bazie. Równoległe wywołanie czeka na pierwsze do 12 s. Status `unconfirmed` oznacza, że Twilio
nie potwierdziło przekierowania; backend sam sprawdza konferencję przez ok. 2,5 min i kolejkuje kontakt dopiero, gdy ją
znajdzie.

#### Narzędzie webhook `save_data` w panelu ElevenLabs (BE-338)

Drugie narzędzie typu **Webhook**: przekazuje dane potrzebne drzewu IVR po bocie. Bez niego po `end_call` zmienne `bot_*`
są puste. Istnieje tylko trasa per tenant (bez wariantu globalnego PoC).

| Ustawienie | Wartość |
|---|---|
| Nazwa (`name`) | `save_data` |
| Opis (`description`) | `Zapisuje dane podane przez klienta, aby system mógł z nich skorzystać po zakończeniu rozmowy z Tobą. Nie przekazuje rozmowy i jej nie kończy. Wywołaj przed End call.` |
| Metoda (`method`) | `POST` |
| URL (`url`) | `<APP_BASE_URL>/api/webhooks/elevenlabs/tools/<tenantId>/save-data` (w panelu aplikacji pole API `toolSaveDataUrl`; dopóki formularz go nie pokazuje (FE-197), to adres `escalate` z końcówką `save-data`) |
| Content type | `application/json` |
| Nagłówek (`request_headers`) | nazwa `X-CC-Tool-Secret`, typ **Secret**, ten sam sekret co w narzędziu `escalate` |
| Limit odpowiedzi (`response_timeout_secs`) | `20` |
| Wykonanie (`execution_mode`) | `immediate` (nie `async`: agent ma dostać odpowiedź, zanim zakończy rozmowę) |
| Zapowiedź przed narzędziem (`pre_tool_speech`) | `off` |
| Przerywanie (`interruption_mode`) | `allow` |
| Obsługa błędów (`tool_error_handling_mode`) | `passthrough` |

Opis ciała żądania (body description; ElevenLabs odrzuca pusty opis):

```text
Dane podane przez klienta w tej rozmowie: token sesji i zebrane pola.
```

Parametry body (każdy opis jest wymagany, ElevenLabs odrzuca pusty):

| Nazwa | Typ | Wymagany | Typ wartości | Opis / wartość |
|---|---|---|---|---|
| `session_token` | string | tak | **Dynamic variable** `cc_session_token` | w tym typie wartości wpisujesz tylko nazwę zmiennej; gdy formularz żąda też opisu: `Token sesji rozmowy nadany przez system.` |
| `collected_data` | object | tak | LLM Prompt | `Dane podane przez klienta w tej rozmowie. Wypełnij tylko te, które klient faktycznie podał, aktualnymi wartościami.` |

Właściwości obiektu `collected_data` (wszystkie string, niewymagane, typ wartości LLM Prompt). Nazwy muszą odpowiadać `bot_variables`
węzła `VOICEBOT` (dopasuj do swojej firmy):

| Nazwa | Opis |
|---|---|
| `numer_zamowienia` | `Numer zamówienia podany przez klienta, same znaki numeru.` |
| `kwota` | `Kwota wymieniona w rozmowie, cyframi, z walutą, np. 1249,50 zł.` |
| `data` | `Data wymieniona w rozmowie w formacie RRRR-MM-DD.` |
| `telefon_kontaktowy` | `Numer telefonu do kontaktu, jeśli klient podał inny niż ten, z którego dzwoni.` |

Dla klucza o skończonym zbiorze wartości dopisz je w opisie, np. `Segment klienta. Dokładnie jedna z wartości: vip,
standard.` (`SWITCH` porównuje dokładnie).

Dopisek do promptu agenta (osobny blok, obok „Przekazanie do konsultanta”):

```text
## Zapisywanie danych
Gdy klient poda lub poprawi którąś z danych (np. numer zamówienia), wywołaj narzędzie save_data od razu, a przed
zakończeniem rozmowy narzędziem End call zawsze wywołaj save_data z kompletem podanych danych i poczekaj na odpowiedź.
Nie mów klientowi o zapisywaniu. Nie wymyślaj wartości. Jeśli klient nie podał żadnych danych, nie wywołuj save_data.
```

Odpowiedzi: 200 `{"status":"saved|partial|ignored|failed","retryAllowed":bool,"message":"..."}` (`partial`: część pól ponad limit nie
trafiła do konsultanta; `ignored`: brak danych albo rozmowa poszła już dalej), 401 (brak lub zły sekret), 404 (nieznana lub wygasła sesja, np. rozmowa testowa z panelu), 400 (brak
`session_token`), 413 (body ponad 32 KB).

- Narzędzie niczego nie przekierowuje ani nie kolejkuje. Dane trafiają do zmiennych `bot_*` na wyjściach `next`,
  `fallback` i `escalate` oraz na kartę kontaktu dla konsultanta (`collected_data`).
- Kolejne wywołania scalają klucze, ostatnia niepusta wartość wygrywa (klucz 64, wartość 200 znaków). Wartości
  z `collected_data` narzędzia `escalate` mają pierwszeństwo.
- Limit: konsultant widzi do 20 kluczy; klucze z `bot_variables` i z `escalate` mieszczą się także ponad ten limit
  (łącznie do 40). Zmienne IVR z `bot_variables` nie są gubione przez limit.
- `bot_reason` i `bot_summary` pochodzą tylko z `escalate`, więc po `next` są puste.
- **Ograniczenie:** o wywołaniu decyduje model. Gdy je pominie albo klient rozłączy się wcześniej, zmienne po `next`
  i `fallback` są puste, więc drzewo musi to obsłużyć (`IS_EMPTY`, opcja `default`).

#### Post-call webhook (BE-307): transkrypt i dane rozmowy

Adres: `<APP_BASE_URL>/api/webhooks/elevenlabs/post-call`. Sekret HMAC generuje ElevenLabs przy tworzeniu webhooka; wpisz go
do `.env.elevenlabs.local` jako `ELEVENLABS_WEBHOOK_SECRET` i uruchom backend ponownie (pełna komenda z sekcji
„Uruchomienie backendu”). Bez sekretu backend startuje normalnie, a endpoint odpowiada 503. Zmieniony plik
`nginx/nginx-local-demo.conf` (limit 2 MB dla `/api/webhooks/elevenlabs/`) wymaga odtworzenia kontenera nginx
(`docker compose --env-file .env.local-demo --env-file .env.elevenlabs.local -f docker-compose.yml
-f docker-compose.local-demo.yml up -d --force-recreate nginx`, w jednej linii).

**W panelu** (administrator workspace; etykiet nie weryfikowano na żywym koncie,
[dokumentacja](https://elevenlabs.io/docs/eleven-api/resources/webhooks.md)): w ustawieniach webhooków utwórz webhook z
uwierzytelnieniem HMAC i powyższym adresem, zapisz sekret, włącz **ponowienia** (domyślnie wyłączone), a w ustawieniach
ElevenAgents lub agenta wybierz go jako post-call webhook z jednym zdarzeniem: transkrypt. **Audio zostaw wyłączone.**

**Przez API** (wykonane na koncie PoC 2026-12-08). Klucz API musi mieć uprawnienie `webhooks_write`, bez niego
tworzenie kończy się 401 `missing_permissions`; po konfiguracji można je odebrać. Przypisanie poniżej dotyczy tylko agenta PoC
(`platform_settings.workspace_overrides`); dla całego workspace służy `PATCH /v1/convai/settings` z tym samym obiektem
`webhooks`.

```bash
read -rs XI_KEY          # klucz API; nie trafia do historii powłoki
# 1. utworzenie webhooka: odpowiedź zawiera webhook_id i webhook_secret (zapisz od razu)
curl -sS -X POST https://api.elevenlabs.io/v1/workspace/webhooks \
  -H "xi-api-key: $XI_KEY" -H 'Content-Type: application/json' \
  -d '{"settings":{"auth_type":"hmac","name":"cc-poc-post-call","webhook_url":"<APP_BASE_URL>/api/webhooks/elevenlabs/post-call"}}'
# 2. ponowienia przy 5xx, 429, 408 i timeoutach (name i is_disabled podane razem, jak w formularzu aktualizacji)
curl -sS -X PATCH https://api.elevenlabs.io/v1/workspace/webhooks/<webhook_id> \
  -H "xi-api-key: $XI_KEY" -H 'Content-Type: application/json' \
  -d '{"name":"cc-poc-post-call","is_disabled":false,"retry_enabled":true}'
# 3. przypisanie do agenta PoC, tylko transkrypt
curl -sS -X PATCH https://api.elevenlabs.io/v1/convai/agents/<ELEVENLABS_AGENT_ID> \
  -H "xi-api-key: $XI_KEY" -H 'Content-Type: application/json' \
  -d '{"platform_settings":{"workspace_overrides":{"webhooks":{"post_call_webhook_id":"<webhook_id>","events":["transcript"]}}}}'
unset XI_KEY
```

Po zmianie adresu tunelu (`APP_BASE_URL`) utwórz webhook od nowa (nowy sekret).

**Sprawdzenie:** po testowej rozmowie w logu backendu jest `post-call processed: contactId=..., transcriptSaved=true`.
Próbne zdarzenie z panelu (lub `POST /v1/workspace/webhooks/<webhook_id>/test` z body `{"webhook_type":"post_call_transcription"}`) daje 200 i `post-call ignored`.

| Odpowiedź | Znaczenie |
|---|---|
| 200 | zapisane albo świadomie pominięte (inny typ zdarzenia, nieznana lub wygasła sesja, np. rozmowa z panelu, kontakt już zanonimizowany); przyczyna w logu |
| 401 | brak lub zły podpis, znacznik czasu starszy niż 30 min lub więcej niż 5 min w przyszłości (nie jest ponawiane); sam nagłówek jest sprawdzany przed czytaniem body |
| 413 | body ponad 2 MB |
| 500 | błąd odczytu lub zapisu (Redis, baza), także samych metadanych etapu; ElevenLabs ponawia, jeśli włączono ponowienia |
| 503 | brak `ELEVENLABS_WEBHOOK_SECRET` |

ElevenLabs wyłącza webhook po 10 kolejnych nieudanych dostawach, jeśli ostatnia udana była ponad 7 dni temu lub nie było
żadnej; wtedy trzeba go włączyć ręcznie.

Zapis: transkrypt (`Bot:` / `Klient:`; z wypowiedzi bota usuwane są znaczniki TTS typu `[slow]`) w `contact_transcription` z `created_at` równym początkowi kontaktu, więc nie
przesłania transkrypcji nagrania rozmowy z konsultantem; `conversation_id`, `call_duration_secs`, `cost` (kredyty) i
`termination_reason` w metadanych etapu `VOICEBOT`. Statusy kontaktu i `outcome` nie są zmieniane. Dla kontaktu
zanonimizowanego (puste `channel_metadata`) nic nie jest zapisywane. Jeśli nagranie rozmowy z konsultantem nie ma
transkrypcji (voicebot Whisper wyłączony), podsumowanie AI powstaje z samej części rozmowy z botem.

**RODO:** `contact_transcription` obejmuje retencja `TRANSCRIPTS` i anonimizacja klienta. Od BE-346 (migracja V160)
anonimizacja klienta usuwa też z `contact_event.metadata` klucze `handoff_reason`, `handoff_summary`, `collected_data`
i `escalate_keys` (pozostałe metadane etapu zostają; licznik `contact_event_bot_data` w wyniku i w podglądzie), a eksport
danych klienta (Art. 15) zwraca `handover_data` (tabela `contact_handover_data`) oraz `bot_stage_data` (te same dane z
etapu `VOICEBOT`). Retencja tych metadanych bez zmian: usuwa je dopiero `CONTACT_INTERACTIONS` (decyzja właściciela
otwarta, patrz BE-346 pkt 3), podczas gdy ta sama treść w `contact_handover_data` podlega `TRANSCRIPTS`.
Poza zakresem anonimizacji (BE-346): w metadanych zostają `conversation_id` (odsyła do rozmowy u ElevenLabs) i `termination_reason` (tekst od dostawcy); usunięcie rozmowy u ElevenLabs nie jest częścią tej migracji (zgłoszenie do procesora). Dane sesji bota i IVR w Redis (wygasają z TTL) oraz opublikowana wiadomość kolejki są poza migracją. Wyścig: sesja bota trwająca w chwili anonimizacji może jeszcze dopisać `collected_data` do etapu (ta sama klasa co zapis `contact_handover_data`); ponowna anonimizacja klienta sprząta takie dane.

---

### 31.2 Sloty rozmów z botem w Redis (BE-327/BE-328) — uwagi operacyjne

- Klucze `voicebot:{slots}:*` (liczniki równoległych rozmów) i `voicebot:skipped:*` (pominięte rozmowy per dzień) leżą w tym samym Redis co reszta aplikacji. Redis z `maxmemory-policy allkeys-lru` może je wyeksmitować pod presją pamięci, co ZANIŻA licznik (limit planu ElevenLabs może zostać przekroczony). Alerty: `evicted_keys > 0` oraz `used_memory / maxmemory > 80%`; rozważ osobną instancję Redis dla liczników albo politykę `volatile-lru` (klucze slotów mają TTL).
- `VOICEBOT_PLATFORM_SLOT_TTL` (domyślnie `PT45M`, minimum 5 min) to ZABEZPIECZENIE, nie normalna ścieżka: slot zwalnia koniec strumienia, eskalacja, post-call i terminalny status Twilio. TTL MUSI być dłuższy niż najdłuższa rozmowa, na jaką pozwala agent w ElevenLabs (max conversation duration); rozmowa dłuższa traci slot (brak heartbeat). Poniżej 30 min aplikacja loguje ostrzeżenie przy starcie.
- Awaria Redis: nowe rozmowy trafiają do kolejki konsultantów (także dla tenantów bez limitu), rozmowy w toku nie są przerywane.
- Status Twilio bez `tenantId` w URL-u nie zwalnia slotu (zostają stream-end, post-call i TTL); upewnij się, że StatusCallback numeru niesie `?tenantId=`.
- Metryki dla operatora (BE-329; nazwy w Micrometerze, w nawiasach w zapisie Prometheusa): gauge `voicebot.slots.active` (`voicebot_slots_active`) to rozmowy z botem w toku na całej platformie, bez tagu tenanta; wartość pochodzi ze wspólnego Redis, więc przy wielu instancjach agreguj przez `max()`, nie `sum()` (`NaN` = Redis nieczytelny). Liczniki `voicebot.slots.rejected` mają tag `reason` (`TENANT_LIMIT`, `GLOBAL_CEILING`, `PAUSED`, `UNAVAILABLE`, `INVALID_LIMIT`).
- Alert: przyrost `voicebot_slots_rejected_total{reason="GLOBAL_CEILING"}` > 0 (np. `increase(...[5m]) > 0`): osiągnięto sufit platformy `VOICEBOT_GLOBAL_MAX_CONCURRENT_CALLS` i rozmowy omijają bota. Alert warto mieć też na `reason="UNAVAILABLE"` (Redis).
- Jak te metryki odczytać: doraźnie `GET /actuator/metrics/voicebot.slots.active` z tokenem `SUPER_ADMIN`; ciągłe zbieranie przez port metryk (sekcja 31.3).
- Administrator tenanta widzi własne wykorzystanie w `GET /api/supervisor/voicebot-config/usage`.

### 31.3 Metryki, dashboard i alerty (BE-183)

- Na porcie aplikacji (8080) wszystko pod `/actuator/**` poza `health` wymaga tokenu `SUPER_ADMIN` (`Authorization: Bearer …`), także `/actuator/prometheus` (anonim 401, inne role 403). Nginx dodatkowo wpuszcza `/actuator` tylko z localhost i sieci Docker.
- Ciągłe zbieranie: ustaw `METRICS_SCRAPE_PORT` (np. `9091`) i `METRICS_SCRAPE_ADDRESS=0.0.0.0`. Ten port serwuje wyłącznie `GET /actuator/prometheus`, bez tokenu. Wartość `0.0.0.0` jest tylko dla Dockera: przy instalacji bez kontenerów wystawiłaby metryki na wszystkich interfejsach (zostaw `127.0.0.1` albo adres sieci wewnętrznej). Nie dodawaj dla niego `ports:` w compose ani `location` w Nginx; Prometheus dołącza do sieci Docker backendu i pyta `backend:9091`.
- `PROMETHEUS_ENABLED` (domyślnie `true`) wyłącza rejestr; `false` przy ustawionym porcie blokuje start. Jeśli w istniejącym pliku env jest `PROMETHEUS_ENABLED=false`, zmień na `true`.
- Reguły alertów, dashboard Grafany, przykład konfiguracji Prometheusa i kroki reakcji: katalog `deploy/observability/`. Sam Prometheus i Grafana nie są częścią plików compose.
- Ponowienie zdarzenia e-mail z DLQ (alert `RabbitDeadLetters`; `DeadLetterConsumer` opróżnia DLQ, więc zdarzenie odtwarza się z wiersza `email_message`; ponowienie `email.sent` jest idempotentne): `deploy/observability/README.md`, sekcja `RabbitDeadLetters`.

## 32. Krok 7 — Uruchomienie tunelu ngrok

### 32.1 Uruchomienie ręczne (test)

```bash
# [zwykły user] Uruchom ngrok — przekazuje port 80 kontenera Nginx do internetu

# Wariant A: losowy URL (darmowy plan, URL zmienia się przy restarcie)
ngrok http 80

# Wariant B: statyczna domena (URL stały — wymaga wcześniejszego "Claim" w dashboardzie)
ngrok http --domain=twoja-nazwa.ngrok-free.app 80
```

ngrok wyświetli w terminalu przydzielony URL, np.:

```
Forwarding  https://abc123.ngrok-free.app -> http://localhost:80
Session Status: online
```

**Po zobaczeniu URL — zaktualizuj `APP_BASE_URL` w `.env.local-demo` i zrestartuj kontener backend:**

```bash
# [zwykły user] Wykonaj z katalogu projektu

# Podmień URL (zastąp abc123.ngrok-free.app swoim URL)
sed -i 's|APP_BASE_URL=.*|APP_BASE_URL=https://abc123.ngrok-free.app|' .env.local-demo

# Zrestartuj kontener backend z nowym URL (Spring Boot wczyta nowe env)
docker compose --env-file .env.local-demo \
  -f docker-compose.yml \
  -f docker-compose.local-demo.yml \
  up -d --no-deps backend

# Poczekaj na uruchomienie (~60s) — szukaj "Started ContactCenterApplication"
docker logs cc-backend -f --tail=30
```

Otwórz przeglądarkę: `https://abc123.ngrok-free.app`

> **Uwaga ngrok free:** przy pierwszym odwiedzeniu URL ngrok może pokazać stronę ostrzeżenia ("You are about to visit..."). Kliknij "Visit Site". Żeby
> wyeliminować tę stronę, dodaj do konfiguracji ngrok: `response_header_add: ngrok-skip-browser-warning: true` — lub ustaw ten nagłówek w żądaniach klienta.

### 32.2 Uruchomienie jako usługa systemd (zalecane — autostart)

```bash
# [sudo / root] Utwórz plik usługi systemd
# Pole User= ustaw na swojego zwykłego użytkownika (tego, który ma authtoken w ~/.config/ngrok/)
# ngrok jest zainstalowany systemowo w /usr/bin/ngrok
sudo tee /etc/systemd/system/ngrok-cc.service > /dev/null << 'EOF'
[Unit]
Description=ngrok tunnel for Contact Center demo
After=network.target docker.service

[Service]
Type=simple
User=<TWOJ_ZWYKLY_USER>
ExecStart=/usr/bin/ngrok http 80
# Jeśli masz statyczną domenę (odkomentuj i uzupełnij):
# ExecStart=/usr/bin/ngrok http --domain=twoja-nazwa.ngrok-free.app 80
Restart=on-failure
RestartSec=10

[Install]
WantedBy=multi-user.target
EOF

# [sudo / root] Zastąp <TWOJ_ZWYKLY_USER> nazwą swojego użytkownika
sudo sed -i "s/<TWOJ_ZWYKLY_USER>/$USER/" /etc/systemd/system/ngrok-cc.service

# [sudo / root] Włącz autostart
sudo systemctl daemon-reload
sudo systemctl enable ngrok-cc
sudo systemctl start ngrok-cc

# [zwykły user] Sprawdź status
sudo systemctl status ngrok-cc

# [zwykły user] Sprawdź przydzielony URL przez lokalne API ngrok (port 4040)
curl -s http://localhost:4040/api/tunnels | python3 -m json.tool | grep public_url
```

Po tej konfiguracji tunel startuje automatycznie przy każdym uruchomieniu Ubuntu.

---

## 33. Krok 8 — Inicjalizacja danych demo

Uruchom skrypt seed (taki sam jak w Sekcji 13):

```bash
docker exec -it cc-postgres psql -U ccapp -d contact_center
```

```sql
-- Utwórz tenanta demo (tenant_id generowany automatycznie)
INSERT INTO tenant (name, status)
VALUES ('Demo Company', 'ACTIVE');

-- Utwórz konto admina (hasło: Test@12345)
INSERT INTO app_user (tenant_id, email, password_hash, role, status, first_name, last_name)
VALUES (
    (SELECT tenant_id FROM tenant WHERE LOWER(name) = 'demo company'),
    'admin@demo.com',
    '$2a$12$b7S/mPXPbip0cNDfN5oFB.UCLXFqGaAO97oXynzYjMFlBuA.zLjt6',
    'ADMIN', 'ACTIVE', 'Admin', 'Demo');

\q
```

Zaloguj się na `https://<TWOJ_NGROK_URL>`:

- Email: `admin@demo.com`
- Hasło: `Test@12345`

---

## 34. Skróty i codzienne użytkowanie

```bash
# [zwykły user] Alias dla wygody — dodaj do ~/.bashrc (podmień ścieżkę na swój katalog projektu)
echo 'alias cc-demo="docker compose --env-file <KATALOG_PROJEKTU>/.env.local-demo -f <KATALOG_PROJEKTU>/docker-compose.yml -f <KATALOG_PROJEKTU>/docker-compose.local-demo.yml"' >> ~/.bashrc
source ~/.bashrc

# Uruchom wszystkie kontenery
cc-demo up -d

# Zatrzymaj wszystkie kontenery (dane w volumes zostają)
cc-demo down

# Rebuild i restart kontenera backend po zmianie kodu
cc-demo build backend && cc-demo up -d --no-deps backend

# Sprawdź logi kontenera backend
cc-demo logs -f backend

# Stan wszystkich kontenerów
cc-demo ps

# [sudo / root] Status usługi ngrok
sudo systemctl status ngrok-cc

# [zwykły user] Sprawdź aktualny publiczny URL ngrok (port 4040 = lokalne API ngrok)
curl -s http://localhost:4040/api/tunnels | python3 -c \
  "import sys,json; t=json.load(sys.stdin)['tunnels']; print(t[0]['public_url'] if t else 'brak tunelu')"
```

---

## 35. Weryfikacja końcowa

```bash
# Pobierz aktualny URL ngrok automatycznie
DOMAIN=$(curl -s http://localhost:4040/api/tunnels \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['tunnels'][0]['public_url'])")
echo "Używam: $DOMAIN"

# Frontend
curl -sf -o /dev/null -w "%{http_code}\n" $DOMAIN/
# Oczekiwane: 200

# Backend health
curl -sf $DOMAIN/api/actuator/health | python3 -m json.tool
# Oczekiwane: {"status":"UP"}

# Logowanie (tenantId = UUID tenanta z bazy)
TENANT_ID=$(curl -s http://localhost:4040/api/tunnels > /dev/null; \
  docker exec cc-postgres psql -U ccapp -d contact_center -tAc \
  "SELECT tenant_id FROM tenant WHERE LOWER(name)='demo company' LIMIT 1")
curl -sf -X POST $DOMAIN/api/auth/login \
  -H "Content-Type: application/json" \
  -d "{\"tenantId\":\"$TENANT_ID\",\"email\":\"admin@demo.com\",\"password\":\"Test@12345\"}" \
  | python3 -m json.tool
# Oczekiwane: accessToken + role ADMIN

# Sprawdź certyfikat SSL (wystawiony przez ngrok)
curl -sv $DOMAIN 2>&1 | grep -E "issuer|expire|SSL"
```

---

## 36. Rozwiązywanie problemów (demo lokalne)

### Problem: tunel ngrok nie łączy się

```bash
# [sudo / root] Sprawdź logi usługi systemd
sudo journalctl -u ngrok-cc -f

# [zwykły user] Sprawdź stan tunelu przez lokalne API ngrok (port 4040)
curl -s http://localhost:4040/api/tunnels | python3 -m json.tool

# [zwykły user] Uruchom ręcznie w terminalu — zobaczysz błędy wprost
ngrok http 80
```

### Problem: `502 Bad Gateway` przez ngrok

```bash
# [zwykły user] Sprawdź stan kontenerów Docker i ich logi
docker compose --env-file .env.local-demo -f docker-compose.yml -f docker-compose.local-demo.yml ps
docker logs cc-nginx
docker logs cc-backend 2>&1 | tail -20
```

### Problem: WebSocket nie działa (chat/powiadomienia w UI)

ngrok obsługuje WebSocket natywnie — nie wymaga dodatkowej konfiguracji. Jeśli jednak nie działa:

```bash
# Sprawdź czy nagłówki Upgrade są przekazywane przez Nginx
docker exec cc-nginx nginx -T | grep -A 5 "location /ws"
```

### Problem: strona ostrzeżenia ngrok przy każdym odwiedzeniu

ngrok free wyświetla stronę pośrednią dla nowych odwiedzających. Aby ją ominąć, dodaj nagłówek do żądań HTTP:

```bash
# Testowanie przez curl:
curl -H "ngrok-skip-browser-warning: true" https://<TWOJ_URL>/api/actuator/health
```

Dla przeglądarki: zainstaluj rozszerzenie ModHeader i dodaj nagłówek `ngrok-skip-browser-warning: true`.

### Problem: za mało RAM (OOM)

```bash
# Sprawdź zużycie pamięci
docker stats --format "table {{.Name}}\t{{.MemUsage}}\t{{.MemPerc}}"

# Ogranicz ClickHouse (najbardziej żarłoczny)
# W docker-compose.local-demo.yml dodaj do serwisu clickhouse:
#   mem_limit: 1.5g
```

### Problem: `X-Forwarded-Proto` — backend odrzuca żądania jako HTTP

W `.env.local-demo` upewnij się że `APP_BASE_URL` zaczyna się od `https://`. W `nginx-local-demo.conf` nagłówek `X-Forwarded-Proto` jest ustawiony na `https` —
ngrok zawsze łączy się z Nginx przez HTTP (port 80), ale klient widzi HTTPS.

### Problem: URL ngrok zmienia się po restarcie

Użyj bezpłatnej statycznej domeny ngrok:

1. Wejdź na `https://dashboard.ngrok.com/domains`
2. Kliknij „Claim free domain" — dostaniesz stały URL np. `twoja-nazwa.ngrok-free.app`
3. `[sudo / root]` Zaktualizuj `/etc/systemd/system/ngrok-cc.service` — podmień linię `ExecStart`:
   ```
   ExecStart=/usr/bin/ngrok http --domain=twoja-nazwa.ngrok-free.app 80
   ```
4. `[zwykły user]` Zaktualizuj `APP_BASE_URL` w `.env.local-demo` w katalogu projektu:
   ```bash
   sed -i 's|APP_BASE_URL=.*|APP_BASE_URL=https://twoja-nazwa.ngrok-free.app|' .env.local-demo
   ```
5. `[sudo / root]` Przeładuj usługę ngrok, potem `[zwykły user]` zrestartuj kontener backend:
   ```bash
   sudo systemctl daemon-reload && sudo systemctl restart ngrok-cc
   docker compose --env-file .env.local-demo \
     -f docker-compose.yml \
     -f docker-compose.local-demo.yml \
     up -d --no-deps backend
   ```

---

## 37. Porównanie trybów wdrożenia

| Cecha           | VPS Hostinger (Część A)         | Demo lokalne (Część C)                      |
|-----------------|---------------------------------|---------------------------------------------|
| Koszt           | ~$8–16/mies.                    | Bezpłatne (ngrok free tier)                 |
| Własna domena   | Wymagana                        | **Nie wymagana**                            |
| Dostępność 24/7 | Tak                             | Tylko gdy komputer włączony                 |
| Stabilny URL    | Tak                             | Tak (ze statyczną domeną ngrok) / Nie (bez) |
| SSL/TLS         | Let's Encrypt                   | ngrok (automatyczny)                        |
| Dynamiczne IP   | Nie dotyczy                     | Obsługiwane przez tunel                     |
| WebSocket       | Nginx proxy                     | ngrok natywny                               |
| Przeznaczenie   | Produkcja / długoterminowe demo | Prezentacje, development, POC               |

---

*Dokument wygenerowany na podstawie `ARCHITECTURE.md`, `application-prod.yml` i `docker-compose.yml`.*  
*Ostatnia aktualizacja: 2026-04-22*
