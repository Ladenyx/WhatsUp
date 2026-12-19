<div align="center">

# WhatsUp (ChatSystem)

**Client/Server Java desktop chat system with end-to-end encrypted group chat, AI writing assistance, and a graphical Admin App.**

[![JDK 25](https://img.shields.io/badge/JDK-25%20(Temurin)-ed8b00?style=flat-square&logo=openjdk&logoColor=white)](https://adoptium.net/)
[![JavaFX 25](https://img.shields.io/badge/JavaFX-25-437291?style=flat-square&logo=openjdk&logoColor=white)](https://openjfx.io/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-Backend-6db33f?style=flat-square&logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PostgreSQL 18](https://img.shields.io/badge/PostgreSQL-18-336791?style=flat-square&logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Maven 3.9.11](https://img.shields.io/badge/Maven-3.9.11-C71A36?style=flat-square&logo=apachemaven&logoColor=white)](https://maven.apache.org/)

[Roadmap](ROADMAP.md) · [Final Report (PDF)](report/report_v2.0.pdf) · [Release Guide](release/README.md) · [Database Guide](script/README.md)

</div>

---

## Overview

**WhatsUp** (`ChatSystem`) is a multi-module Java project for **CSC13102: Java Application Programming** (FIT-HCMUS, class `24KTPM2`). It consists of two JavaFX 25 desktop applications communicating with a central Spring Boot server backed by PostgreSQL 18:

- **User Client (`src/user`)**: account registration and login with email OTP/password reset, friend management and blocking, real-time and offline 1-1/group messaging, chat history search and deletion, AES-256-GCM end-to-end encrypted group chat with key backup/recovery, spam reporting, an AI compose assistant (draft refinement and reply suggestions), read receipts, typing indicators, and message reactions.
- **Admin App (`src/admin`)**: desktop GUI for user management (create, edit, lock/unlock, password reset, soft delete/restore, login history, friend list), group inspection, spam report moderation, chronological login logs, and registration/activity/friendship analytics charts.
- **Chat Server (`src/server`)**: Spring Boot REST API (`8080`), plain TCP Socket server (`9090`) for real-time messaging and presence, Gmail SMTP email delivery, Meta Model API integration, and PostgreSQL 18 persistence.

---

## Requirements

- **Eclipse Temurin JDK 25** (`JAVA_HOME` configured and on `PATH`)
- **PostgreSQL 18** (native install or Docker with Docker Compose)
- **Maven**: no separate install required — use the bundled Maven Wrapper (`./mvnw` on Linux/macOS, `.\mvnw.cmd` on Windows)

---

## Setup and Run

### 1. Start PostgreSQL 18

**Using Docker Compose (recommended):**

```sh
cp .env.example .env
# Edit .env and set POSTGRES_PASSWORD
docker compose up -d --wait db
```

Docker Compose initializes the schema automatically from [`script/schema.sql`](script/schema.sql) on port `55432` (database and user: `chatsystem`).

**Using native PostgreSQL 18:**

Create an empty database named `chatsystem`, then run:

```sh
psql -h 127.0.0.1 -p 5432 -U chatsystem -d chatsystem -f script/schema.sql
```

**Optional demo seed data** (`sysadmin` / `Admin@123`, `user01`–`user03` / `User@123`):

```sh
psql -h 127.0.0.1 -p 55432 -U chatsystem -d chatsystem -f script/seed/demo-seed.sql
```

### 2. Configure External Properties

Copy the example templates into `release/config/` (git-ignored) and fill in your local values:

```sh
mkdir -p release/config
cp release/server.example.properties release/config/server.properties
cp release/client.example.properties release/config/client.properties
```

- `release/config/server.properties`: set `spring.datasource.url`, `spring.datasource.username`, and `spring.datasource.password`. Optionally configure Gmail SMTP (`chatsystem.smtp.*`) for email OTP/password reset and an API key (`chatsystem.llm.*`) for the AI assistant.
- `release/config/client.properties`: point `chatsystem.server.base-url` (`http://127.0.0.1:8080`) and `chatsystem.server.socket-host` / `socket-port` (`127.0.0.1:9090`) to your server.

> Never commit real database passwords, SMTP credentials, or API keys.

### 3. Run the Applications

#### Option A: Run from Packaged JARs

To rebuild the cross-platform fat JARs (Windows, Linux, macOS Apple Silicon):

```sh
./mvnw -Prelease clean package -DskipTests
```

Run from `release/` (or wherever the JARs and `config/` folder are placed), in separate terminals:

```sh
# 1. Server
java -jar server.jar

# 2. Admin App
java --enable-native-access=ALL-UNNAMED -jar admin.jar

# 3. User Client
java --enable-native-access=ALL-UNNAMED -jar user.jar
```

Pass `-Dchatsystem.mock=true` before `-jar` to preview either desktop app offline without a running server.

#### Option B: Build and Run from Source

```sh
# Install shared modules into local Maven repo (required once and after changing common/desktop-ui)
./mvnw install

# Start the server first (via server.jar or Maven), then launch clients in separate terminals:
./mvnw -pl src/admin javafx:run
./mvnw -pl src/user javafx:run
```

On Windows PowerShell, replace `./mvnw` with `.\mvnw.cmd`.

#### Verification Tests

```sh
./mvnw clean verify          # Headless unit tests across all modules
./mvnw -Pui-tests verify     # Full verification including JavaFX UI tests (requires display / Xvfb)
```

---

## Project Layout

- `src/common`: shared DTOs, error codes, and socket protocol contracts
- `src/server`: Spring Boot REST API, TCP Socket server, and PostgreSQL repositories
- `src/desktop-ui`: shared JavaFX 25 theme, navigation, async states, and HTTP/TCP client helpers
- `src/user`: User Client desktop application
- `src/admin`: Admin App desktop application
- `script/`: PostgreSQL 18 schema (`schema.sql`), migrations, seed data, and SQL test suite
- `release/`: packaged JARs (`server.jar`, `admin.jar`, `user.jar`) and config templates
- `report/`, `docs/`: course reports and technical documentation

---

## Team

Course **CSC13102 (24KTPM2)** — supervised by **MSc. Ho Tuan Thanh** and **MSc. Truong Phuoc Loc**.

| Student ID | Full Name | GitHub |
| :---: | --- | --- |
| `24127148` | Nguyen Phuong Gia Bao | [@baonguyen1776](https://github.com/baonguyen1776) |
| `24127514` | Nguyen The Quan | [@Ladenyx](https://github.com/Ladenyx) |
| `24127597` | Thai Nguyen Tuan Kiet | [@tkiet24](https://github.com/tkiet24) |
