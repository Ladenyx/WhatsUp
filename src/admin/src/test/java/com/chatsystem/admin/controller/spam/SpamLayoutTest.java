package com.chatsystem.admin.controller.spam;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SpamLayoutTest {
    @Test void keepsRequiredV1ControlsWithinFigmaPanels() throws Exception {
        try (var stream = getClass().getResourceAsStream("/com/chatsystem/admin/fxml/spam/spam.fxml")) {
            String fxml = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(fxml.contains("dividerPositions=\"0.451\""));
            assertTrue(fxml.contains("fx:id=\"pendingReports\""));
            assertTrue(fxml.contains("fx:id=\"reviewNoteField\""));
            assertTrue(fxml.contains("onAction=\"#applyFilter\""));
            assertFalse(fxml.contains("fth-shield"));
            assertTrue(fxml.contains("text=\"Khóa\""));
            assertTrue(fxml.contains("text=\"Xử lý\""));
            assertTrue(fxml.contains("text=\"Xem tin\""));
        }
    }
}
