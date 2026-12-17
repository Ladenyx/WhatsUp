package com.chatsystem.admin.service;

import static org.junit.jupiter.api.Assertions.*;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class HttpAdminSpamServiceTest {
    @Test void filterEncodesReportedUsernameAndPreservesDateAndStatus() {
        String path=HttpAdminSpamService.listPath(LocalDate.of(2026,12,9),null,"@user & 02"," user+tag@example.org ","PENDING","username","ASC",2);
        assertTrue(path.contains("&email=user%2Btag%40example.org"));
        assertTrue(path.contains("username=%40user+%26+02"));assertTrue(path.contains("fromDate=2026-12-09"));
        assertFalse(path.contains("toDate="));assertTrue(path.contains("status=PENDING"));assertTrue(path.contains("page=2"));
    }
    @Test void omitsBlankEmail() {
        String path = HttpAdminSpamService.listPath(null, null, null, "   ", null, "receivedAt", "DESC", 0);
        assertFalse(path.contains("email="));
    }
}
