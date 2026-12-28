# MediBridgeIndia

MediBridgeIndia is a Java 25 + Spring Boot application backed by MySQL and Flyway. Patients can register directly using an email one-time code or sign in with Google OpenID Connect; existing patients can also sign in with an email code. Staff sign-in requires a provisioned account, Google sign-in, and an email MFA code. API requests are authenticated with short-lived MediBridge JWTs, carried in an `HttpOnly` cookie by the browser.

## Requirements and local setup

Use JDK 25, Maven 3.9+, MySQL 8.0+, Google OAuth credentials, and an SMTP service for email OTP delivery. Configure `MEDIBRIDGE_JWT_SECRET` as a Base64-encoded random key of at least 32 bytes, `MEDIBRIDGE_DATABASE_PASSWORD`, and `MEDIBRIDGE_ADMIN_EMAIL` explicitly; the application no longer contains fallback credentials or an administrator address. Rotate credentials previously used with this repository. Create the database and application user:

The configured Spring Boot entry point is `com.medibridge.MediBridgeIndiaApplication`. In IntelliJ IDEA, open the project as a Maven project and set the Project SDK to JDK 25; the shared `MediBridgeIndiaApplication` run configuration is available in the Run menu, and the gutter Run icon appears next to the class and `main` method. Set `MEDIBRIDGE_JWT_SECRET` in the run configuration environment variables to a generated Base64 key of at least 32 bytes before starting. You can also run `mvn spring-boot:run` from the project directory. The packaged executable JAR uses the same main class.

```sql
CREATE DATABASE medibridgeindia CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'medibridgeindia'@'localhost' IDENTIFIED BY 'choose-a-local-password';
GRANT ALL PRIVILEGES ON medibridgeindia.* TO 'medibridgeindia'@'localhost';
```

In PowerShell, configure secrets and run the app from this project directory:

```powershell
$bytes = New-Object byte[] 32
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$rng.Dispose()
$env:MEDIBRIDGE_JWT_SECRET = [Convert]::ToBase64String($bytes)
$env:MEDIBRIDGE_DATABASE_URL = "jdbc:mysql://localhost:3306/medibridgeindia?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
$env:MEDIBRIDGE_DATABASE_USERNAME = "medibridgeindia"
$env:MEDIBRIDGE_DATABASE_PASSWORD = "choose-a-local-password"
$env:GOOGLE_CLIENT_ID = "your-google-oauth-client-id"
$env:GOOGLE_CLIENT_SECRET = "your-google-oauth-client-secret"
$env:MEDIBRIDGE_SMTP_HOST = "smtp.gmail.com"
$env:MEDIBRIDGE_SMTP_PORT = "587"
$env:MEDIBRIDGE_SMTP_USERNAME = "your-full-gmail-address@gmail.com"
$env:MEDIBRIDGE_SMTP_PASSWORD = "your-google-app-password"
$env:MEDIBRIDGE_MAIL_FROM = "your-full-gmail-address@gmail.com"
$env:MEDIBRIDGE_ADMIN_EMAIL = "your-admin@example.net"
$env:MEDIBRIDGE_ENQUIRY_NOTIFICATION_EMAIL = "your-enquiries@example.net"
mvn spring-boot:run
```

Register `http://localhost:3000/login/oauth2/code/google` as an authorized Google OAuth redirect URI. Use the same hostname (`localhost`) in the browser; Google treats `localhost` and `127.0.0.1` as different redirect hosts. Configure the OAuth Web client ID and secret in environment variables; never commit or share the secret. With no valid client configuration, Google sign-in is hidden and the page explains setup is required. Flyway applies the schema migrations at startup. The first configured admin address is linked to Google on first sign-in and must complete email MFA. Admins can provision hospital or coordinator accounts with `POST /api/v1/auth/accounts`; an admin must authenticate before calling it. Hospital accounts must include the selected `hospitalId`. Set `MEDIBRIDGE_COOKIE_SECURE=true` behind HTTPS; it must remain false only for local HTTP development.

API errors use the shape `{"error":{"code":"mbi_001","reason":"...","message":"...","timestamp":"..."}}`; `code` is a stable MediBridge identifier and `timestamp` is UTC. Configure SMTP (`MEDIBRIDGE_SMTP_HOST`, `MEDIBRIDGE_SMTP_USERNAME`, and `MEDIBRIDGE_SMTP_PASSWORD`) to enable email registration, patient email login, staff MFA and enquiry notifications. `medibridge.mail.from` in `application.properties` controls the From address and defaults to the authenticated SMTP username (or can be overridden with `MEDIBRIDGE_MAIL_FROM`). Team notification emails use the visitor's form email as Reply-To; the visitor's address cannot be used as From because Gmail only permits sending from the authenticated account. The app does not include SMTP credentials by default. In IntelliJ, set the SMTP variables under Run Configuration → Environment variables, then stop and restart MediBridgeIndia (not just reload the page). For Gmail, use the full Gmail address and a Google App Password (requires 2-Step Verification), not the normal account password. Keep SMTP credentials in environment variables or a secret manager; do not commit them.

For Meta WhatsApp Cloud API enquiry notifications, configure `MEDIBRIDGE_WHATSAPP_PHONE_NUMBER_ID` (the Meta phone-number ID, not the visible phone number), `MEDIBRIDGE_WHATSAPP_ACCESS_TOKEN`, and `MEDIBRIDGE_WHATSAPP_TEAM_PHONE` (international E.164 format, such as `+919876543210`). Optionally set `MEDIBRIDGE_WHATSAPP_API_VERSION`, `MEDIBRIDGE_WHATSAPP_CONFIRMATION_TEMPLATE`, `MEDIBRIDGE_WHATSAPP_TEAM_TEMPLATE`, and `MEDIBRIDGE_WHATSAPP_TEMPLATE_LANGUAGE`. Create and get Meta approval for two utility templates in WhatsApp Manager; their default names are `medibridge_enquiry_confirmation` and `medibridge_new_enquiry`. The patient template must have two body text placeholders, in order: name and reference (for example, `Hello {{1}}, we received your enquiry (reference {{2}}). Our team will follow up. Do not send medical records. For emergencies, contact local emergency services. Reply STOP to opt out.`). The team template must have three body text placeholders, in order: name, country, reference (for example, `New enquiry from {{1}} ({{2}}). Reference: {{3}}. Review it in the MediBridgeIndia staff workspace.`). A patient must consent to email and WhatsApp contact through the enquiry form. Keep tokens in environment variables and never commit or share them.

The single-page public landing page supports English and Swahili, all ISO 3166-1 countries and phone prefixes, required India-city preferences, treatment discovery, coordination guidance, FAQs, and non-urgent coordination enquiries at `POST /api/v1/public-enquiries`. The request requires processing consent and stores the submitted name, email, country, phone, treatment area, preferred city, message, consent notice version, and timestamp. After saving, the application emails the configured enquiry notification address (defaulting to `MEDIBRIDGE_ADMIN_EMAIL`) and sends a confirmation to the submitter; when Meta WhatsApp is configured, it sends WhatsApp notifications to the team and the patient. Set `MEDIBRIDGE_ENQUIRY_NOTIFICATION_EMAIL` to direct team email notifications to a different inbox; configure SMTP and Meta WhatsApp before enabling those notification channels. Only admins and coordinators can see or update those leads in the staff workspace; public enquiries are not shared with hospitals. The partner directory shows only hospitals marked `VERIFIED`; it does not invent hospital counts, reviews, or treatment prices. This demonstration is not a clinical service: do not submit real medical records or emergency requests.

The public routes include `/about`, `/treatments`, `/hospitals`, `/doctors`, `/country-guides`, `/patient-services`, `/home-healthcare`, and `/contact`. Hospital profiles are shown only when the hospital is verified and its partnership is active; doctor profiles additionally require verified credentials and explicit publication permission. Profile routes use `/hospital/{id}` and `/doctor/{id}`. `/portal.html` provides patient registration, owned enquiry access, referral decisions, and consent-based home healthcare requests. `/staff.html` and its script require an authenticated administrator, coordinator, hospital, or content-manager role; staff sign-in and email MFA begin at `/staff-login.html`. Administrators manage hospitals, treatments, doctors, providers, users, content, deletion requests, and retention policy; coordinators manage assigned patient workflows and home healthcare requests; content managers edit public content. Provider assignment is restricted to verified providers matching the requested service and city. Patient and staff screens use the existing APIs and do not bypass their record-ownership or role checks. Public enquiries accept an idempotency key and keep consultation, travel preference, processing consent, and preliminary hospital-sharing preference as separate fields; preliminary preference is not authorization to share with a named hospital.

Flyway applies the MySQL public-enquiry extension (`V10`), provider/home-healthcare schema (`V11`), canonical referral workflow (`V12`), and admin catalog/content/privacy schema (`V13`) automatically. `V11` creates empty doctor, provider, request, and request-history tables; operational records must be entered and verified by authorized staff. A patient home healthcare request records processing consent and remains a request, not a confirmed clinical booking. `V12` backfills existing enquiries into canonical referrals while preserving the legacy enquiry status API. Hospital sharing requires explicit consent for the named referral; referral status/history, coordinator assignment, estimate decision, and travel/follow-up milestones are recorded. `V13` adds hospital/treatment publication controls, CMS pages/country guides, reviewed patient deletion requests, and an administrator-configured retention policy. Retention is disabled until explicitly enabled. If the Cloudflare Pages Function is deployed, apply `migrations/0002_public_enquiry_preferences.sql` to its D1 database before deploying the matching function.

Google sign-in creates or links a durable MediBridge user record by verified email and Google subject. Email OTP can create patient accounts and provides an alternate patient login when Google is unavailable. Staff cannot use the patient OTP path. OTP requests are stored as password hashes, expire after 10 minutes, allow at most five attempts, and are throttled to one request per minute per email. Configure SMTP before offering OTP sign-in.

## Workflow and authorization

Patients only see and modify their own enquiries and referral details. Admins and coordinators have role-specific actions; hospital users can only see cases assigned to their currently active, verified hospital while patient sharing consent is active. Enquiry and document reads are protected by both role and record ownership. Consent withdrawal records the event, cancels the enquiry/referral, removes the hospital assignment, and revokes document access. Referral history records state changes and actors. Document downloads are audited. Staff document downloads are blocked until a scanner marks a file `CLEAN`.

The interface includes the fictional sample document at `src/main/resources/samples/sample-medical-report.txt`. Local catalogue entries are explicitly marked unverified. Exactly the packaged synthetic `.txt` sample (one per enquiry, up to 1 MiB) is accepted; other files are rejected. Upload size is constrained by Spring's multipart limits before controller binding; MySQL also enforces a document-size check. The new home healthcare flow does not send notification emails or make clinical appointments; the team must review availability and update request status in the staff workspace.

## Verify the MySQL end-to-end flow

Create a separate database/user as above, using `medibridgeindia_test`, then run:

```powershell
$env:MEDIBRIDGE_TEST_DB_URL = "jdbc:mysql://localhost:3306/medibridgeindia_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
$env:MEDIBRIDGE_TEST_DB_USERNAME = "medibridgeindia_test"
$env:MEDIBRIDGE_TEST_DB_PASSWORD = "choose-a-test-password"
mvn test
```

The HTTP integration suite runs when `MEDIBRIDGE_TEST_DB_URL` is set. It checks role isolation, patient ownership, explicit consent gating, multipart upload, protected document access, hospital assignment and response, estimate and patient decisions, referral milestones, audit/history persistence, consent withdrawal, catalog/content publication, doctor verification, healthcare provider assignment, patient deletion, and configured retention. Without a configured test database the MySQL integration tests are skipped; `mvn -DskipTests package` only verifies compilation and packaging. Configure this URL and credentials only for a dedicated disposable test database because Flyway and the tests write and delete records.

## Important limitations

The included sample and sample hospitals are fictional. This application is not cleared for real patient data or production healthcare use. The implemented workflows still require real MySQL migration/integration validation and browser/device end-to-end testing; no physical Android/iPhone or cross-browser test is represented by the automated Java and JavaScript checks. The optional Cloudflare D1 public-enquiry store is separate from MySQL: MySQL account deletion and retention do not erase or expire matching D1 leads, so that deployment needs a separately designed and verified D1 privacy workflow before it can meet deletion/retention requirements. The static legal-policy pages and broader production patient-portal capabilities also require completion and review before launch. Malware scanning is not integrated; uploaded files remain `NOT_SCANNED` and cannot be downloaded by staff. File bytes are stored in MySQL without application-level encryption. Before real use, add and independently verify encrypted storage and backups, malware scanning/quarantine, D1 deletion/retention handling where applicable, broader abuse/IP rate limiting, monitored key rotation and JWT revocation, provider account recovery, clinical/legal/privacy review, localized notices and workflows, verified hospital data, and production security testing. Email OTP to the same mailbox used for Google is a secondary verification step but is not an independent factor if that mailbox is compromised.
