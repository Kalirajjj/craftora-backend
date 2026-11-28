# Deploying the Craftora 3D backend on Railway

One Railway project, 8 services: **Postgres** + 7 Spring Boot services built from this repo
(`Kalirajjj/craftora-backend`, branch `main`). Only `api-gateway` gets a public domain; the other six
talk over Railway's private network (`<service>.railway.internal:8080`) and still require
`INTERNAL_SERVICE_SECRET`, exactly like the Render setup.

```
 www.craftora3d.in ──► api.craftora3d.in (api-gateway, public)
                          │  private network
   user · product · cart · order · payment · inventory  ──► Postgres (6 databases)
```

Files added for Railway:
- `microservices/<service>/railway.json` – Dockerfile build, watch paths (a push only redeploys the
  service that changed), restart policy, health check on the gateway.
- `railway/setup-railway.ps1` – creates the 6 databases/users, optionally copies your local data,
  and writes every service's variables to `railway/.secrets/railway-variables.txt` (git-ignored).

---

## 0. Before you start
- Push the latest code to GitHub `main` (including these new files).
- Railway account at https://railway.com (sign in with GitHub), plus the Railway GitHub App installed
  with access to `craftora-backend` (Connect Repo → Configure GitHub App). The trial caps a project at
  ~5 services, so running 7 Java services needs the **Hobby plan** (Visa/Mastercard; RuPay is refused) (card required, $5/month includes $5 usage; expect roughly $20–30/month total for
  7 JVMs + Postgres — check the usage page after the first few days).

## 1. Create the project and the database
1. **New Project → Empty project**. Rename it `craftora`.
2. **+ Create → Database → PostgreSQL**. Keep the service name **`Postgres`** (the variables
   reference `${{Postgres.PGHOST}}`).
3. Open Postgres → **Variables** → copy **`DATABASE_PUBLIC_URL`**.

## 2. Run the setup script (on your PC)
```powershell
cd "C:\Real Projects\craftora-backend"
# with your local data (products, admins, customers, orders) copied across - recommended:
.\railway\setup-railway.ps1 -PublicUrl "<DATABASE_PUBLIC_URL>" -MigrateLocalData
# or an empty start:
.\railway\setup-railway.ps1 -PublicUrl "<DATABASE_PUBLIC_URL>"
```
(If blocked: `powershell -ExecutionPolicy Bypass -File .\railway\setup-railway.ps1 -PublicUrl "..."`)

Run `-MigrateLocalData` **before step 4**; once services have started, Hibernate has created empty
tables and the copy clashes. Re-running the script is safe — it reuses the same passwords.

## 3. Shared secret
Project **Settings → Shared Variables** → add `INTERNAL_SERVICE_SECRET` with the value from the top of
`railway/.secrets/railway-variables.txt`.

## 4. Create the 7 services (repeat for each)
Names must be exactly: `api-gateway`, `user-service`, `product-service`, `cart-service`,
`order-service`, `payment-service`, `inventory-service`.

1. **+ Create → Empty Service**, rename it (e.g. `user-service`).
2. **Settings → Source → Connect Repo** → `Kalirajjj/craftora-backend`, branch `main`.
3. **Settings → Root Directory** → `/microservices/user-service`
4. **Settings → Build**: Builder **Dockerfile**, Dockerfile Path `/microservices/user-service/Dockerfile`,
   Watch Paths `/microservices/user-service/**`. For `api-gateway` also set **Deploy → Healthcheck Path**
   `/actuator/health`. (Railway stopped accepting `railway.json` config files for new services in
   Aug 2026, so these are set in the dashboard; the `railway.json` files just document the same values.)
5. **Variables → Raw Editor** → paste that service's block from `railway-variables.txt`, fill any
   `<FILL_IN>` (Brevo SMTP login/key, Razorpay **live** keys, webhook secret, Cloudinary).
6. Volumes (right-click the service → **Attach volume**):
   - `product-service` → mount path `/app/uploads`
   - `order-service` → mount path `/app/quote-attachments`
7. Click **Deploy** (the canvas shows staged changes until you deploy).

Deploy order that avoids start-up noise: Postgres → inventory, payment, product → order, cart, user → api-gateway.

## 5. Public domain for the gateway
`api-gateway` → **Settings → Networking**:
1. **Generate Domain** (port 8080) → test `https://<generated>.up.railway.app/actuator/health` → `{"status":"UP"}`.
2. **Custom Domain** → `api.craftora3d.in` → add the CNAME (and TXT, if shown) records Railway lists at
   your domain's DNS provider. HTTPS certificate is issued automatically.

## 6. Point everything at the new API
- Storefront `runtime-config.json` (live site): `apiGatewayUrl: "https://api.craftora3d.in"`,
  `environment: "production"`, live Razorpay key id. Redeploy the storefront.
- Razorpay Dashboard → Webhooks → `https://api.craftora3d.in/api/payments/webhook`
  (events: payment.captured, payment.failed, order.paid; secret = `PAYMENT_WEBHOOK_SECRET`).
- Rotate the admin passwords after go-live.

## 7. Smoke test
Home page loads products → register + verification email arrives → add to cart → COD order →
online payment (small amount) → admin login → order visible → upload a product image → custom
quote upload → redeploy `order-service` and check the quote file is still there (volume works).

## Troubleshooting
| Symptom | Fix |
|---|---|
| Service crashes: `INTERNAL_SERVICE_SECRET` missing/too short | Shared variable not set, or the service block wasn't pasted. |
| Gateway 502 to a service / `UnknownHost …railway.internal` | Service name differs from the URL (must match exactly), or that service isn't running. |
| `Connection refused` on `.railway.internal` | Old (pre-Oct-2025, IPv6-only) environment: add `JAVA_TOOL_OPTIONS=-Djava.net.preferIPv6Addresses=true` and `SERVER_ADDRESS=::` to every service. |
| `password authentication failed for user craftora_…` | Re-run the script (it resets the passwords to the ones in `secrets.json`) and re-paste the variables. |
| `must be owner of table` | Tables were created by `postgres`. Restore with the script (it restores as the service user) or run `ALTER TABLE … OWNER TO craftora_…_user`. |
| Out of memory / restarts | Each Dockerfile caps the heap at 256 MB; give the service more memory in Settings or raise `-Xmx`. |
