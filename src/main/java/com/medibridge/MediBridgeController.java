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
    // private final PublicEnquiryWhatsAppService enquiryWhatsAppService;

    public MediBridgeController(
            MediBridgeService service,
            PublicEnquiryEmailService enquiryEmailService) {
            // PublicEnquiryWhatsAppService enquiryWhatsAppService) {
        this.service = service;
        this.enquiryEmailService = enquiryEmailService;
        // this.enquiryWhatsAppService = enquiryWhatsAppService;
    }

    @GetMapping("/workspace")
    public Map<String, Object> workspace(Authentication authentication) {
        return service.workspace(MediBridgeIdentity.from(authentication));
    }

    @GetMapping("/hospitals")
    public Map<String, Object> hospitals() {
        return Map.of("hospitals", service.hospitals());
    }

    @GetMapping("/treatments")
    public Map<String, Object> treatments() {
        return Map.of("treatments", service.treatments());
    }

    @GetMapping("/countries")
    public Map<String, Object> countries() {
        return Map.of("countries", MediBridgeCountries.all());
    }

    @PostMapping("/public-enquiries")
    public ResponseEntity<Map<String, Object>> submitPublicEnquiry(
            @Valid @RequestBody PublicEnquiryRequest request) {
        Map<String, Object> result = service.submitPublicEnquiry(request);
        boolean emailNotificationsSent = enquiryEmailService.sendNotifications(
                request, (String) result.get("referenceNumber"), (String) result.get("treatmentName"));
        boolean whatsappNotificationsSent = false; // enquiryWhatsAppService.sendNotifications(
                // request, (String) result.get("referenceNumber"));
        return ResponseEntity.status(201).body(Map.of(
                "referenceNumber", result.get("referenceNumber"),
                "status", result.get("status"),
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
