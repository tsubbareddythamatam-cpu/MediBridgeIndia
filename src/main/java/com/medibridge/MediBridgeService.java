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
        List<Map<String, Object>> hospitals = jdbc.query(
                "SELECT * FROM hospitals ORDER BY city", (rs, row) -> {
                    Map<String, Object> hospital = new LinkedHashMap<>();
                    hospital.put("id", rs.getString("id"));
                    hospital.put("name", rs.getString("name"));
                    hospital.put("city", rs.getString("city"));
                    hospital.put("country", rs.getString("country"));
                    hospital.put("verificationStatus", rs.getString("verification_status"));
                    hospital.put("specialties", readJsonList(rs.getString("specialties")));
                    return hospital;
                });
        List<Map<String, Object>> treatments = jdbc.query(
                "SELECT id,name,category FROM treatments ORDER BY name", treatmentMapper());
        String query = switch (user.role()) {
            case "PATIENT" -> "SELECT id FROM enquiries WHERE owner_user_id=? ORDER BY created_at DESC";
            case "HOSPITAL" -> "SELECT id FROM enquiries WHERE assigned_hospital_id=? AND sharing_consent=TRUE AND sharing_hospital_id=? ORDER BY created_at DESC";
            case "ADMIN", "COORDINATOR" -> "SELECT id FROM enquiries ORDER BY created_at DESC";
            default -> throw forbidden("ACCESS_DENIED", "Your account cannot view enquiries.");
        };
        List<String> enquiryIds = switch (user.role()) {
            case "PATIENT" -> jdbc.query(query, (rs, row) -> rs.getString("id"), user.id());
            case "HOSPITAL" -> jdbc.query(query, (rs, row) -> rs.getString("id"), user.hospitalId(), user.hospitalId());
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
        if (jdbc.queryForList("SELECT id FROM treatments WHERE id = ?", treatmentId).isEmpty()) {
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
        return Map.of("enquiry", enquiry(id));
    }

    @Transactional
    public Map<String, Object> submitPublicEnquiry(PublicEnquiryRequest request) {
        String country = MediBridgeCountries.name(request.country());
        if (country == null) {
            throw badRequest("VALIDATION_ERROR", "Select a valid country.");
        }
        List<String> treatments = jdbc.queryForList(
                "SELECT name FROM treatments WHERE id = ?", String.class, request.treatmentId());
        if (treatments.isEmpty()) {
            throw badRequest("VALIDATION_ERROR", "Select an available treatment.");
        }
        String treatmentName = treatments.getFirst();
        String id = UUID.randomUUID().toString();
        String reference = "MB-" + LocalDate.now(ZoneOffset.UTC).getYear() + "-" + id.substring(0, 6).toUpperCase();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String phone = request.phone().replaceAll("[ ()-]", "");
        jdbc.update("""
                INSERT INTO public_enquiries(id,reference_number,patient_name,email,country,phone,treatment_id,preferred_city,message,
                  processing_consent,consent_notice_version,processing_consent_at,created_at)
                VALUES(?,?,?,?,?,?,?,?,?,TRUE,?,?,?)
                """, id, reference, request.name().trim(), request.email().trim().toLowerCase(java.util.Locale.ROOT), country,
                phone, request.treatmentId(),
                request.preferredCity() == null ? "" : request.preferredCity().trim(),
                request.message().trim(), PUBLIC_ENQUIRY_NOTICE_VERSION, timestamp(now), timestamp(now));
        return Map.of("referenceNumber", reference, "status", "NEW", "treatmentName", treatmentName);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> publicEnquiries(MediBridgeIdentity user) {
        if (user == null || !Set.of("ADMIN", "COORDINATOR").contains(user.role())) {
            throw forbidden("ACCESS_DENIED", "Your account cannot view public enquiries.");
        }
        return jdbc.query("""
                SELECT p.id,p.reference_number,p.patient_name,p.email,p.country,p.phone,p.treatment_id,p.preferred_city,p.message,
                  p.consent_notice_version,p.processing_consent_at,p.status,p.created_at,t.name AS treatment_name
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
        String status = (String) enquiry.get("status");
        String assigned = (String) enquiry.get("assignedHospitalId");
        String hospitalId = "HOSPITAL".equals(user.role()) ? user.hospitalId()
                : body.get("hospitalId") instanceof String value ? value : "";
        authorizeAction(action, enquiryId, enquiry, user);
        String actor;
        switch (action) {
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
                requireHospital(hospitalId);
                jdbc.update("UPDATE enquiries SET assigned_hospital_id=? WHERE id=?", hospitalId, enquiryId);
                transition(enquiryId, status, "SENT_TO_HOSPITAL", "ADMIN", "Assigned to the specifically authorized hospital.");
                actor = "ADMIN";
            }
            case "hospital-review" -> {
                requireAssignedHospital(assigned, hospitalId);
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
                transition(enquiryId, status, "ESTIMATE_RECEIVED", "HOSPITAL_USER", "Hospital-issued estimate received.");
                actor = "HOSPITAL_USER";
            }
            case "decision" -> {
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
                transition(enquiryId, status, "APPOINTMENT_PLANNED", "COORDINATOR", "Appointment coordination recorded.");
                actor = "COORDINATOR";
            }
            case "coordination" -> {
                String origin = requiredString(body, "originCity", 100);
                LocalDate requestedDate = parseDate(requiredString(body, "requestedDate", 10));
                jdbc.update("UPDATE enquiries SET coordination_origin=?,coordination_requested_date=?,coordination_status='REQUESTED' WHERE id=?",
                        origin, requestedDate, enquiryId);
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
                if ("COMPLETED".equals(nextStatus)) jdbc.update("UPDATE enquiries SET coordination_status='COMPLETED' WHERE id=?", enquiryId);
                actor = "COORDINATOR";
            }
            case "cancel" -> {
                if (Set.of("COMPLETED", "CANCELLED", "DECLINED").contains(status)) {
                    throw conflict("INVALID_TRANSITION", "A completed or closed enquiry cannot be cancelled.");
                }
                String consentHospital = (String) enquiry.get("sharingHospitalId");
                if (Boolean.TRUE.equals(enquiry.get("hospitalSharingConsent")) && consentHospital != null) {
                    jdbc.update("""
                            INSERT INTO sharing_consent_events(id,enquiry_id,patient_user_id,hospital_id,granted,notice_version,occurred_at)
                            VALUES(?,?,?,?,FALSE,'medibridge-1.0',?)
                            """, UUID.randomUUID().toString(), enquiryId, user.id(), consentHospital,
                            timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
                }
                jdbc.update("""
                        UPDATE enquiries SET sharing_consent=FALSE,sharing_hospital_id=NULL,assigned_hospital_id=NULL
                        WHERE id=?
                        """, enquiryId);
                jdbc.update("UPDATE medical_documents SET shared_at=NULL WHERE enquiry_id=?", enquiryId);
                recordStatusChange(enquiryId, status, "CANCELLED", "PATIENT",
                        optionalString(body, "reason", 200).isBlank() ? "Patient cancelled the enquiry." : optionalString(body, "reason", 200));
                actor = "PATIENT";
            }
            case "decline" -> {
                if (!Set.of("SENT_TO_HOSPITAL", "HOSPITAL_REVIEWING").contains(status)) {
                    throw conflict("INVALID_TRANSITION", "A hospital can decline only a case it has received.");
                }
                requireAssignedHospital(assigned, hospitalId);
                jdbc.update("UPDATE enquiries SET assigned_hospital_id=NULL WHERE id=?", enquiryId);
                jdbc.update("UPDATE medical_documents SET shared_at=NULL WHERE enquiry_id=?", enquiryId);
                recordStatusChange(enquiryId, status, "DECLINED", "HOSPITAL",
                        optionalString(body, "reason", 200).isBlank() ? "Hospital declined the enquiry." : optionalString(body, "reason", 200));
                actor = "HOSPITAL";
            }
            case "hold" -> {
                if (Set.of("COMPLETED", "CANCELLED", "DECLINED", "ON_HOLD").contains(status)) {
                    throw conflict("INVALID_TRANSITION", "This enquiry cannot be put on hold from its current status.");
                }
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
                actor = user.role();
            }
            default -> throw new ApiException(404, "NOT_FOUND", "Workflow action was not found.");
        }
        audit(enquiryId, (String) enquiry.get("referenceNumber"), actor, action.toUpperCase(), Map.of());
        return Map.of("enquiry", enquiry(enquiryId));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> hospitals() {
        return jdbc.query("SELECT id,name,city,country,verification_status,specialties FROM hospitals ORDER BY city",
                (rs, row) -> Map.of("id", rs.getString("id"), "name", rs.getString("name"),
                        "city", rs.getString("city"), "country", rs.getString("country"),
                        "verificationStatus", rs.getString("verification_status"),
                        "specialties", readJsonList(rs.getString("specialties"))));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> treatments() {
        return jdbc.query("SELECT id,name,category FROM treatments ORDER BY name", treatmentMapper());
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
        return enquiry;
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
                && Boolean.TRUE.equals(enquiry.get("hospitalSharingConsent"))) return;
        throw forbidden("ENQUIRY_ACCESS_DENIED", "This enquiry is not available to your account.");
    }

    private static void requireRole(MediBridgeIdentity user, String... allowedRoles) {
        if (java.util.Arrays.stream(allowedRoles).noneMatch(user::hasRole)) {
            throw forbidden("ACCESS_DENIED", "Your account cannot perform this action.");
        }
    }

    private void authorizeAction(String action, String enquiryId, Map<String, Object> enquiry, MediBridgeIdentity user) {
        switch (action) {
            case "review", "assign" -> requireRole(user, "ADMIN");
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

    private void audit(String enquiryId, String reference, String actor, String action, Map<String, Object> details) {
        jdbc.update("INSERT INTO audit_events(id,enquiry_id,reference_number,actor,action,details,occurred_at) VALUES(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), enquiryId, reference, actor, action, writeJson(details),
                timestamp(OffsetDateTime.now(ZoneOffset.UTC)));
    }

    private void requireHospital(String hospitalId) {
        if (jdbc.queryForList("SELECT id FROM hospitals WHERE id=?", hospitalId).isEmpty()) {
            throw badRequest("VALIDATION_ERROR", "Select a listed partner hospital.");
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

    private RowMapper<Map<String, Object>> treatmentMapper() {
        return (rs, row) -> Map.of("id", rs.getString("id"), "name", rs.getString("name"), "category", rs.getString("category"));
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
