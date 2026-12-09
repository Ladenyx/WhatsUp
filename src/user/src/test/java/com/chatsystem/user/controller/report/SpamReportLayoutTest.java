package com.chatsystem.user.controller.report;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SpamReportLayoutTest {
    String markup() throws Exception {
        try (var stream = getClass().getResourceAsStream("/com/chatsystem/user/fxml/messaging/report-spam.fxml")) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    @Test void followsFigmaInsteadOfAddingAProgressRail() throws Exception {
        String fxml = markup();
        assertFalse(fxml.contains("chat-report-stepper"));
        assertTrue(fxml.contains("text=\"Đóng\""));
        assertTrue(fxml.contains("text=\"Sửa\""));
        assertTrue(fxml.contains("text=\"Xem trước\""));
        assertTrue(fxml.contains("text=\"Gửi\""));
        assertFalse(fxml.contains("Chia sẻ và gửi báo cáo"));
    }
    @Test void previewShowsEvidenceBeforePlaintextConsent() throws Exception {
        String fxml = markup();
        assertTrue(fxml.indexOf("fx:id=\"evidenceScroll\"") < fxml.indexOf("fx:id=\"previewConsentNotice\""));
        assertFalse(fxml.contains("prefViewportHeight=\"196\""));
    }
}
