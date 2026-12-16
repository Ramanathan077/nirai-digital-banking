# Hosting Guide (Frontend & Backend)

## 1. Environment Configuration
1. Copy `.env.example` to `.env` and fill in database credentials (`DB_HOST`, `DB_PORT`, `DB_USERNAME`, `DB_PASSWORD`) and `BANKING_AUTH_JWT_SECRET` (32+ characters).
2. To enable live Razorpay test/production checkout:
   - Set `RAZORPAY_ENABLED=true`
   - Set `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, and `RAZORPAY_WEBHOOK_SECRET`
   - Restart `payment-service`: `docker compose up -d --build payment-service`

## 2. Full-Stack Docker Hosting (Single VPS / Local Machine)
Run on any Linux/Windows host with Docker + MySQL:
```bash
mvn clean package -DskipTests
cd frontend && npm ci && npm run build && cd ..
docker compose up -d --build
```
- **Single-VPS HTTPS Deployment (`docker-compose.cloud.yml` + `Caddyfile`)**:
  ```bash
  docker compose -f docker-compose.yml -f docker-compose.cloud.yml up -d --build
  ```
  Runs containerized MySQL 8.4 + automatic HTTPS via Caddy alongside `api-gateway` (`8080`), `account-service` (`8081`), `transaction-service` (`8082`), `payment-service` (`8083`), `fraud-detection-service` (`8084`), `notification-service` (`8085`), `ledger-service` (`8086`), and `frontend` (`3000`).
- Frontend UI: `http://localhost:3000` (Nginx proxies `/api/` and `/actuator/` to `api-gateway:8080`)
- API Gateway: `http://localhost:8080`

## 3. Separate Frontend & Backend Hosting
### Backend (VPS / Render / Railway / EC2 with Docker)
- Deploy `docker-compose.yml` (omitting `frontend` if hosting UI on CDN, or keeping both) and expose port `8080` (`api-gateway`) behind HTTPS.
- Set `CORS_ALLOWED_ORIGINS=https://your-frontend-domain.com` in `.env` (defaults to `*` for quick setup).
- Point `ACCOUNT_DB_URL`, `TRANSACTION_DB_URL`, `PAYMENT_DB_URL`, and `LEDGER_DB_URL` to your managed MySQL 8 instance (or set `DB_HOST`, `DB_PORT`, `DB_USERNAME`, `DB_PASSWORD`).

### Frontend (Vercel / Netlify / Cloudflare Pages / Standalone Nginx)
1. Set environment variables in `frontend/.env.production` or your host dashboard:
   ```env
   VITE_DATA_SOURCE=api
   VITE_API_BASE_URL=https://your-backend-api-domain.com/api/v1
   ```
2. Build command: `npm run build` | Output directory: `frontend/dist`
3. SPA routing is pre-configured for Vercel (`frontend/vercel.json`), Netlify/Cloudflare Pages (`frontend/public/_redirects`), and standalone Nginx (`frontend/nginx.standalone.conf`).

## 4. Low-Memory Notes
- Uses single-container native KRaft Kafka (`apache/kafka-native:3.8.1`, no Zookeeper), Java 21 virtual threads + `UseSerialGC` + capped Metaspace/CodeCache, HikariCP pool max 4, and capped Redis (`48MB`).
- On 4 GB Windows hosts running Docker Desktop, you can cap WSL2 RAM in `%USERPROFILE%\.wslconfig`:
  ```ini
  [wsl2]
  memory=1800MB
  processors=2
  ```
