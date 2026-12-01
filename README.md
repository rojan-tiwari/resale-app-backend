# resale-app-backend

The API of ResaleMarket, a second-hand marketplace for Nepal: Spring Boot 4.1 (Java 21), a modular monolith with one package per feature, PostgreSQL 17 with Flyway migrations.
The web app is in the sibling repository `resale-app-frontend`. The whole system (architecture, database, API contract, deployment) is described in the project's `docs/` folder.

## Run it

Requirements: Java 21 and Docker (PostgreSQL for development, and for the integration tests, which start their own PostgreSQL with Testcontainers).

```bash
./mvnw spring-boot:run                 # API on http://localhost:8080, development profile; needs a PostgreSQL (DB_URL, DB_USERNAME, DB_PASSWORD)
./mvnw verify                          # unit and integration tests (about ten minutes; the integration tests need Docker)
./mvnw -q test -Dtest=ClassName        # one test class
```

Swagger UI is at `/swagger-ui/index.html` in development and switched off in production.

## Settings

Everything comes from environment variables; nothing is read from a file in the repository, and there is no default password or key.

| Variable | Needed | Meaning |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | production: `prod` | `prod` turns the API documentation off, requires the settings below and fixes the mail transport to SMTP |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | yes | the PostgreSQL connection (`jdbc:postgresql://host:5432/name`) |
| `JWT_SECRET` | yes | key that signs access tokens, at least 32 bytes (`openssl rand -hex 48`); changing it signs everybody out |
| `FRONTEND_URL` | yes (prod) | the address people use, without a trailing slash; goes into the password-reset e-mail |
| `CORS_ALLOWED_ORIGINS` | no | comma-separated origins; behind the web server of the project the site's own address |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_FROM` | yes (prod) | SMTP (STARTTLS) for the password-reset e-mail |
| `STORAGE_ROOT` | no | folder for uploaded photos (default `./data/uploads`; `/data/uploads` in the image, a volume) |
| `LISTING_REQUIRE_REVIEW` | no | `true`: new ads wait for an administrator's approval (default `false`) |
| `LEGAL_OPERATOR_NAME`, `LEGAL_CONTACT_EMAIL`, `LEGAL_TERMS_VERSION` | `LEGAL_CONTACT_EMAIL`: yes (prod) | shown on the Terms and Privacy pages (`GET /system/legal`); the version is recorded with every new account |
| `TWO_STEP_ENCRYPTION_KEY` | yes (prod) | base64 of 32 random bytes (`openssl rand -base64 32`): encrypts the authenticator secrets. Empty elsewhere = derived from `JWT_SECRET` |
| `REQUIRE_ADMIN_TWO_STEP` | no | administrators need two-step sign-in before the administration area opens (default `false`, `true` in the prod profile) |
| `PASSWORD_BREACH_CHECK` | no | `true`: also refuse new passwords found in published breaches (Have I Been Pwned range API, k-anonymity; needs outgoing HTTPS, fails open). Default `false` |
| `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `ADMIN_DISPLAY_NAME` | no | the first administrator, created at start-up when both are set and no such account exists; never changes an existing account |
| `HOUSEKEEPING_ENABLED` | no | the nightly clean-up of expired tokens and read notifications (default `true`) |
| `SERVER_PORT` | no | default 8080 |

## Container image

```bash
docker build -t resalemarket-api .
```

A two-stage build: the JDK builds the jar, a JRE-only image runs it as an unprivileged user (uid 10001) with uploads in the volume `/data/uploads` and a health check on `/actuator/health/readiness`.
The JVM is process 1 and shuts down gracefully on `SIGTERM`. The image is run together with the database, the web server and a TLS proxy by the project's `docker-compose.prod.yml` (see `docs/DEPLOYMENT.md`).

## Continuous integration

`.github/workflows/ci.yml` runs on every push and pull request, and weekly:

- `./mvnw verify` with Testcontainers PostgreSQL;
- a check that `pom.xml` uses the newest Spring Boot patch release of its minor version (a warning when it does not: patch releases carry the security fixes);
- a vulnerability scan (Trivy) of the declared dependencies and of the built image; HIGH and CRITICAL findings that have a fix fail the build.

`.github/dependabot.yml` opens weekly pull requests for Maven, the base image and the workflow actions.
