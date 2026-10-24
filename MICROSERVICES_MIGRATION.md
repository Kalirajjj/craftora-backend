# Craftora 3D – Microservices Migration Blueprint

## 1. Current Architecture & Migration Status
- **Frontend**: Angular 19+ Single Page Application (`http://localhost:4200`)
- **API Gateway**: Spring Boot Reactive Reverse Proxy Gateway (`http://localhost:8080`)
- **Microservices**: 6 Independent Spring Boot Services on Ports 8081–8086
- **Database**: PostgreSQL 18 (Isolated databases per service on port `2001`, or via Docker Compose on port `5432`)
- **Rollback Baseline**: The legacy monolith and `craftora_db` remain completely unmodified and fully functional.

---

## 2. Microservices Architecture Topology

```
                                      +---------------------------------------------+
                                      |            Angular 19+ Frontend             |
                                      |           (http://localhost:4200)           |
                                      +----------------------+----------------------+
                                                             |
                                                             | Single Entry Point (Port 8080)
                                                             v
                                      +---------------------------------------------+
                                      |             Spring API Gateway              |
                                      |           (http://localhost:8080)           |
                                      +----------------------+----------------------+
                                                             |
         +--------------------+--------------------+---------+---------+--------------------+--------------------+
         |                    |                    |                   |                    |                    |
         v                    v                    v                   v                    v                    v
+------------------+ +------------------+ +-----------------+ +-----------------+ +------------------+ +-------------------+
|   User Service   | | Product Service  | |  Cart Service   | |  Order Service  | | Payment Service  | | Inventory Service |
|    (Port 8081)   | |   (Port 8082)    | |   (Port 8083)   | |   (Port 8084)   | |   (Port 8085)    | |    (Port 8086)    |
+--------+---------+ +--------+---------+ +--------+--------+ +--------+--------+ +--------+---------+ +---------+---------+
         |                    |                    |                   |                    |                     |
         v                    v                    v                   v                    v                     v
+------------------+ +------------------+ +-----------------+ +-----------------+ +------------------+ +-------------------+
|  craftora_users  | |craftora_products | |  craftora_cart  | | craftora_orders | |craftora_payments | |craftora_inventory |
|    (Postgres)    | |    (Postgres)    | |   (Postgres)    | |   (Postgres)    | |    (Postgres)    | |    (Postgres)     |
+------------------+ +------------------+ +-----------------+ +-----------------+ +------------------+ +-------------------+
```

---

## 3. Service Responsibilities & Specifications

| Service Name | Port | Database | Primary Endpoints | Key Artifacts |
| :--- | :--- | :--- | :--- | :--- |
| **API Gateway** | `8080` | None | `/api/users/**`<br>`/api/products/**`<br>`/api/cart/**`<br>`/api/orders/**`<br>`/api/payments/**`<br>`/api/inventory/**`<br>`/api/health` | [microservices/api-gateway](file:///c:/Real%20Projects/craftora-backend/microservices/api-gateway)<br>`api-gateway-0.0.1-SNAPSHOT.jar` |
| **User Service** | `8081` | `craftora_users` | `/api/customer/auth/**`<br>`/api/customer/account/**`<br>`/api/admin/users/**`<br>`/api/admin/auth/**` | [microservices/user-service](file:///c:/Real%20Projects/craftora-backend/microservices/user-service)<br>`user-service-0.0.1-SNAPSHOT.jar` |
| **Product Service** | `8082` | `craftora_products` | `/api/products/**`<br>`/api/categories/**`<br>`/api/reviews/**` | [microservices/product-service](file:///c:/Real%20Projects/craftora-backend/microservices/product-service)<br>`product-service-0.0.1-SNAPSHOT.jar` |
| **Cart Service** | `8083` | `craftora_cart` | `/api/cart/**`<br>`/api/customer/cart/**` | [microservices/cart-service](file:///c:/Real%20Projects/craftora-backend/microservices/cart-service)<br>`cart-service-0.0.1-SNAPSHOT.jar` |
| **Order Service** | `8084` | `craftora_orders` | `/api/orders/**`<br>`/api/custom-requests/**`<br>`/api/contact-messages/**` | [microservices/order-service](file:///c:/Real%20Projects/craftora-backend/microservices/order-service)<br>`order-service-0.0.1-SNAPSHOT.jar` |
| **Payment Service**| `8085` | `craftora_payments` | `/api/payments/process`<br>`/api/payments/{id}`<br>`/api/payments/{id}/refund` | [microservices/payment-service](file:///c:/Real%20Projects/craftora-backend/microservices/payment-service)<br>`payment-service-0.0.1-SNAPSHOT.jar` |
| **Inventory Service**| `8086`| `craftora_inventory`| `/api/inventory/product/{productId}`<br>`/api/inventory/stock`<br>`/api/inventory/reserve` | [microservices/inventory-service](file:///c:/Real%20Projects/craftora-backend/microservices/inventory-service)<br>`inventory-service-0.0.1-SNAPSHOT.jar` |

---

## 4. Database Ownership & Separation

| Database Name | Tables Owned | Status |
| :--- | :--- | :--- |
| `craftora_users` | `customer_accounts`, `customer_sessions`, `customer_addresses`, `customer_action_tokens`, `users` | Verified & Populated |
| `craftora_products`| `products`, `product_images`, `product_available_colors`, `product_reviews`, `product_review_images`, `categories` | Verified & Populated |
| `craftora_cart` | `customer_cart_items` | Verified & Populated |
| `craftora_orders` | `orders`, `order_items`, `custom_quote_requests`, `contact_messages` | Verified & Populated (Sequences synced) |
| `craftora_payments`| `payment_transactions` | Verified & Initialized |
| `craftora_inventory`| `inventory_items`, `stock_reservations` | Verified & Seeded |

---

## 5. Migration Execution Checklist

- [x] **Phase 1: Complete Project Analysis & Architecture Proposal** (Approved)
- [x] **Phase 2: Prepare Workspace Directory Structure** (Approved)
- [x] **Phase 3: Extract Product Service (Port 8082)** (Completed)
- [x] **Phase 4: Build and Test Product Service Independently** (Completed - 100% Tests Passed, JAR Built)
- [x] **Phase 5: Extract User Service (Port 8081)** (Completed)
- [x] **Phase 6: Build and Test User Service Independently** (Completed - 100% Tests Passed, JAR Built)
- [x] **Phase 7: Extract Order Service (Port 8084)** (Completed)
- [x] **Phase 8: Build and Test Order Service Independently** (Completed - 100% Tests Passed, JAR Built)
- [x] **Phase 9: Implement Spring Cloud API Gateway (Port 8080)** (Completed - 100% Tests Passed, JAR Built)
- [x] **Phase 10: Integrate Angular Frontend via Gateway** (Completed - Zero frontend changes needed; transparent reverse proxy on port 8080)
- [x] **Phase 11: Implement Cart, Payment, and Inventory Services** (Completed - 100% Tests Passed, JARs Built)
- [x] **Phase 12: Complete Database Ownership Separation & Data Migration** (Completed - 6 isolated DBs created and populated)
- [x] **Phase 13: Configure Docker Compose Multi-Container Orchestration** (Completed - `infrastructure/docker/docker-compose.yml`, Dockerfiles, and Windows PowerShell runner scripts created)
- [x] **Phase 14: Complete Integration & Regression Testing** (Completed - All test suites passing across all 7 projects)
- [x] **Phase 15: Prepare Final Deployment Documentation** (Completed)

---

## 6. Operation Runbook

### Option A: Running Natively on Windows (Local Development)
Ensure PostgreSQL is running locally on port 2001 (or default).
1. **Start all services**:
   ```powershell
   cd "c:\Real Projects\craftora-backend"
   .\start-microservices.ps1
   ```
2. **Stop all services**:
   ```powershell
   cd "c:\Real Projects\craftora-backend"
   .\stop-microservices.ps1
   ```

### Option B: Running with Docker Compose (Containerized Production/Staging)
1. **Launch entire stack**:
   ```bash
   cd infrastructure/docker
   docker compose up --build -d
   ```
2. **View Logs**:
   ```bash
   docker compose logs -f api-gateway
   ```
3. **Shutdown**:
   ```bash
   docker compose down
   ```

### Rollback Strategy
If you ever need to return to the legacy monolithic system:
1. Ensure the microservices are stopped using `.\stop-microservices.ps1`.
2. Start the original monolith:
   ```powershell
   cd "c:\Real Projects\craftora-backend"
   .\mvnw.cmd spring-boot:run
   ```
The original database `craftora_db` was never modified and remains 100% intact.
