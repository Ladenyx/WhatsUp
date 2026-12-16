package com.chatsystem.admin.navigation;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class AdminConfirmActionTest {
    @Test void legacyInputsStayCompatibleAndSpamCanSupplyReportBoundOperation() {
        var old=new AdminViewInputs.ConfirmAction(AdminViewInputs.Action.LOCK_USER,"user-id");
        assertNull(old.operation());assertNull(old.detail());
        var reportBound=new AdminViewInputs.ConfirmAction(AdminViewInputs.Action.LOCK_REPORTED_USER,"target-id",
                null,null,()->CompletableFuture.completedFuture("report-checked"));
        assertEquals("report-checked",reportBound.operation().get().join());
        assertEquals("target-id",reportBound.userId());
    }
}
