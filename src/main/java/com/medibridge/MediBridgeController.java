package com.medibridge;

import java.util.Map;
import java.nio.charset.StandardCharsets;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ContentDisposition;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1")
public class MediBridgeController {
    private final MediBridgeService service;
    private final PublicEnquiryEmailService enquiryEmailService;
    private final PublicEnquiryWhatsAppService enquiryWhatsAppService;

    public MediBridgeController(
            MediBridgeService service,
            PublicEnquiryEmailService enquiryEmailService,
            PublicEnquiryWhatsAppService enquiryWhatsAppService) {
        this.service = service;
        this.enquiryEmailService = enquiryEmailService;
        this.enquiryWhatsAppService = enquiryWhatsAppService;
    }

    @GetMapping("/workspace")
    public Map<String, Object> workspace(Authentication authentication) {
        return service.workspace(MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/coordinators")
    public Map<String, Object> coordinators(Authentication authentication) {
        return Map.of("coordinators", service.coordinators(MediBridgeIdentity.from(authentication)));
    }

    @GetMapping("/admin/reports")
    public Map<String, Object> reports(Authentication authentication) {
        return service.adminReports(MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/users")
    public Map<String, Object> adminUsers(Authentication authentication) {
        return Map.of("users", service.adminUsers(MediBridgeIdentity.from(authentication)));
    }

    @GetMapping("/admin/patients")
    public Map<String, Object> adminPatients(Authentication authentication) {
        return Map.of("patients", service.adminPatients(MediBridgeIdentity.from(authentication)));
    }

    @PatchMapping("/admin/users/{id}")
    public Map<String, Object> updateStaffAccount(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateStaffAccount(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/hospitals")
    public Map<String, Object> adminHospitals(Authentication authentication) {
        return Map.of("hospitals", service.adminHospitals(MediBridgeIdentity.from(authentication)));
    }

    @PostMapping("/admin/hospitals")
    public ResponseEntity<Map<String, Object>> createHospital(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        return ResponseEntity.status(201).body(Map.of("hospital",
                service.createHospital(body, MediBridgeIdentity.from(authentication))));
    }

    @PatchMapping("/admin/hospitals/{id}")
    public Map<String, Object> updateHospital(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateHospital(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/treatments")
    public Map<String, Object> adminTreatments(Authentication authentication) {
        return Map.of("treatments", service.adminTreatments(MediBridgeIdentity.from(authentication)));
    }

    @PostMapping("/admin/treatments")
    public ResponseEntity<Map<String, Object>> createTreatment(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        return ResponseEntity.status(201).body(Map.of("treatment",
                service.createTreatment(body, MediBridgeIdentity.from(authentication))));
    }

    @PatchMapping("/admin/treatments/{id}")
    public Map<String, Object> updateTreatment(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateTreatment(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/content/pages")
    public Map<String, Object> adminContentPages(Authentication authentication) {
        return Map.of("pages", service.adminContentPages(MediBridgeIdentity.from(authentication)));
    }

    @PostMapping("/admin/content/pages")
    public ResponseEntity<Map<String, Object>> createContentPage(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        return ResponseEntity.status(201).body(Map.of("page",
                service.createContentPage(body, MediBridgeIdentity.from(authentication))));
    }

    @PatchMapping("/admin/content/pages/{id}")
    public Map<String, Object> updateContentPage(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateContentPage(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/content/pages")
    public Map<String, Object> publicContentPages(@RequestParam(required = false) String type) {
        return Map.of("pages", service.publicContentPages(type));
    }

    @GetMapping("/content/pages/{slug}")
    public Map<String, Object> publicContentPage(@PathVariable String slug) {
        return Map.of("page", service.publicContentPage(slug));
    }

    @PostMapping("/account/deletion-requests")
    public Map<String, Object> requestAccountDeletion(Authentication authentication) {
        return service.requestAccountDeletion(MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/privacy/deletion-requests")
    public Map<String, Object> deletionRequests(Authentication authentication) {
        return Map.of("requests", service.deletionRequests(MediBridgeIdentity.from(authentication)));
    }

    @PatchMapping("/admin/privacy/deletion-requests/{id}")
    public Map<String, Object> reviewDeletionRequest(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.reviewDeletionRequest(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/retention-policy")
    public Map<String, Object> retentionPolicy(Authentication authentication) {
        return service.retentionPolicy(MediBridgeIdentity.from(authentication));
    }

    @PutMapping("/admin/retention-policy")
    public Map<String, Object> updateRetentionPolicy(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateRetentionPolicy(body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/retention-policy/runs")
    public Map<String, Object> retentionRuns(Authentication authentication) {
        return Map.of("runs", service.retentionRuns(MediBridgeIdentity.from(authentication)));
    }

    @GetMapping("/hospitals")
    public Map<String, Object> hospitals() {
        return Map.of("hospitals", service.hospitals());
    }

    @GetMapping("/hospitals/{id}")
    public Map<String, Object> hospital(@PathVariable String id) {
        return Map.of("hospital", service.hospital(id));
    }

    @GetMapping("/treatments")
    public Map<String, Object> treatments() {
        return Map.of("treatments", service.treatments());
    }

    @GetMapping("/doctors")
    public Map<String, Object> doctors() {
        return Map.of("doctors", service.doctors());
    }

    @GetMapping("/doctors/{id}")
    public Map<String, Object> doctor(@PathVariable String id) {
        return Map.of("doctor", service.doctor(id));
    }

    @PostMapping("/admin/doctors")
    public ResponseEntity<Map<String, Object>> createDoctor(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        return ResponseEntity.status(201).body(Map.of("doctor",
                service.createDoctor(body, MediBridgeIdentity.from(authentication))));
    }

    @PatchMapping("/admin/doctors/{id}")
    public Map<String, Object> updateDoctor(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateDoctor(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/doctors")
    public Map<String, Object> doctorRecords(Authentication authentication) {
        return Map.of("doctors", service.doctorRecordsForAdmin(MediBridgeIdentity.from(authentication)));
    }

    @PatchMapping("/admin/doctors/{id}/verification")
    public Map<String, Object> updateDoctorVerification(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateDoctorVerification(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/home-healthcare-requests")
    public Map<String, Object> healthcareRequests(Authentication authentication) {
        return Map.of("requests", service.healthcareRequests(MediBridgeIdentity.from(authentication)));
    }

    @PostMapping("/home-healthcare-requests")
    public ResponseEntity<Map<String, Object>> createHealthcareRequest(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        return ResponseEntity.status(201).body(Map.of("request",
                service.createHealthcareRequest(body, MediBridgeIdentity.from(authentication))));
    }

    @PatchMapping("/home-healthcare-requests/{id}")
    public Map<String, Object> updateHealthcareRequest(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateHealthcareRequest(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/admin/home-healthcare/providers")
    public Map<String, Object> healthcareProviders(Authentication authentication) {
        return Map.of("providers", service.healthcareProviders(MediBridgeIdentity.from(authentication)));
    }

    @PostMapping("/admin/home-healthcare/providers")
    public ResponseEntity<Map<String, Object>> createHealthcareProvider(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        return ResponseEntity.status(201).body(Map.of("provider",
                service.createHealthcareProvider(body, MediBridgeIdentity.from(authentication))));
    }

    @PatchMapping("/admin/home-healthcare/providers/{id}/verification")
    public Map<String, Object> updateHealthcareProviderStatus(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.updateHealthcareProviderStatus(id, body, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/countries")
    public Map<String, Object> countries() {
        return Map.of("countries", MediBridgeCountries.all());
    }

    @PostMapping("/public-enquiries")
    public ResponseEntity<Map<String, Object>> submitPublicEnquiry(
            @Valid @RequestBody PublicEnquiryRequest request) {
        Map<String, Object> result = service.submitPublicEnquiry(request);
        boolean duplicate = Boolean.TRUE.equals(result.get("duplicate"));
        boolean emailNotificationsSent = duplicate
                ? Boolean.TRUE.equals(result.get("emailNotificationsSent"))
                : enquiryEmailService.sendNotifications(
                        request, (String) result.get("referenceNumber"), (String) result.get("treatmentName"));
        boolean whatsappNotificationsSent = duplicate
                ? Boolean.TRUE.equals(result.get("whatsappNotificationsSent"))
                : enquiryWhatsAppService.sendNotifications(request, (String) result.get("referenceNumber"));
        if (!duplicate) service.recordPublicEnquiryNotificationResult(
                request.clientRequestId(), emailNotificationsSent, whatsappNotificationsSent);
        return ResponseEntity.status(201).body(Map.of(
                "referenceNumber", result.get("referenceNumber"),
                "status", result.get("status"),
                "duplicate", duplicate,
                "emailNotificationsSent", emailNotificationsSent,
                "whatsappNotificationsSent", whatsappNotificationsSent));
    }

    @GetMapping("/public-enquiries")
    public Map<String, Object> publicEnquiries(Authentication authentication) {
        return Map.of("enquiries", service.publicEnquiries(MediBridgeIdentity.from(authentication)));
    }

    @PatchMapping("/public-enquiries/{id}/status")
    public Map<String, Object> updatePublicEnquiryStatus(
            @PathVariable String id,
            @Valid @RequestBody PublicEnquiryStatusRequest request,
            Authentication authentication) {
        return service.updatePublicEnquiryStatus(id, request, MediBridgeIdentity.from(authentication));
    }

    @GetMapping(value = "/sample-document", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<byte[]> sampleDocument() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"sample-medical-report.txt\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(service.sampleDocument());
    }

    @PostMapping("/enquiries")
    public ResponseEntity<Map<String, Object>> createEnquiry(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        return ResponseEntity.status(201).body(service.createEnquiry(body, MediBridgeIdentity.from(authentication)));
    }

    @PostMapping(value = "/enquiries/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> uploadDocument(
            @PathVariable String id,
            @RequestParam("file") MultipartFile file, Authentication authentication) throws java.io.IOException {
        return ResponseEntity.status(201).body(service.uploadDocument(
                id, file.getOriginalFilename(), file.getContentType(), file.getBytes(),
                MediBridgeIdentity.from(authentication)));
    }

    @GetMapping("/enquiries/{id}")
    public Map<String, Object> getEnquiry(@PathVariable String id, Authentication authentication) {
        return service.getEnquiry(id, MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/enquiries/{id}/documents/{documentId}")
    public ResponseEntity<byte[]> downloadDocument(
            @PathVariable String id, @PathVariable String documentId, Authentication authentication) {
        MediBridgeService.DocumentDownload document = service.downloadDocument(
                id, documentId, MediBridgeIdentity.from(authentication));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(document.filename(), StandardCharsets.UTF_8).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(document.mimeType()))
                .body(document.content());
    }

    @PostMapping("/enquiries/{id}/consent/share")
    public Map<String, Object> shareConsent(
            @PathVariable String id, @RequestBody Map<String, Object> body, Authentication authentication) {
        return service.grantSharingConsent(id, body, MediBridgeIdentity.from(authentication));
    }

    @PostMapping("/enquiries/{id}/consent/withdraw")
    public Map<String, Object> withdrawConsent(@PathVariable String id, Authentication authentication) {
        return service.withdrawConsent(id, MediBridgeIdentity.from(authentication));
    }

    @PostMapping("/enquiries/{id}/{action}")
    public Map<String, Object> action(@PathVariable String id, @PathVariable String action,
                                      @RequestBody(required = false) Map<String, Object> body,
                                      Authentication authentication) {
        return service.action(id, action, body == null ? Map.of() : body, MediBridgeIdentity.from(authentication));
    }
}
