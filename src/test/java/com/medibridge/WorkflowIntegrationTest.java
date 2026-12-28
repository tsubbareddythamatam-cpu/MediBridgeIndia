package com.medibridge;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "MEDIBRIDGE_TEST_DB_URL", matches = ".+")
class WorkflowIntegrationTest {
    private static final String TEST_SECRET = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String PATIENT_ID = "00000000-0000-4000-8000-000000000001";
    private static final String ADMIN_ID = "00000000-0000-4000-8000-000000000002";
    private static final String HOSPITAL_USER_ID = "00000000-0000-4000-8000-000000000003";
    private static final String COORDINATOR_ID = "00000000-0000-4000-8000-000000000004";
    private static final String OTHER_PATIENT_ID = "00000000-0000-4000-8000-000000000005";
    private static final String OTHER_HOSPITAL_USER_ID = "00000000-0000-4000-8000-000000000006";
    private static final String CONTENT_MANAGER_ID = "00000000-0000-4000-8000-000000000007";

    @DynamicPropertySource
    static void mysqlProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("MEDIBRIDGE_TEST_DB_URL"));
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("MEDIBRIDGE_TEST_DB_USERNAME", "medibridge_test"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("MEDIBRIDGE_TEST_DB_PASSWORD", ""));
        registry.add("spring.mail.host", () -> "127.0.0.1");
        registry.add("spring.mail.port", () -> "1");
        registry.add("spring.mail.properties.mail.smtp.connectiontimeout", () -> "100");
        registry.add("spring.mail.properties.mail.smtp.timeout", () -> "100");
        registry.add("spring.mail.properties.mail.smtp.writetimeout", () -> "100");
        registry.add("MEDIBRIDGE_JWT_SECRET", () -> TEST_SECRET);
        registry.add("spring.security.oauth2.client.registration.google.client-id", () -> "integration-test");
        registry.add("spring.security.oauth2.client.registration.google.client-secret", () -> "integration-test-secret");
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MediBridgeJwtService jwtService;

    @Autowired
    private MediBridgeService service;

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private String baseUrl;
    private String patientToken;
    private String adminToken;
    private String hospitalToken;
    private String coordinatorToken;
    private String contentManagerToken;
    private String hospitalId;
    private String otherHospitalId;

    @BeforeEach
    void cleanDatabase() {
        baseUrl = "http://127.0.0.1:" + port;
        jdbc.update("DELETE FROM email_otp_challenges");
        jdbc.update("DELETE FROM home_healthcare_requests");
        jdbc.update("DELETE FROM healthcare_providers");
        jdbc.update("DELETE FROM doctors");
        jdbc.update("DELETE FROM privacy_deletion_requests");
        jdbc.update("DELETE FROM retention_job_runs");
        jdbc.update("DELETE FROM data_retention_policy");
        jdbc.update("DELETE FROM content_pages");
        jdbc.update("DELETE FROM processing_consent_events");
        jdbc.update("DELETE FROM sharing_consent_events");
        jdbc.update("DELETE FROM audit_events");
        jdbc.update("DELETE FROM enquiry_status_history");
        jdbc.update("DELETE FROM medical_documents");
        jdbc.update("DELETE FROM enquiries");
        jdbc.update("DELETE FROM public_enquiries");
        jdbc.update("DELETE FROM user_accounts WHERE id IN (?,?,?,?,?,?,?)",
                PATIENT_ID, ADMIN_ID, HOSPITAL_USER_ID, COORDINATOR_ID, OTHER_PATIENT_ID,
                OTHER_HOSPITAL_USER_ID, CONTENT_MANAGER_ID);
        hospitalId = jdbc.queryForObject("SELECT id FROM hospitals ORDER BY id LIMIT 1", String.class);
        otherHospitalId = jdbc.queryForObject("SELECT id FROM hospitals WHERE id<>? ORDER BY id LIMIT 1",
                String.class, hospitalId);
        jdbc.update("UPDATE hospitals SET verification_status='VERIFIED',partnership_status='ACTIVE' WHERE id IN (?,?)",
                hospitalId, otherHospitalId);
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,active,created_at)
                VALUES(?,?,'PATIENT',TRUE,UTC_TIMESTAMP(6))
                """, PATIENT_ID, "patient@example.test");
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,active,created_at)
                VALUES(?,?,'ADMIN',TRUE,UTC_TIMESTAMP(6))
                """, ADMIN_ID, "admin@example.test");
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,hospital_id,active,created_at)
                VALUES(?,?,'HOSPITAL',?,TRUE,UTC_TIMESTAMP(6))
                """, HOSPITAL_USER_ID, "hospital@example.test", hospitalId);
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,active,created_at)
                VALUES(?,?,'COORDINATOR',TRUE,UTC_TIMESTAMP(6))
                """, COORDINATOR_ID, "coordinator@example.test");
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,active,created_at)
                VALUES(?,?,'CONTENT_MANAGER',TRUE,UTC_TIMESTAMP(6))
                """, CONTENT_MANAGER_ID, "content@example.test");
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,active,created_at)
                VALUES(?,?,'PATIENT',TRUE,UTC_TIMESTAMP(6))
                """, OTHER_PATIENT_ID, "other@example.test");
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,hospital_id,active,created_at)
                VALUES(?,?,'HOSPITAL',?,TRUE,UTC_TIMESTAMP(6))
                """, OTHER_HOSPITAL_USER_ID, "other-hospital@example.test", otherHospitalId);
        patientToken = token(PATIENT_ID, "patient@example.test", "PATIENT", null);
        adminToken = token(ADMIN_ID, "admin@example.test", "ADMIN", null);
        hospitalToken = token(HOSPITAL_USER_ID, "hospital@example.test", "HOSPITAL", hospitalId);
        coordinatorToken = token(COORDINATOR_ID, "coordinator@example.test", "COORDINATOR", null);
        contentManagerToken = token(CONTENT_MANAGER_ID, "content@example.test", "CONTENT_MANAGER", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void syntheticPatientJourneyGatesConsentAndPersistsEveryStep() throws Exception {
        assertThat(getStatus("/api/v1/workspace", "")).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        Map<String, Object> directory = get("/api/v1/workspace", patientToken);
        assertThat(directory.get("applicationName")).isEqualTo("MediBridgeIndia");
        List<Map<String, Object>> hospitals = (List<Map<String, Object>>) directory.get("hospitals");
        List<Map<String, Object>> treatments = (List<Map<String, Object>>) directory.get("treatments");
        String treatmentId = (String) treatments.getFirst().get("id");

        ApiResponse noConsent = postResponse("/api/v1/enquiries", Map.of(
                "patientName", "Example Patient", "email", "patient@example.test", "country", "Kenya",
                "language", "English", "treatmentId", treatmentId, "message", "Fictional sample enquiry.",
                "consentToProcess", false), patientToken);
        assertThat(noConsent.status()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(((Map<String, Object>) noConsent.body().get("error")).get("code")).isEqualTo("CONSENT_REQUIRED");

        ApiResponse created = postResponse("/api/v1/enquiries", Map.of(
                "patientName", "Example Patient", "email", "patient@example.test", "country", "Kenya",
                "language", "English", "treatmentId", treatmentId, "preferredCity", "Nairobi",
                "message", "Fictional request for a sample consultation; no real health information.",
                "consentToProcess", true), patientToken);
        assertThat(created.status()).isEqualTo(HttpStatus.CREATED.value());
        Map<String, Object> initial = (Map<String, Object>) created.body().get("enquiry");
        String enquiryId = (String) initial.get("id");
        assertThat(initial.get("status")).isEqualTo("SUBMITTED");
        assertThat(((List<?>) get("/api/v1/workspace", patientToken).get("enquiries"))).hasSize(1);
        assertThat(((Map<String, Object>) ((Map<String, Object>) initial.get("consent")).get("hospitalSharing"))
                .get("granted")).isEqualTo(false);

        HttpResponse<byte[]> sampleResponse = http.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/sample-document")).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(sampleResponse.statusCode()).isEqualTo(HttpStatus.OK.value());
        byte[] sample = sampleResponse.body();
        assertThat(new String(sample, StandardCharsets.UTF_8)).contains("SYNTHETIC TEST DATA");
        ApiResponse uploaded = upload(enquiryId, "sample-medical-report.txt", sample, patientToken);
        assertThat(uploaded.status()).isEqualTo(HttpStatus.CREATED.value());
        Map<String, Object> document = (Map<String, Object>) uploaded.body().get("document");
        String documentId = (String) document.get("id");
        assertThat(document.get("scanStatus")).isEqualTo("NOT_SCANNED");
        assertThat(document.get("sha256").toString()).hasSize(64);
        byte[] storedSample = jdbc.queryForObject("SELECT file_content FROM medical_documents WHERE id=?",
                (rs, row) -> rs.getBytes(1), documentId);
        assertThat(storedSample).containsExactly(sample);
        assertThat(upload(enquiryId, "sample-medical-report.txt", sample, patientToken).status())
                .isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(upload(enquiryId, "payload.exe", sample, patientToken).status())
                .isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE.value());
        assertThat(get("/api/v1/enquiries/" + enquiryId, adminToken).get("id")).isEqualTo(enquiryId);

        post(enquiryId, "contact", Map.of("note", "Patient reached by the coordination team."),
                HttpStatus.OK, coordinatorToken);
        post(enquiryId, "review", Map.of(), HttpStatus.OK, adminToken);
        assertThat(get("/api/v1/enquiries/" + enquiryId, patientToken).get("status")).isEqualTo("CONSENT_VERIFIED");
        assertThat(postResponse("/api/v1/enquiries/" + enquiryId + "/assign",
                Map.of("hospitalId", hospitalId), adminToken).status()).isEqualTo(HttpStatus.FORBIDDEN.value());
        postResponse("/api/v1/enquiries/" + enquiryId + "/consent/share",
                Map.of("granted", true, "hospitalId", hospitalId), patientToken);
        post(enquiryId, "assign", Map.of("hospitalId", hospitalId), HttpStatus.OK, adminToken);
        Map<String, Object> assigned = get("/api/v1/enquiries/" + enquiryId, patientToken);
        assertThat(assigned.get("status")).isEqualTo("SENT_TO_HOSPITAL");
        Map<String, Object> referral = (Map<String, Object>) assigned.get("referral");
        assertThat(referral.get("referenceNumber").toString()).startsWith("RF-");
        assertThat(referral.get("status")).isEqualTo("REFERRED_TO_HOSPITAL");
        assertThat(referral.get("hospitalId")).isEqualTo(hospitalId);
        assertThat(referral.get("consentAt")).isNotNull();
        assertThat(referral.get("referredAt")).isNotNull();
        List<Map<String, Object>> documents = (List<Map<String, Object>>) assigned.get("documents");
        assertThat(documents.getFirst().get("sharedAt")).isNotNull();
        assertThat(documents.getFirst()).doesNotContainKey("fileContent");
        assertThat(get("/api/v1/workspace", hospitalToken).get("enquiries")).isNotNull();
        assertThat(getStatus("/api/v1/enquiries/" + enquiryId + "/documents/" + documentId, hospitalToken))
                .isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(getStatus("/api/v1/enquiries/" + enquiryId + "/documents/" + documentId, patientToken))
                .isEqualTo(HttpStatus.OK.value());
        assertThat(postResponse("/api/v1/enquiries/" + enquiryId + "/hospital-review",
                Map.of(), hospitalToken).status()).isEqualTo(HttpStatus.OK.value());
        assertThat(postResponse("/api/v1/enquiries/" + enquiryId + "/hospital-review",
                Map.of(), token(OTHER_HOSPITAL_USER_ID, "other-hospital@example.test",
                        "HOSPITAL", otherHospitalId)).status())
                .isEqualTo(HttpStatus.FORBIDDEN.value());
        post(enquiryId, "response", Map.of("responseText",
                "Sample hospital response for workflow testing only; not clinical advice."), HttpStatus.OK, hospitalToken);
        assertThat(postResponse("/api/v1/enquiries/" + enquiryId + "/estimate",
                Map.of("amount", 1250, "currency", "US D"), hospitalToken).status())
                .isEqualTo(HttpStatus.BAD_REQUEST.value());
        post(enquiryId, "estimate", Map.of("amount", 1250, "currency", "USD",
                "exclusions", "Illustrative only", "validUntil", "2027-01-31"), HttpStatus.OK, hospitalToken);
        post(enquiryId, "decision", Map.of(), HttpStatus.OK, patientToken);
        assertThat(postResponse("/api/v1/enquiries/" + enquiryId + "/confirm",
                Map.of("confirmed", false), patientToken).status()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        post(enquiryId, "confirm", Map.of("confirmed", true), HttpStatus.OK, patientToken);
        post(enquiryId, "appointment", Map.of("dateTime", "2027-02-01T10:00:00+05:30",
                "timeZone", "Asia/Kolkata", "type", "Sample consultation"), HttpStatus.OK, coordinatorToken);
        post(enquiryId, "coordination", Map.of("originCity", "Nairobi", "requestedDate", "2027-01-29"),
                HttpStatus.OK, coordinatorToken);
        for (String milestone : List.of("ARRIVED", "TREATMENT_IN_PROGRESS", "COMPLETED")) {
            post(enquiryId, "progress", Map.of("status", milestone), HttpStatus.OK, coordinatorToken);
        }

        Map<String, Object> completed = get("/api/v1/enquiries/" + enquiryId, patientToken);
        assertThat(completed.get("status")).isEqualTo("COMPLETED");
        assertThat(((Map<String, Object>) completed.get("referral")).get("status")).isEqualTo("FOLLOW_UP");
        post(enquiryId, "follow-up", Map.of("note", "Post-treatment follow-up completed."),
                HttpStatus.OK, coordinatorToken);
        post(enquiryId, "close", Map.of("note", "Patient coordination closed."),
                HttpStatus.OK, coordinatorToken);
        Map<String, Object> closedReferral = (Map<String, Object>) get("/api/v1/enquiries/" + enquiryId, patientToken)
                .get("referral");
        assertThat(closedReferral.get("status")).isEqualTo("CLOSED");
        assertThat((List<?>) closedReferral.get("history")).anySatisfy(event ->
                assertThat(((Map<String, Object>) event).get("eventType")).isEqualTo("FOLLOW_UP_UPDATE"));
        assertThat(((Map<String, Object>) completed.get("coordination")).get("status")).isEqualTo("COMPLETED");
        assertThat(((List<Map<String, Object>>) completed.get("documents")).getFirst().get("id")).isEqualTo(documentId);
        assertThat((List<?>) completed.get("statusHistory")).hasSize(14);
        List<Map<String, Object>> audit = (List<Map<String, Object>>) get("/api/v1/workspace", patientToken).get("auditLog");
        assertThat(audit).hasSizeGreaterThanOrEqualTo(20);
        assertThat(audit).allSatisfy(event -> assertThat(event).doesNotContainKey("documentContent"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void ownershipAndConsentWithdrawalRevokeHospitalAccess() throws Exception {
        String treatmentId = ((List<Map<String, Object>>) get("/api/v1/workspace", patientToken)
                .get("treatments")).getFirst().get("id").toString();
        Map<String, Object> created = postResponse("/api/v1/enquiries", Map.of(
                "patientName", "Example Patient", "email", "patient@example.test", "country", "Kenya",
                "language", "English", "treatmentId", treatmentId, "message", "Fictional authorization test.",
                "consentToProcess", true), patientToken).body();
        String enquiryId = ((Map<String, Object>) created.get("enquiry")).get("id").toString();
        String otherPatient = token(OTHER_PATIENT_ID, "other@example.test", "PATIENT", null);
        assertThat(postResponse("/api/v1/enquiries", Map.of(
                "patientName", "Mismatch", "email", "patient@example.test", "country", "Kenya",
                "language", "English", "treatmentId", treatmentId, "message", "Wrong account.",
                "consentToProcess", true), otherPatient).status()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(getStatus("/api/v1/enquiries/" + enquiryId, otherPatient)).isEqualTo(HttpStatus.FORBIDDEN.value());

        post(enquiryId, "contact", Map.of(), HttpStatus.OK, coordinatorToken);
        post(enquiryId, "review", Map.of(), HttpStatus.OK, adminToken);
        postResponse("/api/v1/enquiries/" + enquiryId + "/consent/share",
                Map.of("granted", true, "hospitalId", hospitalId), patientToken);
        post(enquiryId, "assign", Map.of("hospitalId", hospitalId), HttpStatus.OK, adminToken);
        assertThat(getStatus("/api/v1/enquiries/" + enquiryId, hospitalToken)).isEqualTo(HttpStatus.OK.value());
        postResponse("/api/v1/enquiries/" + enquiryId + "/consent/withdraw", Map.of(), patientToken);
        Map<String, Object> withdrawn = get("/api/v1/enquiries/" + enquiryId, patientToken);
        assertThat(withdrawn.get("status")).isEqualTo("CANCELLED");
        assertThat(withdrawn.get("assignedHospitalId")).isNull();
        assertThat(((Map<String, Object>) ((Map<String, Object>) withdrawn.get("consent")).get("hospitalSharing"))
                .get("granted")).isEqualTo(false);
        assertThat(getStatus("/api/v1/enquiries/" + enquiryId, hospitalToken)).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    @SuppressWarnings("unchecked")
    void holdInformationRequestResumeAndPatientCancellationAreRecorded() throws Exception {
        String treatmentId = ((List<Map<String, Object>>) get("/api/v1/workspace", patientToken)
                .get("treatments")).getFirst().get("id").toString();
        Map<String, Object> created = postResponse("/api/v1/enquiries", Map.of(
                "patientName", "Example Patient", "email", "patient@example.test", "country", "Kenya",
                "language", "English", "treatmentId", treatmentId, "message", "Fictional lifecycle test.",
                "consentToProcess", true), patientToken).body();
        String enquiryId = ((Map<String, Object>) created.get("enquiry")).get("id").toString();

        post(enquiryId, "hold", Map.of("reason", "Waiting for coordinator."), HttpStatus.OK, adminToken);
        assertThat(get("/api/v1/enquiries/" + enquiryId, patientToken).get("status")).isEqualTo("ON_HOLD");
        post(enquiryId, "resume", Map.of(), HttpStatus.OK, adminToken);
        assertThat(get("/api/v1/enquiries/" + enquiryId, patientToken).get("status")).isEqualTo("SUBMITTED");
        post(enquiryId, "needs-information", Map.of("reason", "Please clarify the request."),
                HttpStatus.OK, coordinatorToken);
        post(enquiryId, "resume", Map.of(), HttpStatus.OK, coordinatorToken);
        post(enquiryId, "cancel", Map.of(), HttpStatus.OK, patientToken);
        Map<String, Object> cancelled = get("/api/v1/enquiries/" + enquiryId, patientToken);
        assertThat(cancelled.get("status")).isEqualTo("CANCELLED");
        assertThat((List<?>) cancelled.get("statusHistory")).hasSize(6);
    }

    @Test
    @SuppressWarnings("unchecked")
    void publicEnquirySubmissionPersistsPreferencesAndRetriesAreIdempotent() throws Exception {
        String treatmentId = jdbc.queryForObject(
                "SELECT id FROM treatments ORDER BY id LIMIT 1", String.class);
        Map<String, Object> request = Map.ofEntries(
                Map.entry("name", "Example Public Patient"),
                Map.entry("email", "public-patient@example.test"),
                Map.entry("country", "KE"),
                Map.entry("phone", "+254 700 000 000"),
                Map.entry("treatmentId", treatmentId),
                Map.entry("preferredCity", "Hyderabad"),
                Map.entry("message", "Fictional request for care coordination."),
                Map.entry("consentToProcess", true),
                Map.entry("clientRequestId", "123e4567-e89b-42d3-a456-426614174000"),
                Map.entry("consultationMethod", "WHATSAPP"),
                Map.entry("travelTimeline", "WITHIN_1_MONTH"),
                Map.entry("consentToShareWithHospital", false),
                Map.entry("website", ""),
                Map.entry("formStartedAt", System.currentTimeMillis() - 3000));

        ApiResponse first = postResponse("/api/v1/public-enquiries", request, "");
        assertThat(first.status()).isEqualTo(HttpStatus.CREATED.value());
        assertThat(first.body()).containsEntry("duplicate", false);
        String reference = (String) first.body().get("referenceNumber");

        ApiResponse retry = postResponse("/api/v1/public-enquiries", request, "");
        assertThat(retry.status()).isEqualTo(HttpStatus.CREATED.value());
        assertThat(retry.body()).containsEntry("duplicate", true).containsEntry("referenceNumber", reference);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM public_enquiries WHERE client_request_id=?",
                Integer.class, request.get("clientRequestId"))).isEqualTo(1);
        Map<String, Object> saved = ((List<Map<String, Object>>) get(
                "/api/v1/public-enquiries", coordinatorToken).get("enquiries")).stream()
                .filter(row -> reference.equals(row.get("referenceNumber"))).findFirst().orElseThrow();
        assertThat(saved).containsEntry("consultationMethod", "WHATSAPP")
                .containsEntry("travelTimeline", "WITHIN_1_MONTH")
                .containsEntry("sharingConsentGranted", false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void publicHospitalDirectoryExcludesUnverifiedEntriesAndStaffPagesRequireStaffRole() throws Exception {
        jdbc.update("UPDATE hospitals SET verification_status='SAMPLE_ONLY' WHERE id=?", otherHospitalId);
        Map<String, Object> directory = get("/api/v1/hospitals", "");
        List<Map<String, Object>> hospitals = (List<Map<String, Object>>) directory.get("hospitals");
        assertThat(hospitals).isNotEmpty().allSatisfy(hospital ->
                assertThat(hospital.get("verificationStatus")).isEqualTo("VERIFIED"));
        assertThat(getStatus("/about", "")).isEqualTo(HttpStatus.OK.value());
        assertThat(getStatus("/hospitals", "")).isEqualTo(HttpStatus.OK.value());
        assertThat(getStatus("/doctors", "")).isEqualTo(HttpStatus.OK.value());
        assertThat(getStatus("/staff.html", patientToken)).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(getStatus("/staff.html", adminToken)).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    @SuppressWarnings("unchecked")
    void adminCatalogAndContentManagementPublishOnlyReviewedRecords() throws Exception {
        ApiResponse createdHospital = postResponse("/api/v1/admin/hospitals", Map.of(
                "name", "Integration Sample Hospital", "city", "Hyderabad", "country", "India",
                "specialties", List.of("Cardiology"), "facilities", List.of("ICU"),
                "accreditations", List.of("Sample accreditation"), "address", "Test address"), adminToken);
        assertThat(createdHospital.status()).isEqualTo(HttpStatus.CREATED.value());
        Map<String, Object> hospital = (Map<String, Object>) createdHospital.body().get("hospital");
        String managedHospitalId = (String) hospital.get("id");
        assertThat(hospital).containsEntry("verificationStatus", "PENDING");
        assertThat(getStatus("/api/v1/hospitals/" + managedHospitalId, "")).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(getStatus("/api/v1/admin/hospitals", coordinatorToken)).isEqualTo(HttpStatus.FORBIDDEN.value());

        ApiResponse verificationWithoutContact = patchResponse("/api/v1/admin/hospitals/" + managedHospitalId,
                Map.ofEntries(
                        Map.entry("name", "Integration Sample Hospital"), Map.entry("city", "Hyderabad"),
                        Map.entry("country", "India"), Map.entry("address", "Test address"),
                        Map.entry("specialties", List.of("Cardiology")), Map.entry("facilities", List.of("ICU")),
                        Map.entry("accreditations", List.of("Sample accreditation")),
                        Map.entry("internationalPatientDepartment", true), Map.entry("verifiedContactEmail", ""),
                        Map.entry("verifiedContactPhone", ""), Map.entry("verificationStatus", "VERIFIED"),
                        Map.entry("partnershipStatus", "ACTIVE")), adminToken);
        assertThat(verificationWithoutContact.status()).isEqualTo(HttpStatus.BAD_REQUEST.value());

        ApiResponse verifiedHospital = patchResponse("/api/v1/admin/hospitals/" + managedHospitalId,
                Map.ofEntries(
                        Map.entry("name", "Integration Sample Hospital"), Map.entry("city", "Hyderabad"),
                        Map.entry("country", "India"), Map.entry("address", "Test address"),
                        Map.entry("specialties", List.of("Cardiology")), Map.entry("facilities", List.of("ICU")),
                        Map.entry("accreditations", List.of("Sample accreditation")),
                        Map.entry("internationalPatientDepartment", true),
                        Map.entry("verifiedContactEmail", "verified@example.test"),
                        Map.entry("verifiedContactPhone", ""), Map.entry("verificationStatus", "VERIFIED"),
                        Map.entry("partnershipStatus", "ACTIVE")), adminToken);
        assertThat(verifiedHospital.status()).isEqualTo(HttpStatus.OK.value());
        assertThat(get("/api/v1/hospitals/" + managedHospitalId, "").get("hospital")).isNotNull();

        ApiResponse createdTreatment = postResponse("/api/v1/admin/treatments",
                Map.of("name", "Integration Treatment", "category", "Testing", "description", "Sample only."),
                adminToken);
        String treatmentId = (String) ((Map<String, Object>) createdTreatment.body().get("treatment")).get("id");
        assertThat(((List<Map<String, Object>>) get("/api/v1/treatments", "").get("treatments"))
                .stream().noneMatch(value -> treatmentId.equals(value.get("id")))).isTrue();
        ApiResponse publishedTreatment = patchResponse("/api/v1/admin/treatments/" + treatmentId,
                Map.of("name", "Integration Treatment", "category", "Testing", "description", "Sample only.",
                        "publicationStatus", "PUBLISHED", "active", true), adminToken);
        assertThat(publishedTreatment.status()).isEqualTo(HttpStatus.OK.value());
        assertThat(((List<Map<String, Object>>) get("/api/v1/treatments", "").get("treatments"))
                .stream().anyMatch(value -> treatmentId.equals(value.get("id")))).isTrue();

        ApiResponse content = postResponse("/api/v1/admin/content/pages", Map.of(
                "slug", "integration-country-guide", "contentType", "COUNTRY_GUIDE",
                "title", "Integration Country Guide", "summary", "Sample summary",
                "body", "Sample text content only.", "seoTitle", "Integration Guide",
                "seoDescription", "Sample SEO description.", "publicationStatus", "PUBLISHED"), contentManagerToken);
        assertThat(content.status()).isEqualTo(HttpStatus.CREATED.value());
        assertThat(get("/api/v1/content/pages/integration-country-guide", "").get("page")).isNotNull();
        assertThat(getStatus("/api/v1/admin/content/pages", coordinatorToken)).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    @SuppressWarnings("unchecked")
    void verifiedDoctorPublicationRequiresCredentialsAndPermission() throws Exception {
        jdbc.update("""
                UPDATE hospitals SET verification_status='VERIFIED',partnership_status='ACTIVE',
                  verified_contact_email='hospital@example.test' WHERE id=?
                """, hospitalId);
        ApiResponse created = postResponse("/api/v1/admin/doctors", Map.of(
                "name", "Integration Doctor", "qualifications", "Sample qualification",
                "specialty", "Cardiology", "experienceYears", 12, "hospitalId", hospitalId,
                "languages", List.of("English"), "consultationAvailability", "By appointment",
                "publicationConsent", true), adminToken);
        String doctorId = (String) ((Map<String, Object>) created.body().get("doctor")).get("id");
        assertThat(getStatus("/api/v1/doctors/" + doctorId, "")).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(patchResponse("/api/v1/admin/doctors/" + doctorId + "/verification",
                Map.of("credentialStatus", "VERIFIED", "publicationConsent", false), adminToken).status())
                .isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(patchResponse("/api/v1/admin/doctors/" + doctorId + "/verification",
                Map.of("credentialStatus", "VERIFIED", "publicationConsent", true), adminToken).status())
                .isEqualTo(HttpStatus.OK.value());
        assertThat(get("/api/v1/doctors/" + doctorId, "").get("doctor")).isNotNull();
        assertThat(getStatus("/api/v1/admin/doctors", coordinatorToken)).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    @SuppressWarnings("unchecked")
    void homeHealthcareRequestsAreOwnedAndRequireMatchingVerifiedProvider() throws Exception {
        ApiResponse created = postResponse("/api/v1/home-healthcare-requests", Map.of(
                "serviceType", "NURSE", "city", "Hyderabad", "preferredDate", "",
                "message", "Fictional home healthcare request.", "consentToProcess", true), patientToken);
        assertThat(created.status()).isEqualTo(HttpStatus.CREATED.value());
        Map<String, Object> request = (Map<String, Object>) created.body().get("request");
        String requestId = (String) request.get("id");
        String otherPatient = token(OTHER_PATIENT_ID, "other@example.test", "PATIENT", null);
        assertThat(((List<?>) get("/api/v1/home-healthcare-requests", otherPatient).get("requests"))).isEmpty();

        ApiResponse providerResponse = postResponse("/api/v1/admin/home-healthcare/providers", Map.of(
                "name", "Integration Home Care Provider", "serviceType", "NURSE",
                "city", "Hyderabad", "contactEmail", "provider@example.test"), adminToken);
        String providerId = (String) ((Map<String, Object>) providerResponse.body().get("provider")).get("id");
        assertThat(patchResponse("/api/v1/admin/home-healthcare/providers/" + providerId + "/verification",
                Map.of("verificationStatus", "VERIFIED"), adminToken).status()).isEqualTo(HttpStatus.OK.value());

        assertThat(patchResponse("/api/v1/home-healthcare-requests/" + requestId,
                Map.of("status", "REVIEWING"), coordinatorToken).status()).isEqualTo(HttpStatus.OK.value());
        assertThat(patchResponse("/api/v1/home-healthcare-requests/" + requestId,
                Map.of("status", "ASSIGNED", "providerId", providerId), coordinatorToken).status())
                .isEqualTo(HttpStatus.OK.value());
        List<Map<String, Object>> ownRequests = (List<Map<String, Object>>) get(
                "/api/v1/home-healthcare-requests", patientToken).get("requests");
        assertThat(ownRequests.getFirst()).containsEntry("status", "ASSIGNED").containsEntry("assignedProviderId", providerId);
        assertThat(patchResponse("/api/v1/home-healthcare-requests/" + requestId,
                Map.of("status", "CONFIRMED"), patientToken).status()).isEqualTo(HttpStatus.FORBIDDEN.value());
    }

    @Test
    @SuppressWarnings("unchecked")
    void patientDeletionRequiresAdminReviewAndErasesPatientRecords() throws Exception {
        String treatmentId = ((List<Map<String, Object>>) get("/api/v1/workspace", patientToken)
                .get("treatments")).getFirst().get("id").toString();
        Map<String, Object> created = postResponse("/api/v1/enquiries", Map.of(
                "patientName", "Example Patient", "email", "patient@example.test", "country", "Kenya",
                "language", "English", "treatmentId", treatmentId, "message", "Fictional deletion test.",
                "consentToProcess", true), patientToken).body();
        String enquiryId = ((Map<String, Object>) created.get("enquiry")).get("id").toString();
        ApiResponse first = postResponse("/api/v1/account/deletion-requests", Map.of(), patientToken);
        ApiResponse duplicate = postResponse("/api/v1/account/deletion-requests", Map.of(), patientToken);
        String requestId = ((Map<String, Object>) first.body().get("request")).get("id").toString();
        assertThat(first.body()).containsEntry("duplicate", false);
        assertThat(duplicate.body()).containsEntry("duplicate", true);
        assertThat(patchResponse("/api/v1/admin/privacy/deletion-requests/" + requestId,
                Map.of("status", "COMPLETED", "note", "Patient request reviewed."), adminToken).status())
                .isEqualTo(HttpStatus.OK.value());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM enquiries WHERE id=?", Integer.class, enquiryId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_accounts WHERE id=?", Integer.class, PATIENT_ID)).isZero();
        assertThat(getStatus("/api/v1/workspace", patientToken)).isEqualTo(HttpStatus.UNAUTHORIZED.value());
    }

    @Test
    @SuppressWarnings("unchecked")
    void configuredRetentionSweepDeletesOnlyOldTerminalCases() throws Exception {
        String treatmentId = ((List<Map<String, Object>>) get("/api/v1/workspace", patientToken)
                .get("treatments")).getFirst().get("id").toString();
        Map<String, Object> created = postResponse("/api/v1/enquiries", Map.of(
                "patientName", "Example Patient", "email", "patient@example.test", "country", "Kenya",
                "language", "English", "treatmentId", treatmentId, "message", "Fictional retention test.",
                "consentToProcess", true), patientToken).body();
        Map<String, Object> enquiry = (Map<String, Object>) created.get("enquiry");
        String enquiryId = (String) enquiry.get("id");
        String referralId = (String) ((Map<String, Object>) enquiry.get("referral")).get("id");
        jdbc.update("UPDATE enquiries SET status='COMPLETED',created_at=UTC_TIMESTAMP(6)-INTERVAL 60 DAY WHERE id=?", enquiryId);
        jdbc.update("""
                UPDATE referrals SET status='CLOSED',created_at=UTC_TIMESTAMP(6)-INTERVAL 60 DAY,
                  updated_at=UTC_TIMESTAMP(6)-INTERVAL 60 DAY WHERE id=?
                """, referralId);
        service.updateRetentionPolicy(Map.of("retentionDays", 30, "enabled", true),
                new MediBridgeIdentity(ADMIN_ID, "admin@example.test", java.util.Set.of("ADMIN"), null));
        Map<String, Object> result = service.runRetentionSweep();
        assertThat(result).containsEntry("deletedEnquiries", 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM enquiries WHERE id=?", Integer.class, enquiryId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM retention_job_runs", Integer.class)).isEqualTo(1);
    }

    private String token(String id, String email, String role, String hospital) {
        return jwtService.issueToken(new MediBridgeAccountService.Account(id, email, role, hospital, true, null));
    }

    private void post(String id, String action, Map<String, Object> body, HttpStatus expected, String token) throws Exception {
        assertThat(postResponse("/api/v1/enquiries/" + id + "/" + action, body, token).status()).isEqualTo(expected.value());
    }

    private Map<String, Object> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path));
        if (token != null && !token.isBlank()) builder.header("Authorization", "Bearer " + token);
        HttpRequest request = builder.GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        return objectMapper.readValue(response.body(), new TypeReference<>() {});
    }

    private int getStatus(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path));
        if (token != null && !token.isBlank()) builder.header("Authorization", "Bearer " + token);
        HttpRequest request = builder.GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private ApiResponse postResponse(String path, Map<String, Object> body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json");
        if (token != null && !token.isBlank()) builder.header("Authorization", "Bearer " + token);
        HttpRequest request = builder.POST(
                HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body))).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        return new ApiResponse(response.statusCode(),
                response.body().isBlank() ? Map.of() : objectMapper.readValue(response.body(), new TypeReference<>() {}));
    }

    private ApiResponse patchResponse(String path, Map<String, Object> body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json");
        if (token != null && !token.isBlank()) builder.header("Authorization", "Bearer " + token);
        HttpRequest request = builder.method("PATCH",
                HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body))).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        return new ApiResponse(response.statusCode(),
                response.body().isBlank() ? Map.of() : objectMapper.readValue(response.body(), new TypeReference<>() {}));
    }

    private ApiResponse upload(String enquiryId, String filename, byte[] content, String token) throws Exception {
        String boundary = "----MediBridge" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + filename + "\"\r\nContent-Type: text/plain\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/v1/enquiries/" + enquiryId + "/documents"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        return new ApiResponse(response.statusCode(), objectMapper.readValue(response.body(), new TypeReference<>() {}));
    }

    private record ApiResponse(int status, Map<String, Object> body) {}
}
