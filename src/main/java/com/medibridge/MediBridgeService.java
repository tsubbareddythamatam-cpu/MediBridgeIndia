package com.medibridge;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MediBridgeService {
    private static final long MAX_DOCUMENT_BYTES = 1024 * 1024;
    private static final String PUBLIC_ENQUIRY_NOTICE_VERSION = "public-enquiry-v1";
    private static final Set<String> HOME_HEALTHCARE_SERVICES = Set.of(
            "NURSE", "DOCTOR_HOME_VISIT", "PHYSIOTHERAPY", "SAMPLE_COLLECTION", "ELDERLY_CARE",
            "POST_SURGERY_FOLLOW_UP");
    private static final Map<String, List<String>> TRANSITIONS = Map.ofEntries(
            Map.entry("SUBMITTED", List.of("UNDER_REVIEW")),
            Map.entry("UNDER_REVIEW", List.of("CONSENT_VERIFIED")),
            Map.entry("CONSENT_VERIFIED", List.of("SENT_TO_HOSPITAL")),
            Map.entry("SENT_TO_HOSPITAL", List.of("HOSPITAL_REVIEWING")),
            Map.entry("HOSPITAL_REVIEWING", List.of("OPINION_RECEIVED")),
            Map.entry("OPINION_RECEIVED", List.of("ESTIMATE_RECEIVED")),
            Map.entry("ESTIMATE_RECEIVED", List.of("PATIENT_DECISION_PENDING")),
            Map.entry("PATIENT_DECISION_PENDING", List.of("PATIENT_CONFIRMED")),
            Map.entry("PATIENT_CONFIRMED", List.of("APPOINTMENT_PLANNED")),
            Map.entry("APPOINTMENT_PLANNED", List.of("TRAVEL_COORDINATION")),
            Map.entry("TRAVEL_COORDINATION", List.of("ARRIVED")),
            Map.entry("ARRIVED", List.of("TREATMENT_IN_PROGRESS")),
            Map.entry("TREATMENT_IN_PROGRESS", List.of("COMPLETED"))
    );
    private static final Map<String, List<String>> REFERRAL_TRANSITIONS = Map.ofEntries(
            Map.entry("NEW", List.of("CONTACTED", "ON_HOLD", "CANCELLED")),
            Map.entry("CONTACTED", List.of("CONSENT_RECEIVED", "ON_HOLD", "CANCELLED")),
            Map.entry("CONSENT_RECEIVED", List.of("REFERRED_TO_HOSPITAL", "ON_HOLD", "CANCELLED")),
            Map.entry("REFERRED_TO_HOSPITAL", List.of("HOSPITAL_REVIEW", "ON_HOLD", "CANCELLED", "REJECTED")),
            Map.entry("HOSPITAL_REVIEW", List.of("ESTIMATE_RECEIVED", "ON_HOLD", "CANCELLED", "REJECTED")),
            Map.entry("ESTIMATE_RECEIVED", List.of("PATIENT_DECISION", "ON_HOLD", "CANCELLED")),
            Map.entry("PATIENT_DECISION", List.of("TRAVEL_PLANNING", "ON_HOLD", "CANCELLED")),
            Map.entry("TRAVEL_PLANNING", List.of("TREATMENT_IN_PROGRESS", "ON_HOLD", "CANCELLED")),
            Map.entry("TREATMENT_IN_PROGRESS", List.of("FOLLOW_UP", "ON_HOLD", "CANCELLED")),
            Map.entry("FOLLOW_UP", List.of("CLOSED", "ON_HOLD", "CANCELLED")),
            Map.entry("REJECTED", List.of("CONTACTED")),
            Map.entry("ON_HOLD", List.of("NEW", "CONTACTED", "CONSENT_RECEIVED", "REFERRED_TO_HOSPITAL",
                    "HOSPITAL_REVIEW", "ESTIMATE_RECEIVED", "PATIENT_DECISION", "TRAVEL_PLANNING",
                    "TREATMENT_IN_PROGRESS", "FOLLOW_UP", "CANCELLED"))
    );

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public MediBridgeService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void seedIfEmpty() {
        Integer hospitals = jdbc.queryForObject("SELECT COUNT(*) FROM hospitals", Integer.class);
        if (hospitals != null && hospitals > 0) return;
        jdbc.update("INSERT IGNORE INTO hospitals(id,name,city,country,verification_status,specialties) VALUES(?,?,?,?,?,?)",
                "hospital-mbi-hyderabad", "Unverified Sample Partner Hospital — Hyderabad", "Hyderabad", "India", "SAMPLE_ONLY",
                "[\"Cardiology\",\"Orthopaedics\",\"Oncology\"]");
        jdbc.update("INSERT IGNORE INTO hospitals(id,name,city,country,verification_status,specialties) VALUES(?,?,?,?,?,?)",
                "hospital-mbi-chennai", "Unverified Sample Partner Hospital — Chennai", "Chennai", "India", "SAMPLE_ONLY",
                "[\"Cardiology\",\"Neurology\",\"Orthopaedics\"]");
        jdbc.update("INSERT IGNORE INTO treatments(id,name,category) VALUES(?,?,?)",
                "treatment-mbi-cardiology", "Cardiology consultation", "Cardiology");
        jdbc.update("INSERT IGNORE INTO treatments(id,name,category) VALUES(?,?,?)",
                "treatment-mbi-orthopaedics", "Orthopaedic consultation", "Orthopaedics");
        jdbc.update("INSERT IGNORE INTO treatments(id,name,category) VALUES(?,?,?)",
                "treatment-mbi-oncology", "Oncology second opinion", "Oncology");
    }

    @Transactional(readOnly = true)
    public Map<String, Object> workspace(MediBridgeIdentity user) {
        String hospitalQuery = switch (user.role()) {
            case "PATIENT", "CONTENT_MANAGER" -> "SELECT * FROM hospitals WHERE verification_status='VERIFIED' AND partnership_status='ACTIVE' ORDER BY city";
            case "HOSPITAL" -> "SELECT * FROM hospitals WHERE id=? AND verification_status='VERIFIED' AND partnership_status='ACTIVE' ORDER BY city";
            default -> "SELECT * FROM hospitals ORDER BY city";
        };
        List<Map<String, Object>> hospitals = jdbc.query(
                hospitalQuery, (rs, row) -> {
                    Map<String, Object> hospital = new LinkedHashMap<>();
                    hospital.put("id", rs.getString("id"));
                    hospital.put("name", rs.getString("name"));
                    hospital.put("city", rs.getString("city"));
                    hospital.put("country", rs.getString("country"));
                    hospital.put("verificationStatus", rs.getString("verification_status"));
                    hospital.put("partnershipStatus", rs.getString("partnership_status"));
                    hospital.put("specialties", readJsonList(rs.getString("specialties")));
                    return hospital;
                }, user.role().equals("HOSPITAL") ? new Object[]{user.hospitalId()} : new Object[]{});
        String treatmentSql = Set.of("PATIENT", "HOSPITAL").contains(user.role())
                ? "SELECT id,name,category,description FROM treatments WHERE active=TRUE AND publication_status='PUBLISHED' ORDER BY name"
                : "SELECT id,name,category,description FROM treatments ORDER BY name";
        List<Map<String, Object>> treatments = jdbc.query(treatmentSql, treatmentMapper());
        String query = switch (user.role()) {
            case "PATIENT" -> "SELECT id FROM enquiries WHERE owner_user_id=? ORDER BY created_at DESC";
            case "HOSPITAL" -> "SELECT id FROM enquiries WHERE assigned_hospital_id=? AND sharing_consent=TRUE AND sharing_hospital_id=? ORDER BY created_at DESC";
            case "ADMIN", "COORDINATOR" -> "SELECT id FROM enquiries ORDER BY created_at DESC";
            case "CONTENT_MANAGER" -> "SELECT id FROM enquiries WHERE 1=0";
            default -> throw forbidden("ACCESS_DENIED", "Your account cannot view enquiries.");
        };
        List<String> enquiryIds = switch (user.role()) {
            case "PATIENT" -> jdbc.query(query, (rs, row) -> rs.getString("id"), user.id());
            case "HOSPITAL" -> jdbc.query(query, (rs, row) -> rs.getString("id"), user.hospitalId(), user.hospitalId());
            case "CONTENT_MANAGER" -> List.of();
            default -> jdbc.query(query, (rs, row) -> rs.getString("id"));
        };
        List<Map<String, Object>> enquiries = enquiryIds.stream().map(this::enquiry).toList();
        List<Map<String, Object>> auditLog = user.role().equals("ADMIN") || user.role().equals("COORDINATOR")
                ? jdbc.query(
                "SELECT id,enquiry_id,reference_number,actor,action,details,occurred_at FROM audit_events ORDER BY event_order DESC",
                auditMapper())
                : user.role().equals("PATIENT")
                        ? jdbc.query("""
                                SELECT a.id,a.enquiry_id,a.reference_number,a.actor,a.action,a.details,a.occurred_at
                                FROM audit_events a JOIN enquiries e ON e.id=a.enquiry_id
                                WHERE e.owner_user_id=? ORDER BY a.event_order DESC
                                """, auditMapper(), user.id())
                        : jdbc.query("""
                                SELECT a.id,a.enquiry_id,a.reference_number,a.actor,a.action,a.details,a.occurred_at
                                FROM audit_events a JOIN enquiries e ON e.id=a.enquiry_id
                                WHERE e.assigned_hospital_id=? AND e.sharing_consent=TRUE ORDER BY a.event_order DESC
                                """, auditMapper(), user.hospitalId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("applicationName", "MediBridgeIndia");
        result.put("hospitals", hospitals);
        result.put("treatments", treatments);
        result.put("enquiries", enquiries);
        result.put("auditLog", auditLog);
        result.put("workflow", List.copyOf(TRANSITIONS.keySet()));
        if (Set.of("ADMIN", "COORDINATOR").contains(user.role())) {
            result.put("publicEnquiries", publicEnquiries(user));
        }
        return result;
    }

    @Transactional
    public Map<String, Object> createEnquiry(Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "PATIENT");
        String patientName = requiredString(body, "patientName", 120);
        String email = requiredString(body, "email", 254);
        String country = requiredString(body, "country", 100);
        String language = requiredString(body, "language", 80);
        String treatmentId = requiredString(body, "treatmentId", 50);
        String message = requiredString(body, "message", 2000);
        String preferredCity = optionalString(body, "preferredCity", 100);
        if (!email.equalsIgnoreCase(user.email())) {
            throw badRequest("ACCOUNT_EMAIL_MISMATCH", "The enquiry email must match the signed-in account.");
        }
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw badRequest("VALIDATION_ERROR", "Enter a valid email address.");
        }
        if (!Boolean.TRUE.equals(body.get("consentToProcess"))) {
            throw badRequest("CONSENT_REQUIRED", "Consent to process this enquiry is required.");
        }
        if (jdbc.queryForList("""
                SELECT id FROM treatments WHERE id=? AND active=TRUE AND publication_status='PUBLISHED'
                """, treatmentId).isEmpty()) {
            throw badRequest("VALIDATION_ERROR", "Select an available treatment.");
        }
        String id = UUID.randomUUID().toString();
        String reference = "MB-" + LocalDate.now(ZoneOffset.UTC).getYear() + "-" + id.substring(0, 6).toUpperCase();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO enquiries(id,reference_number,patient_name,email,country,`language`,treatment_id,preferred_city,message,
                  processing_consent,processing_consent_at,status,created_at,owner_user_id)
                VALUES(?,?,?,?,?,?,?,?,?,TRUE,?,'SUBMITTED',?,?)
                """, id, reference, patientName, user.email(), country, language, treatmentId, preferredCity, message,
                timestamp(now), timestamp(now), user.id());
        history(id, null, "SUBMITTED", "PATIENT", "Enquiry submitted with processing consent.");
        audit(id, reference, "PATIENT", "ENQUIRY_SUBMITTED", Map.of("processingConsent", true, "sharingConsent", false));
        createReferralRecord(id, user, timestamp(now));
        return Map.of("enquiry", enquiry(id));
    }

    @Transactional
    public Map<String, Object> submitPublicEnquiry(PublicEnquiryRequest request) {
        if (request.website() != null && !request.website().isBlank()) {
            throw badRequest("VALIDATION_ERROR", "The enquiry could not be submitted.");
        }
        long elapsedMillis = System.currentTimeMillis() - request.formStartedAt();
        if (request.formStartedAt() > 0 && elapsedMillis >= 0 && elapsedMillis < 2500) {
            throw new ApiException(429, "RATE_LIMITED", "Please wait a moment and submit again.");
        }
        String country = MediBridgeCountries.name(request.country());
        if (country == null) {
            throw badRequest("VALIDATION_ERROR", "Select a valid country.");
        }
        List<Map<String, Object>> existing = jdbc.query("""
                SELECT reference_number,status,email_notifications_sent,whatsapp_notifications_sent
                FROM public_enquiries WHERE client_request_id=?
                """, (rs, row) -> Map.of(
                "referenceNumber", rs.getString("reference_number"),
                "status", rs.getString("status"),
                "emailNotificationsSent", rs.getBoolean("email_notifications_sent"),
                "whatsappNotificationsSent", rs.getBoolean("whatsapp_notifications_sent")),
                request.clientRequestId());
        if (!existing.isEmpty()) {
            Map<String, Object> result = new LinkedHashMap<>(existing.getFirst());
            result.put("duplicate", true);
            return result;
        }
        List<String> treatments = jdbc.queryForList(
                "SELECT name FROM treatments WHERE id=? AND active=TRUE AND publication_status='PUBLISHED'",
                String.class, request.treatmentId());
        if (treatments.isEmpty()) {
            throw badRequest("VALIDATION_ERROR", "Select an available treatment.");
        }
        String treatmentName = treatments.getFirst();
        String id = UUID.randomUUID().toString();
        String reference = "MB-" + LocalDate.now(ZoneOffset.UTC).getYear() + "-" + id.substring(0, 6).toUpperCase();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String phone = request.phone().replaceAll("[ ()-]", "");
        try {
            jdbc.update("""
                INSERT INTO public_enquiries(id,reference_number,patient_name,email,country,phone,treatment_id,preferred_city,message,
                  processing_consent,consent_notice_version,processing_consent_at,created_at,client_request_id,
                  consultation_method,travel_timeline,sharing_consent,sharing_consent_notice_version,sharing_consent_at)
                VALUES(?,?,?,?,?,?,?,?,?,TRUE,?,?,?,?,?,?,?,?,?)
                """, id, reference, request.name().trim(), request.email().trim().toLowerCase(java.util.Locale.ROOT), country,
                    phone, request.treatmentId(), request.preferredCity().trim(), request.message().trim(),
                    PUBLIC_ENQUIRY_NOTICE_VERSION, timestamp(now), timestamp(now), request.clientRequestId(),
                    request.consultationMethod(), request.travelTimeline(), request.consentToShareWithHospital(),
                    PUBLIC_ENQUIRY_NOTICE_VERSION,
                    request.consentToShareWithHospital() ? timestamp(now) : null);
        } catch (DuplicateKeyException exception) {
            List<Map<String, Object>> duplicate = jdbc.query("""
                    SELECT reference_number,status,email_notifications_sent,whatsapp_notifications_sent
                    FROM public_enquiries WHERE client_request_id=?
                    """, (rs, row) -> Map.of(
                    "referenceNumber", rs.getString("reference_number"),
                    "status", rs.getString("status"),
                    "emailNotificationsSent", rs.getBoolean("email_notifications_sent"),
                    "whatsappNotificationsSent", rs.getBoolean("whatsapp_notifications_sent")),
                    request.clientRequestId());
            if (duplicate.isEmpty()) throw exception;
            Map<String, Object> result = new LinkedHashMap<>(duplicate.getFirst());
            result.put("duplicate", true);
            return result;
        }
        return Map.of("referenceNumber", reference, "status", "NEW", "treatmentName", treatmentName,
                "duplicate", false, "emailNotificationsSent", false);
    }

    @Transactional
    public void recordPublicEnquiryNotificationResult(
            String clientRequestId, boolean emailDelivered, boolean whatsappDelivered) {
        jdbc.update("""
                UPDATE public_enquiries SET email_notifications_sent=?,whatsapp_notifications_sent=?
                WHERE client_request_id=?
                """, emailDelivered, whatsappDelivered, clientRequestId);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> publicEnquiries(MediBridgeIdentity user) {
        if (user == null || !Set.of("ADMIN", "COORDINATOR").contains(user.role())) {
            throw forbidden("ACCESS_DENIED", "Your account cannot view public enquiries.");
        }
        return jdbc.query("""
                SELECT p.id,p.reference_number,p.patient_name,p.email,p.country,p.phone,p.treatment_id,p.preferred_city,p.message,
                  p.consultation_method,p.travel_timeline,p.sharing_consent,p.sharing_consent_notice_version,
                  p.sharing_consent_at,p.consent_notice_version,p.processing_consent_at,p.status,p.created_at,t.name AS treatment_name
                FROM public_enquiries p JOIN treatments t ON t.id=p.treatment_id
                ORDER BY p.created_at DESC
                """, (rs, row) -> {
                    Map<String, Object> enquiry = new LinkedHashMap<>();
                    enquiry.put("id", rs.getString("id"));
                    enquiry.put("referenceNumber", rs.getString("reference_number"));
                    enquiry.put("name", rs.getString("patient_name"));
                    enquiry.put("email", rs.getString("email"));
                    enquiry.put("country", rs.getString("country"));
                    enquiry.put("phone", rs.getString("phone"));
                    enquiry.put("treatment", rs.getString("treatment_name"));
                    enquiry.put("preferredCity", rs.getString("preferred_city"));
                    enquiry.put("message", rs.getString("message"));
                    enquiry.put("consultationMethod", rs.getString("consultation_method"));
                    enquiry.put("travelTimeline", rs.getString("travel_timeline"));
                    enquiry.put("sharingConsentGranted", rs.getBoolean("sharing_consent"));
                    enquiry.put("sharingConsentNoticeVersion", rs.getString("sharing_consent_notice_version"));
                    enquiry.put("sharingConsentAt", utcDateTime(rs, "sharing_consent_at"));
                    enquiry.put("consentNoticeVersion", rs.getString("consent_notice_version"));
                    enquiry.put("consentAt", utcDateTime(rs, "processing_consent_at"));
                    enquiry.put("status", rs.getString("status"));
                    enquiry.put("createdAt", utcDateTime(rs, "created_at"));
                    return enquiry;
                });
    }

    @Transactional
    public Map<String, Object> updatePublicEnquiryStatus(
            String id, PublicEnquiryStatusRequest request, MediBridgeIdentity user) {
        if (user == null || !Set.of("ADMIN", "COORDINATOR").contains(user.role())) {
            throw forbidden("ACCESS_DENIED", "Your account cannot update public enquiries.");
        }
        int updated = jdbc.update("UPDATE public_enquiries SET status=? WHERE id=?", request.status(), id);
        if (updated == 0) {
            throw new ApiException(404, "PUBLIC_ENQUIRY_NOT_FOUND", "This public enquiry could not be found.");
        }
        return Map.of("id", id, "status", request.status());
    }

    @Transactional
    public Map<String, Object> uploadDocument(
            String enquiryId, String encodedFilename, String mimeType, byte[] content, MediBridgeIdentity user) {
        requireRole(user, "PATIENT");
        requirePatientOwner(enquiryId, user);
        Map<String, Object> enquiry = requireEnquiry(enquiryId);
        if (!Boolean.TRUE.equals(enquiry.get("processingConsent"))) {
            throw forbidden("CONSENT_WITHDRAWN", "Documents cannot be uploaded after processing consent is withdrawn.");
        }
        if (!"SUBMITTED".equals(enquiry.get("status"))) {
            throw conflict("UPLOAD_WINDOW_CLOSED", "Documents can only be uploaded while the enquiry is newly submitted.");
        }
        if (content == null || content.length == 0) throw badRequest("EMPTY_FILE", "The document is empty.");
        if (content.length > MAX_DOCUMENT_BYTES) throw new ApiException(413, "PAYLOAD_TOO_LARGE", "Document exceeds the 1 MB local limit.");
        String filename = decodeFilename(encodedFilename);
        if (!filename.toLowerCase().endsWith(".txt") || !"text/plain".equalsIgnoreCase(mimeType)) {
            throw new ApiException(415, "UNSUPPORTED_FILE_TYPE", "This local prototype accepts synthetic .txt samples only.");
        }
        if (!java.util.Arrays.equals(content, sampleDocument())) {
            throw new ApiException(415, "SYNTHETIC_SAMPLE_REQUIRED",
                    "Only the packaged synthetic sample document is accepted until secure scanning is configured.");
        }
        Integer documentCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM medical_documents WHERE enquiry_id=?", Integer.class, enquiryId);
        if (documentCount != null && documentCount > 0) {
            throw conflict("DOCUMENT_LIMIT_REACHED", "Only one sample document can be attached to an enquiry.");
        }
        String id = UUID.randomUUID().toString();
        String checksum = sha256(content);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        try {
            jdbc.update("""
                    INSERT INTO medical_documents(id,enquiry_id,original_filename,mime_type,size_bytes,sha256,scan_status,file_content,uploaded_at)
                    VALUES(?,?,?,?,?,?, 'NOT_SCANNED', ?, ?)
                    """, id, enquiryId, filename, "text/plain", content.length, checksum, content, timestamp(now));
        } catch (DuplicateKeyException exception) {
            throw conflict("DOCUMENT_LIMIT_REACHED", "Only one sample document can be attached to an enquiry.");
        }
        audit(enquiryId, (String) enquiry.get("referenceNumber"), "PATIENT", "DOCUMENT_UPLOADED",
                Map.of("documentId", id, "sizeBytes", content.length, "scanStatus", "NOT_SCANNED"));
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("id", id);
        document.put("originalFilename", filename);
        document.put("mimeType", "text/plain");
        document.put("sizeBytes", content.length);
        document.put("sha256", checksum);
        document.put("scanStatus", "NOT_SCANNED");
        document.put("uploadedAt", now);
        document.put("sharedAt", null);
        return Map.of("document", document);
    }

    @Transactional
    public Map<String, Object> grantSharingConsent(String enquiryId, Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "PATIENT");
        requirePatientOwner(enquiryId, user);
        Map<String, Object> enquiry = requireEnquiry(enquiryId);
        if (!"CONSENT_VERIFIED".equals(enquiry.get("status"))
                || !Boolean.TRUE.equals(enquiry.get("processingConsent"))) {
            throw conflict("CONSENT_WINDOW_CLOSED", "Hospital-sharing consent can only be granted after admin review and before assignment.");
        }
        Map<String, Object> referral = referralForEnquiry(enquiryId);
        String referralStatus = (String) referral.get("status");
        if (!Set.of("CONTACTED", "CONSENT_RECEIVED").contains(referralStatus)) {
            throw conflict("CONTACT_REQUIRED", "A coordinator must contact the patient before hospital-specific consent is requested.");
        }
        String hospitalId = requiredString(body, "hospitalId", 50);
        if (!Boolean.TRUE.equals(body.get("granted"))) {
            throw badRequest("CONSENT_REQUIRED", "Explicit hospital-sharing consent must be granted.");
        }
        requireHospital(hospitalId);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String oldHospital = (String) enquiry.get("sharingHospitalId");
        if (Boolean.TRUE.equals(enquiry.get("hospitalSharingConsent"))
                && oldHospital != null && !oldHospital.equals(hospitalId)) {
            jdbc.update("""
                    INSERT INTO sharing_consent_events(id,enquiry_id,patient_user_id,hospital_id,granted,notice_version,occurred_at)
                    VALUES(?,?,?,?,FALSE,'medibridge-1.0',?)
                    """, UUID.randomUUID().toString(), enquiryId, user.id(), oldHospital, timestamp(now));
        }
        jdbc.update("UPDATE enquiries SET sharing_consent=TRUE,sharing_consent_at=?,sharing_hospital_id=? WHERE id=?",
                timestamp(now), hospitalId, enquiryId);
        jdbc.update("""
                INSERT INTO sharing_consent_events(id,enquiry_id,patient_user_id,hospital_id,granted,notice_version,occurred_at)
                VALUES(?,?,?,?,TRUE,'medibridge-1.0',?)
                """, UUID.randomUUID().toString(), enquiryId, user.id(), hospitalId, timestamp(now));
        if ("CONTACTED".equals(referralStatus)) {
            transitionReferral(referral, "CONSENT_RECEIVED", user, "Patient authorized sharing with a named hospital.");
            jdbc.update("""
                    UPDATE referrals SET consent_at=?,consent_notice_version=?,updated_at=? WHERE id=?
                    """, timestamp(now), "medibridge-1.0", timestamp(now), referral.get("id"));
        } else {
            recordReferralEvent((String) referral.get("id"), referralStatus, referralStatus,
                    "HOSPITAL_CONSENT_CHANGED", user, "Patient updated hospital-specific sharing permission.");
            jdbc.update("""
                    UPDATE referrals SET consent_at=?,consent_notice_version=?,updated_at=? WHERE id=?
                    """, timestamp(now), "medibridge-1.0", timestamp(now), referral.get("id"));
        }
        jdbc.update("UPDATE medical_documents SET shared_at=? WHERE enquiry_id=?", timestamp(now), enquiryId);
        audit(enquiryId, (String) enquiry.get("referenceNumber"), "PATIENT", "HOSPITAL_SHARING_CONSENT_GRANTED",
                Map.of("hospitalId", hospitalId));
        List<String> documentIds = jdbc.query("SELECT id FROM medical_documents WHERE enquiry_id=?",
                (rs, row) -> rs.getString("id"), enquiryId);
        for (String documentId : documentIds) {
            audit(enquiryId, (String) enquiry.get("referenceNumber"), "PATIENT", "DOCUMENT_ACCESS_GRANTED",
                    Map.of("documentId", documentId, "hospitalId", hospitalId));
        }
        return Map.of("consent", Map.of("granted", true, "grantedAt", now.toString(), "recipientHospitalId", hospitalId));
    }

    @Transactional
    public Map<String, Object> withdrawConsent(String enquiryId, MediBridgeIdentity user) {
        requireRole(user, "PATIENT");
        requirePatientOwner(enquiryId, user);
        Map<String, Object> enquiry = requireEnquiry(enquiryId);
        String oldHospital = (String) enquiry.get("sharingHospitalId");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (Boolean.TRUE.equals(enquiry.get("hospitalSharingConsent")) && oldHospital != null) {
            jdbc.update("""
                    INSERT INTO sharing_consent_events(id,enquiry_id,patient_user_id,hospital_id,granted,notice_version,occurred_at)
                    VALUES(?,?,?,?,FALSE,'medibridge-1.0',?)
                    """, UUID.randomUUID().toString(), enquiryId, user.id(), oldHospital, timestamp(now));
        }
        jdbc.update("""
                INSERT INTO processing_consent_events(id,enquiry_id,patient_user_id,granted,notice_version,occurred_at)
                VALUES(?,?,?,FALSE,'medibridge-1.0',?)
                """, UUID.randomUUID().toString(), enquiryId, user.id(), timestamp(now));
        jdbc.update("""
                UPDATE enquiries SET processing_consent=FALSE,processing_consent_withdrawn_at=?,
                  sharing_consent=FALSE,sharing_hospital_id=NULL,assigned_hospital_id=NULL WHERE id=?
                """, timestamp(now), enquiryId);
        jdbc.update("UPDATE medical_documents SET shared_at=NULL WHERE enquiry_id=?", enquiryId);
        String oldStatus = (String) enquiry.get("status");
        if (!Set.of("COMPLETED", "CANCELLED", "DECLINED").contains(oldStatus)) {
            jdbc.update("UPDATE enquiries SET status='CANCELLED' WHERE id=? AND status=?", enquiryId, oldStatus);
            history(enquiryId, oldStatus, "CANCELLED", "PATIENT", "Patient withdrew processing consent.");
        }
        Map<String, Object> referral = referralForEnquiry(enquiryId);
        String referralStatus = (String) referral.get("status");
        if (!Set.of("CLOSED", "CANCELLED", "REJECTED").contains(referralStatus)) {
            transitionReferral(referral, "CANCELLED", user, "Patient withdrew consent; referral cancelled and access revoked.");
        }
        audit(enquiryId, (String) enquiry.get("referenceNumber"), "PATIENT", "PROCESSING_CONSENT_WITHDRAWN",
                Map.of("hospitalAccessRevoked", true));
        return Map.of("consent", Map.of("processingGranted", false, "hospitalSharingGranted", false,
                "withdrawnAt", now.toString()));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getEnquiry(String enquiryId, MediBridgeIdentity user) {
        Map<String, Object> enquiry = requireEnquiry(enquiryId);
        authorizeRead(enquiry, user);
        return enquiry(enquiryId);
    }

    @Transactional
    public DocumentDownload downloadDocument(String enquiryId, String documentId, MediBridgeIdentity user) {
        Map<String, Object> enquiry = requireEnquiry(enquiryId);
        authorizeRead(enquiry, user);
        List<String> scanStatuses = jdbc.query("""
                SELECT scan_status FROM medical_documents WHERE id=? AND enquiry_id=?
                """, (rs, row) -> rs.getString(1), documentId, enquiryId);
        if (scanStatuses.isEmpty()) throw new ApiException(404, "NOT_FOUND", "Document was not found.");
        if (!"PATIENT".equals(user.role()) && !"CLEAN".equals(scanStatuses.getFirst())) {
            throw forbidden("DOCUMENT_SCAN_REQUIRED", "Staff document access is blocked until malware scanning is configured and the file is cleared.");
        }
        List<DocumentDownload> rows = jdbc.query("""
                SELECT original_filename,mime_type,file_content FROM medical_documents
                WHERE id=? AND enquiry_id=?
                """, (rs, row) -> new DocumentDownload(
                rs.getString("original_filename"), rs.getString("mime_type"), rs.getBytes("file_content")),
                documentId, enquiryId);
        if (rows.isEmpty()) throw new ApiException(404, "NOT_FOUND", "Document was not found.");
        audit(enquiryId, (String) enquiry.get("referenceNumber"), user.role(), "DOCUMENT_DOWNLOADED",
                Map.of("documentId", documentId));
        return rows.getFirst();
    }

    @Transactional
    public Map<String, Object> action(String enquiryId, String action, Map<String, Object> body, MediBridgeIdentity user) {
        Map<String, Object> enquiry = requireEnquiry(enquiryId);
        Map<String, Object> referral = referralForEnquiry(enquiryId);
        String referralStatus = (String) referral.get("status");
        String status = (String) enquiry.get("status");
        String assigned = (String) enquiry.get("assignedHospitalId");
        String hospitalId = "HOSPITAL".equals(user.role()) ? user.hospitalId()
                : body.get("hospitalId") instanceof String value ? value : "";
        authorizeAction(action, enquiryId, enquiry, user);
        String actor;
        switch (action) {
            case "contact" -> {
                if (!"NEW".equals(referralStatus)) {
                    throw conflict("INVALID_TRANSITION", "Only a new referral can be marked as contacted.");
                }
                transitionReferral(referral, "CONTACTED", user, optionalString(body, "note", 240).isBlank()
                        ? "Patient contacted by the coordination team." : optionalString(body, "note", 240));
                actor = user.role();
            }
            case "assign-coordinator" -> {
                String coordinatorId = requiredString(body, "coordinatorId", 36);
                Integer activeCoordinator = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM user_accounts
                        WHERE id=? AND role='COORDINATOR' AND active=TRUE
                        """, Integer.class, coordinatorId);
                if (activeCoordinator == null || activeCoordinator != 1) {
                    throw badRequest("COORDINATOR_UNAVAILABLE", "Select an active coordinator account.");
                }
                int updated = jdbc.update("""
                        UPDATE referrals SET coordinator_user_id=?,updated_at=? WHERE id=?
                        """, coordinatorId, timestamp(OffsetDateTime.now(ZoneOffset.UTC)), referral.get("id"));
                if (updated != 1) throw conflict("REFERRAL_CHANGED", "The referral changed while assigning a coordinator.");
                recordReferralEvent((String) referral.get("id"), referralStatus, referralStatus,
                        "COORDINATOR_ASSIGNED", user, "Coordinator assignment updated.");
                actor = user.role();
            }
            case "review" -> {
                transition(enquiryId, status, "UNDER_REVIEW", "ADMIN", "Admin started consent and case review.");
                transition(enquiryId, "UNDER_REVIEW", "CONSENT_VERIFIED", "ADMIN", "Processing consent verified.");
                actor = "ADMIN";
            }
            case "assign" -> {
                if (!"CONSENT_VERIFIED".equals(status)) throw conflict("INVALID_TRANSITION", "Verify consent before assigning a hospital.");
                if (!Boolean.TRUE.equals(enquiry.get("hospitalSharingConsent"))
                        || !hospitalId.equals(enquiry.get("sharingHospitalId"))) {
                    throw forbidden("SHARING_CONSENT_REQUIRED", "Patient must grant sharing consent for this hospital before assignment.");
                }
                if (!"CONSENT_RECEIVED".equals(referralStatus)) {
                    throw conflict("SHARING_CONSENT_REQUIRED", "Record explicit, hospital-specific consent before referral.");
                }
                requireHospital(hospitalId);
                jdbc.update("UPDATE enquiries SET assigned_hospital_id=? WHERE id=?", hospitalId, enquiryId);
                OffsetDateTime referredAt = OffsetDateTime.now(ZoneOffset.UTC);
                int referralUpdated = jdbc.update("""
                        UPDATE referrals SET hospital_id=?,status='REFERRED_TO_HOSPITAL',referred_at=?,
                          estimate_status='PENDING',updated_at=? WHERE id=? AND status='CONSENT_RECEIVED'
                        """, hospitalId, timestamp(referredAt), timestamp(referredAt), referral.get("id"));
                if (referralUpdated != 1) throw conflict("REFERRAL_CHANGED", "Referral status changed; reload and try again.");
                recordReferralEvent((String) referral.get("id"), referralStatus, "REFERRED_TO_HOSPITAL",
                        "STATUS_CHANGED", user, "Referral sent to the specifically authorized hospital.");
                transition(enquiryId, status, "SENT_TO_HOSPITAL", "ADMIN", "Assigned to the specifically authorized hospital.");
                actor = "ADMIN";
            }
            case "hospital-review" -> {
                requireAssignedHospital(assigned, hospitalId);
                transitionReferral(referral, "HOSPITAL_REVIEW", user, "Hospital started its review.");
                transition(enquiryId, status, "HOSPITAL_REVIEWING", "HOSPITAL_USER", "Assigned hospital opened the case.");
                actor = "HOSPITAL_USER";
            }
            case "response" -> {
                requireAssignedHospital(assigned, hospitalId);
                if (!"HOSPITAL_REVIEWING".equals(status)) throw conflict("INVALID_TRANSITION", "The hospital must open the assigned case before responding.");
                String text = requiredString(body, "responseText", 2000);
                if (text.length() < 10) throw badRequest("VALIDATION_ERROR", "Hospital response must be 10–2,000 characters.");
                jdbc.update("UPDATE enquiries SET hospital_response=?,response_disclaimer=?,response_issued_at=? WHERE id=?",
                        text, "Illustrative content only. Not a medical opinion or clinical advice.", timestamp(OffsetDateTime.now(ZoneOffset.UTC)), enquiryId);
                transition(enquiryId, status, "OPINION_RECEIVED", "HOSPITAL_USER", "Hospital-authored response received.");
                actor = "HOSPITAL_USER";
            }
            case "estimate" -> {
                requireAssignedHospital(assigned, hospitalId);
                if (!"OPINION_RECEIVED".equals(status)) throw conflict("INVALID_TRANSITION", "A hospital response is required before an estimate.");
                BigDecimal amount;
                try {
                    amount = new BigDecimal(String.valueOf(body.get("amount")));
                } catch (NumberFormatException exception) {
                    throw badRequest("VALIDATION_ERROR", "Enter a valid non-negative amount and three-letter currency code.");
                }
                if (amount.signum() < 0 || amount.precision() > 12 || amount.scale() > 2) {
                    throw badRequest("VALIDATION_ERROR", "Estimate amount must be non-negative with at most two decimal places.");
                }
                String currency = requiredString(body, "currency", 3);
                if (!currency.matches("[A-Z]{3}")) throw badRequest("VALIDATION_ERROR", "Enter a three-letter currency code.");
                String reference = "EST-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                String validUntil = optionalString(body, "validUntil", 10);
                LocalDate validDate = validUntil.isBlank() ? null : parseDate(validUntil);
                jdbc.update("""
                        UPDATE enquiries SET estimate_reference=?,estimate_amount=?,estimate_currency=?,estimate_exclusions=?,
                          estimate_valid_until=?,estimate_issued_at=? WHERE id=?
                        """, reference, amount, currency, optionalString(body, "exclusions", 1000), validDate,
                        timestamp(OffsetDateTime.now(ZoneOffset.UTC)), enquiryId);
                transitionReferral(referral, "ESTIMATE_RECEIVED", user, "Hospital estimate received.");
                jdbc.update("UPDATE referrals SET estimate_status='RECEIVED' WHERE id=?", referral.get("id"));
                transition(enquiryId, status, "ESTIMATE_RECEIVED", "HOSPITAL_USER", "Hospital-issued estimate received.");
                actor = "HOSPITAL_USER";
            }
            case "decision" -> {
                transitionReferral(referral, "PATIENT_DECISION", user, "Estimate presented for patient decision.");
                transition(enquiryId, status, "PATIENT_DECISION_PENDING", "PATIENT", "Estimate presented for patient decision.");
                actor = "PATIENT";
            }
            case "confirm" -> {
                if (!Boolean.TRUE.equals(body.get("confirmed"))) throw badRequest("CONFIRMATION_REQUIRED", "Explicit patient confirmation is required.");
                transition(enquiryId, status, "PATIENT_CONFIRMED", "PATIENT", "Patient confirmed to proceed with coordination.");
                actor = "PATIENT";
            }
            case "appointment" -> {
                String dateTime = requiredString(body, "dateTime", 40);
                OffsetDateTime appointmentAt;
                try {
                    appointmentAt = OffsetDateTime.parse(dateTime);
                } catch (Exception exception) {
                    throw badRequest("VALIDATION_ERROR", "A valid appointment date/time is required.");
                }
                String timeZone = requiredString(body, "timeZone", 80);
                String type = optionalString(body, "type", 80);
                String reference = "APT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                jdbc.update("UPDATE enquiries SET appointment_at=?,appointment_timezone=?,appointment_type=?,appointment_reference=? WHERE id=?",
                        timestamp(appointmentAt), timeZone, type.isBlank() ? "Hospital appointment" : type, reference, enquiryId);
                if (!"TRAVEL_PLANNING".equals(referralStatus)) {
                    transitionReferral(referral, "TRAVEL_PLANNING", user, "Travel planning and appointment coordination started.");
                } else {
                    recordReferralEvent((String) referral.get("id"), referralStatus, referralStatus,
                            "APPOINTMENT_UPDATED", user, "Appointment coordination recorded.");
                }
                transition(enquiryId, status, "APPOINTMENT_PLANNED", "COORDINATOR", "Appointment coordination recorded.");
                actor = "COORDINATOR";
            }
            case "coordination" -> {
                String origin = requiredString(body, "originCity", 100);
                LocalDate requestedDate = parseDate(requiredString(body, "requestedDate", 10));
                jdbc.update("UPDATE enquiries SET coordination_origin=?,coordination_requested_date=?,coordination_status='REQUESTED' WHERE id=?",
                        origin, requestedDate, enquiryId);
                if (!"TRAVEL_PLANNING".equals(referralStatus)) {
                    transitionReferral(referral, "TRAVEL_PLANNING", user, "Travel coordination requested.");
                } else {
                    recordReferralEvent((String) referral.get("id"), referralStatus, referralStatus,
                            "TRAVEL_PLAN_UPDATED", user, "Travel coordination details updated.");
                }
                transition(enquiryId, status, "TRAVEL_COORDINATION", "COORDINATOR", "Travel and local logistics coordination requested.");
                actor = "COORDINATOR";
            }
            case "progress" -> {
                String nextStatus = requiredString(body, "status", 40);
                if (!Set.of("ARRIVED", "TREATMENT_IN_PROGRESS", "COMPLETED").contains(nextStatus)) {
                    throw badRequest("VALIDATION_ERROR", "Progress must be ARRIVED, TREATMENT_IN_PROGRESS, or COMPLETED.");
                }
                transition(enquiryId, status, nextStatus, "COORDINATOR",
                        optionalString(body, "reason", 200).isBlank() ? "Coordination progress update." : optionalString(body, "reason", 200));
                if ("TREATMENT_IN_PROGRESS".equals(nextStatus)) {
                    transitionReferral(referral, "TREATMENT_IN_PROGRESS", user, "Treatment marked in progress by the coordinator.");
                } else if ("COMPLETED".equals(nextStatus)) {
                    transitionReferral(referral, "FOLLOW_UP", user, "Treatment completed; follow-up coordination started.");
                } else {
                    recordReferralEvent((String) referral.get("id"), referralStatus, referralStatus,
                            "ARRIVAL_RECORDED", user, "Patient arrival recorded.");
                }
                if ("COMPLETED".equals(nextStatus)) jdbc.update("UPDATE enquiries SET coordination_status='COMPLETED' WHERE id=?", enquiryId);
                actor = "COORDINATOR";
            }
            case "cancel" -> {
                if (Set.of("COMPLETED", "CANCELLED", "DECLINED").contains(status)) {
                    throw conflict("INVALID_TRANSITION", "A completed or closed enquiry cannot be cancelled.");
                }
                String consentHospital = (String) enquiry.get("sharingHospitalId");
                Timestamp cancelledAt = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
                if (Boolean.TRUE.equals(enquiry.get("processingConsent"))) {
                    jdbc.update("""
                            INSERT INTO processing_consent_events(id,enquiry_id,patient_user_id,granted,notice_version,occurred_at)
                            VALUES(?,?,?,FALSE,'medibridge-1.0',?)
                            """, UUID.randomUUID().toString(), enquiryId, user.id(), cancelledAt);
                }
                if (Boolean.TRUE.equals(enquiry.get("hospitalSharingConsent")) && consentHospital != null) {
                    jdbc.update("""
                            INSERT INTO sharing_consent_events(id,enquiry_id,patient_user_id,hospital_id,granted,notice_version,occurred_at)
                            VALUES(?,?,?,?,FALSE,'medibridge-1.0',?)
                            """, UUID.randomUUID().toString(), enquiryId, user.id(), consentHospital,
                            cancelledAt);
                }
                jdbc.update("""
                        UPDATE enquiries SET processing_consent=FALSE,processing_consent_withdrawn_at=?,
                          sharing_consent=FALSE,sharing_consent_at=NULL,sharing_hospital_id=NULL,assigned_hospital_id=NULL
                        WHERE id=?
                        """, cancelledAt, enquiryId);
                jdbc.update("UPDATE medical_documents SET shared_at=NULL WHERE enquiry_id=?", enquiryId);
                recordStatusChange(enquiryId, status, "CANCELLED", "PATIENT",
                        optionalString(body, "reason", 200).isBlank() ? "Patient cancelled the enquiry." : optionalString(body, "reason", 200));
                if (!Set.of("CLOSED", "CANCELLED", "REJECTED").contains(referralStatus)) {
                    transitionReferral(referral, "CANCELLED", user,
                            optionalString(body, "reason", 200).isBlank() ? "Patient cancelled the referral." : optionalString(body, "reason", 200));
                }
                actor = "PATIENT";
            }
            case "decline" -> {
                if (!Set.of("SENT_TO_HOSPITAL", "HOSPITAL_REVIEWING").contains(status)) {
                    throw conflict("INVALID_TRANSITION", "A hospital can decline only a case it has received.");
                }
                requireAssignedHospital(assigned, hospitalId);
                String patientId = (String) referral.get("patientUserId");
                if (Boolean.TRUE.equals(enquiry.get("hospitalSharingConsent")) && patientId != null) {
                    jdbc.update("""
                            INSERT INTO sharing_consent_events(id,enquiry_id,patient_user_id,hospital_id,granted,notice_version,occurred_at)
                            VALUES(?,?,?,?,FALSE,'medibridge-1.0',?)
                            """, UUID.randomUUID().toString(), enquiryId, patientId, assigned,
                            timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
                }
                jdbc.update("""
                        UPDATE enquiries SET assigned_hospital_id=NULL,sharing_consent=FALSE,
                          sharing_consent_at=NULL,sharing_hospital_id=NULL WHERE id=?
                        """, enquiryId);
                jdbc.update("UPDATE medical_documents SET shared_at=NULL WHERE enquiry_id=?", enquiryId);
                recordStatusChange(enquiryId, status, "DECLINED", "HOSPITAL",
                        optionalString(body, "reason", 200).isBlank() ? "Hospital declined the enquiry." : optionalString(body, "reason", 200));
                transitionReferral(referral, "REJECTED", user,
                        optionalString(body, "reason", 200).isBlank() ? "Hospital declined the referral." : optionalString(body, "reason", 200));
                actor = "HOSPITAL";
            }
            case "hold" -> {
                if (Set.of("COMPLETED", "CANCELLED", "DECLINED", "ON_HOLD").contains(status)) {
                    throw conflict("INVALID_TRANSITION", "This enquiry cannot be put on hold from its current status.");
                }
                transitionReferral(referral, "ON_HOLD", user,
                        optionalString(body, "reason", 200).isBlank() ? "Referral placed on hold." : optionalString(body, "reason", 200));
                recordStatusChange(enquiryId, status, "ON_HOLD", user.role(),
                        optionalString(body, "reason", 200).isBlank() ? "Enquiry placed on hold." : optionalString(body, "reason", 200));
                actor = user.role();
            }
            case "needs-information" -> {
                if (Set.of("COMPLETED", "CANCELLED", "DECLINED", "NEEDS_MORE_INFORMATION").contains(status)) {
                    throw conflict("INVALID_TRANSITION", "This enquiry cannot request more information from its current status.");
                }
                recordStatusChange(enquiryId, status, "NEEDS_MORE_INFORMATION", user.role(),
                        optionalString(body, "reason", 200).isBlank() ? "More information requested." : optionalString(body, "reason", 200));
                recordReferralEvent((String) referral.get("id"), referralStatus, referralStatus,
                        "INFORMATION_REQUESTED", user, optionalString(body, "reason", 200).isBlank()
                                ? "Additional information requested." : optionalString(body, "reason", 200));
                actor = user.role();
            }
            case "resume" -> {
                if (!Set.of("ON_HOLD", "NEEDS_MORE_INFORMATION").contains(status)
                        || !Boolean.TRUE.equals(enquiry.get("processingConsent"))) {
                    throw conflict("INVALID_TRANSITION", "Only an active enquiry on hold or awaiting information can resume.");
                }
                List<String> previousStatuses = jdbc.query("""
                        SELECT previous_status FROM enquiry_status_history
                        WHERE enquiry_id=? AND new_status=? ORDER BY event_order DESC LIMIT 1
                        """, (rs, row) -> rs.getString(1), enquiryId, status);
                if (previousStatuses.isEmpty() || previousStatuses.getFirst() == null) {
                    throw conflict("INVALID_TRANSITION", "The prior workflow status is unavailable.");
                }
                String previousStatus = previousStatuses.getFirst();
                recordStatusChange(enquiryId, status, previousStatus, user.role(), "Enquiry resumed.");
                if ("ON_HOLD".equals(referralStatus)) {
                    List<String> previousReferralStatuses = jdbc.query("""
                            SELECT previous_status FROM referral_history
                            WHERE referral_id=? AND event_type='STATUS_CHANGED' AND new_status='ON_HOLD'
                            ORDER BY occurred_at DESC LIMIT 1
                            """, (rs, row) -> rs.getString(1), referral.get("id"));
                    if (previousReferralStatuses.isEmpty() || previousReferralStatuses.getFirst() == null) {
                        throw conflict("INVALID_TRANSITION", "The prior referral status is unavailable.");
                    }
                    transitionReferral(referral, previousReferralStatuses.getFirst(), user, "Referral resumed.");
                }
                actor = user.role();
            }
            case "reopen" -> {
                if (!"DECLINED".equals(status) || !"REJECTED".equals(referralStatus)
                        || !Boolean.TRUE.equals(enquiry.get("processingConsent"))) {
                    throw conflict("INVALID_TRANSITION", "Only a rejected referral with active processing consent can be reopened.");
                }
                recordStatusChange(enquiryId, status, "CONSENT_VERIFIED", "ADMIN",
                        "Referral reopened for a new hospital-specific consent decision.");
                transitionReferral(referral, "CONTACTED", user,
                        "Patient contact restarted after hospital rejection; new hospital-specific consent is required.");
                actor = "ADMIN";
            }
            case "follow-up" -> {
                if (!"FOLLOW_UP".equals(referralStatus)) {
                    throw conflict("INVALID_TRANSITION", "Follow-up updates are available after treatment completion.");
                }
                recordReferralEvent((String) referral.get("id"), referralStatus, referralStatus,
                        "FOLLOW_UP_UPDATE", user, requiredString(body, "note", 240));
                actor = user.role();
            }
            case "close" -> {
                if (!"FOLLOW_UP".equals(referralStatus)) {
                    throw conflict("INVALID_TRANSITION", "A referral can be closed after follow-up.");
                }
                transitionReferral(referral, "CLOSED", user,
                        optionalString(body, "note", 240).isBlank() ? "Follow-up complete; referral closed." : optionalString(body, "note", 240));
                actor = user.role();
            }
            default -> throw new ApiException(404, "NOT_FOUND", "Workflow action was not found.");
        }
        audit(enquiryId, (String) enquiry.get("referenceNumber"), actor, action.toUpperCase(), Map.of());
        return Map.of("enquiry", enquiry(enquiryId));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> hospitals() {
        return jdbc.query("""
                SELECT id,name,city,country,verification_status,specialties,address,facilities,accreditations,
                  international_patient_department,verified_contact_email,verified_contact_phone,partnership_status
                FROM hospitals
                WHERE verification_status='VERIFIED' AND partnership_status='ACTIVE'
                ORDER BY city,name
                """, hospitalMapper());
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> adminHospitals(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        return jdbc.query("""
                SELECT id,name,city,country,verification_status,specialties,address,facilities,accreditations,
                  international_patient_department,verified_contact_email,verified_contact_phone,partnership_status
                FROM hospitals ORDER BY city,name
                """, hospitalMapper());
    }

    @Transactional
    public Map<String, Object> createHospital(Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String id = "hospital-" + UUID.randomUUID();
        String name = requiredString(body, "name", 180);
        String city = requiredString(body, "city", 100);
        String country = requiredString(body, "country", 80);
        List<String> specialties = requiredStringList(body, "specialties", 30, 100);
        String address = optionalString(body, "address", 500);
        List<String> facilities = optionalStringList(body, "facilities", 40, 100);
        List<String> accreditations = optionalStringList(body, "accreditations", 30, 120);
        boolean internationalDepartment = optionalBoolean(body, "internationalPatientDepartment", false);
        jdbc.update("""
                INSERT INTO hospitals(id,name,city,country,verification_status,specialties,address,facilities,accreditations,
                  international_patient_department,verified_contact_email,verified_contact_phone,partnership_status,updated_at)
                VALUES(?,?,?,?,'PENDING',?,?,?,?,?,'','', 'PENDING',?)
                """, id, name, city, country, writeJsonList(specialties), address, writeJsonList(facilities),
                writeJsonList(accreditations), internationalDepartment, timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
        audit(null, id, user.role(), "HOSPITAL_CREATED", Map.of("hospitalId", id));
        return hospitalAdminRecord(id);
    }

    @Transactional
    public Map<String, Object> updateHospital(String id, Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String name = requiredString(body, "name", 180);
        String city = requiredString(body, "city", 100);
        String country = requiredString(body, "country", 80);
        List<String> specialties = requiredStringList(body, "specialties", 30, 100);
        List<String> facilities = optionalStringList(body, "facilities", 40, 100);
        List<String> accreditations = optionalStringList(body, "accreditations", 30, 120);
        String address = optionalString(body, "address", 500);
        String verificationStatus = requiredString(body, "verificationStatus", 20).toUpperCase();
        String partnershipStatus = requiredString(body, "partnershipStatus", 20).toUpperCase();
        if (!Set.of("PENDING", "VERIFIED", "REJECTED").contains(verificationStatus)
                || !Set.of("PENDING", "ACTIVE", "SUSPENDED", "TERMINATED").contains(partnershipStatus)) {
            throw badRequest("VALIDATION_ERROR", "Hospital verification or partnership status is invalid.");
        }
        String contactEmail = optionalString(body, "verifiedContactEmail", 254).toLowerCase(java.util.Locale.ROOT);
        String contactPhone = optionalString(body, "verifiedContactPhone", 40);
        if (!contactEmail.isBlank() && !contactEmail.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw badRequest("VALIDATION_ERROR", "Enter a valid verified hospital contact email.");
        }
        if ("VERIFIED".equals(verificationStatus) && contactEmail.isBlank() && contactPhone.isBlank()) {
            throw badRequest("VERIFIED_CONTACT_REQUIRED", "A verified hospital needs a verified contact email or phone.");
        }
        int updated = jdbc.update("""
                UPDATE hospitals SET name=?,city=?,country=?,specialties=?,address=?,facilities=?,accreditations=?,
                  international_patient_department=?,verified_contact_email=?,verified_contact_phone=?,
                  verification_status=?,partnership_status=?,updated_at=? WHERE id=?
                """, name, city, country, writeJsonList(specialties), address, writeJsonList(facilities),
                writeJsonList(accreditations), optionalBoolean(body, "internationalPatientDepartment", false),
                contactEmail, contactPhone, verificationStatus, partnershipStatus,
                timestamp(OffsetDateTime.now(ZoneOffset.UTC)), id);
        if (updated == 0) throw new ApiException(404, "HOSPITAL_NOT_FOUND", "Hospital record was not found.");
        audit(null, id, user.role(), "HOSPITAL_UPDATED",
                Map.of("verificationStatus", verificationStatus, "partnershipStatus", partnershipStatus));
        return hospitalAdminRecord(id);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> hospital(String id) {
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT id,name,city,country,verification_status,specialties,address,facilities,accreditations,
                  international_patient_department,verified_contact_email,verified_contact_phone,partnership_status
                FROM hospitals WHERE id=? AND verification_status='VERIFIED' AND partnership_status='ACTIVE'
                """, hospitalMapper(), id);
        if (rows.isEmpty()) throw new ApiException(404, "HOSPITAL_NOT_FOUND", "Verified hospital profile was not found.");
        return rows.getFirst();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> treatments() {
        return jdbc.query("""
                SELECT id,name,category,description FROM treatments
                WHERE active=TRUE AND publication_status='PUBLISHED' ORDER BY name
                """, treatmentMapper());
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> adminTreatments(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        return jdbc.query("""
                SELECT id,name,category,description,publication_status,active FROM treatments ORDER BY name
                """, (rs, row) -> Map.of(
                "id", rs.getString("id"), "name", rs.getString("name"), "category", rs.getString("category"),
                "description", rs.getString("description"), "publicationStatus", rs.getString("publication_status"),
                "active", rs.getBoolean("active")));
    }

    @Transactional
    public Map<String, Object> createTreatment(Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String id = "treatment-" + UUID.randomUUID().toString().substring(0, 18);
        jdbc.update("""
                INSERT INTO treatments(id,name,category,description,publication_status,active,updated_at)
                VALUES(?,?,?,?,'DRAFT',TRUE,?)
                """, id, requiredString(body, "name", 160), requiredString(body, "category", 100),
                optionalString(body, "description", 2000), timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
        audit(null, id, user.role(), "TREATMENT_CREATED", Map.of("treatmentId", id, "publicationStatus", "DRAFT"));
        return treatmentAdminRecord(id);
    }

    @Transactional
    public Map<String, Object> updateTreatment(String id, Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String publicationStatus = requiredString(body, "publicationStatus", 20).toUpperCase();
        if (!Set.of("DRAFT", "PUBLISHED", "ARCHIVED").contains(publicationStatus)) {
            throw badRequest("VALIDATION_ERROR", "Treatment publication status must be DRAFT, PUBLISHED, or ARCHIVED.");
        }
        int updated = jdbc.update("""
                UPDATE treatments SET name=?,category=?,description=?,publication_status=?,active=?,updated_at=?
                WHERE id=?
                """, requiredString(body, "name", 160), requiredString(body, "category", 100),
                optionalString(body, "description", 2000), publicationStatus,
                optionalBoolean(body, "active", true), timestamp(OffsetDateTime.now(ZoneOffset.UTC)), id);
        if (updated == 0) throw new ApiException(404, "TREATMENT_NOT_FOUND", "Treatment record was not found.");
        audit(null, id, user.role(), "TREATMENT_UPDATED", Map.of("publicationStatus", publicationStatus));
        return treatmentAdminRecord(id);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> adminContentPages(MediBridgeIdentity user) {
        requireRole(user, "ADMIN", "CONTENT_MANAGER");
        return jdbc.query("""
                SELECT id,slug,title,summary,body,seo_title,seo_description,content_type,publication_status,updated_at
                FROM content_pages ORDER BY content_type,slug
                """, contentPageMapper());
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> publicContentPages(String contentType) {
        String type = contentType == null || contentType.isBlank() ? "" : contentType.toUpperCase();
        if (!type.isBlank() && !Set.of("PAGE", "COUNTRY_GUIDE").contains(type)) {
            throw badRequest("VALIDATION_ERROR", "Content type is invalid.");
        }
        String sql = type.isBlank()
                ? "SELECT id,slug,title,summary,body,seo_title,seo_description,content_type,publication_status,updated_at FROM content_pages WHERE publication_status='PUBLISHED' ORDER BY slug"
                : "SELECT id,slug,title,summary,body,seo_title,seo_description,content_type,publication_status,updated_at FROM content_pages WHERE publication_status='PUBLISHED' AND content_type=? ORDER BY slug";
        return type.isBlank() ? jdbc.query(sql, contentPageMapper()) : jdbc.query(sql, contentPageMapper(), type);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> publicContentPage(String slug) {
        List<Map<String, Object>> pages = jdbc.query("""
                SELECT id,slug,title,summary,body,seo_title,seo_description,content_type,publication_status,updated_at
                FROM content_pages WHERE slug=? AND publication_status='PUBLISHED'
                """, contentPageMapper(), slug);
        if (pages.isEmpty()) throw new ApiException(404, "CONTENT_NOT_FOUND", "Published content page was not found.");
        return pages.getFirst();
    }

    @Transactional
    public Map<String, Object> createContentPage(Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN", "CONTENT_MANAGER");
        String slug = requiredString(body, "slug", 100).toLowerCase(java.util.Locale.ROOT);
        validateSlug(slug);
        String contentType = requiredString(body, "contentType", 20).toUpperCase();
        String publicationStatus = optionalString(body, "publicationStatus", 20).isBlank()
                ? "DRAFT" : requiredString(body, "publicationStatus", 20).toUpperCase();
        validateContentState(contentType, publicationStatus);
        String id = UUID.randomUUID().toString();
        Timestamp now = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
        jdbc.update("""
                INSERT INTO content_pages(id,slug,title,summary,body,seo_title,seo_description,content_type,
                  publication_status,updated_by,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, slug, requiredString(body, "title", 180), requiredString(body, "summary", 500),
                requiredString(body, "body", 20000), optionalString(body, "seoTitle", 180),
                optionalString(body, "seoDescription", 320), contentType, publicationStatus, user.id(), now, now);
        audit(null, slug, user.role(), "CONTENT_PAGE_CREATED",
                Map.of("contentType", contentType, "publicationStatus", publicationStatus));
        return contentPageById(id);
    }

    @Transactional
    public Map<String, Object> updateContentPage(String id, Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN", "CONTENT_MANAGER");
        String slug = requiredString(body, "slug", 100).toLowerCase(java.util.Locale.ROOT);
        validateSlug(slug);
        String contentType = requiredString(body, "contentType", 20).toUpperCase();
        String publicationStatus = requiredString(body, "publicationStatus", 20).toUpperCase();
        validateContentState(contentType, publicationStatus);
        int updated = jdbc.update("""
                UPDATE content_pages SET slug=?,title=?,summary=?,body=?,seo_title=?,seo_description=?,
                  content_type=?,publication_status=?,updated_by=?,updated_at=? WHERE id=?
                """, slug, requiredString(body, "title", 180), requiredString(body, "summary", 500),
                requiredString(body, "body", 20000), optionalString(body, "seoTitle", 180),
                optionalString(body, "seoDescription", 320), contentType, publicationStatus, user.id(),
                timestamp(OffsetDateTime.now(ZoneOffset.UTC)), id);
        if (updated == 0) throw new ApiException(404, "CONTENT_NOT_FOUND", "Content page was not found.");
        audit(null, slug, user.role(), "CONTENT_PAGE_UPDATED",
                Map.of("contentType", contentType, "publicationStatus", publicationStatus));
        return contentPageById(id);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> coordinators(MediBridgeIdentity user) {
        requireRole(user, "ADMIN", "COORDINATOR");
        return jdbc.query("""
                SELECT id,email FROM user_accounts
                WHERE role='COORDINATOR' AND active=TRUE ORDER BY email
                """, (rs, row) -> Map.of("id", rs.getString("id"), "email", rs.getString("email")));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> adminUsers(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        return jdbc.query("""
                SELECT id,email,role,hospital_id,active,created_at FROM user_accounts
                WHERE role<>'PATIENT' ORDER BY role,email
                """, (rs, row) -> {
            Map<String, Object> account = new LinkedHashMap<>();
            account.put("id", rs.getString("id"));
            account.put("email", rs.getString("email"));
            account.put("role", rs.getString("role"));
            account.put("hospitalId", rs.getString("hospital_id"));
            account.put("active", rs.getBoolean("active"));
            account.put("createdAt", utcDateTime(rs, "created_at"));
            return account;
        });
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> adminPatients(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        return jdbc.query("""
                SELECT u.id,u.email,u.created_at,
                  (SELECT COUNT(*) FROM enquiries e WHERE e.owner_user_id=u.id) AS enquiry_count,
                  (SELECT COUNT(*) FROM home_healthcare_requests h WHERE h.patient_user_id=u.id) AS healthcare_request_count,
                  EXISTS(SELECT 1 FROM privacy_deletion_requests d
                    WHERE d.patient_user_id=u.id AND d.status='REQUESTED') AS deletion_pending
                FROM user_accounts u WHERE u.role='PATIENT' ORDER BY u.created_at DESC
                """, (rs, row) -> Map.of(
                "id", rs.getString("id"),
                "email", rs.getString("email"),
                "createdAt", utcDateTime(rs, "created_at"),
                "enquiryCount", rs.getLong("enquiry_count"),
                "homeHealthcareRequestCount", rs.getLong("healthcare_request_count"),
                "deletionPending", rs.getBoolean("deletion_pending")));
    }

    @Transactional
    public Map<String, Object> updateStaffAccount(String id, Map<String, Object> body, MediBridgeIdentity actor) {
        requireRole(actor, "ADMIN");
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT id,email,role,hospital_id,active FROM user_accounts WHERE id=?
                """, (rs, row) -> Map.of(
                "id", rs.getString("id"), "email", rs.getString("email"), "role", rs.getString("role"),
                "hospitalId", rs.getString("hospital_id") == null ? "" : rs.getString("hospital_id"),
                "active", rs.getBoolean("active")), id);
        if (rows.isEmpty()) throw new ApiException(404, "ACCOUNT_NOT_FOUND", "Staff account was not found.");
        Map<String, Object> current = rows.getFirst();
        if ("PATIENT".equals(current.get("role"))) throw forbidden("ACCOUNT_ROLE_PROTECTED", "Patient accounts cannot be managed as staff accounts.");
        String role = body.containsKey("role")
                ? requiredString(body, "role", 20).toUpperCase() : (String) current.get("role");
        if (!Set.of("ADMIN", "HOSPITAL", "COORDINATOR", "CONTENT_MANAGER").contains(role)) {
            throw badRequest("VALIDATION_ERROR", "Select an allowed staff role.");
        }
        boolean active = optionalBoolean(body, "active", (Boolean) current.get("active"));
        if (actor.id().equals(id) && (!active || !"ADMIN".equals(role))) {
            throw conflict("SELF_LOCKOUT", "An administrator cannot disable or demote their own active account.");
        }
        if ("ADMIN".equals(current.get("role")) && (!active || !"ADMIN".equals(role))) {
            Integer otherActiveAdmins = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM user_accounts WHERE role='ADMIN' AND active=TRUE AND id<>?
                    """, Integer.class, id);
            if (otherActiveAdmins == null || otherActiveAdmins == 0) {
                throw conflict("LAST_ADMIN_REQUIRED", "At least one active administrator account must remain.");
            }
        }
        String hospitalId = null;
        if ("HOSPITAL".equals(role)) {
            hospitalId = optionalString(body, "hospitalId", 50);
            if (hospitalId.isBlank()) hospitalId = (String) current.get("hospitalId");
            if (hospitalId.isBlank() || jdbc.queryForList("""
                    SELECT id FROM hospitals WHERE id=? AND verification_status='VERIFIED' AND partnership_status='ACTIVE'
                    """, hospitalId).isEmpty()) {
                throw badRequest("VALIDATION_ERROR", "Hospital staff must be linked to an active verified hospital.");
            }
        }
        jdbc.update("UPDATE user_accounts SET role=?,hospital_id=?,active=? WHERE id=?", role, hospitalId, active, id);
        audit(null, null, actor.role(), "STAFF_ACCOUNT_UPDATED",
                Map.of("accountId", id, "role", role, "active", active));
        return Map.of("id", id, "email", current.get("email"), "role", role,
                "hospitalId", hospitalId == null ? "" : hospitalId, "active", active);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> adminReports(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        return Map.of(
                "referralsByStatus", countBy("SELECT status,COUNT(*) AS total FROM referrals GROUP BY status"),
                "enquiriesByStatus", countBy("SELECT status,COUNT(*) AS total FROM enquiries GROUP BY status"),
                "homeHealthcareByStatus", countBy("SELECT status,COUNT(*) AS total FROM home_healthcare_requests GROUP BY status"),
                "publicEnquiriesByStatus", countBy("SELECT status,COUNT(*) AS total FROM public_enquiries GROUP BY status"),
                "verifiedHospitals", jdbc.queryForObject("""
                        SELECT COUNT(*) FROM hospitals WHERE verification_status='VERIFIED' AND partnership_status='ACTIVE'
                        """, Integer.class),
                "publishedTreatments", jdbc.queryForObject("""
                        SELECT COUNT(*) FROM treatments WHERE active=TRUE AND publication_status='PUBLISHED'
                        """, Integer.class));
    }

    @Transactional
    public Map<String, Object> requestAccountDeletion(MediBridgeIdentity user) {
        requireRole(user, "PATIENT");
        List<Map<String, Object>> pending = jdbc.query("""
                SELECT id,status FROM privacy_deletion_requests
                WHERE patient_user_id=? AND status='REQUESTED' ORDER BY requested_at DESC LIMIT 1
                """, (rs, row) -> Map.of("id", rs.getString("id"), "status", rs.getString("status")), user.id());
        if (!pending.isEmpty()) return Map.of("request", pending.getFirst(), "duplicate", true);
        String id = UUID.randomUUID().toString();
        String emailHash = sha256(user.email().trim().toLowerCase(java.util.Locale.ROOT)
                .getBytes(StandardCharsets.UTF_8));
        try {
            jdbc.update("""
                    INSERT INTO privacy_deletion_requests(id,patient_user_id,subject_email_hash,status,requested_at)
                    VALUES(?,?,?,'REQUESTED',?)
                    """, id, user.id(), emailHash, timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
        } catch (DuplicateKeyException exception) {
            List<Map<String, Object>> concurrent = jdbc.query("""
                    SELECT id,status FROM privacy_deletion_requests
                    WHERE patient_user_id=? AND status='REQUESTED' ORDER BY requested_at DESC LIMIT 1
                    """, (rs, row) -> Map.of("id", rs.getString("id"), "status", rs.getString("status")), user.id());
            if (concurrent.isEmpty()) throw exception;
            return Map.of("request", concurrent.getFirst(), "duplicate", true);
        }
        audit(null, null, user.role(), "PRIVACY_DELETION_REQUESTED", Map.of("requestId", id));
        return Map.of("request", Map.of("id", id, "status", "REQUESTED"), "duplicate", false);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> deletionRequests(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        return jdbc.query("""
                SELECT d.id,d.patient_user_id,u.email,d.status,d.requested_at,d.reviewed_at,
                  r.email AS reviewer_email,d.review_note
                FROM privacy_deletion_requests d
                LEFT JOIN user_accounts u ON u.id=d.patient_user_id
                LEFT JOIN user_accounts r ON r.id=d.reviewer_user_id
                ORDER BY d.requested_at DESC
                """, (rs, row) -> {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("id", rs.getString("id"));
            request.put("patientEmail", maskEmail(rs.getString("email")));
            request.put("status", rs.getString("status"));
            request.put("requestedAt", utcDateTime(rs, "requested_at"));
            request.put("reviewedAt", utcDateTime(rs, "reviewed_at"));
            request.put("reviewerEmail", rs.getString("reviewer_email"));
            request.put("reviewNote", rs.getString("review_note"));
            return request;
        });
    }

    @Transactional
    public Map<String, Object> reviewDeletionRequest(
            String requestId, Map<String, Object> body, MediBridgeIdentity reviewer) {
        requireRole(reviewer, "ADMIN");
        String decision = requiredString(body, "status", 20).toUpperCase();
        if (!Set.of("REJECTED", "COMPLETED").contains(decision)) {
            throw badRequest("VALIDATION_ERROR", "Deletion request status must be REJECTED or COMPLETED.");
        }
        String note = optionalString(body, "note", 500);
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT d.patient_user_id,d.status,u.email FROM privacy_deletion_requests d
                LEFT JOIN user_accounts u ON u.id=d.patient_user_id WHERE d.id=? FOR UPDATE
                """, (rs, row) -> {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("patientId", rs.getString("patient_user_id"));
            result.put("status", rs.getString("status"));
            result.put("email", rs.getString("email"));
            return result;
        }, requestId);
        if (rows.isEmpty()) throw new ApiException(404, "DELETION_REQUEST_NOT_FOUND", "Privacy request was not found.");
        Map<String, Object> request = rows.getFirst();
        if (!"REQUESTED".equals(request.get("status")) || request.get("patientId") == null
                || request.get("email") == null) {
            throw conflict("DELETION_REQUEST_CLOSED", "This privacy request is no longer awaiting review.");
        }
        String patientId = (String) request.get("patientId");
        String email = (String) request.get("email");
        Timestamp reviewedAt = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
        if ("REJECTED".equals(decision)) {
            int updated = jdbc.update("""
                    UPDATE privacy_deletion_requests SET status='REJECTED',reviewed_at=?,reviewer_user_id=?,review_note=?
                    WHERE id=? AND status='REQUESTED'
                    """, reviewedAt, reviewer.id(), note, requestId);
            if (updated != 1) throw conflict("DELETION_REQUEST_CLOSED", "This privacy request is no longer awaiting review.");
            audit(null, null, reviewer.role(), "PRIVACY_DELETION_REJECTED", Map.of("requestId", requestId));
            return Map.of("id", requestId, "status", "REJECTED");
        }
        int updated = jdbc.update("""
                UPDATE privacy_deletion_requests SET status='COMPLETED',reviewed_at=?,reviewer_user_id=?,review_note=?
                WHERE id=? AND status='REQUESTED'
                """, reviewedAt, reviewer.id(), note, requestId);
        if (updated != 1) throw conflict("DELETION_REQUEST_CLOSED", "This privacy request is no longer awaiting review.");
        jdbc.update("DELETE FROM audit_events WHERE enquiry_id IN (SELECT id FROM enquiries WHERE owner_user_id=?)", patientId);
        jdbc.update("""
                DELETE FROM audit_events WHERE reference_number IN (
                  SELECT reference_number FROM home_healthcare_requests WHERE patient_user_id=?)
                """, patientId);
        jdbc.update("DELETE FROM home_healthcare_requests WHERE patient_user_id=?", patientId);
        jdbc.update("""
                DELETE FROM audit_events WHERE reference_number IN (
                  SELECT reference_number FROM public_enquiries WHERE LOWER(email)=LOWER(?))
                """, email);
        jdbc.update("DELETE FROM public_enquiries WHERE LOWER(email)=LOWER(?)", email);
        jdbc.update("DELETE FROM enquiries WHERE owner_user_id=?", patientId);
        jdbc.update("DELETE FROM user_accounts WHERE id=? AND role='PATIENT'", patientId);
        audit(null, null, reviewer.role(), "PRIVACY_DELETION_COMPLETED",
                Map.of("requestId", requestId, "personalDataErased", true));
        return Map.of("id", requestId, "status", "COMPLETED");
    }

    @Transactional(readOnly = true)
    public Map<String, Object> retentionPolicy(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT retention_days,enabled,updated_at FROM data_retention_policy WHERE id=1
                """, (rs, row) -> Map.of(
                "retentionDays", rs.getInt("retention_days"),
                "enabled", rs.getBoolean("enabled"),
                "updatedAt", utcDateTime(rs, "updated_at")));
        return rows.isEmpty()
                ? Map.of("configured", false, "enabled", false)
                : Map.of("configured", true, "policy", rows.getFirst());
    }

    @Transactional
    public Map<String, Object> updateRetentionPolicy(Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        int retentionDays = integerValue(body, "retentionDays", 30, 3650);
        boolean enabled = optionalBoolean(body, "enabled", false);
        Timestamp now = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
        jdbc.update("""
                INSERT INTO data_retention_policy(id,retention_days,enabled,updated_by,updated_at)
                VALUES(1,?,?,?,?)
                ON DUPLICATE KEY UPDATE retention_days=VALUES(retention_days),enabled=VALUES(enabled),
                  updated_by=VALUES(updated_by),updated_at=VALUES(updated_at)
                """, retentionDays, enabled, user.id(), now);
        audit(null, null, user.role(), "RETENTION_POLICY_UPDATED",
                Map.of("retentionDays", retentionDays, "enabled", enabled));
        return Map.of("configured", true, "retentionDays", retentionDays, "enabled", enabled);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> retentionRuns(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        return jdbc.query("""
                SELECT id,started_at,completed_at,deleted_enquiries,deleted_public_enquiries,
                  deleted_home_healthcare_requests,policy_days
                FROM retention_job_runs ORDER BY completed_at DESC LIMIT 50
                """, (rs, row) -> Map.of(
                "id", rs.getString("id"),
                "startedAt", utcDateTime(rs, "started_at"),
                "completedAt", utcDateTime(rs, "completed_at"),
                "deletedEnquiries", rs.getInt("deleted_enquiries"),
                "deletedPublicEnquiries", rs.getInt("deleted_public_enquiries"),
                "deletedHomeHealthcareRequests", rs.getInt("deleted_home_healthcare_requests"),
                "policyDays", rs.getInt("policy_days")));
    }

    @Transactional
    public Map<String, Object> runRetentionSweep() {
        List<Map<String, Object>> policies = jdbc.query("""
                SELECT retention_days,enabled FROM data_retention_policy WHERE id=1
                """, (rs, row) -> Map.of("retentionDays", rs.getInt("retention_days"), "enabled", rs.getBoolean("enabled")));
        if (policies.isEmpty() || !Boolean.TRUE.equals(policies.getFirst().get("enabled"))) {
            return Map.of("configured", !policies.isEmpty(), "enabled", false, "deletedEnquiries", 0,
                    "deletedPublicEnquiries", 0, "deletedHomeHealthcareRequests", 0);
        }
        int retentionDays = (Integer) policies.getFirst().get("retentionDays");
        Timestamp startedAt = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
        Timestamp cutoff = timestamp(OffsetDateTime.now(ZoneOffset.UTC).minusDays(retentionDays));
        List<String> eligibleEnquiries = jdbc.query("""
                SELECT e.id FROM enquiries e JOIN referrals r ON r.enquiry_id=e.id
                WHERE e.created_at<? AND e.status IN ('COMPLETED','CANCELLED','DECLINED')
                  AND r.status IN ('CLOSED','CANCELLED','REJECTED')
                FOR UPDATE
                """, (rs, row) -> rs.getString("id"), cutoff);
        for (String enquiryId : eligibleEnquiries) {
            jdbc.update("DELETE FROM audit_events WHERE enquiry_id=?", enquiryId);
            jdbc.update("DELETE FROM enquiries WHERE id=?", enquiryId);
        }
        List<Map<String, String>> oldPublicEnquiries = jdbc.query("""
                SELECT id,reference_number FROM public_enquiries WHERE status='CLOSED' AND created_at<? FOR UPDATE
                """, (rs, row) -> Map.of("id", rs.getString("id"), "referenceNumber", rs.getString("reference_number")), cutoff);
        for (Map<String, String> row : oldPublicEnquiries) {
            jdbc.update("DELETE FROM audit_events WHERE reference_number=?", row.get("referenceNumber"));
            jdbc.update("DELETE FROM public_enquiries WHERE id=? AND status='CLOSED'", row.get("id"));
        }
        List<Map<String, String>> oldHealthcareRequests = jdbc.query("""
                SELECT id,reference_number FROM home_healthcare_requests
                WHERE status IN ('COMPLETED','CANCELLED','DECLINED') AND created_at<? FOR UPDATE
                """, (rs, row) -> Map.of("id", rs.getString("id"), "referenceNumber", rs.getString("reference_number")), cutoff);
        for (Map<String, String> row : oldHealthcareRequests) {
            jdbc.update("DELETE FROM audit_events WHERE reference_number=?", row.get("referenceNumber"));
            jdbc.update("DELETE FROM home_healthcare_requests WHERE id=?", row.get("id"));
        }
        int deletedEnquiries = eligibleEnquiries.size();
        int deletedPublicEnquiries = oldPublicEnquiries.size();
        int deletedHomeRequests = oldHealthcareRequests.size();
        Timestamp completedAt = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
        String runId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO retention_job_runs(id,started_at,completed_at,deleted_enquiries,
                  deleted_public_enquiries,deleted_home_healthcare_requests,policy_days)
                VALUES(?,?,?,?,?,?,?)
                """, runId, startedAt, completedAt, deletedEnquiries, deletedPublicEnquiries,
                deletedHomeRequests, retentionDays);
        audit(null, null, "SYSTEM", "RETENTION_SWEEP_COMPLETED",
                Map.of("runId", runId, "deletedEnquiries", deletedEnquiries,
                        "deletedPublicEnquiries", deletedPublicEnquiries,
                        "deletedHomeHealthcareRequests", deletedHomeRequests));
        return Map.of("configured", true, "enabled", true, "runId", runId,
                "deletedEnquiries", deletedEnquiries, "deletedPublicEnquiries", deletedPublicEnquiries,
                "deletedHomeHealthcareRequests", deletedHomeRequests);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> doctors() {
        return jdbc.query("""
                SELECT d.id,d.full_name,d.qualifications,d.specialty,d.experience_years,d.hospital_id,d.languages,d.consultation_availability
                FROM doctors d JOIN hospitals h ON h.id=d.hospital_id
                WHERE d.credential_status='VERIFIED' AND d.publication_consent=TRUE
                  AND h.verification_status='VERIFIED' AND h.partnership_status='ACTIVE'
                ORDER BY d.full_name
                """, doctorMapper());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> doctor(String id) {
        List<Map<String, Object>> doctors = jdbc.query("""
                SELECT d.id,d.full_name,d.qualifications,d.specialty,d.experience_years,d.hospital_id,d.languages,d.consultation_availability
                FROM doctors d JOIN hospitals h ON h.id=d.hospital_id
                WHERE d.id=? AND d.credential_status='VERIFIED' AND d.publication_consent=TRUE
                  AND h.verification_status='VERIFIED' AND h.partnership_status='ACTIVE'
                """, doctorMapper(), id);
        if (doctors.isEmpty()) throw new ApiException(404, "DOCTOR_NOT_FOUND", "Verified doctor profile was not found.");
        return doctors.getFirst();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> doctorRecordsForAdmin(MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        return jdbc.query("""
                SELECT id,full_name,qualifications,specialty,experience_years,hospital_id,languages,
                  consultation_availability,credential_status,publication_consent
                FROM doctors ORDER BY created_at DESC
                """, (rs, row) -> Map.of(
                "id", rs.getString("id"),
                "name", rs.getString("full_name"),
                "qualifications", rs.getString("qualifications"),
                "specialty", rs.getString("specialty"),
                "experienceYears", rs.getInt("experience_years"),
                "hospitalId", rs.getString("hospital_id"),
                "languages", readJsonList(rs.getString("languages")),
                "consultationAvailability", rs.getString("consultation_availability"),
                "credentialStatus", rs.getString("credential_status"),
                "publicationConsent", rs.getBoolean("publication_consent")));
    }

    @Transactional
    public Map<String, Object> createDoctor(Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String name = requiredString(body, "name", 180);
        String qualifications = requiredString(body, "qualifications", 500);
        String specialty = requiredString(body, "specialty", 120);
        int experience = integerValue(body, "experienceYears", 0, 80);
        String hospitalId = requiredString(body, "hospitalId", 50);
        requireHospital(hospitalId);
        List<String> languages = stringList(body.get("languages"), 12, 60);
        boolean publicationConsent = Boolean.TRUE.equals(body.get("publicationConsent"));
        String id = UUID.randomUUID().toString();
        Timestamp now = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
        jdbc.update("""
                INSERT INTO doctors(id,full_name,qualifications,specialty,experience_years,hospital_id,languages,
                  consultation_availability,credential_status,publication_consent,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,?,'PENDING',?,?,?)
                """, id, name, qualifications, specialty, experience, hospitalId, writeJsonList(languages),
                optionalString(body, "consultationAvailability", 500), publicationConsent, now, now);
        audit(null, null, user.role(), "DOCTOR_PROFILE_CREATED", Map.of("doctorId", id, "credentialStatus", "PENDING"));
        return Map.of("id", id, "credentialStatus", "PENDING", "publicationConsent", publicationConsent);
    }

    @Transactional
    public Map<String, Object> updateDoctor(String id, Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String name = requiredString(body, "name", 180);
        String qualifications = requiredString(body, "qualifications", 500);
        String specialty = requiredString(body, "specialty", 120);
        int experience = integerValue(body, "experienceYears", 0, 80);
        String hospitalId = requiredString(body, "hospitalId", 50);
        requireHospital(hospitalId);
        List<String> languages = stringList(body.get("languages"), 12, 60);
        int updated = jdbc.update("""
                UPDATE doctors SET full_name=?,qualifications=?,specialty=?,experience_years=?,hospital_id=?,
                  languages=?,consultation_availability=?,credential_status='PENDING',publication_consent=FALSE,
                  updated_at=? WHERE id=?
                """, name, qualifications, specialty, experience, hospitalId, writeJsonList(languages),
                optionalString(body, "consultationAvailability", 500),
                timestamp(OffsetDateTime.now(ZoneOffset.UTC)), id);
        if (updated == 0) throw new ApiException(404, "DOCTOR_NOT_FOUND", "Doctor profile was not found.");
        audit(null, null, user.role(), "DOCTOR_PROFILE_UPDATED",
                Map.of("doctorId", id, "credentialStatus", "PENDING", "publicationConsent", false));
        return Map.of("id", id, "credentialStatus", "PENDING", "publicationConsent", false);
    }

    @Transactional
    public Map<String, Object> updateDoctorVerification(String id, Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String status = requiredString(body, "credentialStatus", 20).toUpperCase();
        if (!Set.of("VERIFIED", "REJECTED", "PENDING").contains(status)) {
            throw badRequest("VALIDATION_ERROR", "Credential status must be VERIFIED, REJECTED, or PENDING.");
        }
        Boolean consent = body.get("publicationConsent") instanceof Boolean value ? value : null;
        if ("VERIFIED".equals(status) && !Boolean.TRUE.equals(consent)) {
            throw badRequest("PUBLICATION_CONSENT_REQUIRED", "Verified profiles require explicit publication permission.");
        }
        int updated = jdbc.update("""
                UPDATE doctors SET credential_status=?,publication_consent=COALESCE(?,publication_consent),updated_at=?
                WHERE id=?
                """, status, consent, timestamp(OffsetDateTime.now(ZoneOffset.UTC)), id);
        if (updated == 0) throw new ApiException(404, "DOCTOR_NOT_FOUND", "Doctor profile was not found.");
        audit(null, null, user.role(), "DOCTOR_CREDENTIAL_STATUS_UPDATED",
                Map.of("doctorId", id, "credentialStatus", status));
        return Map.of("id", id, "credentialStatus", status);
    }

    @Transactional
    public Map<String, Object> createHealthcareRequest(Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "PATIENT");
        if (!Boolean.TRUE.equals(body.get("consentToProcess"))) {
            throw badRequest("CONSENT_REQUIRED", "Consent to process this booking request is required.");
        }
        String serviceType = requiredString(body, "serviceType", 40).toUpperCase();
        if (!HOME_HEALTHCARE_SERVICES.contains(serviceType)) {
            throw badRequest("VALIDATION_ERROR", "Select an available home healthcare service.");
        }
        String city = requiredString(body, "city", 100);
        String message = optionalString(body, "message", 1000);
        String requestedDate = optionalString(body, "preferredDate", 10);
        LocalDate date = requestedDate.isBlank() ? null : parseDate(requestedDate);
        String id = UUID.randomUUID().toString();
        String reference = "HC-" + LocalDate.now(ZoneOffset.UTC).getYear() + "-"
                + id.substring(0, 8).toUpperCase();
        Timestamp now = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
        jdbc.update("""
                INSERT INTO home_healthcare_requests(id,reference_number,patient_user_id,service_type,city,preferred_date,
                  message,processing_consent,consent_notice_version,consent_at,status,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,TRUE,'home-healthcare-v1',?,'REQUESTED',?,?)
                """, id, reference, user.id(), serviceType, city, date, message, now, now, now);
        healthcareHistory(id, null, "REQUESTED", user.role(), "Booking request submitted.");
        audit(null, reference, user.role(), "HOME_HEALTHCARE_REQUEST_CREATED", Map.of("serviceType", serviceType));
        return Map.of("id", id, "referenceNumber", reference, "status", "REQUESTED");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> healthcareRequests(MediBridgeIdentity user) {
        String sql;
        Object[] args;
        if ("PATIENT".equals(user.role())) {
            sql = "SELECT * FROM home_healthcare_requests WHERE patient_user_id=? ORDER BY created_at DESC";
            args = new Object[]{user.id()};
        } else if (Set.of("ADMIN", "COORDINATOR").contains(user.role())) {
            sql = "SELECT * FROM home_healthcare_requests ORDER BY created_at DESC";
            args = new Object[0];
        } else {
            throw forbidden("ACCESS_DENIED", "Your account cannot view home healthcare requests.");
        }
        return jdbc.query(sql, (rs, row) -> {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("id", rs.getString("id"));
            request.put("referenceNumber", rs.getString("reference_number"));
            request.put("patientId", rs.getString("patient_user_id"));
            request.put("serviceType", rs.getString("service_type"));
            request.put("city", rs.getString("city"));
            request.put("preferredDate", rs.getObject("preferred_date", LocalDate.class));
            request.put("message", rs.getString("message"));
            request.put("status", rs.getString("status"));
            request.put("assignedProviderId", rs.getString("assigned_provider_id"));
            request.put("consentAt", utcDateTime(rs, "consent_at"));
            request.put("createdAt", utcDateTime(rs, "created_at"));
            return request;
        }, args);
    }

    @Transactional
    public Map<String, Object> updateHealthcareRequest(
            String id, Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN", "COORDINATOR");
        List<Map<String, Object>> current = jdbc.query("""
                SELECT reference_number,status,service_type,city,assigned_provider_id
                FROM home_healthcare_requests WHERE id=?
                """, (rs, row) -> Map.of(
                "referenceNumber", rs.getString("reference_number"),
                "status", rs.getString("status"),
                "serviceType", rs.getString("service_type"),
                "city", rs.getString("city"),
                "assignedProviderId", rs.getString("assigned_provider_id") == null ? "" : rs.getString("assigned_provider_id")), id);
        if (current.isEmpty()) throw new ApiException(404, "HEALTHCARE_REQUEST_NOT_FOUND", "Booking request was not found.");
        Map<String, Object> request = current.getFirst();
        String previous = (String) request.get("status");
        String next = requiredString(body, "status", 30).toUpperCase();
        Map<String, List<String>> allowed = Map.of(
                "REQUESTED", List.of("REVIEWING", "CANCELLED"),
                "REVIEWING", List.of("ASSIGNED", "DECLINED", "CANCELLED"),
                "ASSIGNED", List.of("CONFIRMED", "CANCELLED"),
                "CONFIRMED", List.of("IN_PROGRESS", "CANCELLED"),
                "IN_PROGRESS", List.of("COMPLETED"));
        if (!allowed.getOrDefault(previous, List.of()).contains(next)) {
            throw conflict("INVALID_TRANSITION", "This home healthcare request cannot move from " + previous + " to " + next + ".");
        }
        String providerId = optionalString(body, "providerId", 36);
        if ("ASSIGNED".equals(next)) {
            if (providerId.isBlank()) throw badRequest("PROVIDER_REQUIRED", "Choose a verified provider for assignment.");
            Integer count = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM healthcare_providers WHERE id=? AND service_type=? AND city=?
                      AND verification_status='VERIFIED'
                    """, Integer.class, providerId, request.get("serviceType"), request.get("city"));
            if (count == null || count != 1) throw badRequest("PROVIDER_UNAVAILABLE", "The provider is not verified for this service and city.");
        }
        String note = optionalString(body, "note", 240);
        int updated = jdbc.update("""
                UPDATE home_healthcare_requests SET status=?,assigned_provider_id=CASE WHEN ?='' THEN assigned_provider_id ELSE ? END,
                  updated_at=? WHERE id=? AND status=?
                """, next, providerId, providerId, timestamp(OffsetDateTime.now(ZoneOffset.UTC)), id, previous);
        if (updated != 1) throw conflict("REQUEST_CHANGED", "This request changed while you were updating it. Reload and try again.");
        healthcareHistory(id, previous, next, user.role(), note.isBlank() ? "Request status updated." : note);
        audit(null, (String) request.get("referenceNumber"), user.role(), "HOME_HEALTHCARE_REQUEST_UPDATED",
                Map.of("status", next, "providerId", providerId));
        return Map.of("id", id, "status", next, "providerId", providerId);
    }

    @Transactional
    public Map<String, Object> createHealthcareProvider(Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String name = requiredString(body, "name", 180);
        String serviceType = requiredString(body, "serviceType", 40).toUpperCase();
        String city = requiredString(body, "city", 100);
        String email = requiredString(body, "contactEmail", 254);
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) throw badRequest("VALIDATION_ERROR", "Enter a valid contact email.");
        if (!HOME_HEALTHCARE_SERVICES.contains(serviceType)) throw badRequest("VALIDATION_ERROR", "Select a valid service type.");
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO healthcare_providers(id,name,service_type,city,verification_status,contact_email,created_at)
                VALUES(?,?,?,?, 'PENDING',?,?)
                """, id, name, serviceType, city, email.toLowerCase(java.util.Locale.ROOT),
                timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
        audit(null, null, user.role(), "HEALTHCARE_PROVIDER_CREATED", Map.of("providerId", id));
        return Map.of("id", id, "verificationStatus", "PENDING");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> healthcareProviders(MediBridgeIdentity user) {
        requireRole(user, "ADMIN", "COORDINATOR");
        return jdbc.query("""
                SELECT id,name,service_type,city,verification_status,contact_email
                FROM healthcare_providers ORDER BY city,name
                """, (rs, row) -> Map.of(
                "id", rs.getString("id"),
                "name", rs.getString("name"),
                "serviceType", rs.getString("service_type"),
                "city", rs.getString("city"),
                "verificationStatus", rs.getString("verification_status"),
                "contactEmail", rs.getString("contact_email")));
    }

    @Transactional
    public Map<String, Object> updateHealthcareProviderStatus(
            String id, Map<String, Object> body, MediBridgeIdentity user) {
        requireRole(user, "ADMIN");
        String status = requiredString(body, "verificationStatus", 20).toUpperCase();
        if (!Set.of("PENDING", "VERIFIED", "REJECTED").contains(status)) {
            throw badRequest("VALIDATION_ERROR", "Provider verification status must be PENDING, VERIFIED, or REJECTED.");
        }
        int updated = jdbc.update("UPDATE healthcare_providers SET verification_status=? WHERE id=?", status, id);
        if (updated == 0) throw new ApiException(404, "HEALTHCARE_PROVIDER_NOT_FOUND", "Provider was not found.");
        audit(null, null, user.role(), "HEALTHCARE_PROVIDER_STATUS_UPDATED",
                Map.of("providerId", id, "verificationStatus", status));
        return Map.of("id", id, "verificationStatus", status);
    }

    public record DocumentDownload(String filename, String mimeType, byte[] content) {}

    public byte[] sampleDocument() {
        try (var input = new ClassPathResource("samples/sample-medical-report.txt").getInputStream()) {
            return input.readAllBytes();
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("The included synthetic sample document is unavailable.", exception);
        }
    }

    private Map<String, Object> enquiry(String id) {
        List<Map<String, Object>> rows = jdbc.query("SELECT * FROM enquiries WHERE id=?", enquiryMapper(), id);
        if (rows.isEmpty()) throw new ApiException(404, "NOT_FOUND", "Enquiry was not found.");
        Map<String, Object> enquiry = rows.getFirst();
        List<Map<String, Object>> documents = jdbc.query("""
                SELECT id,original_filename,mime_type,size_bytes,sha256,scan_status,uploaded_at,shared_at
                FROM medical_documents WHERE enquiry_id=? ORDER BY uploaded_at
                """, documentMapper(), id);
        List<Map<String, Object>> history = jdbc.query("""
                SELECT previous_status,new_status,actor,reason,occurred_at FROM enquiry_status_history
                WHERE enquiry_id=? ORDER BY event_order
                """, historyMapper(), id);
        enquiry.put("documents", documents);
        enquiry.put("statusHistory", history);
        enquiry.put("referral", referralForEnquiry(id));
        return enquiry;
    }

    private Map<String, Object> referralForEnquiry(String enquiryId) {
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT r.id,r.reference_number,r.patient_user_id,r.hospital_id,r.treatment_id,
                  r.coordinator_user_id,u.email AS coordinator_email,r.status,r.consent_at,
                  r.consent_notice_version,r.referred_at,r.estimate_status,r.created_at,r.updated_at
                FROM referrals r
                LEFT JOIN user_accounts u ON u.id=r.coordinator_user_id
                WHERE r.enquiry_id=?
                """, (rs, row) -> {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", rs.getString("id"));
            result.put("referenceNumber", rs.getString("reference_number"));
            result.put("patientId", rs.getString("patient_user_id"));
            result.put("hospitalId", rs.getString("hospital_id"));
            result.put("treatmentId", rs.getString("treatment_id"));
            result.put("coordinatorId", rs.getString("coordinator_user_id"));
            result.put("coordinatorEmail", rs.getString("coordinator_email"));
            result.put("status", rs.getString("status"));
            result.put("consentAt", utcDateTime(rs, "consent_at"));
            result.put("consentNoticeVersion", rs.getString("consent_notice_version"));
            result.put("referredAt", utcDateTime(rs, "referred_at"));
            result.put("estimateStatus", rs.getString("estimate_status"));
            result.put("createdAt", utcDateTime(rs, "created_at"));
            result.put("updatedAt", utcDateTime(rs, "updated_at"));
            return result;
        }, enquiryId);
        if (rows.isEmpty()) throw new IllegalStateException("Enquiry is missing its referral record.");
        Map<String, Object> referral = rows.getFirst();
        List<Map<String, Object>> history = jdbc.query("""
                SELECT h.event_type,h.previous_status,h.new_status,h.actor_role,u.email AS actor_email,
                  h.note,h.occurred_at
                FROM referral_history h LEFT JOIN user_accounts u ON u.id=h.actor_user_id
                WHERE h.referral_id=? ORDER BY h.occurred_at,h.id
                """, (rs, row) -> {
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("eventType", rs.getString("event_type"));
            event.put("from", rs.getString("previous_status"));
            event.put("to", rs.getString("new_status"));
            event.put("actorRole", rs.getString("actor_role"));
            event.put("actorEmail", rs.getString("actor_email"));
            event.put("note", rs.getString("note"));
            event.put("occurredAt", utcDateTime(rs, "occurred_at"));
            return event;
        }, referral.get("id"));
        referral.put("history", history);
        return referral;
    }

    private void createReferralRecord(String enquiryId, MediBridgeIdentity patient, Timestamp createdAt) {
        String id = UUID.randomUUID().toString();
        String year = createdAt.toInstant().atOffset(ZoneOffset.UTC).getYear() + "";
        String reference = "RF-" + year + "-" + id.substring(0, 8).toUpperCase();
        String treatmentId = jdbc.queryForObject("SELECT treatment_id FROM enquiries WHERE id=?", String.class, enquiryId);
        jdbc.update("""
                INSERT INTO referrals(id,reference_number,enquiry_id,patient_user_id,treatment_id,status,
                  estimate_status,created_at,updated_at)
                VALUES(?,?,?,?,?,'NEW','NOT_STARTED',?,?)
                """, id, reference, enquiryId, patient.id(), treatmentId, createdAt, createdAt);
        recordReferralEvent(id, null, "NEW", "CREATED", patient, "Patient enquiry created; referral is new.");
    }

    private void transitionReferral(
            Map<String, Object> referral, String next, MediBridgeIdentity actor, String note) {
        String current = (String) referral.get("status");
        if (!REFERRAL_TRANSITIONS.getOrDefault(current, List.of()).contains(next)) {
            throw conflict("INVALID_REFERRAL_TRANSITION", "Cannot move a referral from " + current + " to " + next + ".");
        }
        Timestamp now = timestamp(OffsetDateTime.now(ZoneOffset.UTC));
        int updated = jdbc.update("""
                UPDATE referrals SET status=?,updated_at=? WHERE id=? AND status=?
                """, next, now, referral.get("id"), current);
        if (updated != 1) throw conflict("REFERRAL_CHANGED", "Referral status changed; reload and try again.");
        recordReferralEvent((String) referral.get("id"), current, next, "STATUS_CHANGED", actor, note);
    }

    private void recordReferralEvent(
            String referralId, String previous, String next, String eventType,
            MediBridgeIdentity actor, String note) {
        jdbc.update("""
                INSERT INTO referral_history(id,referral_id,event_type,previous_status,new_status,
                  actor_user_id,actor_role,note,occurred_at)
                VALUES(?,?,?,?,?,?,?,?,?)
                """, UUID.randomUUID().toString(), referralId, eventType, previous, next,
                actor.id(), actor.role(), note, timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
    }

    private Map<String, Object> requireEnquiry(String id) {
        List<Map<String, Object>> rows = jdbc.query("SELECT id,reference_number,status,assigned_hospital_id,sharing_consent,sharing_hospital_id,owner_user_id,processing_consent FROM enquiries WHERE id=?",
                (rs, row) -> {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("id", rs.getString("id"));
                    result.put("referenceNumber", rs.getString("reference_number"));
                    result.put("status", rs.getString("status"));
                    result.put("assignedHospitalId", rs.getString("assigned_hospital_id"));
                    result.put("hospitalSharingConsent", rs.getBoolean("sharing_consent"));
                    result.put("sharingHospitalId", rs.getString("sharing_hospital_id"));
                    result.put("ownerUserId", rs.getString("owner_user_id"));
                    result.put("processingConsent", rs.getBoolean("processing_consent"));
                    return result;
                }, id);
        if (rows.isEmpty()) throw new ApiException(404, "NOT_FOUND", "Enquiry was not found.");
        return rows.getFirst();
    }

    private void requirePatientOwner(String enquiryId, MediBridgeIdentity user) {
        String ownerId = jdbc.query("SELECT owner_user_id FROM enquiries WHERE id=?",
                rs -> rs.next() ? rs.getString(1) : null, enquiryId);
        if (ownerId == null) throw new ApiException(404, "NOT_FOUND", "Enquiry was not found.");
        if (!ownerId.equals(user.id())) throw forbidden("ENQUIRY_ACCESS_DENIED", "This enquiry does not belong to your account.");
    }

    private void authorizeRead(Map<String, Object> enquiry, MediBridgeIdentity user) {
        String role = user.role();
        if ("PATIENT".equals(role) && user.id().equals(enquiry.get("ownerUserId"))) return;
        if ("ADMIN".equals(role) || "COORDINATOR".equals(role)) return;
        if ("HOSPITAL".equals(role)
                && user.hospitalId() != null
                && user.hospitalId().equals(enquiry.get("assignedHospitalId"))
                && user.hospitalId().equals(enquiry.get("sharingHospitalId"))
                && Boolean.TRUE.equals(enquiry.get("hospitalSharingConsent"))
                && isActiveVerifiedHospital(user.hospitalId())) return;
        throw forbidden("ENQUIRY_ACCESS_DENIED", "This enquiry is not available to your account.");
    }

    private boolean isActiveVerifiedHospital(String hospitalId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM hospitals
                WHERE id=? AND verification_status='VERIFIED' AND partnership_status='ACTIVE'
                """, Integer.class, hospitalId);
        return count != null && count == 1;
    }

    private static void requireRole(MediBridgeIdentity user, String... allowedRoles) {
        if (java.util.Arrays.stream(allowedRoles).noneMatch(user::hasRole)) {
            throw forbidden("ACCESS_DENIED", "Your account cannot perform this action.");
        }
    }

    private void authorizeAction(String action, String enquiryId, Map<String, Object> enquiry, MediBridgeIdentity user) {
        switch (action) {
            case "review", "assign" -> requireRole(user, "ADMIN");
            case "reopen" -> requireRole(user, "ADMIN");
            case "contact", "assign-coordinator", "follow-up", "close" ->
                    requireRole(user, "ADMIN", "COORDINATOR");
            case "hospital-review", "response", "estimate" -> {
                requireRole(user, "HOSPITAL");
                authorizeRead(enquiry, user);
            }
            case "decision", "confirm" -> {
                requireRole(user, "PATIENT");
                if (!user.id().equals(enquiry.get("ownerUserId"))) {
                    throw forbidden("ENQUIRY_ACCESS_DENIED", "This enquiry does not belong to your account.");
                }
            }
            case "cancel" -> {
                requireRole(user, "PATIENT");
                if (!user.id().equals(enquiry.get("ownerUserId"))) {
                    throw forbidden("ENQUIRY_ACCESS_DENIED", "This enquiry does not belong to your account.");
                }
            }
            case "decline" -> {
                requireRole(user, "HOSPITAL");
                authorizeRead(enquiry, user);
            }
            case "hold", "needs-information", "resume" -> requireRole(user, "ADMIN", "COORDINATOR");
            case "appointment", "coordination", "progress" -> requireRole(user, "ADMIN", "COORDINATOR");
            default -> throw new ApiException(404, "NOT_FOUND", "Workflow action was not found.");
        }
    }

    private void transition(String id, String current, String next, String actor, String reason) {
        if (!TRANSITIONS.getOrDefault(current, List.of()).contains(next)) {
            throw conflict("INVALID_TRANSITION", "Cannot move an enquiry from " + current + " to " + next + ".");
        }
        int updated = jdbc.update("UPDATE enquiries SET status=? WHERE id=? AND status=?", next, id, current);
        if (updated != 1) throw conflict("INVALID_TRANSITION", "Enquiry status changed; reload and try again.");
        history(id, current, next, actor, reason);
    }

    private void recordStatusChange(String id, String current, String next, String actor, String reason) {
        int updated = jdbc.update("UPDATE enquiries SET status=? WHERE id=? AND status=?", next, id, current);
        if (updated != 1) throw conflict("INVALID_TRANSITION", "Enquiry status changed; reload and try again.");
        history(id, current, next, actor, reason);
    }

    private void history(String enquiryId, String previous, String next, String actor, String reason) {
        jdbc.update("INSERT INTO enquiry_status_history(id,enquiry_id,previous_status,new_status,actor,reason,occurred_at) VALUES(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), enquiryId, previous, next, actor, reason, timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
    }

    private void healthcareHistory(String requestId, String previous, String next, String actor, String note) {
        jdbc.update("""
                INSERT INTO home_healthcare_request_history(id,request_id,previous_status,new_status,actor,note,occurred_at)
                VALUES(?,?,?,?,?,?,?)
                """, UUID.randomUUID().toString(), requestId, previous, next, actor, note,
                timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
    }

    private void audit(String enquiryId, String reference, String actor, String action, Map<String, Object> details) {
        jdbc.update("INSERT INTO audit_events(id,enquiry_id,reference_number,actor,action,details,occurred_at) VALUES(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), enquiryId, reference, actor, action, writeJson(details),
                timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
    }

    private void requireHospital(String hospitalId) {
        if (jdbc.queryForList("""
                SELECT id FROM hospitals WHERE id=? AND verification_status='VERIFIED' AND partnership_status='ACTIVE'
                """, hospitalId).isEmpty()) {
            throw badRequest("VALIDATION_ERROR", "Select an active, verified partner hospital.");
        }
    }

    private void requireAssignedHospital(String assigned, String supplied) {
        if (assigned == null || !assigned.equals(supplied)) {
            throw forbidden("HOSPITAL_ACCESS_DENIED", "This case is not assigned to that hospital.");
        }
    }

    private static String requiredString(Map<String, Object> body, String key, int maxLength) {
        Object value = body.get(key);
        if (!(value instanceof String text) || text.isBlank()) throw badRequest("VALIDATION_ERROR", key + " is required.");
        if (text.trim().length() > maxLength) throw badRequest("VALIDATION_ERROR", key + " exceeds the allowed length.");
        return text.trim();
    }

    private static String optionalString(Map<String, Object> body, String key, int maxLength) {
        Object value = body.get(key);
        if (value == null) return "";
        if (!(value instanceof String text)) throw badRequest("VALIDATION_ERROR", key + " must be text.");
        if (text.trim().length() > maxLength) throw badRequest("VALIDATION_ERROR", key + " exceeds the allowed length.");
        return text.trim();
    }

    private static int integerValue(Map<String, Object> body, String key, int minimum, int maximum) {
        Object value = body.get(key);
        if (!(value instanceof Number number)) throw badRequest("VALIDATION_ERROR", key + " must be a whole number.");
        int result = number.intValue();
        if (number.doubleValue() != result || result < minimum || result > maximum) {
            throw badRequest("VALIDATION_ERROR", key + " is outside the allowed range.");
        }
        return result;
    }

    private static List<String> stringList(Object value, int maximumItems, int maximumLength) {
        return stringList(value, maximumItems, maximumLength, "Languages", true);
    }

    private static List<String> requiredStringList(
            Map<String, Object> body, String key, int maximumItems, int maximumLength) {
        return stringList(body.get(key), maximumItems, maximumLength, key, true);
    }

    private static List<String> optionalStringList(
            Map<String, Object> body, String key, int maximumItems, int maximumLength) {
        if (body.get(key) == null) return List.of();
        return stringList(body.get(key), maximumItems, maximumLength, key, false);
    }

    private static List<String> stringList(
            Object value, int maximumItems, int maximumLength, String field, boolean requireOne) {
        int minimumItems = requireOne ? 1 : 0;
        if (!(value instanceof List<?> values) || values.size() < minimumItems || values.size() > maximumItems) {
            throw badRequest("VALIDATION_ERROR", field + " must contain between " + minimumItems + " and " + maximumItems + " values.");
        }
        List<String> result = new java.util.ArrayList<>();
        for (Object item : values) {
            if (!(item instanceof String text) || text.isBlank() || text.trim().length() > maximumLength) {
                throw badRequest("VALIDATION_ERROR", "Each " + field + " value must be non-empty text within the allowed length.");
            }
            result.add(text.trim());
        }
        return List.copyOf(result);
    }

    private static boolean optionalBoolean(Map<String, Object> body, String key, boolean defaultValue) {
        Object value = body.get(key);
        if (value == null) return defaultValue;
        if (!(value instanceof Boolean result)) throw badRequest("VALIDATION_ERROR", key + " must be true or false.");
        return result;
    }

    private static void validateSlug(String slug) {
        if (!slug.matches("[a-z0-9]+(?:-[a-z0-9]+)*")) {
            throw badRequest("VALIDATION_ERROR", "Slug must use lowercase letters, numbers, and single hyphens.");
        }
    }

    private static void validateContentState(String contentType, String publicationStatus) {
        if (!Set.of("PAGE", "COUNTRY_GUIDE").contains(contentType)
                || !Set.of("DRAFT", "PUBLISHED", "ARCHIVED").contains(publicationStatus)) {
            throw badRequest("VALIDATION_ERROR", "Content type or publication status is invalid.");
        }
    }

    private static LocalDate parseDate(String value) {
        try {
            return LocalDate.parse(value);
        } catch (Exception exception) {
            throw badRequest("VALIDATION_ERROR", "Enter a valid date.");
        }
    }

    private static Timestamp timestamp(OffsetDateTime value) {
        return Timestamp.from(value.toInstant());
    }

    private static OffsetDateTime utcDateTime(java.sql.ResultSet resultSet, String column) throws java.sql.SQLException {
        Timestamp value = resultSet.getTimestamp(column);
        return value == null ? null : value.toInstant().atOffset(ZoneOffset.UTC);
    }

    private static String decodeFilename(String value) {
        try {
            String decoded = URLDecoder.decode(value == null ? "" : value, StandardCharsets.UTF_8);
            String filename = decoded.substring(Math.max(decoded.lastIndexOf('/'), decoded.lastIndexOf('\\')) + 1);
            if (filename.isBlank() || filename.length() > 120) throw new IllegalArgumentException();
            return filename;
        } catch (IllegalArgumentException exception) {
            throw badRequest("VALIDATION_ERROR", "Document filename is invalid.");
        }
    }

    private String writeJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize audit details.", exception);
        }
    }

    private String writeJsonList(List<String> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize catalogue values.", exception);
        }
    }

    private List<String> readJsonList(String value) {
        try {
            return objectMapper.readValue(value, objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored catalogue list is invalid.", exception);
        }
    }

    private String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST.value(), code, message);
    }

    private static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT.value(), code, message);
    }

    private static ApiException forbidden(String code, String message) {
        return new ApiException(HttpStatus.FORBIDDEN.value(), code, message);
    }

    private List<Map<String, Object>> countBy(String sql) {
        return jdbc.query(sql, (rs, row) -> Map.of(
                "status", rs.getString("status"), "count", rs.getLong("total")));
    }

    private Map<String, Object> hospitalAdminRecord(String id) {
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT id,name,city,country,verification_status,specialties,address,facilities,accreditations,
                  international_patient_department,verified_contact_email,verified_contact_phone,partnership_status
                FROM hospitals WHERE id=?
                """, hospitalMapper(), id);
        if (rows.isEmpty()) throw new ApiException(404, "HOSPITAL_NOT_FOUND", "Hospital record was not found.");
        return rows.getFirst();
    }

    private Map<String, Object> treatmentAdminRecord(String id) {
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT id,name,category,description,publication_status,active FROM treatments WHERE id=?
                """, (rs, row) -> Map.of(
                "id", rs.getString("id"), "name", rs.getString("name"), "category", rs.getString("category"),
                "description", rs.getString("description"), "publicationStatus", rs.getString("publication_status"),
                "active", rs.getBoolean("active")), id);
        if (rows.isEmpty()) throw new ApiException(404, "TREATMENT_NOT_FOUND", "Treatment record was not found.");
        return rows.getFirst();
    }

    private Map<String, Object> contentPageById(String id) {
        List<Map<String, Object>> rows = jdbc.query("""
                SELECT id,slug,title,summary,body,seo_title,seo_description,content_type,publication_status,updated_at
                FROM content_pages WHERE id=?
                """, contentPageMapper(), id);
        if (rows.isEmpty()) throw new ApiException(404, "CONTENT_NOT_FOUND", "Content page was not found.");
        return rows.getFirst();
    }

    private static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "Deleted account";
        int at = email.indexOf('@');
        return email.substring(0, 1) + "***" + email.substring(at);
    }

    private RowMapper<Map<String, Object>> hospitalMapper() {
        return (rs, row) -> {
            Map<String, Object> hospital = new LinkedHashMap<>();
            hospital.put("id", rs.getString("id"));
            hospital.put("name", rs.getString("name"));
            hospital.put("city", rs.getString("city"));
            hospital.put("country", rs.getString("country"));
            hospital.put("verificationStatus", rs.getString("verification_status"));
            hospital.put("specialties", readJsonList(rs.getString("specialties")));
            hospital.put("address", rs.getString("address"));
            hospital.put("facilities", readJsonList(rs.getString("facilities")));
            hospital.put("accreditations", readJsonList(rs.getString("accreditations")));
            hospital.put("internationalPatientDepartment", rs.getBoolean("international_patient_department"));
            hospital.put("verifiedContactEmail", rs.getString("verified_contact_email"));
            hospital.put("verifiedContactPhone", rs.getString("verified_contact_phone"));
            hospital.put("partnershipStatus", rs.getString("partnership_status"));
            return hospital;
        };
    }

    private RowMapper<Map<String, Object>> treatmentMapper() {
        return (rs, row) -> Map.of(
                "id", rs.getString("id"), "name", rs.getString("name"),
                "category", rs.getString("category"), "description", rs.getString("description"));
    }

    private RowMapper<Map<String, Object>> contentPageMapper() {
        return (rs, row) -> Map.of(
                "id", rs.getString("id"),
                "slug", rs.getString("slug"),
                "title", rs.getString("title"),
                "summary", rs.getString("summary"),
                "body", rs.getString("body"),
                "seoTitle", rs.getString("seo_title"),
                "seoDescription", rs.getString("seo_description"),
                "contentType", rs.getString("content_type"),
                "publicationStatus", rs.getString("publication_status"),
                "updatedAt", utcDateTime(rs, "updated_at"));
    }

    private RowMapper<Map<String, Object>> doctorMapper() {
        return (rs, row) -> Map.of(
                "id", rs.getString("id"),
                "name", rs.getString("full_name"),
                "qualifications", rs.getString("qualifications"),
                "specialty", rs.getString("specialty"),
                "experienceYears", rs.getInt("experience_years"),
                "hospitalId", rs.getString("hospital_id"),
                "languages", readJsonList(rs.getString("languages")),
                "consultationAvailability", rs.getString("consultation_availability"));
    }

    private RowMapper<Map<String, Object>> enquiryMapper() {
        return (rs, row) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            String id = rs.getString("id");
            item.put("id", id);
            item.put("referenceNumber", rs.getString("reference_number"));
            item.put("patient", Map.of("name", rs.getString("patient_name"), "email", rs.getString("email"),
                    "country", rs.getString("country"), "language", rs.getString("language")));
            item.put("treatmentId", rs.getString("treatment_id"));
            item.put("preferredCity", rs.getString("preferred_city"));
            item.put("message", rs.getString("message"));
            Map<String, Object> processingConsent = new LinkedHashMap<>();
            processingConsent.put("granted", rs.getBoolean("processing_consent"));
            processingConsent.put("noticeVersion", "medibridge-1.0");
            processingConsent.put("grantedAt", utcDateTime(rs, "processing_consent_at"));
            processingConsent.put("withdrawnAt", utcDateTime(rs, "processing_consent_withdrawn_at"));
            Map<String, Object> consents = new LinkedHashMap<>();
            consents.put("processing", processingConsent);
            consents.put("hospitalSharing", sharingConsent(rs));
            item.put("consent", consents);
            item.put("assignedHospitalId", rs.getString("assigned_hospital_id"));
            item.put("hospitalResponse", hospitalResponse(rs));
            item.put("estimate", estimate(rs));
            item.put("appointment", appointment(rs));
            item.put("coordination", coordination(rs));
            item.put("status", rs.getString("status"));
            item.put("createdAt", utcDateTime(rs, "created_at"));
            return item;
        };
    }

    private Map<String, Object> sharingConsent(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> sharing = new LinkedHashMap<>();
        sharing.put("granted", rs.getBoolean("sharing_consent"));
        sharing.put("grantedAt", utcDateTime(rs, "sharing_consent_at"));
        sharing.put("recipientHospitalId", rs.getString("sharing_hospital_id"));
        return sharing;
    }

    private Map<String, Object> hospitalResponse(java.sql.ResultSet rs) throws java.sql.SQLException {
        if (rs.getString("hospital_response") == null) return null;
        return Map.of("text", rs.getString("hospital_response"), "disclaimer", rs.getString("response_disclaimer"),
                "hospitalId", rs.getString("assigned_hospital_id"), "issuedAt", utcDateTime(rs, "response_issued_at"));
    }

    private Map<String, Object> estimate(java.sql.ResultSet rs) throws java.sql.SQLException {
        if (rs.getString("estimate_reference") == null) return null;
        Map<String, Object> estimate = new LinkedHashMap<>();
        estimate.put("reference", rs.getString("estimate_reference"));
        estimate.put("amount", rs.getBigDecimal("estimate_amount"));
        estimate.put("currency", rs.getString("estimate_currency"));
        estimate.put("exclusions", rs.getString("estimate_exclusions"));
        estimate.put("validUntil", rs.getObject("estimate_valid_until", LocalDate.class));
        estimate.put("hospitalId", rs.getString("assigned_hospital_id"));
        estimate.put("issuedAt", utcDateTime(rs, "estimate_issued_at"));
        estimate.put("disclaimer", "Illustrative content only. A real estimate must be issued by the hospital.");
        return estimate;
    }

    private Map<String, Object> appointment(java.sql.ResultSet rs) throws java.sql.SQLException {
        if (rs.getString("appointment_reference") == null) return null;
        return Map.of("dateTime", utcDateTime(rs, "appointment_at"),
                "timeZone", rs.getString("appointment_timezone"), "type", rs.getString("appointment_type"),
                "reference", rs.getString("appointment_reference"));
    }

    private Map<String, Object> coordination(java.sql.ResultSet rs) throws java.sql.SQLException {
        if (rs.getString("coordination_status") == null) return null;
        Map<String, Object> coordination = new LinkedHashMap<>();
        coordination.put("originCity", rs.getString("coordination_origin"));
        coordination.put("requestedDate", rs.getObject("coordination_requested_date", LocalDate.class));
        coordination.put("services", List.of("Travel assistance", "Accommodation information", "Local transport coordination"));
        coordination.put("status", rs.getString("coordination_status"));
        return coordination;
    }

    private RowMapper<Map<String, Object>> documentMapper() {
        return (rs, row) -> {
            Map<String, Object> document = new LinkedHashMap<>();
            document.put("id", rs.getString("id"));
            document.put("originalFilename", rs.getString("original_filename"));
            document.put("mimeType", rs.getString("mime_type"));
            document.put("sizeBytes", rs.getLong("size_bytes"));
            document.put("sha256", rs.getString("sha256"));
            document.put("scanStatus", rs.getString("scan_status"));
            document.put("uploadedAt", utcDateTime(rs, "uploaded_at"));
            document.put("sharedAt", utcDateTime(rs, "shared_at"));
            return document;
        };
    }

    private RowMapper<Map<String, Object>> historyMapper() {
        return (rs, row) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("from", rs.getString("previous_status"));
            item.put("to", rs.getString("new_status"));
            item.put("actor", rs.getString("actor"));
            item.put("reason", rs.getString("reason"));
            item.put("occurredAt", utcDateTime(rs, "occurred_at"));
            return item;
        };
    }

    private RowMapper<Map<String, Object>> auditMapper() {
        return (rs, row) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", rs.getString("id"));
            item.put("enquiryId", rs.getString("enquiry_id"));
            item.put("referenceNumber", rs.getString("reference_number"));
            item.put("actor", rs.getString("actor"));
            item.put("action", rs.getString("action"));
            try {
                item.put("details", objectMapper.readValue(rs.getString("details"), Map.class));
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Stored audit event is invalid.", exception);
            }
            item.put("occurredAt", utcDateTime(rs, "occurred_at"));
            return item;
        };
    }
}
