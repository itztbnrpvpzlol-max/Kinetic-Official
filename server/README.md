# Kinetic account API

This service provides registration, sign-in, persistent sessions, session validation and logout. It is designed to run behind an HTTPS reverse proxy on the Debian VPS.

## Requirements

- Debian 12 or newer
- Node.js 20+
- PostgreSQL 15+
- Nginx or Caddy with a valid TLS certificate
- A DNS name such as api.your-domain.example

## 1. Create the database

Install PostgreSQL, then create a dedicated database and role. Use a strong unique password:

    sudo -u postgres psql
    CREATE USER kinetic_user WITH PASSWORD 'REPLACE_WITH_A_LONG_RANDOM_PASSWORD';
    CREATE DATABASE kinetic OWNER kinetic_user;
    \q

Run the schema from the repository:

    psql "postgresql://kinetic_user:YOUR_PASSWORD@127.0.0.1:5432/kinetic" -f server/sql/001_accounts.sql

## 2. Install the API

Copy the server directory to the VPS, then:

    cd server
    npm install --omit=dev
    cp .env.example .env

Edit .env. Set DATABASE_URL and generate a session pepper:

    openssl rand -hex 32

Put the generated value in SESSION_PEPPER. Never commit the real .env file or expose the database port publicly.

Start a test instance:

    npm start
    curl http://127.0.0.1:8080/health

## 3. Run it with systemd

Create /etc/systemd/system/kinetic-api.service (adjust the directory and service user):

    [Unit]
    Description=Kinetic account API
    After=network.target postgresql.service
    Wants=postgresql.service

    [Service]
    Type=simple
    User=kinetic
    WorkingDirectory=/opt/kinetic/server
    EnvironmentFile=/opt/kinetic/server/.env
    ExecStart=/usr/bin/node /opt/kinetic/server/src/index.js
    Restart=always
    RestartSec=3
    NoNewPrivileges=true
    PrivateTmp=true
    ProtectSystem=strict
    ProtectHome=true

    [Install]
    WantedBy=multi-user.target

Then:

    sudo systemctl daemon-reload
    sudo systemctl enable --now kinetic-api
    sudo systemctl status kinetic-api

The API binds to localhost only. Put Nginx/Caddy in front of it and proxy HTTPS traffic for your API hostname to http://127.0.0.1:8080. Do not expose port 8080 or PostgreSQL to the public internet. Configure firewall rules for SSH and HTTPS only.

## 4. Connect the Android app

In app/src/main/java/com/kinetic/app/data/AuthClient.kt, change:

    const val BASE_URL = "https://YOUR_DOMAIN"

to the real HTTPS origin, for example:

    const val BASE_URL = "https://api.your-domain.example"

Do not include a trailing slash. Rebuild the APK after changing it.

## Google sign-in configuration

Create an OAuth 2.0 **Web application** client ID in Google Cloud Console. Set it as `GOOGLE_CLIENT_ID` in the API environment and as the Android Gradle property `KINETIC_GOOGLE_WEB_CLIENT_ID`. Also create an Android OAuth client for package `com.kinetic.app` using the SHA-1 signing fingerprints of the keys used to sign installed APKs. Configure the OAuth consent screen and add tester accounts while the app is in testing. Never put a client secret in the Android app.

Apply the account-linking migration and install the server dependency before restarting the API:

    psql "$DATABASE_URL" -f server/sql/004_google_auth.sql
    npm install --omit=dev
    sudo systemctl restart kinetic-api

The API verifies Google ID tokens server-side against the configured Web client ID and only accepts verified email addresses. A matching verified email links to the existing Kinetic account, preserving its projects and profile.

## API routes

- POST /v1/auth/register — JSON: email, username, password
- POST /v1/auth/login — JSON: email, password
- POST /v1/auth/google — JSON: idToken (Google ID token; verified by the API)
- GET /v1/auth/me — requires Authorization: Bearer accessToken
- POST /v1/auth/logout — requires the same bearer token
- GET /health — health check

Passwords are hashed with bcrypt. The API returns a random opaque session token; only its HMAC-SHA256 hash is stored in PostgreSQL. Sessions expire after 30 days and can be revoked on logout. The Android app encrypts the token at rest using an Android Keystore AES-GCM key.

## Before public launch

This is the initial account foundation, not a complete production identity platform. Before public release, add email verification and password reset with a transactional email provider, account deletion/export, monitoring and automated database backups. Add stricter per-IP and per-account abuse controls at the reverse proxy as usage grows.

## 5. Install and configure Caddy

Point the DNS A record for your API hostname at the VPS public IPv4 address (and AAAA if IPv6 is configured). Install Caddy using its official Debian repository instructions. Then:

    sudo cp server/deploy/Caddyfile /etc/caddy/Caddyfile
    sudo nano /etc/caddy/Caddyfile

Replace api.your-domain.example with your real hostname. Caddy obtains and renews the HTTPS certificate automatically once DNS and ports 80/443 are reachable.

    sudo systemctl enable --now caddy
    sudo systemctl reload caddy

Allow inbound SSH and web traffic only. With UFW, for example:

    sudo ufw allow OpenSSH
    sudo ufw allow 80/tcp
    sudo ufw allow 443/tcp
    sudo ufw enable

Do not open ports 5432 or 8080 publicly.

## 6. Create the service account and install the systemd unit

Create a dedicated unprivileged Linux user and copy the application files to the documented path:

    sudo useradd --system --home /opt/kinetic --create-home --shell /usr/sbin/nologin kinetic
    sudo mkdir -p /opt/kinetic
    sudo chown -R kinetic:kinetic /opt/kinetic

Copy this repository's server directory to /opt/kinetic/server, install production dependencies there, and create /opt/kinetic/server/.env owned by kinetic with mode 600. Copy the supplied unit file:

    sudo cp server/deploy/kinetic-api.service /etc/systemd/system/kinetic-api.service
    sudo systemctl daemon-reload
    sudo systemctl enable --now kinetic-api
    sudo journalctl -u kinetic-api -f

Test both the local service and public HTTPS endpoint:

    curl http://127.0.0.1:8080/health
    curl https://api.your-domain.example/health

## Account behavior

The app requires a successful account creation or sign-in before first use. It keeps the session token encrypted with Android Keystore. If the API is temporarily unreachable after a user has already signed in, the app keeps the cached session so local editing remains available; the server still validates every future authenticated API request. A server-rejected/expired session returns the user to sign-in.

## Social features

Views, saves, reposts, search, notifications and post deletion need one migration:

    psql "$DATABASE_URL" -f server/sql/005_social.sql
