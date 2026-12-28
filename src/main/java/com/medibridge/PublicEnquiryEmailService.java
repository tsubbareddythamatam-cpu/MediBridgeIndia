package com.medibridge;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

@Service
public class PublicEnquiryEmailService {
    private static final Logger LOGGER = LoggerFactory.getLogger(PublicEnquiryEmailService.class);

    private final ObjectProvider<JavaMailSender> mailSenders;
    private final String sender;
    private final String teamEmail;
    private final String smtpHost;

    public PublicEnquiryEmailService(
            ObjectProvider<JavaMailSender> mailSenders,
            @Value("${medibridge.mail.from:}") String configuredSender,
            @Value("${spring.mail.username:}") String smtpUsername,
            @Value("${MEDIBRIDGE_ENQUIRY_NOTIFICATION_EMAIL:${medibridge.bootstrap-admin.email:}}") String teamEmail,
            @Value("${MEDIBRIDGE_SMTP_HOST:${spring.mail.host:}}") String smtpHost) {
        this.mailSenders = mailSenders;
        this.sender = configuredSender == null || configuredSender.isBlank() ? smtpUsername : configuredSender;
        this.teamEmail = teamEmail;
        this.smtpHost = smtpHost;
    }

    public boolean sendNotifications(PublicEnquiryRequest request, String reference, String treatmentName) {
        JavaMailSender mailSender = mailSenders.getIfAvailable();
        if (mailSender == null) {
            LOGGER.warn("Email notifications unavailable for public enquiry {}: no JavaMailSender bean; check spring.mail.host and mail auto-configuration",
                    reference);
            return false;
        }
        if (smtpHost.isBlank()) {
            LOGGER.warn("Email notifications unavailable for public enquiry {}: SMTP host is blank; configure MEDIBRIDGE_SMTP_HOST",
                    reference);
            return false;
        }
        if (sender.isBlank()) {
            LOGGER.warn("Email notifications unavailable for public enquiry {}: sender address is blank; configure MEDIBRIDGE_SMTP_USERNAME or MEDIBRIDGE_MAIL_FROM",
                    reference);
            return false;
        }

        boolean teamSent = send(mailSender, teamEmail, sender,
                "New MediBridgeIndia enquiry " + reference,
                "A new public enquiry was submitted.\n\nReference: " + reference
                        + "\nName: " + request.name().trim()
                        + "\nEmail: " + request.email().trim()
                        + "\nCountry: " + request.country()
                        + "\nPhone: " + request.phone().trim()
                        + "\nTreatment area: " + treatmentName
                        + "\nPreferred city: " + (request.preferredCity() == null || request.preferredCity().isBlank()
                                ? "Flexible / not sure" : request.preferredCity().trim())
                        + "\nConsultation method: " + request.consultationMethod()
                        + "\nExpected travel timeline: " + request.travelTimeline()
                        + "\nPermission for hospital sharing: " + request.consentToShareWithHospital(),
                request.email().trim());
        String confirmationText = "Dear " + request.name().trim() + ",\n\n"
                + "Thank you for getting in touch with MediBridgeIndia. Your enquiry has been received, and our coordination team will review it and follow up with you.\n\n"
                + "Your reference number: " + reference + "\n"
                + "Please keep this number handy if you contact us about your enquiry. There is no need to submit it again.\n\n"
                + "For your privacy, please do not email medical records or other sensitive health information. This service is not for emergencies; if you need urgent medical help, contact your local emergency services.\n\n"
                + "Best regards,\n"
                + "MediBridgeIndia Coordination Team";
        boolean submitterSent = sendHtml(mailSender, request.email().trim(), sender,
                "We received your MediBridgeIndia enquiry " + reference,
                confirmationText, confirmationHtml(request.name().trim(), reference));
        return teamSent && submitterSent;
    }

    private boolean sendHtml(
            JavaMailSender mailSender, String recipient, String sender, String subject, String text, String html) {
        if (recipient == null || recipient.isBlank()) {
            LOGGER.warn("Email notification recipient is not configured");
            return false;
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    message, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED, "UTF-8");
            helper.setFrom(sender);
            helper.setTo(recipient);
            helper.setSubject(subject);
            helper.setText(text, html);
            mailSender.send(message);
            return true;
        } catch (MailException | MessagingException exception) {
            LOGGER.error("Unable to send public enquiry email notification", exception);
            return false;
        }
    }

    private String confirmationHtml(String name, String reference) {
        return """
                <!doctype html>
                <html lang="en">
                <head><meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1.0"></head>
                <body style="margin:0;padding:0;background:#f3f6fb;font-family:Arial,Helvetica,sans-serif;color:#243247;">
                  <div style="display:none;max-height:0;overflow:hidden;opacity:0;">Your enquiry has been received. Keep your reference number handy.</div>
                  <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="background:#f3f6fb;padding:28px 12px;">
                    <tr><td align="center">
                      <table role="presentation" width="600" cellspacing="0" cellpadding="0" style="max-width:600px;width:100%%;background:#ffffff;border:1px solid #e4eaf2;border-radius:14px;overflow:hidden;">
                        <tr><td style="padding:24px 32px;background:#123d5a;color:#ffffff;">
                          <div style="font-size:20px;font-weight:bold;letter-spacing:.2px;">MediBridgeIndia</div>
                          <div style="margin-top:5px;font-size:13px;color:#d9e8f2;">Enquiry received</div>
                        </td></tr>
                        <tr><td style="padding:30px 32px 12px;font-size:16px;line-height:1.6;">
                          <p style="margin:0 0 14px;">Dear %s,</p>
                          <p style="margin:0 0 22px;color:#425268;">Thank you for getting in touch. We’ve received your enquiry, and our coordination team will review it and follow up with you.</p>
                          <div style="padding:18px 20px;background:#eef7f6;border:1px solid #d5ebe7;border-radius:10px;">
                            <div style="font-size:12px;font-weight:bold;letter-spacing:.8px;text-transform:uppercase;color:#52716e;">Your reference number</div>
                            <div style="margin-top:8px;font-size:22px;line-height:1.3;font-weight:bold;color:#12645b;">%s</div>
                          </div>
                          <p style="margin:20px 0;color:#425268;">Please keep this number handy if you contact us about your enquiry. There’s no need to submit it again.</p>
                          <div style="padding:14px 16px;background:#fff8e9;border-left:3px solid #e6aa36;border-radius:4px;font-size:13px;line-height:1.6;color:#604d2b;">
                            <strong>A note about your privacy and safety</strong><br>
                            Please don’t email medical records or other sensitive health information. This service is not for emergencies; for urgent medical help, contact your local emergency services.
                          </div>
                          <p style="margin:24px 0 4px;color:#425268;">Best regards,</p>
                          <p style="margin:0 0 22px;font-weight:bold;color:#243247;">MediBridgeIndia Coordination Team</p>
                        </td></tr>
                        <tr><td style="padding:16px 32px;background:#f8fafc;border-top:1px solid #e8edf3;font-size:12px;line-height:1.5;color:#758296;">
                          This is an automated confirmation of your enquiry.
                        </td></tr>
                      </table>
                    </td></tr>
                  </table>
                </body>
                </html>
                """.formatted(escapeHtml(name), escapeHtml(reference));
    }

    private String escapeHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private boolean send(
            JavaMailSender mailSender, String recipient, String sender, String subject, String body, String replyTo) {
        if (recipient == null || recipient.isBlank()) {
            LOGGER.warn("Email notification recipient is not configured");
            return false;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(recipient);
        message.setSubject(subject);
        message.setText(body);
        if (replyTo != null && !replyTo.isBlank()) message.setReplyTo(replyTo);
        try {
            mailSender.send(message);
            return true;
        } catch (MailException exception) {
            LOGGER.error("Unable to send public enquiry email notification", exception);
            return false;
        }
    }
}
