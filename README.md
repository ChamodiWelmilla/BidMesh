# BidMesh

BidMesh is a high-performance, real-time bidding and auction platform architected as **Event-Driven Microservices**. It features Spring Boot microservices, an API Gateway for routing and security, an event streaming bus backed by **Apache Kafka**, distributed locking and cache-aside with **Redis/Redisson**, and a reactive React/Vite frontend.

---

## 🏛️ Microservices Architecture

| Module | Service Name | Port | Description |
| :--- | :--- | :---: | :--- |
| `bidmesh-parent` | Maven Parent | - | Root multi-module POM coordinating independent service builds and dependency versions. |
| `bidmesh-auth-service` | Auth & User Service | `8081` | Authentication, registration, JWT issuance, and profile updates. |
| `bidmesh-catalog-service` | Auction Catalog Service | `8082` | Creating auctions, PostgreSQL-backed catalog browsing with Redis caching for item name, description, and image URL, S3 image uploads, lifecycle controls. |
| `bidmesh-bidding-service` | Bidding Engine Service | `8083` internally | Two instances run in Docker behind the HAProxy load balancer on host port `8085`; HAProxy checks Actuator readiness and they share PostgreSQL, Redis/Redisson, and Kafka. |
| `gateway` | API Gateway | `9000` | Routes requests, handles CORS, and validates RS256 JWTs locally using the public key ring. |
| `bidmesh-ui` | Frontend Application | `3000` | React + Vite UI with STOMP/SockJS WebSockets and real-time toast alerts. |
| `lambda-compressor` | Image Compression FaaS | Cloud | AWS Lambda function automatically compressing S3 images to 800px width. |

### Service data ownership

Each backend owns its persistence model and database. Services do not import one another's JPA entities or access another service's database.

| Service | Owned data | Integration |
| :--- | :--- | :--- |
| Auth | Users, credentials, roles (`bidmesh_auth`) | Issues signed JWTs containing the user ID, display name, and role. |
| Catalog | Items and auctions (`bidmesh_catalog`) | Stores creator ID/name as values, not foreign keys to Auth. Publishes auction lifecycle events and consumes bid events. |
| Bidding | Bids and its auction read projection (`bidmesh_bidding`) | Stores bidder/auction IDs as values, consumes catalog lifecycle events, and publishes accepted bids. |

Kafka JSON messages are the cross-service contract; each service maintains its own event types. Catalog writes auction lifecycle events to its PostgreSQL outbox in the same transaction as auction creation, transitions, or deletion; a scheduled dispatcher publishes pending rows to Kafka and marks them published after acknowledgement. A crash after Kafka accepts an event but before the database marks it published can result in a duplicate, so consumers must be idempotent. Catalog caches only item name, description, and image URL in Redis; auction prices, bid counts, statuses, and bid records remain PostgreSQL-backed. Bidding uses Redis for distributed auction locks and caches lifecycle status as a fast rejection for completed or cancelled auctions. For other cached states, bid acceptance still checks the PostgreSQL projection, including its end time; Redis read failures also fall back to PostgreSQL. WebSocket notifications are sent before their Redis processed marker is written, so Kafka retries can resend after failures; notifications include `bidId` for client deduplication. Failed notification records are routed to `auction-bids.DLT` after three retries for inspection or replay. There is no shared domain-model Maven module.

Bid submissions require an `Idempotency-Key` header (1-128 characters). The key is scoped to the authenticated bidder and stored with the bid. Retrying the same auction and amount with the same key returns the original bid response; reusing the key for a different auction or amount returns `409 Conflict`. The UI reuses a key when retrying the same request after a server/network failure.

Auth signs JWTs with an RS256 private key. Auth, Catalog, Bidding, and Gateway verify them using public keys from `JWT_PUBLIC_KEYS_DIR`; the token `kid` header selects the matching `<kid>.pem` file. Keep the private key outside source control and Docker images. Mount the public key directory read-only into containers.

---

## 🚀 Prerequisites

Before you begin, ensure you have the following installed:
* **Java 17+** (the Maven Wrapper downloads the configured Maven version on first use)
* **Node.js** (v18+) and **npm**
* **Docker & Docker Compose** (for PostgreSQL, Redis, and Apache Kafka)
* **OpenSSL** (to generate the local RSA JWT key pair)

---

## ☁️ AWS S3 Setup (Image Hosting)

BidMesh uses Amazon Web Services (AWS) S3 to host auction item images securely in the cloud. You must configure your S3 bucket before running the catalog service.

1. Log into your **AWS Console** and create an **S3 Bucket**.
2. **Crucial:** When creating the bucket, uncheck "Block all public access" so images can be viewed on the frontend.
3. Once created, go to the bucket's **Permissions** tab, edit the **Bucket Policy**, and add a policy allowing `s3:GetObject` for `Principal: *`.
4. Create an IAM identity with the minimum S3 permissions required for your bucket and obtain its credentials.
5. Set these environment variables before starting the Catalog service:
   ```text
   AWS_S3_ENABLED=true
   AWS_S3_REGION=ap-south-1
   AWS_S3_BUCKET=your-bucket-name
   AWS_ACCESS_KEY_ID=your-access-key
   AWS_SECRET_ACCESS_KEY=your-secret-key
   ```

S3 is disabled by default, so the Catalog service can run locally without AWS credentials. Image upload requests return `503 Service Unavailable` until S3 is configured.

### ⚡ AWS Lambda Setup (Image Compression)

1. Go to AWS Lambda and create a new **Node.js** function.
2. Under the Code tab, click **Upload from -> .zip file** and upload `lambda-compressor.zip`.
3. Go to Configuration -> Permissions, click the Execution Role, and attach the `AmazonS3FullAccess` policy.
4. Click **+ Add trigger**, select S3, choose your image bucket, and set the **Prefix** exactly to `raw/`.

---

## 🛠️ Project Setup Instructions

### Option A: One-Click Startup (Windows)
Generate the key pair once with OpenSSL. Keep the private key restricted to the service operator:
```powershell
$keys = Join-Path $HOME ".bidmesh\jwt"
$keyId = "bidmesh-20261227-01"
New-Item -ItemType Directory -Force (Join-Path $keys "public") | Out-Null
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out (Join-Path $keys "private.pem")
openssl pkey -in (Join-Path $keys "private.pem") -pubout -out (Join-Path $keys "public\$keyId.pem")
icacls $keys /inheritance:r /grant:r "$($env:USERDOMAIN)\$($env:USERNAME):(OI)(CI)F" "SYSTEM:(OI)(CI)F"
```

Set the key paths in the same PowerShell session before starting services:
```powershell
$env:JWT_PRIVATE_KEY_PATH = Join-Path $keys "private.pem"
$env:JWT_PUBLIC_KEYS_DIR = Join-Path $keys "public"
$env:JWT_PUBLIC_KEYS_HOST_DIR = $env:JWT_PUBLIC_KEYS_DIR
$env:JWT_KEY_ID = $keyId
```

The private key is used only by Auth. Docker Compose mounts only the public key directory read-only into Bidding containers. Use a secret manager or protected key store for production private keys.

Run `start-all.bat` from the same PowerShell session:
```powershell
.\start-all.bat
```
This boots Docker infrastructure, two Bidding Service instances and their load balancer, then starts Auth, Catalog, Gateway, and the UI.

### Option B: Manual Startup

Set the required key-path variables in the PowerShell session before starting Docker Compose or any service, using the commands above.

#### 1. Start Infrastructure, Bidding Instances, and Load Balancer (Docker)
```powershell
docker compose up -d --build
```

#### 2. Start Auth Service (Port 8081)
```powershell
.\mvnw.cmd -pl bidmesh-auth-service spring-boot:run
```

#### 3. Start Catalog Service (Port 8082)
```powershell
.\mvnw.cmd -pl bidmesh-catalog-service spring-boot:run
```

The Bidding Service runs as two Docker instances behind HAProxy at `http://localhost:8085`. HAProxy checks each instance's `/actuator/health/readiness` endpoint every three seconds, removes an instance after two consecutive failures, and returns it after two successful checks. The Gateway routes bidding and WebSocket traffic through HAProxy by default.

For key rotation, add the new public key as `<new-kid>.pem` to the public key directory and restart all verifier services. Then configure Auth with the new private key path and `JWT_KEY_ID`, and restart Auth. Keep the old public key available until its tokens expire. If a key is compromised, configure Auth with an uncompromised private key and key ID, remove the compromised public key, and restart Auth and all verifiers; tokens carrying the compromised `kid` will be rejected.

#### 4. Start API Gateway (Port 9000)
```powershell
.\mvnw.cmd -pl gateway spring-boot:run
```

To run a single Bidding Service directly from Maven instead, start it on port `8083`, then set the Gateway target before starting Gateway:
```powershell
$env:BIDDING_SERVICE_URI = "http://localhost:8083"
.\mvnw.cmd -pl gateway spring-boot:run
```

#### 5. Start React UI (Port 3000)
```powershell
cd bidmesh-ui
npm install --legacy-peer-deps
npm run dev
```

---

## 🔑 Default Roles & Authentication

The platform uses JWT-based authentication. Initial accounts are seeded upon startup:

* **Admin (`ROLE_ADMIN`):** `admin@bidmesh.com` / `password` (can publish auctions, end/delete auctions, upload photos).
* **Bidder (`ROLE_USER`):** `user1@bidmesh.com` / `password` (can browse active auctions, place bids, view bid history).

---

## ⚡ Load Testing (Artillery)

BidMesh includes a robust concurrency testing suite designed to prove that the Bidding Engine (backed by Redis distributed locks) is immune to race conditions during high-traffic bidding wars. 

The provided Artillery test simulates **75 virtual users** simultaneously placing bids on a single auction item over a 15-second window.

### How to run the Load Test:
1. Install Artillery globally on your machine:
   ```bash
   npm install -g artillery
   ```
2. Log into the BidMesh frontend and grab your active JWT Token from the browser's Developer Tools (Application -> Local Storage -> `jwtToken`).
3. Configure `load-testing/load-test.yml` with your active auction ID and JWT token.
4. Run:
   ```bash
   cd load-testing
   artillery run load-test.yml
   ```
*Conflicting concurrent bids are safely rejected with `400 Bad Request` while valid bids succeed with `200 OK` with zero race conditions.*
