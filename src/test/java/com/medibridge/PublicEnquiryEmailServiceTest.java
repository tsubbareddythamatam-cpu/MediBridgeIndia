package com.medibridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class PublicEnquiryEmailServiceTest {
    private static final PublicEnquiryRequest REQUEST = new PublicEnquiryRequest(
            "Example Patient", "patient@example.test", "KE", "+254 700 000 000",
            "treatment-mbi-heart", "Hyderabad", "Please contact me.", true,
            "123e4567-e89b-42d3-a456-426614174000", "WHATSAPP", "WITHIN_1_MONTH",
            false, "", System.currentTimeMillis() - 3000);

    @Test
    void sendsTeamNotificationAndSubmitterConfirmation() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        PublicEnquiryEmailService service = serviceFor(mailSender);

        assertThat(service.sendNotifications(REQUEST, "MB-2026-ABC123", "Heart care")).isTrue();

        var messages = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(messages.capture());
        List<SimpleMailMessage> sent = messages.getAllValues();
        assertThat(sent.get(0).getTo()).containsExactly("team@example.test");
        assertThat(sent.get(0).getReplyTo()).isEqualTo("patient@example.test");
        assertThat(sent.get(0).getText()).contains(
                "patient@example.test", "MB-2026-ABC123", "Heart care",
                "Consultation method: WHATSAPP", "Expected travel timeline: WITHIN_1_MONTH");
        var confirmation = org.mockito.ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(confirmation.capture());
        assertThat(confirmation.getValue().getAllRecipients()[0].toString()).isEqualTo("patient@example.test");
        String confirmationContent = mimeText(confirmation.getValue());
        assertThat(confirmationContent).contains(
                "MB-2026-ABC123", "Please keep this number handy", "Best regards",
                "font-weight:bold", "MB-2026-ABC123", "MediBridgeIndia Coordination Team");
    }

    @Test
    void reportsDeliveryFailureAndStillAttemptsBothRecipients() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        doThrow(new MailSendException("SMTP unavailable")).when(mailSender).send(any(SimpleMailMessage.class));
        doThrow(new MailSendException("SMTP unavailable")).when(mailSender).send(any(MimeMessage.class));

        assertThat(serviceFor(mailSender).sendNotifications(REQUEST, "MB-2026-ABC123", "Heart care")).isFalse();

        verify(mailSender).send(any(SimpleMailMessage.class));
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    void usesAuthenticatedSmtpUsernameWhenFromAddressIsNotConfigured() throws Exception {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        org.mockito.Mockito.when(mailSender.createMimeMessage())
                .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("mailSender", mailSender);
        PublicEnquiryEmailService service = new PublicEnquiryEmailService(
                beanFactory.getBeanProvider(JavaMailSender.class),
                "",
                "sender@gmail.com",
                "team@example.test",
                "smtp.gmail.com");

        assertThat(service.sendNotifications(REQUEST, "MB-2026-ABC123", "Heart care")).isTrue();

        var messages = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(messages.capture());
        assertThat(messages.getAllValues()).allSatisfy(message -> {
            assertThat(message.getFrom()).isEqualTo("sender@gmail.com");
        });
        var confirmation = org.mockito.ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(confirmation.capture());
        assertThat(confirmation.getValue().getFrom()[0].toString()).contains("sender@gmail.com");
    }

    private static PublicEnquiryEmailService serviceFor(JavaMailSender mailSender) {
        org.mockito.Mockito.when(mailSender.createMimeMessage())
                .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("mailSender", mailSender);
        ObjectProvider<JavaMailSender> provider = beanFactory.getBeanProvider(JavaMailSender.class);
        return new PublicEnquiryEmailService(
                provider, "no-reply@example.test", "smtp-user@example.test",
                "team@example.test", "smtp.example.test");
    }

    private static String mimeText(Part part) throws Exception {
        Object content = part.getContent();
        if (!(content instanceof MimeMultipart multipart)) return content.toString();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < multipart.getCount(); i++) {
            text.append(mimeText(multipart.getBodyPart(i)));
        }
        return text.toString();
    }
}
